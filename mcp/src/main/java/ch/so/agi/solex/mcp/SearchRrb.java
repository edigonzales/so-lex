package ch.so.agi.solex.mcp;

import ch.so.agi.solex.search.FullText;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import java.io.IOException;
import java.sql.*;
import java.util.*;

record SearchRrb(FullText index, Database database) {
    private static final Map<String, Object> TEXT_FIELDS = Map.of("query", LegalLookup.TEXT,
            "rrb", LegalLookup.TEXT, "number", LegalLookup.TEXT, "element_id", LegalLookup.ID);

    static Tool definition() {
        var properties = new LinkedHashMap<>(TEXT_FIELDS);
        properties.put("limit", Map.of("type", "integer", "minimum", 1, "maximum", 10, "default", 10));
        Map<String, Object> schema = Map.of("type", "object", "properties", properties,
                "required", List.of("query"), "additionalProperties", false);
        return Tool.builder("search_rrb", schema).description("""
                Volltextsuche in Solothurner Entscheiden. Pro Entscheid bis zu drei
                verschiedene Gliederungselemente. Mit Dokumentauswahl nur diesen Entscheid durchsuchen,
                optional ab number oder element_id inklusive aller Nachkommen. limit zählt
                dann Gliederungselemente statt Beschlüsse, total_matches alle passenden Elemente.
                Auszüge sind Suchhinweise und können
                Parteivorbringen enthalten. Vor fachlichen Aussagen die massgebende
                Originalstelle anhand von decision_id und element_id mit read_decision nachlesen.""").build();
    }

    private record Metadata(String number, String date, String title, String digest,
                            String norm, String heading, String role, String parentId, String parentNumber, String parentHeading) {}

    Map<String, Object> call(Map<String, Object> args) throws SQLException, IOException {
        return call(args, null);
    }

    Map<String, Object> call(Map<String, Object> args, Set<String> allowed) throws SQLException, IOException {
        if (args == null
                || !(args.get("query") instanceof String query) || query.isBlank()
                || !(args.getOrDefault("limit", 10) instanceof Number limit)
                || limit.doubleValue() != limit.intValue() || limit.intValue() < 1 || limit.intValue() > 10)
            throw new IllegalArgumentException();
        var keys = new HashMap<>(args);
        keys.remove("limit");
        LegalLookup.validate(TEXT_FIELDS, keys);
        String rrb = (String) keys.get("rrb");
        String number = (String) keys.get("number");
        String id = (String) keys.get("element_id");
        if (number != null && id != null || rrb == null && (number != null || id != null))
            throw new IllegalArgumentException();

        List<FullText.Decision> decisions;
        int total = 0;
        if (rrb == null) {
            decisions = index.decisions(query, null, limit.intValue(), allowed);
        } else {
            String path = null;
            if (number != null || id != null) {
                String sql = Database.sql("get_rrb_outline").replace(":number", "?")
                        .replace(":element_id", "?").replace(":rrb", "?");
                try (var db = database.open(); var statement = db.prepareStatement(sql)) {
                    statement.setString(1, number);
                    statement.setString(2, id);
                    statement.setString(3, rrb);
                    statement.setMaxRows(1); // The selected root precedes its descendants.
                    try (var rs = statement.executeQuery()) {
                        if (!rs.next()) throw new SQLException("Missing outline status");
                        String status = rs.getString("status");
                        if (!"ok".equals(status)) return Map.of("status", status, "results", List.of());
                        path = rs.getString("path");
                    }
                }
            }
            var local = index.withinDecision(query, rrb, path, limit.intValue());
            total = local.total();
            if (total == 0) {
                if (path == null) {
                    try (var db = database.open()) {
                        if (!LegalLookup.exists(db, rrb, null))
                            return Map.of("status", "not_found", "results", List.of());
                    }
                }
                return Map.of("status", "ok", "results", List.of());
            }
            decisions = List.of(new FullText.Decision(rrb, local.hits()));
        }
        if (decisions.isEmpty()) return Map.of("results", List.of());
        var ids = decisions.stream().flatMap(d -> d.hits().stream())
                .map(h -> UUID.fromString(h.elementId())).toArray(UUID[]::new);
        var metadata = load(ids);
        var excerpts = index.excerpts(query);
        var results = new ArrayList<Map<String, Object>>();
        for (var decision : decisions) {
            var result = new LinkedHashMap<String, Object>();
            var matches = new ArrayList<Map<String, Object>>();
            for (var hit : decision.hits()) {
                var row = metadata.get(hit.elementId());
                if (row == null || !decision.number().equals(row.number) || !hit.sha256().equals(row.digest))
                    throw new IOException("Reindex required");
                result.put("rrb", row.number);
                result.put("date", row.date);
                result.put("title", row.title);
                var match = new LinkedHashMap<String, Object>();
                match.put("element_id", hit.elementId());
                match.put("number", row.norm);
                match.put("heading", row.heading);
                match.put("role", row.role);
                match.put("parent_id", row.parentId);
                match.put("parent_number", row.parentNumber);
                match.put("parent_heading", row.parentHeading);
                var source = hit.sources().getFirst();
                match.put("page_from", source.firstPage());
                if (!Objects.equals(source.firstPage(), source.lastPage())) match.put("page_to", source.lastPage());
                match.put("excerpt", excerpts.excerpt(hit.reading()));
                match.values().removeIf(Objects::isNull);
                matches.add(match);
            }
            if (rrb != null) result.put("total_matches", total);
            result.put("matches", matches);
            results.add(result);
        }
        if (rrb != null) return Map.of("status", "ok", "results", results);
        return Map.of("results", results);
    }

    private Map<String, Metadata> load(UUID[] ids) throws SQLException, IOException {
        var rows = new HashMap<String, Metadata>();
        try (var db = database.open();
             var statement = db.prepareStatement(Database.sql("rrb_matches"))) {
            statement.setArray(1, db.createArrayOf("uuid", ids));
            try (var rs = statement.executeQuery()) {
                while (rs.next()) {
                    var value = new Metadata(rs.getString("decision_key"), rs.getString("entscheiddatum"),
                            rs.getString("titel"), rs.getString("sha256"), rs.getString("nummer"),
                            rs.getString("heading"), rs.getString("abschnittsrolle"),
                            rs.getString("parent_id"), rs.getString("parent_number"), rs.getString("parent_heading"));
                    if (rows.put(rs.getString("element_id"), value) != null)
                        throw new SQLException("Ambiguous element");
                }
            }
        }
        return rows;
    }
}
