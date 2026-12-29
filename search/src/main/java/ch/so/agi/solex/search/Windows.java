package ch.so.agi.solex.search;

import ch.so.agi.solex.rrb.SourceText;
import ch.so.agi.solex.rrb.SourceText.Span;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class Windows {
    record Window(String text, int start, int end, int first, int last) {}

    static List<Window> of(SourceText source) {
        var bounds = new ArrayList<Span>();
        int[] raw = source.text().codePoints().toArray();
        List<Span> previous = List.of();
        for (var page : source.pages()) {
            var lines = new ArrayList<Span>();
            for (int start = page.start(), i = start; i <= page.end(); i++) {
                if (i == page.end() || raw[i] == '\n') {
                    if (!new String(raw, start, i - start).isBlank()) lines.add(new Span(start, i));
                    start = i + 1;
                }
            }
            for (int i = 0; i < lines.size(); i += 4) {
                bounds.add(new Span(lines.get(i).start(), lines.get(Math.min(i + 7, lines.size() - 1)).end()));
                if (i + 8 >= lines.size()) break;
            }
            // The standalone folio is absent from the reading and must not consume a bridge line.
            if (page.start() > 0 && !lines.isEmpty()) {
                Span first = lines.getFirst();
                if (new String(raw, first.start(), first.end() - first.start()).equals(String.valueOf(page.page())))
                    lines.removeFirst();
            }
            if (!previous.isEmpty() && !lines.isEmpty()) {
                bounds.add(new Span(previous.get(Math.max(0, previous.size() - 4)).start(),
                        lines.get(Math.min(3, lines.size() - 1)).end()));
            }
            previous = lines;
        }
        var reading = source.reading();
        int[] chars = reading.text().codePoints().toArray();
        int[] positions = new int[chars.length];
        for (int i = 0; i < chars.length; i++) positions[i] = reading.original(i, i + 1).start();
        var result = new ArrayList<Window>();
        for (Span bound : bounds) {
            int a = lower(positions, bound.start()), b = lower(positions, bound.end());
            while (a < b && chars[a] == ' ') a++;
            while (a < b && chars[b - 1] == ' ') b--;
            if (a == b) continue;
            Span span = reading.original(a, b);
            var passage = source.passage(span.start(), span.end());
            result.add(new Window(new String(chars, a, b - a), span.start(), span.end(),
                    passage.firstPage(), passage.lastPage()));
        }
        return result;
    }

    private static int lower(int[] positions, int target) {
        int i = Arrays.binarySearch(positions, target);
        return i < 0 ? ~i : i;
    }
}
