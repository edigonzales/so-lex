package ch.so.agi.solex.search;

import java.text.BreakIterator;
import java.util.List;
import org.apache.lucene.analysis.de.GermanAnalyzer;
import org.apache.lucene.index.*;
import org.apache.lucene.search.*;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ExcerptsTest {
    @Test void protectedStopsKeepOffsetsAndText() {
        var boundaries = new SentenceBoundaries();
        String first = "Am 18. Juni 2019 gemäss Art. 1 Abs. 2 bzw. Ziff. 3. ";
        String text = first + "Danach folgt die Würdigung.";
        boundaries.setText(text);
        assertEquals(first.length(), boundaries.next());
        assertEquals(text.length(), boundaries.next());
        assertEquals(BreakIterator.DONE, boundaries.next());
        assertEquals(first.length(), boundaries.preceding(text.length()));
        assertEquals('.', boundaries.getText().setIndex(5));
    }

    @Test void selectsSentenceAndFallsBackWithoutBreakingUnicode() throws Exception {
        try (var dir = new ByteBuffersDirectory(); var analyzer = new GermanAnalyzer();
             var writer = new IndexWriter(dir, new IndexWriterConfig(analyzer));
             var reader = DirectoryReader.open(writer)) {
            var query = new BooleanQuery.Builder()
                    .add(new TermQuery(new Term("text", "augenschein")), BooleanClause.Occur.SHOULD).build();
            var excerpts = new Excerpts(analyzer, reader, query);
            var sentence = "Am 18. Juni 2019 fand ein Augenschein statt.";
            assertEquals(sentence, excerpts.excerpt("Einleitung. " + sentence + " Weiteres."));
            for (String end : List.of(".", "")) {
                String text = "😀 Wort ".repeat(60) + "Augenschein " + "Wort 😀 ".repeat(60) + end;
                String result = excerpts.excerpt(text);
                assertTrue(result.contains("Augenschein"));
                assertTrue(text.contains(result));
                assertTrue(result.codePointCount(0, result.length()) <= 180);
                assertFalse(Character.isLowSurrogate(result.charAt(0)));
                assertFalse(Character.isHighSurrogate(result.charAt(result.length() - 1)));
            }
        }
    }
}
