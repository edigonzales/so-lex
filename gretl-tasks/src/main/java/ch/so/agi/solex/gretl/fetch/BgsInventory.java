package ch.so.agi.solex.gretl.fetch;

import ch.so.agi.solex.bgs.BgsInput;
import ch.so.agi.solex.bgs.BgsInput.Document;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;

final class BgsInventory {
    private static final Set<String> COLUMNS = Set.of("number","url","format","retrieved","sha256","etag");
    private static final Pattern VERSION_PDF = Pattern.compile("https://bgs[.]so[.]ch/api/de/versions/([0-9]+)/pdf_file");

    private BgsInventory() {}

    static Map<String, BgsInput> read(Path path) throws IOException {
        if (!Files.isRegularFile(path)) throw new IOException("Missing inventory " + path);
        if (Files.size(path) == 0) return Map.of();
        var laws = new TreeMap<String, BgsInput>();
        try (var reader = Files.newBufferedReader(path)) {
            reader.mark(1);
            if (reader.read() != 0xfeff) reader.reset();
            try (var csv = CSVFormat.RFC4180.builder().setHeader().get().parse(reader)) {
                if (csv.getHeaderNames().size() != COLUMNS.size() || !csv.getHeaderMap().keySet().equals(COLUMNS))
                    throw new IOException("Unexpected BGS inventory columns: " + csv.getHeaderNames());
                for (CSVRecord row : csv) {
                    try {
                        if (!row.isConsistent()) throw new IllegalArgumentException("Wrong column count");
                        var input = laws.computeIfAbsent(row.get("number"), n -> new BgsInput(n, new ArrayList<>()));
                        input.dataset();
                        var doc = new Document(row.get("url"), row.get("format"),
                                LocalDate.parse(row.get("retrieved")).toString(), row.get("sha256"),
                                row.get("etag").isEmpty() ? null : row.get("etag"));
                        if (!doc.sha256().matches("[0-9a-f]{64}") || !doc.url().startsWith("https://bgs.so.ch/api/")
                                || !doc.format().equals(doc.url().endsWith("/show_as_json") ? "application/json" : "application/pdf")
                                || input.documents().stream().anyMatch(d -> d.url().equals(doc.url())))
                            throw new IllegalArgumentException("Invalid or duplicate document");
                        input.documents().add(doc);
                    } catch (RuntimeException ex) {
                        throw new IOException("Invalid BGS inventory row " + row.getRecordNumber(), ex);
                    }
                }
            }
        }
        if (laws.isEmpty()) throw new IOException("Non-empty BGS inventory has no data rows");
        for (var law : laws.values()) {
            var ids = versions(law);
            String prefix = BgsPortal.lawUrl(law.number());
            Set<String> historical = new HashSet<>();
            boolean current = false;
            for (var doc : law.documents()) {
                if (doc.url().equals(prefix + "show_as_json")) current = true;
                else if (doc.url().startsWith(prefix + "versions/") && doc.url().endsWith("/show_as_json"))
                    historical.add(doc.url().substring((prefix + "versions/").length(), doc.url().lastIndexOf('/')));
                else if (!VERSION_PDF.matcher(doc.url()).matches()
                        && !doc.url().matches("https://bgs[.]so[.]ch/api/annex_document_dictionaries/[0-9]+"))
                    throw new IOException("Unexpected BGS document: " + doc.url());
            }
            if (!current || ids.size() != historical.size() + 1 || !ids.containsAll(historical))
                throw new IOException("Incomplete version inventory for " + law.number());
        }
        return laws;
    }

    // Also covers the current version, whose JSON URL does not contain its ID.
    static Set<String> versions(BgsInput input) {
        var ids = new TreeSet<String>();
        for (var doc : input.documents()) {
            var match = VERSION_PDF.matcher(doc.url());
            if (match.matches()) ids.add(match.group(1));
        }
        return ids;
    }

    static boolean changed(BgsInput old, BgsInput current) {
        return old == null || !old.number().equals(current.number()) || !content(old).equals(content(current));
    }

    private record Key(String url, String format, String hash) {}

    private static Map<Key, Integer> content(BgsInput input) {
        var result = new HashMap<Key, Integer>();
        for (var doc : input.documents())
            result.merge(new Key(doc.url(), doc.format(), doc.sha256()), 1, Integer::sum);
        return result;
    }
}
