package ch.so.agi.solex.gretl.fetch;

import ch.so.agi.gretl.runtime.api.ConfigBuilder;
import ch.so.agi.gretl.runtime.api.OperationType;
import ch.so.agi.solex.gretl.archive.SourceArchive;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import static ch.so.agi.gretl.runtime.api.Fields.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE_NEW;

public final class SoLexArchiveCleanup {
    private SoLexArchiveCleanup() {}

    public record Request(Path archive, Path rrbInventory, Path bgsInventory, Path report,
                          String schema, boolean dryRun) {}
    public record Result(int candidates, long bytes, int deleted) {}

    private static final class Builder implements ConfigBuilder<Request> {
        Path archive, rrb, bgs, report;
        String schema;
        boolean dryRun = true;
        public Request build() { return new Request(archive, rrb, bgs, report, schema, dryRun); }
    }

    public static OperationType<Request, Result> type() {
        return new OperationType<>("solex.archive-cleanup", "SoLexArchiveCleanup", "Preview or remove unused originals",
                Request.class, Result.class, Builder::new, () -> (request, context) -> {
                    var result = run(request, context.log()::info);
                    context.log().info("Archive dryRun=" + request.dryRun() + ", candidates=" + result.candidates()
                            + ", bytes=" + result.bytes() + ", deleted=" + result.deleted() + ", report=" + request.report());
                    return result;
                },
                List.of(requiredPath("archive", "Shared originals", Builder.class, (b,p) -> b.archive = p),
                        requiredPath("rrbInventory", "Full RRB inventory", Builder.class, (b,p) -> b.rrb = p),
                        requiredPath("bgsInventory", "Full BGS inventory", Builder.class, (b,p) -> b.bgs = p),
                        requiredPath("report", "Preview CSV", Builder.class, (b,p) -> b.report = p),
                        input("schema", "text", "Inventory schema", true, Optional.empty(), List.of(),
                                "schema = 'solex'", Builder.class, String.class::cast, (b,v) -> b.schema = v),
                        input("dryRun", "boolean", "Only write preview", false, Optional.of(true), List.of(),
                                "dryRun = true", Builder.class, Boolean.class::cast, (b,v) -> b.dryRun = v)),
                List.of(output("deleted", "integer", "Removed files", false, Result::deleted)),
                """
                task('cleanupArchive', SoLexArchiveCleanup) {
                    archive = file('archive')
                    schema = 'solex'
                    rrbInventory = file('rrb-inventory.csv')
                    bgsInventory = file('bgs-inventory.csv')
                    report = file('cleanup.csv')
                    dryRun = true
                }
                """);
    }

    static Result run(Request request, Consumer<String> log) throws IOException {
        if (!Files.isDirectory(request.archive(), NOFOLLOW_LINKS)) throw new IOException("Invalid archive directory");
        var root = request.archive().toRealPath();
        var archive = new SourceArchive(root);
        var rrb = new HashSet<String>();
        var bgs = new HashSet<String>();
        for (var input : RrbInventory.read(request.rrbInventory()).values())
            for (var doc : input.documents()) rrb.add(doc.sha256());
        for (var input : BgsInventory.read(request.bgsInventory()).values())
            for (var doc : input.documents()) bgs.add(doc.sha256());

        var report = request.report();
        var receipt = report.resolveSibling(report.getFileName() + ".sha256");
        // Bind the exact preview to the archive, schema and populated sources.
        String scope = root + "\n" + request.schema() + "\n" + rrb.isEmpty() + "," + bgs.isEmpty() + "\n";
        long bytes = 0;
        if (request.dryRun()) {
            var candidates = archive.unreferenced(rrb, bgs);
            var references = new HashSet<>(rrb);
            references.addAll(bgs);
            int present = 0;
            for (String hash : references)
                if (Files.isRegularFile(archive.resolve(hash), NOFOLLOW_LINKS)) present++;
            log.accept("Archive files=" + (present + candidates.size()) + ", referenced=" + present
                    + ", missing=" + (references.size() - present));
            var csv = new StringBuilder("sha256,sizeBytes\n");
            for (String hash : candidates) {
                long size = Files.size(archive.resolve(hash));
                csv.append(hash).append(',').append(size).append('\n');
                bytes += size;
            }
            if (Files.exists(receipt, NOFOLLOW_LINKS)) throw new IOException("Preview receipt already exists");
            Files.writeString(report, csv, CREATE_NEW);
            Files.writeString(receipt, checksum(scope, csv.toString()), CREATE_NEW);
            return new Result(candidates.size(), bytes, 0);
        }

        if (rrb.isEmpty() && bgs.isEmpty()) throw new IOException("Refusing deletion with two empty inventories");
        if (!Files.isRegularFile(report, NOFOLLOW_LINKS) || !Files.isRegularFile(receipt, NOFOLLOW_LINKS))
            throw new IOException("Missing cleanup preview or receipt");
        String csv = Files.readString(report);
        if (!checksum(scope, csv).equals(Files.readString(receipt)) || !csv.startsWith("sha256,sizeBytes\n"))
            throw new IOException("Preview or archive scope changed. Run a new preview.");
        var preview = new HashSet<String>();
        for (String line : csv.lines().skip(1).toList()) {
            if (!line.matches("[0-9a-f]{64},[0-9]+")) throw new IOException("Invalid preview row");
            String hash = line.substring(0, 64);
            if (rrb.contains(hash) || bgs.contains(hash)) continue;
            Path path = archive.resolve(hash);
            if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) continue;
            long size = Files.size(path);
            if (size != Long.parseLong(line.substring(65)) || !archive.verify(hash))
                throw new IOException("Archive file changed: " + hash);
            bytes += size;
            preview.add(hash);
        }
        var deleted = archive.removeUnreferenced(preview, rrb, bgs);
        return new Result(preview.size(), bytes, deleted.size());
    }

    private static String checksum(String scope, String csv) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((scope + csv).getBytes(UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
