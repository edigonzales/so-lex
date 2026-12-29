package ch.so.agi.solex.search;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.util.Comparator;
import java.util.function.BooleanSupplier;
import org.apache.lucene.analysis.de.GermanAnalyzer;
import org.apache.lucene.index.*;
import org.apache.lucene.store.FSDirectory;

public final class Reindex {
    private Reindex() {}

    /** Requires a dedicated connection. Both corpora share one read-only snapshot. */
    public static void build(Connection db, String schema, Path root, BooleanSupplier cancelled) throws IOException, SQLException {
        if (!schema.matches("[a-z_][a-z0-9_]{0,62}")) throw new IllegalArgumentException("Invalid schema");
        db.setReadOnly(true);
        db.setAutoCommit(false);
        db.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
        publish(root, cancelled, (rrb, bgs) -> load(db, schema, cancelled, rrb, bgs));
    }

    private static void load(Connection db, String schema, BooleanSupplier cancelled, IndexWriter rrb, IndexWriter bgs)
            throws IOException, SQLException {
        try (var st = db.createStatement()) {
            if (!schema.equals(db.getSchema())) db.setSchema(schema);
            if (!schema.equals(db.getSchema())) throw new SQLException("Missing schema " + schema);
            String sql;
            try (var input = Reindex.class.getResourceAsStream("/sql/index_text.sql")) {
                sql = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            }
            st.setFetchSize(2000);
            try (var rows = st.executeQuery(sql)) {
                boolean more = rows.next();
                while (more) {
                    check(cancelled);
                    long doc = rows.getLong("doc");
                    var source = new IndexSource(rows);
                    do {
                        source.read(rows);
                        more = rows.next();
                    } while (more && rows.getLong("doc") == doc);
                    source.write(rrb, bgs);
                }
            }
        } finally {
            db.rollback();
        }
    }

    private static void check(BooleanSupplier cancelled) throws IOException {
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted())
            throw new IOException("Reindex interrupted");
    }

    @FunctionalInterface
    interface Loader {
        void load(IndexWriter rrb, IndexWriter bgs) throws SQLException, IOException;
    }

    // The single atomic pointer switch also lets already open readers finish on their snapshot.
    static void publish(Path root, BooleanSupplier cancelled, Loader loader) throws IOException, SQLException {
        Files.createDirectories(root);
        try (var store = IndexGeneration.maintenanceDirectory(root); var lock = store.obtainLock(IndexGeneration.LOCK)) {
            publishLocked(root, cancelled, loader);
        }
    }

    private static void publishLocked(Path root, BooleanSupplier cancelled, Loader loader) throws IOException, SQLException {
        var generation = Files.createTempDirectory(root, "index-");
        Path pointer = generation.resolve("next");
        try {
            try (var analyzer = new GermanAnalyzer();
                 var decisions = FSDirectory.open(generation.resolve("rrb"));
                 var laws = FSDirectory.open(generation.resolve("bgs"));
                 var rrb = new IndexWriter(decisions, new IndexWriterConfig(analyzer));
                 var bgs = new IndexWriter(laws, new IndexWriterConfig(analyzer))) {
                loader.load(rrb, bgs);
            }
            for (String name : new String[]{"rrb", "bgs"}) {
                try (var dir = FSDirectory.open(generation.resolve(name));
                     var reader = DirectoryReader.open(dir)) {
                    if (reader.hasDeletions()) throw new IOException("Unexpected deletions in " + name);
                }
            }
            Files.writeString(pointer, generation.getFileName().toString());
            check(cancelled);
            Files.move(pointer, root.resolve("CURRENT"), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception failure) {
            try (var paths = Files.walk(generation)) {
                for (var file : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }
}
