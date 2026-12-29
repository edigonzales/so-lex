package ch.so.agi.solex.gretl.fetch;

import ch.so.agi.solex.gretl.archive.SourceArchive;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class SoLexArchiveCleanupTest {
    @TempDir Path dir;

    private SoLexArchiveCleanup.Result run(boolean dryRun) throws IOException {
        return SoLexArchiveCleanup.run(new SoLexArchiveCleanup.Request(dir.resolve("archive"),
                dir.resolve("rrb"), dir.resolve("bgs"), dir.resolve("cleanup.csv"), "solex", dryRun), ignored -> {});
    }

    @Test void requireIntactPreviewAndCompleteInventories() throws IOException {
        var archive = new SourceArchive(dir.resolve("archive"));
        var hash = archive.store(new ByteArrayInputStream(new byte[]{1}));
        var rrb = Files.createFile(dir.resolve("rrb"));
        var bgs = Files.createFile(dir.resolve("bgs"));
        var report = dir.resolve("cleanup.csv");
        assertThrows(IOException.class, () -> run(false));
        assertEquals(1, run(true).candidates());
        assertThrows(IOException.class, () -> run(false));
        assertThrows(IOException.class, () -> run(true));
        Files.writeString(bgs, "number,url,format,retrieved,sha256,etag\n"
                + "111.21,https://bgs.so.ch/api/de/texts_of_law/111.21/show_as_json,application/json,2026-01-01,"
                + "a".repeat(64) + ",\n");
        assertThrows(IOException.class, () -> run(false));
        Files.writeString(bgs, "", java.nio.file.StandardOpenOption.TRUNCATE_EXISTING);
        Files.delete(rrb);
        assertThrows(IOException.class, () -> run(false));
        assertTrue(archive.verify(hash));
        assertTrue(Files.readString(report).contains(hash + ",1"));
    }

    @Test void neverDeleteNewOrUnpreviewedFiles() throws IOException {
        var archive = new SourceArchive(dir.resolve("archive"));
        var old = archive.store(new ByteArrayInputStream(new byte[]{1}));
        var pdf = archive.store(new ByteArrayInputStream(new byte[]{2}));
        var html = archive.store(new ByteArrayInputStream(new byte[]{3}));
        Files.createFile(dir.resolve("bgs"));
        Files.writeString(dir.resolve("rrb"), "number,date,title,department,role,url,format,retrieved,sha256,label\n"
                + "2024/1,2024-01-01,T,,Haupttext,https://example.org/pdf,application/pdf,2026-01-01," + pdf + ",\n"
                + "2024/1,2024-01-01,T,,Metadaten,https://example.org/html,text/html,2026-01-01," + html + ",\n");
        assertEquals(1, run(true).candidates());
        var later = archive.store(new ByteArrayInputStream(new byte[]{4}));
        var report = dir.resolve("cleanup.csv");
        var original = Files.readString(report);
        Files.writeString(report, original + later + ",1\n");
        assertThrows(IOException.class, () -> run(false));
        assertTrue(archive.verify(old));
        Files.writeString(report, original);
        Files.write(archive.resolve(old), new byte[]{9});
        assertThrows(IOException.class, () -> run(false));
        assertTrue(Files.exists(archive.resolve(old)));
        Files.write(archive.resolve(old), new byte[]{1});
        assertEquals(1, run(false).deleted());
        assertFalse(archive.verify(old));
        assertTrue(archive.verify(later) && archive.verify(pdf) && archive.verify(html));
        assertEquals(0, run(false).deleted());
    }
}
