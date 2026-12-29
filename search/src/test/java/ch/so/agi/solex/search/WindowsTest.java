package ch.so.agi.solex.search;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import ch.so.agi.solex.rrb.SourceText;
import ch.so.agi.solex.rrb.SourceText.PageRange;

class WindowsTest {
    @Test void bridgeKeepsOriginalCoordinates() {
        var raw = "😀 Bau-\n2\nzone";
        var source = new SourceText(raw, List.of(new PageRange(1,0,6), new PageRange(2,7,13)));
        var bridge = Windows.of(source).stream().filter(w -> w.last() != w.first()).findFirst().orElseThrow();
        assertEquals("😀 Bauzone", bridge.text());
        assertEquals(raw, source.passage(bridge.start(), bridge.end()).wording());
    }

    @Test void stepFourWithoutShortTail() {
        String raw = "a\nb\nc\nd\ne\nf\ng\nh\ni";
        var windows = Windows.of(new SourceText(raw, List.of(new PageRange(1, 0, raw.length()))));
        assertEquals(List.of("a b c d e f g h", "e f g h i"), windows.stream().map(Windows.Window::text).toList());
    }
}
