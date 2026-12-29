package ch.so.agi.solex.search;

import java.io.IOException;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.apache.lucene.codecs.CodecUtil;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.store.FSDirectory;
import org.apache.lucene.store.IOContext;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** One published pair of indexes. Only writers coordinate via the maintenance lock. */
public final class IndexGeneration {
    private static final Pattern NAME = Pattern.compile("index-[0-9]+");
    static final String LOCK = "maintenance.lock";
    private final Path path;

    private IndexGeneration(Path path) { this.path = path; }

    public static IndexGeneration current(Path root) throws IOException {
        var pointer = root.resolve("CURRENT");
        if (!Files.isRegularFile(pointer, NOFOLLOW_LINKS)) throw new IOException("Invalid CURRENT file");
        String name = Files.readString(pointer).strip();
        if (!NAME.matcher(name).matches() || !Files.isDirectory(root.resolve(name), NOFOLLOW_LINKS))
            throw new IOException("Invalid index generation");
        return new IndexGeneration(root.resolve(name));
    }

    Path directory(FullText.Corpus corpus) throws IOException {
        var directory = path.resolve(corpus.name().toLowerCase(Locale.ROOT));
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) throw new IOException("Missing index " + directory);
        return directory;
    }

    public FullText open(FullText.Corpus corpus) throws IOException { return new FullText(this, corpus); }

    static FSDirectory maintenanceDirectory(Path root) throws IOException {
        if (!Files.isDirectory(root, NOFOLLOW_LINKS) || Files.isSymbolicLink(root.resolve(LOCK)))
            throw new IOException("Invalid index directory or lock: " + root);
        return FSDirectory.open(root);
    }

    private static List<Path> children(Path dir) throws IOException {
        try (var paths = Files.list(dir)) { return paths.sorted().toList(); }
    }

    // Only include files owned by the Lucene commits. Never recursively delete unknown content.
    private List<Path> files(boolean verify) throws IOException {
        var result = new ArrayList<Path>();
        if (children(path).size() != 2) throw new IOException("Unexpected generation contents");
        for (var corpus : FullText.Corpus.values()) {
            var dir = directory(corpus);
            var files = children(dir);
            for (var file : files)
                if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) throw new IOException("Unsafe file " + file);
            try (var store = FSDirectory.open(dir); var reader = DirectoryReader.open(store)) {
                var names = new HashSet<>(reader.getIndexCommit().getFileNames());
                if (verify) {
                    for (String name : names) {
                        try (var input = store.openInput(name, IOContext.READONCE)) {
                            CodecUtil.checksumEntireFile(input);
                        }
                    }
                }
                names.add("write.lock");
                for (var file : files)
                    if (!names.contains(file.getFileName().toString())) throw new IOException("Unknown file " + file);
            }
            result.addAll(files);
            result.add(dir);
        }
        result.add(path);
        return result;
    }

    public static int cleanup(Path root, boolean dryRun, Consumer<String> log) throws IOException {
        try (var store = maintenanceDirectory(root); var lock = store.obtainLock(LOCK)) {
            var active = current(root);
            active.files(true);
            log.accept("KEEP CURRENT " + active.path.getFileName());
            int count = 0;
            long total = 0;
            for (var dir : children(root)) {
                if (dir.equals(active.path) || !NAME.matcher(dir.getFileName().toString()).matches()
                        || !Files.isDirectory(dir, NOFOLLOW_LINKS)) continue;
                List<Path> paths;
                try {
                    paths = new IndexGeneration(dir).files(false);
                } catch (IOException e) {
                    log.accept("SKIP " + dir.getFileName() + " " + e.getMessage());
                    continue;
                }
                long bytes = 0;
                for (var file : paths) if (Files.isRegularFile(file, NOFOLLOW_LINKS)) bytes += Files.size(file);
                log.accept((dryRun ? "WOULD DELETE " : "DELETE ") + dir.getFileName() + " bytes=" + bytes);
                if (!dryRun) {
                    lock.ensureValid();
                    if (!active.path.equals(current(root).path)) throw new IOException("CURRENT changed during cleanup");
                    for (var file : paths) Files.delete(file);
                }
                count++;
                total += bytes;
            }
            log.accept("Index cleanup dryRun=" + dryRun + ", generations=" + count + ", bytes=" + total);
            return count;
        }
    }
}
