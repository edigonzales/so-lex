package ch.so.agi.solex.mcp;

import ch.so.agi.solex.search.FullText;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import java.sql.*;
import java.util.*;

/** The SQL and Lucene key is internal. Public identifiers belong to the individual publication. */
record DecisionTools(String name, Tool base, Handler handler) {
    @FunctionalInterface
    interface Handler {
        Map<String, Object> run(Map<String, Object> args, Set<String> allowed) throws Exception;
    }

    static List<DecisionTools> tools(Database db, FullText index) {
        var tools = new ArrayList<DecisionTools>();
        if (index != null) tools.add(new DecisionTools("search_decisions", SearchRrb.definition(),
                new SearchRrb(index, db)::call));
        tools.add(new DecisionTools("decision_metadata", RrbCatalog.metadataTool(),
                (a, f) -> RrbCatalog.metadata(db, a, f)));
        tools.add(new DecisionTools("get_decision_documents", RrbCatalog.documentsTool(),
                (a, f) -> RrbCatalog.documents(db, a)));
        tools.add(new DecisionTools("get_decision_references", LegalLookup.referencesTool(),
                (a, f) -> LegalLookup.references(db, a)));
        for (var tool : RrbDocument.values())
            tools.add(new DecisionTools(tool.definition().name().replace("rrb", "decision"),
                    tool.definition(), (a, f) -> tool.call(db, a)));
        for (var tool : Incoming.values())
            tools.add(new DecisionTools(tool.name().replace("rrb", "decisions"),
                    tool.definition(), (a, f) -> tool.call(db, a, f)));
        for (var tool : Related.values())
            tools.add(new DecisionTools(tool.name().replace("rrb", "decisions"),
                    tool.definition(), (a, f) -> tool.call(db, a, f)));
        return tools;
    }

    private boolean list() {
        return name.equals("decision_metadata") || name.equals("search_decisions");
    }

    private boolean filterable() {
        return list() || name.startsWith("find_") || name.startsWith("related_");
    }

    private String collectionFilter() {
        return list() || name.equals("find_decisions_by_provision") ? "collection" : "source_collection";
    }

    Tool definition() {
        var props = new LinkedHashMap<String, Object>();
        ((Map<?, ?>) base.inputSchema().get("properties")).forEach((k, v) -> props.put(k.toString(), v));
        String description = base.description();
        if (props.containsKey("rrb")) {
            props.put("decision_id", LegalLookup.ID);
            props.put("collection", LegalLookup.TEXT);
            props.put("publication_year", Map.of("type", "integer", "minimum", 1000, "maximum", 2999));
            props.put("publication_number", LegalLookup.TEXT);
            description += " Auswahl über decision_id, rrb oder collection GER mit publication_year und publication_number.";
        }
        if (filterable()) {
            props.put("decision_type", LegalLookup.TEXT);
            props.put("authority", LegalLookup.TEXT);
            props.put(collectionFilter(), LegalLookup.TEXT);
            description += " Ergebnisfilter decision_type, authority und " + collectionFilter() + ".";
        }
        if (list()) description += " original_decision und publications kennzeichnen denselben Entscheid in verschiedenen Publikationen.";
        var schema = new LinkedHashMap<>(base.inputSchema());
        schema.put("properties", props);
        if (props.containsKey("rrb") && !list()) {
            schema.remove("required");
            var selectors = new ArrayList<Map<String, Object>>();
            if (name.equals("find_decisions_by_decision")) selectors.addAll(DecisionSelector.alternatives());
            else selectors.add(Map.of("required", List.of("rrb")));
            selectors.add(Map.of("required", List.of("decision_id")));
            selectors.add(Map.of("required", List.of("collection", "publication_year", "publication_number")));
            schema.put("allOf", List.of(Map.of("oneOf", selectors)));
            if (name.equals("find_decisions_by_decision")) schema.remove("oneOf");
        }
        return Tool.builder(name, schema).description(description).build();
    }

