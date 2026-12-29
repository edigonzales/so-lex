package ch.so.agi.solex.rrb;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class HeadingScanner {
    private static final Pattern DECIMAL = Pattern.compile("^(\\d+(?:\\.\\d+)+)\\.?(?:[ \\t]+|$)(.*)$");
    private static final Pattern TOP = Pattern.compile("^(\\d+)\\.(?:[ \\t]+|$)(.*)$");
    private static final Pattern ALPHA = Pattern.compile("^([a-z])[.)](?:[ \\t]+|$)(.*)$");
    private static final Pattern DATE_TITLE = Pattern.compile(
            "^(Januar|Jänner|Februar|März|April|Mai|Juni|Juli|August|September|Oktober|November|Dezember)\\s+\\d{4}\\b.*$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CONNECTOR = Pattern.compile(
            "(?i).*\\b(und|oder|bzw\\.|von|vom|der|des|dem|den|die|das|für|mit|zur|zum|im|in|bei|als|auf|am|an)$");
    private static final Pattern VALUE_TITLE = Pattern.compile(
            "(?i)^(Mio\\.?|Million(?:en)?|Milliarden?|Prozent|Promille|Fr\\.?|Franken|CHF|EUR|Euro|"
                    + "Meter|m|m²|m2|ha|Hektar(?:en)?|km|kg|Gramm|Liter|Stunden|Tagen|Jahren|Monaten|Personen|"
                    + "Einwohner(?:innen)?|Betriebe|Grundstücke)\\b.*$");
    private static final Set<String> STANDARD_TITLES = Set.of(
            "Rechtsmittelbelehrung", "Rechtsbehelfsbelehrung", "Kostenrechnung", "Verteiler", "Beilagen");

    private HeadingScanner() {
    }

    record Prefix(String kind, String number, String rest) {}

    record Candidate(String numberKind, String number, String title, String rawText, int page,
                     int line, boolean titleLike, boolean dateLike, boolean valueLike, boolean aligned) {}

    static List<Candidate> scan(List<PdfExtractor.Line> lines) {
        List<Candidate> candidates = new ArrayList<>();
        for (int i = 0; i < lines.size();) {
            var first = lines.get(i);
            Prefix prefix = parsePrefix(first.normalized());
            if (prefix == null) {
                i++;
                continue;
            }
            int j = i + 1;
            String combined = prefix.rest();
            while (j < lines.size() && j - i < 6) {
                var next = lines.get(j);
                boolean nextIsNumber = parsePrefix(next.normalized()) != null;
                // A legal abbreviation can end a numbered request just before a chapter.
                if (nextIsNumber && (!hasContinuationCue(combined)
                        || isAbbreviationEnding(combined) && next.normalized().matches("[0-9]+[.][0-9]+.*"))) break;
                if (combined.isEmpty()) {
                    combined = next.normalized();
                } else if (!nextIsNumber && !continues(combined, next.normalized())) {
                    break;
                } else {
                    combined = join(combined, next.normalized());
                }
                j++;
            }
            String title = TextNormalizer.normalized(combined);
            candidates.add(new Candidate(kind(prefix.kind()), prefix.number(), title, first.normalized(),
                    first.page(), first.ordinal(), looksLikeTitle(title), DATE_TITLE.matcher(title).matches(),
                    VALUE_TITLE.matcher(title).matches(), false));
            i = j;
        }
        for (var line : lines) {
            String title = line.normalized();
            if (title.startsWith("Kostenrechnung ")) title = "Kostenrechnung";
            if (STANDARD_TITLES.contains(title))
                candidates.add(new Candidate("none", null, title, title, line.page(),
                        line.ordinal(), true, false, false, false));
        }
        candidates.sort(java.util.Comparator.comparingInt(Candidate::line));
        return candidates;
    }

    static Prefix parsePrefix(String line) {
        Matcher decimal = DECIMAL.matcher(line);
        if (decimal.matches()) return new Prefix("decimal", decimal.group(1), decimal.group(2).trim());
        Matcher top = TOP.matcher(line);
        if (top.matches()) return new Prefix("top", top.group(1), top.group(2).trim());
        Matcher alpha = ALPHA.matcher(line);
        if (alpha.matches()) return new Prefix("alpha", alpha.group(1), alpha.group(2).trim());
        return null;
    }

    static boolean looksLikeTitle(String title) {
        if (title == null || title.length() < 2) return false;
        if (DATE_TITLE.matcher(title).matches()) return false;
        if (VALUE_TITLE.matcher(title).matches()) return false;
        if (title.startsWith("Beschwerde ") && title.matches(".*vom [0-9]+[.] [^ ]+ [0-9]{4}")) return true;
        if (title.length() > 320) return false;
        if (title.endsWith(".") || title.endsWith("?") || title.endsWith("!")
                || title.endsWith(";") || title.endsWith(":")) return false;
        if (!title.matches(".*\\p{L}.*")) return false;
        int words = title.split("\\s+").length;
        return words <= 45;
    }

    private static String kind(String prefixKind) {
        return switch (prefixKind) {
            case "decimal", "top" -> "numeric";
            case "alpha" -> "alpha";
            default -> "unknown";
        };
    }

    private static boolean continues(String current, String next) {
        if (current.isEmpty()) return true;
        if (hasContinuationCue(current)) return true;
        return !endsSentence(current) && next.matches("^[\\p{Ll}].*");
    }

    static boolean hasContinuationCue(String value) {
        if (value.endsWith("-") || value.endsWith(",") || value.endsWith("/")
                || value.endsWith("–")) return true;
        if (CONNECTOR.matcher(value).matches()) return true;
        return isAbbreviationEnding(value);
    }

    private static boolean endsSentence(String value) {
        if (value.isEmpty()) return false;
        char last = value.charAt(value.length() - 1);
        if (last == '?' || last == '!' || last == ';' || last == ':') return true;
        if (last == '.') return !isAbbreviationEnding(value);
        return false;
    }

    static boolean isAbbreviationEnding(String value) {
        return value.matches("(?is).*\\b(vs|bzw|z\\.b|u\\.a|v\\.a|etc|resp|abs|art|lit|nr|ziff|"
                + "vgl|ca|ff|f|s|fr|mio|mrd|pt|bst)\\.");
    }

    private static String join(String left, String right) {
        if (left.endsWith("-")) {
            boolean separatedDash = left.length() >= 2
                    && Character.isWhitespace(left.charAt(left.length() - 2));
            if (separatedDash) return left + " " + right;
            if (Character.isLowerCase(right.codePointAt(0))) {
                return left.substring(0, left.length() - 1) + right;
            }
            return left + right;
        }
        return left + " " + right;
    }

}
