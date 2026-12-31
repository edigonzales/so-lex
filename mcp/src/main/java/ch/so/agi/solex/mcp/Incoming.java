package ch.so.agi.solex.mcp;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import java.io.IOException;
import java.sql.*;
import java.util.*;

import static ch.so.agi.solex.mcp.LegalLookup.*;

enum Incoming {
    find_rrb_by_provision(Map.of("bgs", TEXT, "version", TEXT, "kind",
            Map.of("type", "string", "enum", List.of("Paragraph", "Artikel")),
            "number", TEXT, "paragraph", TEXT, "version_id", ID, "element_id", ID), """
            Zitierende Entscheide zum Erlass (bgs, optional version), zu kind und number oder zusätzlich
            paragraph. Alternativ version_id und element_id allein. Untergliederungen eingeschlossen.
            Zehn Entscheide pro Seite, neueste zuerst. element_id bezeichnet die zitierende Stelle,
            target_element_id das Ziel. Jede Verknüpfung hat eine eigene target_id."""),
    find_rrb_by_decision(DecisionSelector.FIELDS, """
            Zitierende Entscheide für genau eine Angabe: rrb (verknüpfter RRB), court und decision_number
            (Gericht und Geschäftsnummer), collection BGE mit volume, division und page_number
            oder collection SOG/BVGE mit year und number als Text. Optional consideration als
            exakte Erwägungsnummer ohne E. Nur ausdrücklich zugeordnete Erwägungen zählen.
            Zehn Entscheide pro Seite, neueste zuerst. total_matches zählt die Zitate über alle Seiten."""),
    get_evidence(Map.of("evidence_id", ID), """
            Originalwortlaut einer Fundstelle mit bis zu context Zeichen pro Seite innerhalb
            des Textabschnitts (Standard 120). verified prüft die Übereinstimmung mit dem
            extrahierten Text. Für die ganze Erwägung read_decision mit element_id verwenden.""");

    private final Map<String, Object> selectors;
    private final String description;

    Incoming(Map<String, Object> selectors, String description) {
        this.selectors = selectors;
        this.description = description;
    }

    Tool definition() {
        var properties = new LinkedHashMap<>(selectors);
        if (this == get_evidence)
            properties.put("context", Map.of("type", "integer", "minimum", 0, "default", 120));
        else properties.put("page", Map.of("type", "integer", "minimum", 1, "default", 1));
        var schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("additionalProperties", false);
        if (this == find_rrb_by_provision)
            schema.put("oneOf", List.of(Map.of("required", List.of("bgs")),
                    Map.of("required", List.of("version_id", "element_id"))));
        else if (this == find_rrb_by_decision) schema.put("oneOf", DecisionSelector.alternatives());
        else schema.put("required", List.copyOf(selectors.keySet()));
        return Tool.builder(name(), schema).description(description).build();
    }

    Map<String, Object> call(Database db, Map<String, Object> args, Set<String> allowed) throws IOException, SQLException {
        if (args == null) throw new IllegalArgumentException();
        var keys = new HashMap<>(args);
        boolean evidence = this == get_evidence;
        String option = evidence ? "context" : "page";
        if (!(keys.getOrDefault(option, evidence ? 120 : 1) instanceof Number value)
                || value.doubleValue() != value.intValue() || value.intValue() < (evidence ? 0 : 1))
            throw new IllegalArgumentException();
        keys.remove(option);
        if (this == find_rrb_by_decision) DecisionSelector.validate(keys);
        else validate(selectors, keys);
        if (this == find_rrb_by_provision) validateProvision(keys);
        else if (evidence && !keys.containsKey("evidence_id")) throw new IllegalArgumentException();

        String sql = Database.sql(name());
        // Replace the longer placeholder first, since :version prefixes :version_id.
        for (var key : selectors.keySet().stream().sorted(Comparator.reverseOrder()).toList())
            sql = sql.replace(":" + key, "?");
        if (evidence) sql = sql.replace(":context", "?");
        try (var connection = db.open(); var query = connection.prepareStatement(sql)) {
            connection.setAutoCommit(false);
            query.setFetchSize(256);
            switch (this) {
                case find_rrb_by_decision -> DecisionSelector.bind(query, keys);
                case find_rrb_by_provision -> {
                    int i = 1;
                    for (String key : List.of("bgs", "version", "kind", "number", "paragraph", "version_id", "element_id"))
                        query.setString(i++, (String) keys.get(key));
                }
                case get_evidence -> {
                    query.setString(1, (String) keys.get("evidence_id"));
                    query.setInt(2, value.intValue());
                }
            }
            try (var rs = query.executeQuery()) {
                return evidence ? evidence(rs) : page(rs, value.intValue(), allowed);
            }
        }
    }