    Map<String, Object> call(Database db, Map<String, Object> input) throws Exception {
        var args = new HashMap<String, Object>(input == null ? Map.of() : input);
        var properties = (Map<?, ?>) definition().inputSchema().get("properties");
        if (!properties.keySet().containsAll(args.keySet()))
            throw new IllegalArgumentException();
        if (args.containsKey("rrb") && !text(args, "rrb").matches("[0-9]{4}/[0-9]+"))
            throw new IllegalArgumentException();
        boolean publication = args.containsKey("publication_year") || args.containsKey("publication_number");
        if (publication) {
            if (!"GER".equals(args.remove("collection")) || args.containsKey("rrb") || args.containsKey("decision_id")
                    || !(args.remove("publication_year") instanceof Number year)
                    || year.intValue() != year.doubleValue() || year.intValue() < 1000 || year.intValue() > 2999
                    || !text(args, "publication_number").matches("[1-9][0-9]*")) throw new IllegalArgumentException();
            args.put("rrb", "GER:" + args.remove("publication_number") + "/" + year.intValue());
        }
        if (args.containsKey("decision_id")) {
            if (args.containsKey("rrb")) throw new IllegalArgumentException();
            String uuid = text(args, "decision_id");
            if (!UUID.fromString(uuid).toString().equalsIgnoreCase(uuid)) throw new IllegalArgumentException();
            args.remove("decision_id");
            try (var connection = db.open(); var query = connection.prepareStatement(
                    "SELECT decision_key FROM decision_lookup WHERE decision_id=?::uuid")) {
                query.setString(1, uuid);
                try (var rs = query.executeQuery()) {
                    if (!rs.next()) return Map.of("status", "not_found");
                    args.put("rrb", rs.getString(1));
                }
            }
        }
        Set<String> allowed = null;
        if (filterable()) {
            var filters = new HashMap<String, String>();
            for (String field : List.of("authority", "decision_type", collectionFilter())) {
                if (!args.containsKey(field)) continue;
                filters.put(field.equals("source_collection") ? "collection" : field, text(args, field));
                args.remove(field);
            }
            if (!filters.isEmpty()) {
                allowed = new HashSet<>();
                try (var connection = db.open(); var query = connection.prepareStatement("""
                        SELECT decision_key FROM decision_lookup
                        WHERE (CAST(? AS text) IS NULL OR art=?)
                          AND (CAST(? AS text) IS NULL OR instanz=?)
                          AND (CAST(? AS text) IS NULL OR coalesce(entscheidsammlung,art)=?)
                        """)) {
                    int i = 1;
                    for (String field : List.of("decision_type", "authority", "collection")) {
                        query.setString(i++, filters.get(field));
                        query.setString(i++, filters.get(field));
                    }
                    try (var rs = query.executeQuery()) {
                        while (rs.next()) allowed.add(rs.getString(1));
                    }
                }
                if (name.equals("search_decisions") && args.containsKey("rrb") && !allowed.contains(args.get("rrb")))
                    return Map.of("status", "not_found", "results", List.of(), "total", 0);
            }
        }
        var result = handler.run(args, allowed);
        var keys = new HashSet<String>();
        collectKeys(result, keys);
        if (keys.isEmpty()) return result;
        var identities = new HashMap<String, Map<String, Object>>();
        var json = McpJsonDefaults.getMapper();
        try (var connection = db.open();
             var query = connection.prepareStatement(Database.sql("decision_identities"))) {
            query.setArray(1, connection.createArrayOf("text", keys.toArray()));
            try (var rs = query.executeQuery()) {
                while (rs.next()) {
                    var identity = new LinkedHashMap<String, Object>();
                    identity.put("decision_id", rs.getString(2));
                    identity.put("decision_type", rs.getString(3));
                    identity.put("authority", rs.getString(4));
                    if (rs.getString(5) != null) {
                        identity.put("collection", rs.getString(5));
                        identity.put("publication_year", rs.getInt(6));
                        identity.put("publication_number", rs.getString(7));
                        identity.put("decision_number", rs.getString(8));
                    } else identity.put("rrb", rs.getString(8));
                    String original = rs.getString("original_decision");
                    String publications = rs.getString("publications");
                    if (original != null) identity.put("original_decision", json.readValue(original, Map.class));
                    if (publications != null) identity.put("publications", json.readValue(publications, List.class));
                    identity.values().removeIf(Objects::isNull);
                    if (identities.put(rs.getString(1), identity) != null) throw new SQLException("Ambiguous decision key");
                }
            }
        }
        return decorate(result, identities);
    }

    private static void collectKeys(Map<?, ?> map, Set<String> keys) {
        if (map.get("rrb") instanceof String key) keys.add(key);
        for (var value : map.values()) {
            if (value instanceof List<?> rows)
                for (var row : rows) if (row instanceof Map<?, ?> nested) collectKeys(nested, keys);
        }
    }

    private static String text(Map<String, Object> args, String key) {
        if (args.get(key) instanceof String s && !s.isBlank()) return s;
        throw new IllegalArgumentException();
    }

    private static Map<String, Object> decorate(Map<?, ?> map, Map<String, Map<String, Object>> identities) {
        var result = new LinkedHashMap<String, Object>();
        map.forEach((key, value) -> {
            if ("rrb".equals(key) && identities.containsKey(value)) result.putAll(identities.get(value));
            else if ("rrb".equals(key) && value instanceof String id && id.startsWith("GER:")) {
                String[] parts = id.substring(4).split("/");
                result.put("collection", "GER");
                result.put("publication_number", parts[0]);
                result.put("publication_year", Integer.parseInt(parts[1]));
            } else if (value instanceof List<?> items)
                result.put(key.toString(), items.stream().map(v -> v instanceof Map<?, ?> nested
                        ? decorate(nested, identities) : v).toList());
            else result.put(key.toString(), value);
        });
        return result;
    }
}
