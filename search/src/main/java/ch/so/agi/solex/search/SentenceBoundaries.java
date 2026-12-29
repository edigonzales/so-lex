package ch.so.agi.solex.search;

import java.text.BreakIterator;
import java.text.CharacterIterator;
import java.text.StringCharacterIterator;
import java.util.Locale;
import java.util.regex.Pattern;

/** Mask only in the boundary detector, preserving all original UTF-16 offsets. */
final class SentenceBoundaries extends BreakIterator {
    private static final Pattern PROTECTED = Pattern.compile(
            "(?iu)\\b(?:bzw|Abs|Art|lit|Ziff|Nr|vgl)\\.(?=\\s)|"
            + "\\b\\d{1,2}\\.(?=\\s+(?:Januar|Februar|März|April|Mai|Juni|Juli|August|September|Oktober|November|Dezember)\\b)");
    private final BreakIterator delegate = BreakIterator.getSentenceInstance(Locale.forLanguageTag("de-CH"));
    private String original;

    @Override public void setText(String text) {
        original = text;
        delegate.setText(PROTECTED.matcher(text).replaceAll(m -> m.group().replace('.', 'x')));
    }

    @Override public void setText(CharacterIterator it) {
        var text = new StringBuilder();
        for (char c = it.first(); c != CharacterIterator.DONE; c = it.next()) text.append(c);
        setText(text.toString());
    }

    @Override public CharacterIterator getText() { return new StringCharacterIterator(original, current()); }
    @Override public int current() { return delegate.current(); }
    @Override public int first() { return delegate.first(); }
    @Override public int last() { return delegate.last(); }
    @Override public int next() { return delegate.next(); }
    @Override public int next(int n) { return delegate.next(n); }
    @Override public int previous() { return delegate.previous(); }
    @Override public int following(int offset) { return delegate.following(offset); }
    @Override public int preceding(int offset) { return delegate.preceding(offset); }
}
