package ch.so.agi.solex.search;

import java.io.IOException;
import java.nio.file.*;
import org.apache.lucene.document.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static ch.so.agi.solex.search.FullText.Corpus.*;
import static org.junit.jupiter.api.Assertions.*;

class IndexGenerationTest {
    @TempDir Path root;

    private Path publish(int count) throws Exception {
        Reindex.publish(root, () -> false, (rrb, bgs) -> {
            for (int i = 0; i < count; i++) {
                rrb.addDocument(new Document());
                bgs.addDocument(new Document());
            }
        });
        return root.resolve(Files.readString(root.resolve("CURRENT")));
    }

    @Test void singleSnapshotForBothReaders() throws Exception {
        publish(1);
        var generation = IndexGeneration.current(root);
        try (var rrb = generation.open(RRB)) {
            publish(2);
            try (var bgs = generation.open(BGS); var latest = new FullText(root, BGS)) {
                assertEquals(1, rrb.size());
                assertEquals(1, bgs.size());
                assertEquals(2, latest.size());
            }
        }
    }

    @Test void previewAndCleanupPreserveUnknownAndLinkedPaths() throws Exception {
        var old = publish(1);
        var foreign = publish(1);
        var extra = Files.writeString(foreign.resolve("rrb/notes"), "keep");
        var linked = publish(1);
        var link = Files.createSymbolicLink(linked.resolve("bgs/link"), old);
        var current = publish(2);
        var unrelated = Files.createDirectory(root.resolve("index-123"));
        var alias = Files.createSymbolicLink(root.resolve("index-42"), current);
        assertEquals(1, IndexGeneration.cleanup(root, true, s -> {}));
        assertTrue(Files.exists(old));
        assertEquals(1, IndexGeneration.cleanup(root, false, s -> {}));
        assertFalse(Files.exists(old));
        assertTrue(Files.isRegularFile(extra) && Files.isDirectory(unrelated));
        assertTrue(Files.isSymbolicLink(link) && Files.isSymbolicLink(alias));
        assertEquals(0, IndexGeneration.cleanup(root, false, s -> {}));
        try (var reader = new FullText(root, RRB)) { assertEquals(2, reader.size()); }
    }

    @Test void invalidOrChangingPointerProtectsPreviousGeneration() throws Exception {
        var previous = publish(1);
        var current = publish(2);
        var pointer = root.resolve("CURRENT");
        Files.delete(pointer);
        assertThrows(IOException.class, () -> IndexGeneration.cleanup(root, false, s -> {}));
        for (String bad : new String[]{"../outside", "index-42", ""}) {
            Files.writeString(pointer, bad);
            assertThrows(IOException.class, () -> IndexGeneration.cleanup(root, false, s -> {}));
        }
        Files.writeString(pointer, current.getFileName().toString());
        assertThrows(IOException.class, () -> IndexGeneration.cleanup(root, false, line -> {
            try { Files.writeString(pointer, previous.getFileName().toString()); }
            catch (IOException e) { throw new AssertionError(e); }
        }));
        assertTrue(Files.exists(previous) && Files.exists(current));
    }

    @Test void damagedCurrentOrParallelWriterBlocksDeletion() throws Exception {
        var previous = publish(1);
        var current = publish(2);
        Reindex.publish(root, () -> false, (r, b) -> {
            assertThrows(IOException.class, () -> IndexGeneration.cleanup(root, false, s -> {}));
        });
        Files.writeString(root.resolve("CURRENT"), current.getFileName().toString());
        try (var paths = Files.list(current.resolve("bgs"))) {
            var data = paths.filter(f -> f.toString().endsWith(".cfs")).findFirst().orElseThrow();
            var bytes = Files.readAllBytes(data);
            bytes[bytes.length / 2] ^= 1;
            Files.write(data, bytes);
        }
        assertThrows(IOException.class, () -> IndexGeneration.cleanup(root, false, s -> {}));
        assertTrue(Files.exists(previous));
    }
}
