package ch.so.agi.solex.rrb;

import java.text.Normalizer;
import java.util.regex.Pattern;

final class TextNormalizer {
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private TextNormalizer() {
    }

    static String normalized(String value) {
        if (value == null) return "";
        return WHITESPACE.matcher(
                Normalizer.normalize(value.replace("\u0002", ""), Normalizer.Form.NFC)).replaceAll(" ").trim();
    }

    static int codepointCount(String value) {
        return value.codePointCount(0, value.length());
    }
}
