package ch.so.agi.solex.rrb;

import ch.interlis.iom.IomObject;
import org.junit.jupiter.api.Test;
import java.util.List;

import static ch.so.agi.solex.rrb.RrbInput.Role.*;
import static org.junit.jupiter.api.Assertions.*;

class RrbMappingTest {
    private RrbMapping map(String department, String pdf, String html, RrbText.Section... sections) {
        var input = new RrbInput("2025/42", "2025-04-01", "Planung", department, List.of(
                new RrbInput.Document(Haupttext, "https://example.org/main", "application/pdf", "2025-05-05", pdf, null),
                new RrbInput.Document(Metadaten, "https://example.org/page", "text/html", "2025-05-05", html, null)));
        return new RrbMapping(input, new RrbText(2, List.of(sections), List.of(), List.of()));
    }

    private RrbText.Section section(int position, String number, String text, int middlePage) {
        return new RrbText.Section(position, null, number, "Erwägungen", "heading", List.of(), 1, 2,
                "A\n" + text + "\nC", List.of(
                new RrbText.Origin(0, 0, 1, 0, 1, 0, 1, 1),
                new RrbText.Origin(1, 0, 1, 0, 1, 2, 3, middlePage),
                new RrbText.Origin(2, 0, 1, 0, 1, 4, 5, 2)));
    }

    private List<String> ids(List<IomObject> objects) {
        return objects.stream().filter(o -> !o.getobjecttag().endsWith(".Seitenbereich")).map(IomObject::getobjectoid).toList();
    }

    @Test void separatesDecisionEditionAndSources() {
        var first = section(1, "1", "B", 1);
        var before = map("BJD", "pdf", "html", first);
        assertEquals("Rekonstruiert", before.core.get(2).getattrvalue("Gliederungsherkunft"));
        assertNull(before.core.get(3).getattrvalue("Gliederungsherkunft"));
        var meta = map("VWD", "pdf", "new html", first);
        var corrected = map("BJD", "new pdf", "html", first);
        assertEquals(ids(before.decisions), ids(meta.decisions));
        assertEquals(ids(before.decisions), ids(corrected.decisions));
        assertEquals(ids(before.core).subList(0, 3), ids(meta.core).subList(0, 3));
        assertNotEquals(ids(before.core).get(3), ids(meta.core).get(3));
        assertEquals(ids(before.structure), ids(meta.structure));
        assertEquals(ids(before.core).getFirst(), ids(corrected.core).getFirst());
        assertNotEquals(ids(before.core).get(1), ids(corrected.core).get(1));
        assertTrue(java.util.Collections.disjoint(ids(before.structure), ids(corrected.structure)));
    }

    @Test void changesOnlyAffectedTextIdEvenForPageBreakWithinSamePageSpan() {
        var next = section(2, "2", "B", 1);
        var before = ids(map(null, "pdf", "html", section(1, "1", "B", 1), next).structure);
        for (var change : List.of(section(1, "1", "D", 1), section(1, "1", "B", 2))) {
            var after = ids(map(null, "pdf", "html", change, next).structure);
            assertEquals(before.subList(0, 2), after.subList(0, 2));
            assertNotEquals(before.get(2), after.get(2));
            assertEquals(before.subList(3, 5), after.subList(3, 5));
        }
    }

    @Test void insertionPreservesAnchorsAndDuplicateUnnumberedHeadingsRemainDistinct() {
        var before = map(null, "pdf", "html", section(1, "2", "B", 1), section(2, null, "B", 1));
        var after = map(null, "pdf", "html", section(1, "1", "B", 1), section(2, "2", "B", 1),
                section(3, null, "B", 1), section(4, null, "B", 1));
        assertEquals(ids(before.structure).subList(1, 5), ids(after.structure).subList(3, 7));
        assertEquals(9, ids(after.structure).stream().distinct().count());
        assertEquals("1/2", after.structure.stream().filter(o -> "2".equals(o.getattrvalue("Nummer"))).findFirst().orElseThrow().getattrvalue("Pfad"));
    }

    @Test void reusesEvidenceByOriginalSpanAndInvalidatesItOnCorrection() {
        var mapping = map(null, "pdf", "html", section(1, "1", "B", 1));
        var first = mapping.getOrCreateFundstelle(1, 0, 1);
        assertSame(first, mapping.getOrCreateFundstelle(1, 0, 1));
        assertEquals("A", first.getattrvalue("Wortlaut"));
        assertEquals("1", first.getattrvalue("SeiteBis"));
        var across = mapping.getOrCreateFundstelle(1, 2, 5);
        assertEquals("B\nC", across.getattrvalue("Wortlaut"));
        assertEquals("1", across.getattrvalue("SeiteVon"));
        assertEquals("2", across.getattrvalue("SeiteBis"));
        assertEquals(2, mapping.structure.stream().filter(o -> o.getobjecttag().endsWith(".Fundstelle")).count());
        assertThrows(IllegalArgumentException.class, () -> mapping.getOrCreateFundstelle(1, 3, 4));
        var corrected = map(null, "pdf", "html", section(1, "1", "C", 1));
        assertNotEquals(first.getobjectoid(), corrected.getOrCreateFundstelle(1, 0, 1).getobjectoid());
    }
}
