package ch.so.agi.solex.mcp;

import ch.so.agi.solex.search.FullText;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import java.io.IOException;
import java.sql.*;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

enum Bgs {
    FIND("find_law", "query", "Erlasse über BGS-Nummer, vollständigen Titel oder Kurzbezeichnung aller Fassungen finden. Registertreffer sind Kandidaten."),
    VERSION("get_version", "bgs", "Fassung nach BGS-Nummer bestimmen. Optional as_of, version oder list_all. Standard heute."),
    OUTLINE("get_bgs_outline", "version_id", "Gliederung einer Fassung bis zur Norm. Optional Teilbaum ab element_id."),
    SEARCH("search_bgs", "query", "Volltextsuche in der BGS am Stichtag as_of (Standard heute) oder nur in version_id. Normtext mit read_provision prüfen.");

    private final String name, required, description;

    Bgs(String name, String required, String description) {
        this.name = name;
        this.required = required;
        this.description = description;
    }

    String toolName() { return name; }

    private Map<String, Object> properties() {
        var text = Map.of("type", "string", "minLength", 1);
        var uuid = Map.of("type", "string", "format", "uuid");
        var date = Map.of("type", "string", "format", "date");
        return switch (this) {
            case FIND -> Map.of("query", text);
            case VERSION -> Map.of("bgs", text, "version", text, "as_of", date,
                    "list_all", Map.of("type", "boolean", "default", false));
            case OUTLINE -> Map.of("version_id", uuid, "element_id", uuid);
            case SEARCH -> Map.of("query", text, "as_of", date, "version_id", uuid,
                    "limit", Map.of("type", "integer", "minimum", 1, "maximum", 10, "default", 10));
        };
    }

    Tool definition() {
        return Tool.builder(name, Map.<String, Object>of("type", "object", "properties", properties(),
                "required", List.of(required), "additionalProperties", false)).description(description).build();
    }

    Map<String, Object> call(Database db, FullText index, Map<String, Object> args) throws SQLException, IOException {
        if (args == null || !args.containsKey(required) || !properties().keySet().containsAll(args.keySet()))
            throw new IllegalArgumentException();
        for (var entry : args.entrySet()) {
            Object value = entry.getValue();
            boolean valid = switch (entry.getKey()) {
                case "limit" -> value instanceof Number n && n.doubleValue() == n.intValue()
                        && n.intValue() >= 1 && n.intValue() <= 10;
                case "list_all" -> value instanceof Boolean;
                case "version_id", "element_id" -> value instanceof String id && UUID.fromString(id).toString().equalsIgnoreCase(id);
                default -> value instanceof String text && !text.isBlank();
            };
            if (!valid) throw new IllegalArgumentException();
        }
        String key = ((String) args.get(required)).strip();
        String day = (String) args.get("as_of");
        boolean all = Boolean.TRUE.equals(args.get("list_all"));
        if (day != null && (args.containsKey("version_id") || args.containsKey("version") || all)
                || all && args.containsKey("version")) throw new IllegalArgumentException();
        if (day != null) {
            try { LocalDate.parse(day); }
            catch (DateTimeParseException e) { throw new IllegalArgumentException(e); }
        }
        try (var connection = db.open()) {
            return switch (this) {
                case FIND -> Map.of("results", rows(connection, name, key));
                case VERSION -> {
                    if (!all) yield rows(connection, name, key, day, args.get("version")).getFirst();
                    var versions = rows(connection, "list_versions", key);
                    yield Map.of("status", versions.isEmpty() ? "no_version" : "ok", "bgs", key, "versions", versions);
                }
                case OUTLINE -> outline(connection, key, (String) args.get("element_id"));
                case SEARCH -> search(connection, index, key, day, (String) args.get("version_id"),
                        ((Number) args.getOrDefault("limit", 10)).intValue());
            };
        }
    }

