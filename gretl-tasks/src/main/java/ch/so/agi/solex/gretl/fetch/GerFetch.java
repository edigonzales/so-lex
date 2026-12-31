package ch.so.agi.solex.gretl.fetch;

import ch.so.agi.gretl.runtime.api.*;
import ch.so.agi.solex.gretl.archive.SourceArchive;
import ch.so.agi.solex.rrb.GerInput;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;

import static ch.so.agi.gretl.runtime.api.Fields.*;

public final class GerFetch {
    private GerFetch() {}

    public record Request(Path inventory, Path archive, Path output, Path catalogue,
                          boolean force, boolean offline) {}
    public record Result(Path output, int written) {}

    private static final class Builder implements ConfigBuilder<Request> {
        Path inventory, archive, output, catalogue;
        boolean force, offline;
        public Request build() {
            return new Request(inventory, archive, output, catalogue, force, offline);
        }
    }

    public static OperationType<Request, Result> type() {
        return new OperationType<>("solex.ger-fetch", "SoLexGerFetch", "Fetch public GER and select changes",
                Request.class, Result.class, Builder::new, () -> GerFetch::execute,
                List.of(requiredPath("inventory", "Current CSV inventory", Builder.class, (b,p) -> b.inventory = p),
                        requiredPath("archive", "Source archive", Builder.class, (b,p) -> b.archive = p),
                        requiredPath("output", "New JSON directory", Builder.class, (b,p) -> b.output = p),
                        requiredPath("catalogue", "GER catalogue", Builder.class, (b,p) -> b.catalogue = p),
                        input("force", "boolean", "Reprocess all selected decisions", false, Optional.of(false),
                                List.of(), "force = false", Builder.class, Boolean.class::cast, (b,v) -> b.force = v),
                        input("offline", "boolean", "Use only the inventory and archive", false, Optional.of(false),
                                List.of(), "offline = false", Builder.class, Boolean.class::cast, (b,v) -> b.offline = v)),
                List.of(output("output", "path", "JSON directory", false, Result::output),
                        output("written", "integer", "Number of JSON files", false, Result::written)),
                """
                task('fetchGer', SoLexGerFetch) {
                    inventory = file('ger-inventory.csv')
                    archive = file('archive')
                    output = file('input/ger')
                    catalogue = file('ger.tsv')
                }
                """);
    }

    private static String optional(String value) {
        return value.isBlank() ? null : value;
    }

    private static GerInput entry(CSVRecord r, String retrieved, String hash) {
        return new GerInput(r.get("publication"), optional(r.get("date")), r.get("type"),
                r.get("authority"), optional(r.get("number")), r.get("title"), r.get("url"), retrieved, hash);
    }

    private static Result execute(Request request, OperationContext context) throws Exception {
        var archive = new SourceArchive(request.archive());
        var current = new TreeMap<String, GerInput>();
        var csv = CSVFormat.RFC4180.builder().setHeader().get();
        try (var reader = Files.newBufferedReader(request.inventory())) {
            reader.mark(1);
            if (reader.read() != 0xfeff) reader.reset();
            try (var rows = csv.parse(reader)) {
                for (var r : rows) {
                    var old = entry(r, r.get("retrieved"), r.get("sha256"));
                    if (current.put(old.publication(), old) != null) throw new IOException("Duplicate GER");
                }
            }
        }
        int count = 0;
        try (var output = new FetchOutput(request.output());
             var client = request.offline() ? null : HttpClient.newHttpClient()) {
            if (request.offline()) {
                for (var old : current.values()) {
                    context.cancellation().throwIfCancellationRequested();
                    if (!archive.verify(old.sha256())) throw new IOException("Missing GER " + old.publication());
                    if (request.force()) {
                        output.write(old.dataset(), old);
                        count++;
                    }
                }
            } else {
                var seen = new HashSet<String>();
                var today = LocalDate.now(ZoneId.of("Europe/Zurich")).toString();
                try (var reader = Files.newBufferedReader(request.catalogue());
                     var rows = csv.builder().setDelimiter('\t').setQuote(null).get().parse(reader)) {
                    for (var r : rows) {
                        context.cancellation().throwIfCancellationRequested();
                        String key = r.get("publication");
                        if (!seen.add(key)) throw new IOException("Duplicate GER " + key);
                        var old = current.remove(key);
                        var uri = URI.create(r.get("url"));
                        if (!"https".equals(uri.getScheme()) || !"ger.so.ch".equals(uri.getHost()))
                            throw new IOException("Invalid GER URL " + uri);
                        var req = HttpRequest.newBuilder(uri).timeout(java.time.Duration.ofSeconds(60)).build();
                        var response = client.send(req, HttpResponse.BodyHandlers.ofByteArray());
                        byte[] pdf = response.body();
                        if (response.statusCode() != 200 || pdf.length < 5 ||
                                !new String(pdf, 0, 5, java.nio.charset.StandardCharsets.US_ASCII).equals("%PDF-"))
                            throw new IOException("Invalid GER PDF " + uri + " HTTP " + response.statusCode());
                        String hash = archive.store(new java.io.ByteArrayInputStream(pdf));
                        if (old != null && !request.force() && old.equals(entry(r, old.retrieved(), hash))) continue;
                        var input = entry(r, today, hash);
                        output.write(input.dataset(), input);
                        count++;
                    }
                }
                if (seen.isEmpty() || !current.isEmpty()) throw new IOException("Incomplete GER catalogue " + current.keySet());
            }
            return new Result(output.publish(), count);
        }
    }
}
