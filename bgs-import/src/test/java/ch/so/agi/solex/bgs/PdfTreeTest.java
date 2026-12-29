package ch.so.agi.solex.bgs;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PdfTreeTest {
    @Test void keepsTextOutsideProposalsAndParagraphNumbers() {
        var pdf = new NativePdf(2, List.of(
            new NativePdf.Line(1, 45, 10, 12, "Roman", "711.1"),
            new NativePdf.Line(1, 45, 55, 8, "Italic", "§ 18. d) Genehmigung"),
            new NativePdf.Line(1, 45, 70, 4, "Roman", "2 Die Plä-"),
            new NativePdf.Line(1, 45, 83, 8, "Roman", "ne der Gemeinde.4)"),
            new NativePdf.Line(1, 45, 420, 4, "Roman", "4) Änderung.")));
        var data = new Transfer();
        var source = data.add("Core.Quelldokument", "source");
        PdfTree.load(data, source, pdf);
        var paragraph = data.rows.stream().filter(x -> "Paragraph".equals(x.get("Art"))).findFirst().orElseThrow();
        assertEquals("18", paragraph.get("Nummer"));
        assertEquals("d) Genehmigung", paragraph.get("Titel"));
        var child = data.rows.stream().filter(x -> "Absatz".equals(x.get("Art"))).findFirst().orElseThrow();
        assertEquals(paragraph.id(), child.link("Elternteil"));
        assertEquals("2", child.get("Nummer"));
        assertTrue(data.rows.stream().anyMatch(x -> "2 Die Plä-\nne der Gemeinde.4)".equals(x.get("Inhalt"))));
        assertTrue(data.rows.stream().anyMatch(x -> "4) Änderung.".equals(x.get("Inhalt"))));
        assertTrue(data.rows.stream().anyMatch(x -> "KeinText".equals(x.get("Art")) && "2".equals(x.get("Seite"))));
    }

    @Test void pageBreakCountsCodePointsAndPreservesUnassignedTail() {
        var pdf = new NativePdf(2, List.of(
                new NativePdf.Line(1, 45, 55, 8, "Italic", "§ 1. Zweck"),
                new NativePdf.Line(1, 45, 70, 4, "Roman", "1 A🌍"),
                new NativePdf.Line(2, 45, 50, 8, "Roman", "B"),
                new NativePdf.Line(2, 45, 70, 9, "Bold", "Änderungstabelle"),
                new NativePdf.Line(2, 45, 85, 8, "Roman", "C"+(char) 3)));
        var data = new Transfer();
        var source = data.add("Core.Quelldokument", "source");
        PdfTree.load(data, source, pdf);
        var text = data.rows.stream().filter(x -> "1 A🌍\nB".equals(x.get("Inhalt"))).findFirst().orElseThrow();
        var ranges = data.rows.stream().filter(x -> text.id().equals(x.link("Abschnitt"))).toList();
        assertEquals(2, ranges.size());
        assertEquals("4", ranges.getFirst().get("EndeExklusiv"));
        assertEquals("5", ranges.getLast().get("Beginn"));
        assertEquals("6", ranges.getLast().get("EndeExklusiv"));
        assertTrue(data.rows.stream().anyMatch(x -> "Änderungstabelle\nC�".equals(x.get("Inhalt"))));
        assertTrue(data.rows.stream().anyMatch(x -> "Ersatzzeichen".equals(x.get("Art"))));
    }

    @Test void separateOccurrencesOfSameNumberHaveDistinctPaths() {
        var pdf = new NativePdf(1, List.of(
                new NativePdf.Line(1, 45, 55, 8, "Italic", "Art. 1 Zweck"),
                new NativePdf.Line(1, 45, 80, 8, "Italic", "Art. 1 Geltung")));
        var data = new Transfer();
        var source = data.add("Core.Quelldokument", "source");
        PdfTree.load(data, source, pdf);
        var elements = data.rows.stream().filter(x -> "Artikel".equals(x.get("Art"))).toList();
        assertEquals(2, elements.size());
        assertEquals("1", elements.getFirst().get("Nummer"));
        assertNotEquals(elements.getFirst().get("Pfad"), elements.getLast().get("Pfad"));
        assertNotEquals(elements.getFirst().id(), elements.getLast().id());
    }
}
