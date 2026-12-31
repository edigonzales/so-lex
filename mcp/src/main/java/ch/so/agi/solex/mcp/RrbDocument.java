package ch.so.agi.solex.mcp;

import io.modelcontextprotocol.spec.McpSchema.Tool;
import java.io.IOException;
import java.sql.*;
import java.util.*;

enum RrbDocument {
    OUTLINE("get_rrb_outline", """
            Gliederung eines Entscheids in Lesereihenfolge. Ohne Auswahl das ganze Dokument,
            mit element_id oder eindeutiger number das Element und alle Nachkommen.
            Bei Parteivorbringen über parent_id die zugehörige Würdigung suchen."""),
    READ("read_rrb", """
            Vollständige Originaltexte eines Entscheids mit Quellenbeleg. Genau eine element_id
            oder eindeutige number angeben. include_children liefert zusätzlich sämtliche
            Nachkommen, keine Geschwister. Parteivorbringen und Würdigung unterscheiden.""");

    private final String name;
    private final String description;

    RrbDocument(String name, String description) {
        this.name = name;
        this.description = description;
    }

    Tool definition() {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("rrb", Map.of("type", "string", "minLength", 1));
        fields.put("number", Map.of("type", "string", "minLength", 1));
        fields.put("element_id", Map.of("type", "string", "format", "uuid"));
        if (this == READ) fields.put("include_children", Map.of("type", "boolean", "default", false));
        return Tool.builder(name, Map.<String, Object>of("type", "object", "properties", fields,
                "required", List.of("rrb"), "additionalProperties", false)).description(description).build();
    }

    Map<String, Object> call(Database db, Map<String, Object> args) throws IOException, SQLException {
        if (args == null || !(args.get("rrb") instanceof String rrb) || rrb.isBlank()
                || !Set.of("rrb", "number", "element_id", "include_children").containsAll(args.keySet())
                || (this == OUTLINE && args.containsKey("include_children"))
                || !(args.getOrDefault("include_children", false) instanceof Boolean children))
            throw new IllegalArgumentException();
        String number = optional(args, "number");
        String id = optional(args, "element_id");
        if (id != null && (number != null || !UUID.fromString(id).toString().equalsIgnoreCase(id))
                || this == READ && id == null && number == null)
            throw new IllegalArgumentException();

        var result = new LinkedHashMap<String, Object>();
        var rows = new ArrayList<Map<String, Object>>();
        String sql = Database.sql(name).replace(":number", "?").replace(":element_id", "?")
                .replace(":full_context", "?").replace(":rrb", "?");
        try (var connection = db.open(); var query = connection.prepareStatement(sql)) {
            query.setString(1, number);
            query.setString(2, id);
            if (this == READ) query.setBoolean(3, children);
            query.setString(this == READ ? 4 : 3, rrb);
            try (var rs = query.executeQuery()) {
                if (!rs.next()) throw new SQLException("Missing query status");
                String status = rs.getString("status");
                result.put("status", status);
                result.put("rrb", rrb);
                if (number != null && !"ok".equals(status)) result.put("number", number);
                if (!"ok".equals(status)) return result;
                if (this == READ) {
                    result.put("source_url", rs.getString("source_url"));
                    result.put("source_sha256", rs.getString("source_sha256"));
                }
                do {
                    var row = new LinkedHashMap<String, Object>();
                    row.put("element_id", rs.getString("element_id"));
                    row.put("number", rs.getString("number"));
                    row.put("heading", rs.getString(this == READ ? "heading" : "title"));
                    row.put("role", rs.getString("role"));
                    if (this == READ) {
                        row.put("text_id", rs.getString("text_id"));
                        row.put("original", rs.getString("original"));
                    } else {
                        row.put("parent_id", rs.getString("parent_id"));
                        row.put("kind", rs.getString("kind"));
                        row.put("has_children", rs.getBoolean("has_children"));
                    }
                    row.put("page_from", rs.getObject("page_from"));
                    row.put("page_to", rs.getObject("page_to"));
                    row.values().removeIf(Objects::isNull);
                    rows.add(row);
                } while (rs.next());
            }
        }
        result.put(this == READ ? "sections" : "elements", rows);
        return result;
    }

    private static String optional(Map<String, Object> args, String key) {
        if (!args.containsKey(key)) return null;
        if (args.get(key) instanceof String value && !value.isBlank()) return value;
        throw new IllegalArgumentException();
    }
}
