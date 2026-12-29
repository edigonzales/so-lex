package ch.so.agi.solex.gretl.fetch;

import ch.so.agi.solex.rrb.RrbInput;
import ch.so.agi.solex.rrb.RrbInput.Document;
import ch.so.agi.solex.rrb.RrbInput.Role;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;

final class RrbInventory {
    private static final Set<String> COLUMNS = Set.of("number", "date", "title", "department", "role",
            "url", "format", "retrieved", "sha256", "label");

    private RrbInventory() {}

    static Map<String, RrbInput> read(Path path) throws IOException {
        if (!Files.isRegularFile(path)) throw new IOException("Missing inventory " + path);
        if (Files.size(path) == 0) return Map.of();
        var records = new TreeMap<String, RrbInput>();
        try (var reader = Files.newBufferedReader(path)) {
            reader.mark(1);
            if (reader.read() != 0xfeff) reader.reset();
            try (var csv = CSVFormat.RFC4180.builder().setHeader().get().parse(reader)) {
                if (csv.getHeaderNames().size() != COLUMNS.size() || !csv.getHeaderMap().keySet().equals(COLUMNS))
                    throw new IOException("Unexpected RRB inventory columns: " + csv.getHeaderNames());
                for (CSVRecord row : csv) {
                    try {
                        if (!row.isConsistent()) throw new IllegalArgumentException("Wrong column count");
                        var input = new RrbInput(row.get("number"), LocalDate.parse(row.get("date")).toString(),
                                row.get("title"), optional(row, "department"), new ArrayList<>());
                        input.dataset();
                        var existing = records.computeIfAbsent(input.number(), key -> input);
                        if (input.title().isBlank() || !existing.date().equals(input.date())
                                || !existing.title().equals(input.title())
                                || !Objects.equals(existing.department(), input.department()))
                            throw new IllegalArgumentException("Inconsistent RRB metadata");
                        var doc = new Document(Role.valueOf(row.get("role")), row.get("url"), row.get("format"),
                                LocalDate.parse(row.get("retrieved")).toString(), row.get("sha256"), optional(row, "label"));
                        URI uri = URI.create(doc.url());
                        if (uri.getHost() == null || !Set.of("http", "https").contains(uri.getScheme())
                                || !doc.sha256().matches("[a-f0-9]{64}") || doc.format().isBlank()
                                || doc.role() == Role.Haupttext && !doc.format().equals("application/pdf")
                                || doc.role() == Role.Metadaten && !doc.format().equals("text/html")
                                || existing.documents().stream().anyMatch(d -> d.url().equals(doc.url())))
                            throw new IllegalArgumentException("Invalid or duplicate document");
                        existing.documents().add(doc);
                    } catch (RuntimeException ex) {
                        throw new IOException("Invalid RRB inventory row " + row.getRecordNumber(), ex);
                    }
                }
            }
        }
        if (records.isEmpty()) throw new IOException("Non-empty RRB inventory has no data rows");
        for (var input : records.values()) {
            for (var role : List.of(Role.Haupttext, Role.Metadaten))
                if (input.documents().stream().filter(d -> d.role() == role).count() != 1)
                    throw new IOException("Expected one " + role + " for " + input.number());
        }
        return records;
    }

    private static String optional(CSVRecord row, String name) {
        return row.get(name).isEmpty() ? null : row.get(name);
    }

    static boolean changed(RrbInput previous, RrbInput current) {
        if (previous == null) return true;
        return !previous.number().equals(current.number()) || !previous.date().equals(current.date())
                || !previous.title().equals(current.title())
                || !Objects.equals(previous.department(), current.department())
                || !comparableDocuments(previous).equals(comparableDocuments(current));
    }

    private static Set<Document> comparableDocuments(RrbInput input) {
        var result = new HashSet<Document>();
        for (var d : input.documents()) {
            // The parsed metadata and links describe the relevant content of the detail page.
            result.add(new Document(d.role(), d.url(), d.format(), null,
                    d.role() == Role.Metadaten ? null : d.sha256(), d.label()));
        }
        return result;
    }
}
