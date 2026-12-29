package ch.so.agi.solex.gretl.fetch;

import ch.so.agi.gretl.runtime.api.*;
import ch.so.agi.solex.bgs.BgsInput;
import ch.so.agi.solex.gretl.archive.SourceArchive;
import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

import static ch.so.agi.gretl.runtime.api.Fields.*;

public final class BgsFetch {
    private BgsFetch() {}

    public record Request(Path inventory, Path archive, Path output, List<String> numbers,
                          boolean force, boolean offline) {
        public Request {
            numbers = List.copyOf(numbers);
            for (String number : numbers) new BgsInput(number, List.of()).dataset();
            if (numbers.size() != new HashSet<>(numbers).size())
                throw new IllegalArgumentException("Duplicate BGS number");
        }
    }

    public record Result(Path output, int selected, int written) {}

    private static final class Builder implements ConfigBuilder<Request> {
        Path inventory, archive, output;
        List<String> numbers = List.of();
        boolean force, offline;
        public Request build() { return new Request(inventory, archive, output, numbers, force, offline); }
    }

    public static OperationType<Request, Result> type() {
        return new OperationType<>("solex.bgs-fetch", "SoLexBgsFetch", "Fetch complete BGS laws and select changes",
                Request.class, Result.class, Builder::new, () -> BgsFetch::execute,
                List.of(requiredPath("inventory", "Current CSV inventory", Builder.class, (b,p) -> b.inventory = p),
                        requiredPath("archive", "Source archive", Builder.class, (b,p) -> b.archive = p),
                        requiredPath("output", "New JSON directory", Builder.class, (b,p) -> b.output = p),
                        input("bgsNumbers", "list", "Optional selection of BGS numbers", false, Optional.empty(),
                                List.of(), "bgsNumbers = ['711.1']", Builder.class, value -> {
                                    if (!(value instanceof List<?> items) || items.isEmpty())
                                        throw new IllegalArgumentException("Expected a non-empty list");
                                    return items.stream().map(String.class::cast).toList();
                                }, (b,v) -> b.numbers = v),
                        input("force", "boolean", "Reprocess all selected laws", false, Optional.of(false),
                                List.of(), "force = false", Builder.class, Boolean.class::cast, (b,v) -> b.force = v),
                        input("offline", "boolean", "Only use local originals", false, Optional.of(false),
                                List.of(), "offline = false", Builder.class, Boolean.class::cast, (b,v) -> b.offline = v)),
                List.of(output("output", "path", "JSON directory", false, Result::output),
                        output("written", "integer", "Number of JSON files", false, Result::written)),
                """
                task('fetchBgs', SoLexBgsFetch) {
                    inventory = file('bgs-inventory.csv')
                    archive = file('archive')
                    output = file('input/bgs')
                }
                """);
    }

    private static Result execute(Request request, OperationContext context) throws Exception {
        Runnable check = context.cancellation()::throwIfCancellationRequested;
        try (var client = request.offline() ? null : HttpClient.newHttpClient()) {
            BgsPortal portal = request.offline() ? null : new BgsPortal(PortalHttp.online(client, check, 1000));
            Result result = run(request, portal, LocalDate.now(ZoneId.of("Europe/Zurich")), check);
            context.log().info("BGS selected=" + result.selected() + ", JSON files=" + result.written());
            return result;
        }
    }

    static Result run(Request request, BgsPortal portal, LocalDate today, Runnable check)
            throws IOException, InterruptedException {
        var inventory = BgsInventory.read(request.inventory());
        var archive = new SourceArchive(request.archive());
        try (var output = new FetchOutput(request.output())) {
            Collection<String> numbers = request.numbers();
            if (numbers.isEmpty()) {
                numbers = request.offline() ? inventory.keySet() : portal.index();
                var missing = new TreeSet<>(inventory.keySet());
                missing.removeAll(numbers);
                if (!missing.isEmpty()) throw new IOException("Missing laws in LexWork index: " + missing);
            }
            int written = 0;
            for (var number : numbers) {
                check.run();
                var old = inventory.get(number);
                BgsInput input;
                if (request.offline()) {
                    if (old == null) throw new IOException("BGS missing from inventory: " + number);
                    for (var doc : old.documents()) {
                        if (!archive.verify(doc.sha256()))
                            throw new IOException("Missing or damaged original for " + number + ": " + doc.url());
                    }
                    if (!request.force()) continue;
                    input = old;
                } else {
                    input = portal.fetch(number, old, archive, today);
                    if (!request.force() && !BgsInventory.changed(old, input)) continue;
                }
                output.write(input.dataset(), input);
                written++;
            }
            check.run();
            return new Result(output.publish(), numbers.size(), written);
        }
    }
}
