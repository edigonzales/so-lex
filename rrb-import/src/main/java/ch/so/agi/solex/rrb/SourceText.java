package ch.so.agi.solex.rrb;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Immutable original and its physical pages. All intervals count Unicode code points, end exclusive. */
public record SourceText(String text, List<PageRange> pages) {
    public record PageRange(int page, int start, int end) {}
    public record Span(int start, int end) {}
    public record Passage(String wording, int firstPage, int lastPage) {}

    public SourceText {
        pages = List.copyOf(pages);
        int previous = 0;
        int offset = 0;
        int[] chars = text.codePoints().toArray();
        for (var range : pages) {
            if (range.page <= previous || range.start != offset || range.end <= offset || range.end > chars.length)
                throw new IllegalArgumentException("Invalid page range " + range);
            if (range.end < chars.length && chars[range.end] != '\n')
                throw new IllegalArgumentException("Missing page separator");
            previous = range.page;
            offset = range.end + 1;
        }
        if (pages.isEmpty() || pages.getLast().end != chars.length)
            throw new IllegalArgumentException("Incomplete page coverage");
    }

    static SourceText from(RrbText.Section section) {
        var ranges = new ArrayList<PageRange>();
        var lines = section.origins();
        for (int i = 0; i < lines.size();) {
            var first = lines.get(i++);
            while (i < lines.size() && lines.get(i).page() == first.page()) i++;
            ranges.add(new PageRange(first.page(), first.start(), lines.get(i - 1).end()));
        }
        var source = new SourceText(section.text(), ranges);
        if (ranges.getFirst().page != section.firstPage() || ranges.getLast().page != section.lastPage())
            throw new IllegalArgumentException("Section and physical pages disagree");
        return source;
    }

    public Passage passage(int start, int end) {
        check(start, end, pages.getLast().end);
        int first = 0, last = 0;
        for (var range : pages) {
            if (range.start < end && range.end > start) {
                if (first == 0) first = range.page;
                last = range.page;
            }
        }
        if (first == 0) throw new IllegalArgumentException("No source characters");
        int begin = text.offsetByCodePoints(0, start);
        return new Passage(text.substring(begin, text.offsetByCodePoints(begin, end - start)), first, last);
    }

    private static void check(int start, int end, int length) {
        if (start < 0 || start >= end || end > length)
            throw new IllegalArgumentException("Invalid span [" + start + ", " + end + ")");
    }

    public Reading reading() {
        return new Reading(this);
    }

    /** Each retained code point points back to its original coordinate, including across page breaks. */
    public static final class Reading {
        private static final Set<String> CONJUNCTIONS = Set.of("und", "oder", "sowie", "bzw", "bis", "respektive");
        private final String text;
        private final int[] positions;
        private final int length;

        private Reading(SourceText source) {
            int[] raw = source.text.codePoints().toArray();
            positions = new int[raw.length];
            var out = new StringBuilder();
            int count = 0;
            int lastContentPage = 0;
            for (var range : source.pages) {
                int start = range.start;
                // Only a standalone matching number directly after a known page break.
                if (range.start > 0) {
                    int end = start;
                    while (end < range.end && Character.isDigit(raw[end])) end++;
                    if (end > start && (end == range.end || raw[end] == '\n')
                            && Integer.toString(range.page).equals(new String(raw, start, end - start)))
                        start = end;
                }
                for (int i = start; i < range.end; i++) {
                    if (Character.isWhitespace(raw[i]) || Character.isSpaceChar(raw[i])) continue;
                    if (count > 0 && positions[count - 1] + 1 < i) {
                        int prev = positions[count - 1];
                        boolean split = raw[prev] == '-' && prev > 0 && Character.isLetter(raw[prev - 1])
                                && raw[prev + 1] == '\n' && Character.isLetter(raw[i])
                                && (lastContentPage == range.page || lastContentPage + 1 == range.page);
                        if (split && Character.isLowerCase(raw[i]) && Character.isLowerCase(raw[prev - 1])
                                && !conjunction(raw, i)) {
                            out.setLength(out.length() - 1);
                            count--;
                        } else if (!split || !Character.isUpperCase(raw[i])) {
                            positions[count++] = prev + 1;
                            out.append(' ');
                        }
                    }
                    positions[count++] = i;
                    out.appendCodePoint(raw[i]);
                    lastContentPage = range.page;
                }
            }
            text = out.toString();
            length = count;
        }

        private static boolean conjunction(int[] raw, int start) {
            int end = start;
            while (end < raw.length && Character.isLetter(raw[end])) end++;
            return CONJUNCTIONS.contains(new String(raw, start, end - start));
        }

        public String text() { return text; }

        public Span original(int start, int end) {
            check(start, end, length);
            return new Span(positions[start], positions[end - 1] + 1);
        }
    }
}
