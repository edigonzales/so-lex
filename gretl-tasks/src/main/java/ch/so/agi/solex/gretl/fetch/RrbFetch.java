package ch.so.agi.solex.gretl.fetch;

import ch.so.agi.gretl.runtime.api.*;
import ch.so.agi.solex.gretl.archive.SourceArchive;
import ch.so.agi.solex.rrb.RrbInput;

import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.function.Consumer;

import static ch.so.agi.gretl.runtime.api.Fields.*;

public final class RrbFetch {
    private RrbFetch() {}

    public record Request(Path inventory, Path archive, Path output, List<String> numbers,
                          LocalDate from, LocalDate to, boolean force, boolean offline) {
        public Request {
            numbers = List.copyOf(numbers);
            if (numbers.isEmpty()) {
                if (from == null || to == null || from.isAfter(to))
                    throw new IllegalArgumentException("Specify rrbNumbers or an inclusive fromDate and toDate");
            } else if (from != null || to != null || numbers.size() != new HashSet<>(numbers).size()
                    || numbers.stream().anyMatch(n -> !n.matches("[0-9]{4}/[0-9]+"))) {
                throw new IllegalArgumentException("Expected unique YYYY/N numbers without date range");
            }
        }

        boolean includes(RrbInput input) {
            if (!numbers.isEmpty()) return numbers.contains(input.number());
            var date = LocalDate.parse(input.date());
            return !date.isBefore(from) && !date.isAfter(to);
        }
    }

    public record Result(Path output, int selected, int written, int restricted) {}

    private static final class Builder implements ConfigBuilder<Request> {
        Path inventory, archive, output;
        LocalDate from, to;
        boolean force, offline;
        List<String> numbers = List.of();

        public Request build() {
            return new Request(inventory, archive, output, numbers, from, to, force, offline);
        }
    }

    public static OperationType<Request, Result> type() {
        return new OperationType<>("solex.rrb-fetch", "SoLexRrbFetch", "Fetch public RRB and select changes",
                Request.class, Result.class, Builder::new, () -> RrbFetch::execute,
                List.of(requiredPath("inventory", "Current CSV inventory", Builder.class, (b,p) -> b.inventory = p),
                        requiredPath("archive", "Source archive", Builder.class, (b,p) -> b.archive = p),
                        requiredPath("output", "New JSON directory", Builder.class, (b,p) -> b.output = p),
                        input("rrbNumbers", "list", "Explicit decision numbers", false, Optional.empty(),
                                List.of(), "rrbNumbers = ['2024/460']", Builder.class, value -> {
                                    if (!(value instanceof List<?> items) || items.isEmpty())
                                        throw new IllegalArgumentException("Expected a non-empty list");
                                    return items.stream().map(Object::toString).toList();
                                }, (b,v) -> b.numbers = v),
                        input("fromDate", "text", "First session date", false, Optional.empty(), List.of(),
                                "fromDate = '2024-01-01'", Builder.class, Object::toString, (b,v) -> b.from = LocalDate.parse(v)),
                        input("toDate", "text", "Last session date", false, Optional.empty(), List.of(),
                                "toDate = '2024-12-31'", Builder.class, Object::toString, (b,v) -> b.to = LocalDate.parse(v)),
                        input("force", "boolean", "Reprocess all selected decisions", false, Optional.of(false),
                                List.of(), "force = false", Builder.class, Boolean.class::cast, (b,v) -> b.force = v),
                        input("offline", "boolean", "Use only the inventory and archive", false, Optional.of(false),
                                List.of(), "offline = false", Builder.class, Boolean.class::cast, (b,v) -> b.offline = v)),
                List.of(output("output", "path", "JSON directory", false, Result::output),
                        output("written", "integer", "Number of JSON files", false, Result::written)),
                """
                task('fetchRrb', SoLexRrbFetch) {
                    inventory = file('rrb-inventory.csv')
                    archive = file('archive')
                    output = file('input/rrb')
                    rrbNumbers = ['2024/460']
                }
                """);
    }

    private static Result execute(Request request, OperationContext context) throws Exception {
        Runnable check = context.cancellation()::throwIfCancellationRequested;
        try (var client = request.offline() ? null : HttpClient.newHttpClient()) {
            RrbPortal portal = request.offline() ? null : RrbPortal.online(client, check);
            Result result = run(request, portal, LocalDate.now(ZoneId.of("Europe/Zurich")), check, context.log()::warn);
            context.log().info("RRB selected=" + result.selected() + ", non-public=" + result.restricted()
                    + ", JSON files=" + result.written());
            return result;
        }
    }

    static Result run(Request request, RrbPortal portal, LocalDate today, Runnable check, Consumer<String> warn)
            throws IOException, InterruptedException {
        var inventory = RrbInventory.read(request.inventory());
        var archive = new SourceArchive(request.archive());
        var expected = new TreeSet<String>();
        for (var old : inventory.values()) if (request.includes(old)) expected.add(old.number());
        List<RrbPortal.Hit> hits;
        if (!request.offline() && request.to() != null && request.to().isAfter(today.minusDays(17)))
            warn.accept("RRB selection includes sessions within the 17-day publication period");
        if (!request.numbers().isEmpty()) {
            hits = request.numbers().stream().map(n -> new RrbPortal.Hit(n, null, false)).toList();
        } else if (request.offline()) {
            hits = expected.stream().map(n -> new RrbPortal.Hit(n, null, false)).toList();
        } else {
            hits = portal.search(request.from(), request.to());
        }
        int written = 0, restricted = 0;
        try (var output = new FetchOutput(request.output())) {
            for (var hit : hits) {
                check.run();
                var old = inventory.get(hit.number());
                RrbInput input;
                if (request.offline()) {
                    if (old == null) throw new IOException("RRB missing from inventory: " + hit.number());
                    for (var doc : old.documents()) {
                        if (!archive.verify(doc.sha256()))
                            throw new IOException("Missing or damaged original for " + hit.number() + ": " + doc.sha256());
                    }
                    if (!request.force()) continue;
                    input = old;
                } else {
                    var fetched = hit.restricted() ? Optional.<RrbInput>empty() : portal.fetch(hit, archive, today);
                    if (fetched.isEmpty()) {
                        restricted++;
                        if (old != null) warn.accept("Previously imported RRB now non-public: " + hit.number());
                        expected.remove(hit.number());
                        continue;
                    }
                    expected.remove(hit.number());
                    input = fetched.get();
                    if (!request.force() && !RrbInventory.changed(old, input)) continue;
                }
                output.write(input.dataset(), input);
                written++;
            }
            if (!request.offline()) {
                for (var missing : expected)
                    warn.accept("RRB missing from portal results, retained in database: " + missing);
            }
            check.run();
            return new Result(output.publish(), hits.size(), written, restricted);
        }
    }
}
