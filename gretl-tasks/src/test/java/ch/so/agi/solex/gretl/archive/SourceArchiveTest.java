package ch.so.agi.solex.gretl.archive;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Set;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class SourceArchiveTest {
    @TempDir Path root;
    private static final String ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    private static InputStream bytes(String text) {
        return new ByteArrayInputStream(text.getBytes(UTF_8));
    }

    @Test void sameBytesReuseOriginalAndDamagedFilesAreRepaired() throws IOException {
        var archive = new SourceArchive(root);
        assertFalse(archive.verify(ABC));
        assertEquals(ABC, archive.store(bytes("abc")));
        Path original = root.resolve("ba").resolve(ABC + ".bin");
        assertEquals(original, archive.resolve(ABC));
        FileTime time = FileTime.fromMillis(100000);
        Files.setLastModifiedTime(original, time);
        assertEquals(ABC, archive.store(bytes("abc")));
        assertEquals(time, Files.getLastModifiedTime(original));
        Files.writeString(original, "bad");
        assertFalse(archive.verify(ABC));
        assertThrows(IOException.class, () -> archive.read(ABC));
        archive.store(bytes("abc"));
        assertTrue(archive.verify(ABC));
        assertArrayEquals("abc".getBytes(UTF_8), archive.read(ABC));
    }

    @Test void interruptedDownloadLeavesNoTemporaryFile() throws IOException {
        var archive = new SourceArchive(root);
        var stream = new InputStream() {
            int n;
            public int read() throws IOException {
                if (++n > 100) throw new IOException("disconnected");
                return 0;
            }
        };
        assertThrows(IOException.class, () -> archive.store(stream));
        try (var files = Files.list(root)) { assertEquals(0, files.count()); }
    }

    @Test void deletionRequiresPreviousSelectionAndFreshInventories() throws IOException {
        var archive = new SourceArchive(root);
        String shared = archive.store(bytes("same PDF"));
        String rrb = archive.store(bytes("RRB"));
        String bgs = archive.store(bytes("BGS"));
        String reused = archive.store(bytes("reused"));
        String obsolete = archive.store(bytes("obsolete"));
        var preview = archive.unreferenced(Set.of(shared, rrb), Set.of(shared, bgs));
        assertEquals(Set.of(obsolete, reused), preview);
        String later = archive.store(bytes("later"));
        archive.removeUnreferenced(preview, Set.of(shared, rrb), Set.of(reused, bgs));
        assertFalse(Files.exists(archive.resolve(obsolete)));
        for (var hash : Set.of(shared, rrb, bgs, reused, later)) assertTrue(archive.verify(hash));
        assertThrows(IllegalArgumentException.class,
                () -> archive.removeUnreferenced(Set.of(later), Set.of("invalid"), Set.of()));
        assertTrue(archive.verify(later));
    }

    @Test void cleanupIgnoresForeignFilesAndSymlinks() throws IOException {
        var archive = new SourceArchive(root);
        assertThrows(IllegalArgumentException.class, () -> archive.resolve("../outside"));
        var other = Files.createDirectory(root.resolve("other"));
        Files.writeString(other.resolve(ABC + ".bin"), "abc");
        Files.createSymbolicLink(root.resolve("ba"), other);
        assertThrows(IOException.class, () -> archive.store(bytes("abc")));
        assertThrows(IOException.class, () -> archive.read(ABC));
        assertTrue(archive.unreferenced(Set.of(), Set.of()).isEmpty());
        assertEquals("abc", Files.readString(other.resolve(ABC + ".bin")));
    }
}
