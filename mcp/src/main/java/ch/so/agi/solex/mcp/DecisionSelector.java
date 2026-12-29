package ch.so.agi.solex.mcp;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.*;

import static ch.so.agi.solex.mcp.LegalLookup.TEXT;

final class DecisionSelector {
    static final Map<String, Object> FIELDS = Map.of(
            "rrb", TEXT, "court", TEXT, "decision_number", TEXT, "consideration", TEXT,
            "collection", Map.of("type", "string", "enum", List.of("BGE", "SOG", "BVGE")),
            "volume", integer(1, Integer.MAX_VALUE), "division", TEXT,
            "page_number", integer(1, 999999), "year", integer(1000, 2999), "number", TEXT);
    private static final List<String> RRB = List.of("rrb");
    private static final List<String> COURT = List.of("court", "decision_number");
    private static final List<String> BGE = List.of("collection", "volume", "division", "page_number");
    private static final List<String> ANNUAL = List.of("collection", "year", "number");

    private static Map<String, Object> integer(int min, int max) {
        return Map.of("type", "integer", "minimum", min, "maximum", max);
    }

    static List<Map<String, Object>> alternatives() {
        return List.of(Map.of("required", RRB), Map.of("required", COURT),
                Map.of("required", BGE, "properties", Map.of("collection", Map.of("const", "BGE"))),
                Map.of("required", ANNUAL, "properties", Map.of("collection", Map.of("enum", List.of("SOG", "BVGE")))));
    }

    static void validate(Map<String, Object> args) {
        var keys = new HashSet<>(args.keySet());
        keys.remove("consideration");
        List<String> required;
        if (keys.contains("rrb")) required = RRB;
        else if (keys.contains("court")) required = COURT;
        else if ("BGE".equals(args.get("collection"))) required = BGE;
        else if ("SOG".equals(args.get("collection")) || "BVGE".equals(args.get("collection"))) required = ANNUAL;
        else throw new IllegalArgumentException();
        if (keys.size() != required.size() || !keys.containsAll(required)) throw new IllegalArgumentException();
        for (var entry : args.entrySet()) {
            var field = (Map<?, ?>) FIELDS.get(entry.getKey());
            if ("integer".equals(field.get("type"))) {
                if (!(entry.getValue() instanceof Number n) || n.doubleValue() != n.intValue()
                        || n.intValue() < (int) field.get("minimum") || n.intValue() > (int) field.get("maximum"))
                    throw new IllegalArgumentException();
            } else if (!(entry.getValue() instanceof String text) || text.isBlank())
                throw new IllegalArgumentException();
        }
    }

    static void bind(PreparedStatement query, Map<String, Object> args) throws SQLException {
        int i = 1;
        for (String key : List.of("rrb", "court", "decision_number", "collection", "volume", "division",
                "page_number", "year", "number", "consideration")) {
            Object value = args.get(key);
            query.setString(i++, value instanceof Number n ? Integer.toString(n.intValue()) : (String) value);
        }
    }
}
