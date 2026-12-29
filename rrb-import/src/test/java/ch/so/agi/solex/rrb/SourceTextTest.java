package ch.so.agi.solex.rrb;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static ch.so.agi.solex.rrb.SourceText.*;

class SourceTextTest {
    @Test void joinsAcrossPrintedPageAndMapsBothFragments() {
        var source = new SourceText("😀 mehre-\n7\nren!", List.of(
                new PageRange(6, 0, 8), new PageRange(7, 9, 15)));
        var reading = source.reading();
        assertEquals("😀 mehreren!", reading.text());
        assertEquals(new Span(2, 7), reading.original(2, 7));
        assertEquals(new Span(11, 14), reading.original(7, 10));
        assertEquals(new Span(2, 14), reading.original(2, 10));
        assertEquals(new Passage("mehre-\n7\nren", 6, 7), source.passage(2, 14));
        assertEquals(6, source.passage(2, 8).lastPage());
        assertEquals(7, source.passage(11, 14).firstPage());
        assertThrows(IllegalArgumentException.class, () -> source.passage(8, 9));
        assertThrows(IllegalArgumentException.class, () -> source.passage(0, 16));
        assertThrows(IllegalArgumentException.class, () -> source.passage(2, 2));
    }

    @Test void preservesCompoundsAndOrdinaryNumbers() {
        String raw = "Gesetzes-\nund Richtplanaufträge\nÜZ-\nBonus\n7\nText";
        var s = new SourceText(raw, List.of(new PageRange(7, 0, raw.length())));
        assertEquals("Gesetzes- und Richtplanaufträge ÜZ-Bonus 7 Text", s.reading().text());
        assertThrows(IllegalArgumentException.class, () -> new SourceText(raw,
                List.of(new PageRange(1, 0, 8), new PageRange(2, 7, raw.length()))));
    }

    @Test void doesNotJoinAcrossMissingPageOrRemoveMismatchedPageNumbers() {
        var skipped = new SourceText("Bau-\nrecht", List.of(new PageRange(1, 0, 4), new PageRange(3, 5, 10)));
        assertEquals("Bau- recht", skipped.reading().text());
        var numbered = new SourceText("A\n8\nB", List.of(new PageRange(6, 0, 1), new PageRange(7, 2, 5)));
        assertEquals("A 8 B", numbered.reading().text());
    }
}
