package ch.so.agi.solex.mcp;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import java.io.IOException;
import java.sql.*;
import java.util.*;

final class LegalLookup {
    static final Map<String, Object> TEXT = Map.of("type", "string", "minLength", 1);
    static final Map<String, Object> ID = Map.of("type", "string", "format", "uuid");
    private static final Map<String, Object> FLAG = Map.of("type", "boolean", "default", false);
    private static final Map<String, Object> REFERENCES = Map.of(
            "rrb", TEXT, "element_id", ID, "include_children", FLAG);
    private static final Map<String, Object> PROVISION = Map.of(
            "version_id", ID, "element_id", ID, "number", TEXT,
            "kind", Map.of("type", "string", "enum", List.of("Paragraph", "Artikel")),
            "paragraph", TEXT, "letter", TEXT, "item", TEXT, "full_context", FLAG);

    static Tool referencesTool() {
        return Tool.builder("get_rrb_references", Map.<String, Object>of("type", "object",
                "properties", REFERENCES, "required", List.of("rrb"), "additionalProperties", false))
                .description("""
                        Zitate eines RRB mit Auflösungsstatus und allen Zielen. Optional auf element_id
                        einschränken, mit include_children auch Nachkommen. Für BGS-Ziele version_id
                        und element_id aus targets an read_provision übergeben, sofern beide vorliegen.""").build();
    }

    static Tool provisionTool() {
        return Tool.builder("read_provision", Map.<String, Object>of("type", "object",
                "properties", PROVISION, "required", List.of("version_id"), "additionalProperties", false))
                .description("""
                        Originaltext einer BGS-Fassung. Entweder element_id oder kind (Paragraph, Artikel)
                        und number, optional paragraph (Absatz), letter, item. full_context liefert den
                        ganzen Paragraphen oder Artikel. in_selection markiert die angeforderte Stelle.""").build();
    }

    static void validate(Map<String, Object> fields, Map<String, Object> args) {
        if (args == null || !fields.keySet().containsAll(args.keySet())) throw new IllegalArgumentException();
        for (var entry : args.entrySet()) {
            var field = fields.get(entry.getKey());
            if (FLAG.equals(field) && entry.getValue() instanceof Boolean) continue;
            if (FLAG.equals(field) || !(entry.getValue() instanceof String value) || value.isBlank()
                    || ID.equals(field) && !UUID.fromString(value).toString().equalsIgnoreCase(value))
                throw new IllegalArgumentException();
        }
    }

    static Map<String, Object> references(Database db, Map<String, Object> args) throws IOException, SQLException {
        validate(REFERENCES, args);
        if (!(args.get("rrb") instanceof String rrb)) throw new IllegalArgumentException();
        String id = (String) args.get("element_id");
        var rows = new ArrayList<Map<String, Object>>();
        String sql = Database.sql("get_rrb_references").replace(":element_id", "?")
                .replace(":full_context", "?").replace(":rrb", "?");
        try (var connection = db.open(); var query = connection.prepareStatement(sql)) {
            query.setString(1, id);
            query.setBoolean(2, (boolean) args.getOrDefault("include_children", false));
            query.setString(3, rrb);
            try (var rs = query.executeQuery()) {
                while (rs.next()) {
                    var row = fields(rs, "element_id", "section", "reference_id", "kind", "evidence_id",
                            "literal", "page_from", "page_to", "status", "reason");
                    row.put("targets", McpJsonDefaults.getMapper().readValue(rs.getString("targets"), List.class));
                    rows.add(row);
                }
            }
            if (rows.isEmpty() && !exists(connection, rrb, id)) return Map.of("status", "not_found", "rrb", rrb);
        }
        return Map.of("status", "ok", "rrb", rrb, "references", rows);
    }

    static boolean exists(Connection db, String rrb, String id) throws SQLException {
        try (var query = db.prepareStatement("""
                SELECT 1 FROM entscheid d JOIN fassung f ON f.objekt=d.entscheidstamm
                JOIN quelldokument q ON q.dokumentfassung=f.t_id AND q.rolle='Haupttext'
                LEFT JOIN gliederungselement g ON g.quelle=q.t_id AND g.t_ili_tid=?::uuid
                WHERE d.art='RRB' AND d.geschaeftsnummer=? AND (?::uuid IS NULL OR g.t_id IS NOT NULL)
                LIMIT 1""")) {
            query.setString(1, id);
            query.setString(2, rrb);
            query.setString(3, id);
            try (var rs = query.executeQuery()) { return rs.next(); }
        }
    }

    static Map<String, Object> provision(Database db, Map<String, Object> args) throws IOException, SQLException {
        validate(PROVISION, args);
        boolean direct = args.containsKey("element_id");
        if (!args.containsKey("version_id") || (direct
                ? !Set.of("version_id", "element_id", "full_context").containsAll(args.keySet())
                : !args.containsKey("number") || !List.of("Paragraph", "Artikel").contains(args.getOrDefault("kind", ""))))
            throw new IllegalArgumentException();
        String sql = Database.sql("read_provision");
        var keys = List.of("version_id", "element_id", "kind", "number", "paragraph", "letter", "item");
        for (String key : keys) sql = sql.replace(":" + key, "?");
        try (var connection = db.open(); var query = connection.prepareStatement(sql.replace(":full_context", "?"))) {
            int index = 1;
            for (String key : keys) query.setString(index++, (String) args.get(key));
            query.setBoolean(index, (boolean) args.getOrDefault("full_context", false));
            try (var rs = query.executeQuery()) {
                if (!rs.next()) throw new SQLException("Missing provision status");
                var result = fields(rs, "status", "bgs", "title", "version_id", "version", "valid_from",
                        "heading", "requested_id", "source_url", "source_sha256", "print_url", "structure_origin");
                if (rs.getString("valid_until") != null)
                    result.put("valid_until_exclusive", rs.getString("valid_until"));
                if (!"ok".equals(result.get("status"))) return result;
                if (!Set.of("Paragraph", "Artikel").contains(rs.getString("root_kind")))
                    result.put("text_only", true);
                var sections = new ArrayList<Map<String, Object>>();
                do {
                    var row = fields(rs, "element_id", "text_id", "original", "page_from", "page_to");
                    row.put("kind", rs.getString("element_kind"));
                    if (rs.getString("element_number") != null) row.put("number", rs.getString("element_number"));
                    row.put("in_selection", rs.getBoolean("in_selection"));
                    sections.add(row);
                } while (rs.next());
                result.put("sections", sections);
                return result;
            }
        }
    }

    static Map<String, Object> fields(ResultSet rs, String... keys) throws SQLException {
        var result = new LinkedHashMap<String, Object>();
        for (String key : keys) {
            String value = rs.getString(key);
            if (value != null) {
                if (key.equals("page_from") || key.equals("page_to")) result.put(key, rs.getInt(key));
                else result.put(key, value);
            }
        }
        return result;
    }
}