    private static Map<String, Object> outline(Connection db, String version, String root) throws SQLException, IOException {
        String bgs = lawNumber(db, version);
        if (bgs == null) return Map.of("status", "no_version");
        var elements = rows(db, "get_outline", version, root);
        for (var row : elements) {
            row.remove("path");
            if (row.containsKey("title")) row.put("heading", row.remove("title"));
        }
        String status = !elements.isEmpty() ? "ok" : root == null ? "no_structure" : "no_element";
        return Map.of("status", status, "bgs", bgs, "version_id", version, "elements", elements);
    }

    private static String lawNumber(Connection db, String version) throws SQLException {
        try (var sql = db.prepareStatement("""
                SELECT e.nummer FROM fassung f JOIN erlass e ON e.stamm=f.objekt
                WHERE e.sammlung='BGS' AND f.t_ili_tid=?::uuid""")) {
            sql.setString(1, version);
            try (var rs = sql.executeQuery()) { return rs.next() ? rs.getString(1) : null; }
        }
    }

    private static Map<String, Object> search(Connection db, FullText index, String text, String day,
                                              String version, int limit) throws SQLException, IOException {
        var result = new LinkedHashMap<String, Object>();
        List<FullText.Hit> hits;
        if (version != null) {
            if (lawNumber(db, version) == null) return Map.of("status", "no_version", "results", List.of());
            result.put("version_id", version);
            hits = index.provisionsInVersion(text, UUID.fromString(version), limit);
        } else {
            if (day == null) {
                try (var st = db.createStatement(); var rs = st.executeQuery("SELECT current_date")) {
                    rs.next();
                    day = rs.getString(1);
                }
            }
            result.put("as_of", day);
            hits = index.provisions(text, LocalDate.parse(day), limit);
        }
        var matches = new ArrayList<Map<String, Object>>();
        result.put("results", matches);
        if (hits.isEmpty()) return result;
        var ids = hits.stream().map(h -> UUID.fromString(h.elementId())).toArray(UUID[]::new);
        var metadata = new HashMap<Object, Map<String, Object>>();
        for (var row : rows(db, "bgs_matches", db.createArrayOf("uuid", ids)))
            metadata.put(row.get("element_id"), row);
        var excerpts = index.excerpts(text);
        for (var hit : hits) {
            var row = metadata.get(hit.elementId());
            if (row == null || !hit.versionId().equals(row.get("version_id"))
                    || !hit.number().equals(row.get("bgs")) || !hit.sha256().equals(row.remove("sha256")))
                throw new IOException("Reindex required");
            row.put("kind", hit.kind());
            row.put("number", hit.norm());
            row.put("version", hit.version());
            row.put("paragraph", hit.paragraph());
            row.put("excerpt", excerpts.excerpt(hit.reading()));
            row.put("page_from", hit.sources().getFirst().firstPage());
            row.put("page_to", hit.sources().getLast().lastPage());
            row.values().removeIf(Objects::isNull);
            matches.add(row);
        }
        return result;
    }

    private static List<Map<String, Object>> rows(Connection db, String name, Object... values)
            throws IOException, SQLException {
        String sql = Database.sql(name).replaceAll("(?<!:):[a-z_]+", "?");
        var rows = new ArrayList<Map<String, Object>>();
        try (var statement = db.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
            try (var rs = statement.executeQuery()) {
                var metadata = rs.getMetaData();
                while (rs.next()) {
                    var row = new LinkedHashMap<String, Object>();
                    for (int i = 1; i <= metadata.getColumnCount(); i++) {
                        String key = metadata.getColumnLabel(i);
                        if (key.equals("valid_until")) key = "valid_until_exclusive";
                        if (rs.getString(i) != null)
                            row.put(key, metadata.getColumnType(i) == Types.BOOLEAN || metadata.getColumnType(i) == Types.BIT
                                    ? rs.getBoolean(i) : rs.getString(i));
                    }
                    rows.add(row);
                }
            }
        }
        return rows;
    }
}
