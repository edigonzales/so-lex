package ch.so.agi.solex.search;

import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.Types;
import java.time.LocalDate;
import java.util.List;
import javax.sql.rowset.RowSetMetaDataImpl;
import javax.sql.rowset.RowSetProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class IndexSourceTest {
    // A small ordered index_text.sql result without an external database.
    private ResultSet rows() throws Exception {
        var columns = List.of("rrb", "bgs", "adresse", "sha256", "version_id", "versionskennung",
                "gueltigab", "until_date", "element", "pfad", "art", "nummer", "section", "inhalt",
                "seitevon", "seitebis", "ranges");
        var metadata = new RowSetMetaDataImpl();
        metadata.setColumnCount(columns.size());
        for (int i = 1; i <= columns.size(); i++) {
            metadata.setNullable(i, java.sql.ResultSetMetaData.columnNullable);
            metadata.setColumnName(i, columns.get(i - 1));
            metadata.setColumnType(i, Types.VARCHAR);
        }
        var rows = RowSetProvider.newFactory().createCachedRowSet();
        rows.setMetaData(metadata);
        for (String[] values : List.of(
                new String[]{"1", "Paragraph", "27", "Reservezone"},
                new String[]{"1/1", "Absatz", "1", "Bauzone"},
                new String[]{"1/1/1", "Buchstabe", "a", "Eigenbedarf"},
                new String[]{"1/2", "Absatz", "2", "Nutzungsplan"},
                new String[]{"1/3", "Absatz", "3", "3 …*"})) {
            rows.afterLast();
            rows.moveToInsertRow();
            rows.updateString("bgs", "711.1");
            rows.updateString("adresse", "https://example.org");
            rows.updateString("sha256", "digest");
            rows.updateString("version_id", "id");
            rows.updateString("versionskennung", "LexWork:1");
            rows.updateString("gueltigab", "2000-01-01");
            rows.updateString("element", "element-" + values[0]);
            rows.updateString("section", "section-" + values[0]);
            rows.updateString("pfad", values[0]);
            rows.updateString("art", values[1]);
            rows.updateString("nummer", values[2]);
            rows.updateString("inhalt", values[3]);
            rows.insertRow();
            rows.moveToCurrentRow();
        }
        rows.beforeFirst();
        return rows;
    }

    @Test void keepsHeadingAndChildrenWithParagraphAndSkipsPlaceholder(@TempDir Path dir) throws Exception {
        try (var data = rows()) {
            Reindex.publish(dir, () -> false, (rrb, bgs) -> {
                assertTrue(data.next());
                var law = new IndexSource(data);
                do { law.read(data); } while (data.next());
                law.write(rrb, bgs);
            });
        }
        try (var index = new FullText(dir, FullText.Corpus.BGS)) {
            assertEquals(2, index.size());
            var hit = index.provisions("Eigenbedarf", LocalDate.of(2005, 1, 1), 10).getFirst();
            assertEquals("1", hit.paragraph());
            assertEquals("Reservezone Bauzone Eigenbedarf", hit.reading());
            assertEquals(3, hit.sources().size());
            assertNull(hit.sources().getLast().firstPage());
        }
    }
}