    private static void validateProvision(Map<String, Object> keys) {
        if (keys.keySet().equals(Set.of("version_id", "element_id"))) return;
        if (!keys.containsKey("bgs") || keys.containsKey("version_id") || keys.containsKey("element_id")
                || keys.containsKey("kind") != keys.containsKey("number")
                || keys.containsKey("paragraph") && !keys.containsKey("number")
                || keys.containsKey("kind") && !Set.of("Paragraph", "Artikel").contains(keys.get("kind")))
            throw new IllegalArgumentException();
    }

    private static Map<String, Object> location(ResultSet rs) throws SQLException {
        var row = fields(rs, "heading", "parent_id", "parent_number", "parent_heading", "role",
                "evidence_id", "literal", "page_from", "page_to");
        if (rs.getString("section") != null) row.put("number", rs.getString("section"));
        return row;
    }

    private static Map<String, Object> evidence(ResultSet rs) throws SQLException {
        if (!rs.next()) return Map.of("status", "not_found");
        var row = location(rs);
        row.putAll(fields(rs, "rrb", "bgs", "version", "version_id", "title", "element_id",
                "text_id", "before_text", "after_text", "source_url", "source_sha256"));
        row.put("status", "ok");
        row.put("verified", rs.getBoolean("verified"));
        row.put("start_offset", rs.getInt("start_offset"));
        row.put("end_offset", rs.getInt("end_offset"));
        return row;
    }

    // SQL keeps each decision contiguous. Count all groups, retaining only the requested page.
    private Map<String, Object> page(ResultSet rs, int page, Set<String> allowed) throws SQLException, IOException {
        var results = new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> matches = null;
        String previous = null;
        long total = 0, totalMatches = 0;
        while (rs.next()) {
            String rrb = rs.getString("rrb");
            if (allowed != null && !allowed.contains(rrb)) continue;
            if (!rrb.equals(previous)) {
                previous = rrb;
                matches = null;
                if (total / 10 + 1 == page) {
                    matches = new ArrayList<>();
                    var result = fields(rs, "rrb", "title");
                    result.put("date", rs.getString("decision_date"));
                    result.put("matches", matches);
                    results.add(result);
                }
                total++;
            }
            totalMatches++;
            if (matches == null) continue;
            var match = location(rs);
            match.put("element_id", rs.getString("source_element_id"));
            match.putAll(fields(rs, "reference_id", "target_id", "status", "reason"));
            if (this == find_rrb_by_provision) {
                match.putAll(fields(rs, "version", "version_id"));
                if (rs.getString("element_id") != null)
                    match.put("target_element_id", rs.getString("element_id"));
            } else {
                match.put("considerations", McpJsonDefaults.getMapper().readValue(
                        rs.getString("considerations"), List.class));
            }
            matches.add(match);
        }
        if (this == find_rrb_by_decision)
            return Map.of("status", "ok", "total", total, "total_matches", totalMatches,
                    "page", page, "results", results);
        return Map.of("status", "ok", "total", total, "page", page, "results", results);
    }
}
