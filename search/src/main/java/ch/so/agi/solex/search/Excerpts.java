package ch.so.agi.solex.search;

import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.uhighlight.DefaultPassageFormatter;
import org.apache.lucene.search.uhighlight.UnifiedHighlighter;

/** One query, applied only to the already ranked RRB windows. */
public final class Excerpts {
    private static final int WIDTH = 180;
    private static final Pattern END = Pattern.compile("[.!?][\"»”’]*$");
    private final Analyzer analyzer;
    private final UnifiedHighlighter highlighter;
    private final BooleanQuery query;
    private final Map<String, Double> weights = new HashMap<>();

    Excerpts(Analyzer analyzer, IndexReader reader, BooleanQuery query) throws IOException {
        this.analyzer = analyzer;
        this.query = query;
        for (var clause : query) {
            var term = ((TermQuery) clause.query()).getTerm();
            weights.put(term.text(), Math.log((reader.numDocs() + 1.) / (reader.docFreq(term) + .5)));
        }
        highlighter = UnifiedHighlighter.builderWithoutSearcher(analyzer)
                .withBreakIterator(SentenceBoundaries::new)
                .withFormatter(new DefaultPassageFormatter("", "", "", false))
                .withMaxNoHighlightPassages(0).build();
    }

    public String excerpt(String text) throws IOException {
        var result = highlighter.highlightWithoutSearcher("text", query, text, 1);
        String passage = result == null ? "" : result.toString().strip();
        if (passage.codePointCount(0, passage.length()) <= 240 && END.matcher(passage).find()) return passage;
        return centered(text);
    }

    private record Word(String term, int start, int end) {}

    // Maximise the sum of distinct query-term weights, preferring the tightest span.
    private String centered(String text) throws IOException {
        int[] chars = text.codePoints().toArray();
        if (chars.length <= WIDTH) return text;
        var words = new ArrayList<Word>();
        try (var stream = analyzer.tokenStream("text", text)) {
            var term = stream.addAttribute(CharTermAttribute.class);
            var offset = stream.addAttribute(OffsetAttribute.class);
            stream.reset();
            while (stream.incrementToken()) {
                String word = term.toString();
                if (weights.containsKey(word)) words.add(new Word(word,
                        text.codePointCount(0, offset.startOffset()), text.codePointCount(0, offset.endOffset())));
            }
            stream.end();
        }
        double best = -1;
        int start = 0, span = 0;
        for (int i = 0; i < words.size(); i++) {
            var seen = new HashSet<String>();
            double score = 0;
            int left = words.get(i).start;
            for (int j = i; j < words.size(); j++) {
                var word = words.get(j);
                int length = word.end - left;
                if (length > WIDTH) break;
                if (!seen.add(word.term)) continue;
                score += weights.get(word.term);
                if (score > best + 1e-8 || (Math.abs(score - best) < 1e-8 && length < span)) {
                    best = score;
                    start = left;
                    span = length;
                }
            }
        }
        int a = Math.clamp(start - (WIDTH - span) / 2, 0, chars.length - WIDTH);
        int b = a + WIDTH;
        while (a > 0 && a < start && chars[a - 1] != ' ') a++;
        while (b < chars.length && b > start + span && chars[b] != ' ') b--;
        return new String(chars, a, b - a).strip();
    }
}
