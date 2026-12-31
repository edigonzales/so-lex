package ch.so.agi.solex.mcp;

import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import java.io.IOException;
import java.sql.*;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

final class RrbCatalog {
    private static final Map<String, Object> TEXT = Map.of("type", "string", "minLength", 1);
    private static final Map<String, Object> DATE = Map.of("type", "string", "format", "date");
    private static final Map<String, Object> FILTERS = Map.of(
            "rrb", TEXT, "title", TEXT, "department", TEXT, "from_date", DATE, "to_date", DATE,
            "page", Map.of("type", "integer", "minimum", 1, "default", 1));

    static Tool metadataTool() {
        return Tool.builder("rrb_metadata", Map.<String, Object>of("type", "object",
                "properties", FILTERS, "additionalProperties", false)).description("""
                Amtliche Entscheidmetadaten, zehn Treffer pro Seite ab Seite 1, neueste zuerst.
                Alle Filter optional und kombiniert. Exakte Geschäftsnummer, alle Titelwortteile
                in beliebiger Reihenfolge, Federführung als Name oder Kürzel, Sitzungszeitraum
                inklusive beider Tage. has_text bezieht sich auf den Haupttext.""").build();
    }

    static Tool documentsTool() {
        return Tool.builder("get_rrb_documents", Map.<String, Object>of("type", "object",
                "properties", Map.of("rrb", TEXT), "required", List.of("rrb"),
                "additionalProperties", false)).description("""
                Quelldokumente eines Entscheids mit Original-URLs, Prüfsummen und Seitenhinweisen.
                has_text zeigt je Dokument, ob extrahierter Text vorliegt. Eine verlinkte
                Beilage ohne Text kann über read_decision nicht inhaltlich ausgewertet werden.""").build();
    }

    static Map<String, Object> metadata(Database db, Map<String, Object> args, Set<String> allowed) throws SQLException, IOException {
        if (args == null) args = Map.of();
        if (!FILTERS.keySet().containsAll(args.keySet())
                || !(args.getOrDefault("page", 1) instanceof Number page)
                || page.intValue() < 1 || page.doubleValue() != page.intValue())
            throw new IllegalArgumentException();
        LocalDate from = date(args, "from_date"), to = date(args, "to_date");
        if (from != null && to != null && from.isAfter(to)) throw new IllegalArgumentException();
        String sql = Database.sql("rrb_metadata").replace(":rrb", "?").replace(":title", "?")
                .replace(":from_date", "?").replace(":to_date", "?")
                .replace(":allowed", "?").replace(":department", "?").replace(":page", "?");
        var results = new ArrayList<Map<String, Object>>();
        try (var connection = db.open(); var query = connection.prepareStatement(sql)) {
            query.setString(1, text(args, "rrb"));
            query.setString(2, text(args, "title"));
            query.setObject(3, from);
            query.setObject(4, to);
            query.setString(5, text(args, "department"));
            query.setArray(6, allowed == null ? null : connection.createArrayOf("text", allowed.toArray()));
            query.setInt(7, page.intValue());
            try (var rs = query.executeQuery()) {
                if (!rs.next()) throw new SQLException("Missing RRB total");
                long total = rs.getLong("total");
                do {
                    if (rs.getString("rrb") == null) break;
                    var row = fields(rs, "rrb", "title", "department", "source_url");
                    row.put("date", rs.getString("decision_date"));
                    results.add(row);
                } while (rs.next());
                return Map.of("status", "ok", "page", page.intValue(), "total", total, "results", results);
            }
        }
    }

    static Map<String, Object> documents(Database db, Map<String, Object> args) throws SQLException, IOException {
        if (args == null || !args.keySet().equals(Set.of("rrb"))) throw new IllegalArgumentException();
        String rrb = text(args, "rrb");
        var documents = new ArrayList<Map<String, Object>>();
        String sql = Database.sql("get_rrb_documents").replace(":rrb", "?");
        try (var connection = db.open(); var query = connection.prepareStatement(sql)) {
            query.setString(1, rrb);
            try (var rs = query.executeQuery()) {
                while (rs.next()) {
                    var row = fields(rs, "document_id", "role", "label", "format", "source_url", "source_sha256", "retrieved");
                    String notes = rs.getString("page_notes");
                    row.put("page_notes", notes == null ? List.of() : McpJsonDefaults.getMapper().readValue(notes, List.class));
                    documents.add(row);
                }
            }
        }
        return Map.of("status", documents.isEmpty() ? "not_found" : "ok", "rrb", rrb, "documents", documents);
    }

    private static Map<String, Object> fields(ResultSet rs, String... names) throws SQLException {
        var row = new LinkedHashMap<String, Object>();
        for (String name : names) {
            String value = rs.getString(name);
            if (value != null) row.put(name, value);
        }
        row.put("has_text", rs.getBoolean("has_text"));
        return row;
    }

    private static String text(Map<String, Object> args, String key) {
        if (!args.containsKey(key)) return null;
        if (args.get(key) instanceof String value && !value.isBlank()) return value.strip();
        throw new IllegalArgumentException();
    }

    private static LocalDate date(Map<String, Object> args, String key) {
        String value = text(args, key);
        try { return value == null ? null : LocalDate.parse(value); }
        catch (DateTimeParseException e) { throw new IllegalArgumentException(e); }
    }
}
