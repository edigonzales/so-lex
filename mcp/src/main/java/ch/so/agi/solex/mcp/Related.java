package ch.so.agi.solex.mcp;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.*;
import java.util.*;

import static ch.so.agi.solex.mcp.LegalLookup.*;

enum Related {
    related_rrb("Andere Entscheide mit gemeinsamen BGS-Normen oder zitierten RRB, nach IDF-Summe."),
    related_sections("""
            Vergleichbare Erwägungen nach gewichteter Ähnlichkeit gemeinsamer BGS-Normen.
            Eine Erwägung oder einen darin enthaltenen Buchstaben mit element_id oder eindeutiger
            number wählen. Pro Entscheid die beste Stelle. Für den Wortlaut read_decision verwenden.""");

    private final String description;

    Related(String description) {
        this.description = description;
    }

    Tool definition() {
        var properties = new LinkedHashMap<String, Object>();
        properties.put("rrb", TEXT);
        properties.put("limit", Map.of("type", "integer", "minimum", 1, "maximum", 10, "default", 10));
        properties.put("include_evidence", Map.of("type", "boolean", "default", false));
        var schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", List.of("rrb"));
        schema.put("additionalProperties", false);
        if (this == related_sections) {
            properties.put("number", TEXT);
            properties.put("element_id", ID);
            schema.put("oneOf", List.of(Map.of("required", List.of("number")),
                    Map.of("required", List.of("element_id"))));
        }
        return Tool.builder(name(), schema).description(description + """
                 Maximal zehn Entscheide mit je bis zu fünf höchstgewichteten gemeinsamen Zielen.
                include_evidence ergänzt je eine Fundstellen-ID beider Seiten für get_evidence.
                Gemeinsame Zitate allein belegen keine übereinstimmende Beurteilung.""").build();
    }

    Map<String, Object> call(Database db, Map<String, Object> args, Set<String> allowed) throws IOException, SQLException {
        if (args == null || !(args.get("rrb") instanceof String rrb)
                || !(args.getOrDefault("limit", 10) instanceof Number limit)
                || limit.intValue() != limit.doubleValue() || limit.intValue() < 1 || limit.intValue() > 10
                || !(args.getOrDefault("include_evidence", false) instanceof Boolean evidence))
            throw new IllegalArgumentException();
        var keys = new HashMap<>(args);
        keys.remove("limit");
        keys.remove("include_evidence");
        validate(this == related_rrb ? Map.of("rrb", TEXT)
                : Map.of("rrb", TEXT, "number", TEXT, "element_id", ID), keys);
        if (this == related_sections && keys.size() != 2) throw new IllegalArgumentException();

        var result = new LinkedHashMap<String, Object>();
        result.put("rrb", rrb);
        var hits = new ArrayList<Map<String, Object>>();
        try (var connection = db.open()) {
            if (this == related_sections) {
                String status = resolve(connection, keys, result);
                if (!status.equals("ok")) {
                    result.put("status", status);
                    return result;
                }
            }
            String sql = Database.sql(name()).replace(":allowed", "?").replace(":rrb", "?").replace(":element_id", "?");
            try (var query = connection.prepareStatement(sql)) {
                query.setString(1, rrb);
                if (this == related_sections) query.setString(2, (String) result.get("element_id"));
                query.setArray(this == related_sections ? 3 : 2,
                        allowed == null ? null : connection.createArrayOf("text", allowed.toArray()));
                try (var rs = query.executeQuery()) {
                    while (hits.size() < limit.intValue() && rs.next()) hits.add(hit(rs, evidence));
                }
            }
            if (this == related_rrb && hits.isEmpty() && !exists(connection, rrb, null))
                return Map.of("rrb", rrb, "status", "not_found");
        }
        result.put("status", "ok");
        result.put("results", hits);
        return result;
    }

    // The outline is ordered by path, with the selected element before its descendants.
    private static String resolve(Connection db, Map<String, Object> keys, Map<String, Object> result)
            throws SQLException, IOException {
        String sql = Database.sql("get_rrb_outline").replace(":number", "?")
                .replace(":element_id", "?").replace(":rrb", "?");
        try (var query = db.prepareStatement(sql)) {
            query.setString(1, (String) keys.get("number"));
            query.setString(2, (String) keys.get("element_id"));
            query.setString(3, (String) keys.get("rrb"));
            try (var rs = query.executeQuery()) {
                if (!rs.next()) throw new SQLException("Missing outline status");
                String status = rs.getString("status");
                if (!status.equals("ok")) return status;
                result.putAll(fields(rs, "element_id", "number", "role", "page_from", "page_to"));
                if (rs.getString("title") != null) result.put("heading", rs.getString("title"));
                return "ok";
            }
        }
    }

    private Map<String, Object> hit(ResultSet rs, boolean evidence) throws SQLException, IOException {
        var row = fields(rs, "rrb", "title");
        row.put("date", rs.getString("decision_date"));
        row.put("shared_count", rs.getInt("shared_count"));
        if (this == related_sections) {
            row.putAll(fields(rs, "element_id", "heading", "role", "page_from", "page_to"));
            boolean letter = "Buchstabe".equals(rs.getString("kind"));
            String number = rs.getString(letter ? "letter" : "section");
            if (number != null) row.put("number", number);
            if (letter) {
                row.putAll(fields(rs, "parent_id", "parent_number", "parent_heading", "parent_role"));
                if (!rs.getString("section_id").equals(row.get("parent_id"))) {
                    row.putAll(fields(rs, "section_id", "section"));
                }
            }
            row.put("norm_count", rs.getInt("norm_count"));
            row.put("similarity", rounded(rs.getBigDecimal("similarity")));
        } else {
            row.put("idf_score", rounded(rs.getBigDecimal("idf_score")));
        }
        var shared = new ArrayList<Map<String, Object>>();
        var entries = McpJsonDefaults.getMapper().readValue(rs.getString("shared"), List.class);
        for (Object entry : entries) {
            var item = (Map<?, ?>) entry;
            var target = new LinkedHashMap<String, Object>();
            target.put("target", item.get("target"));
            target.put("idf", rounded(new BigDecimal(item.get("idf").toString())));
            if (evidence) {
                target.put("source_evidence", item.get("source_evidence"));
                target.put("related_evidence", item.get("related_evidence"));
            }
            shared.add(target);
            if (shared.size() == 5) break;
        }
        row.put("shared", shared);
        return row;
    }

    private static double rounded(BigDecimal score) {
        return score.setScale(4, RoundingMode.HALF_UP).doubleValue();
    }
}
