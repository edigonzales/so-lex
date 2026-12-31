package ch.so.agi.solex.rrb;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Recognises explicit references within one section, without consulting a target inventory. */
final class Citations {
    sealed interface Target permits Norm, Law, Decision, Publication, Location {}
    private static final String RANGE_SEPARATOR = "(?: *[-–] *| +bis +)";
    record Range(String first, String last) {
        static Range parse(String token) {
            String[] values = token.split(RANGE_SEPARATOR, 2);
            return new Range(values[0], values.length == 2 ? values[1] : null);
        }
    }
    record Part(String kind, Range number) {}
    record Norm(String kind, Range number, List<Part> parts, String follow, String code) implements Target {}
    record Law(String collection, String number, String alias, SourceText.Span definition) implements Target {}
    record Decision(String kind, String number, String court) implements Target {}
    record Publication(String series, String band, String division, String page, String year, String number) implements Target {}
    record Location(Range number, String form, String follow, String scope) implements Target {}
    record Edition(String hint, String year, String date) {}
    // A relationship points to another hit in the same section, never to a database object.
    record Hit(SourceText.Span span, Target target, Edition edition, int decision, int law) {}

    private static final String DATE = "\\d{1,2}\\. *\\p{L}+ +\\d{4}\\b";
    private static final String WHEN = "(?: vom " + DATE + ")?";
    private static final String SEP = "(?: *, *| (?:und|oder|sowie) )";
    private static final String RRB = "(?:19|20)\\d{2} */ *\\d+\\b";
    private static final String REPORT = "\\d{1,3} [IVXl]+[ab]? \\d{1,4}(?=\\b|ff?\\.)";
    private static final String LOCATION = "\\d++(?:\\.\\d++)*+[a-z]?(?:(?: */ *|\\.)[a-z]\\b)?";
    private static final String PATH = LOCATION + "(?: *[-–] *" + LOCATION + ")?";
    private static final String PAGE = "(?:,? (?:S\\.|Seite) *\\d+(?: ff?\\.)?)?";
    private static final String CODE = "(?:(?:EG|EV) )?[a-z]?[A-ZÄÖÜ][a-zäöü]*[A-ZÄÖÜ][\\p{L}]{0,14}(?:-[A-Z]{1,4})?";
    private static final Pattern START = Pattern.compile(
            "(?<norm>§§?+|\\bArt\\.|\\bArtikeln?\\b) *"
            + "|(?<=\\()(?<implicit>\\d+(?:bis|ter|quater) Abs\\. *\\d+ " + CODE + ")(?=\\))"
            + "|\\b(?<collection>BGS|SR)\\.? *(?<code>(?:\\d{3}|0(?=\\.\\d))(?:\\.\\d+)*)(?![\\d\\p{L}])"
            + "|\\bRRB Nrn\\. *(?<series>" + RRB + "(?:" + SEP + RRB + ")+)"
            + "|\\b(?:RRB|Regierungsratsbeschluss|Beschluss) *(?:Nr\\. *)?(?:(?<rrb>" + RRB + ")" + WHEN
            + "|(?<old>\\d+) vom (?<date>" + DATE + "))"
            + "|\\bBGE (?<report>" + REPORT + "(?: *ff?\\.)?(?:, " + REPORT + ")*)" + PAGE
            + "|(?:(?<= und )|(?<=, ))(?<nextBand>" + REPORT + ")(?= E\\.)"
            + "|\\bGER (?<gerIssue>\\d+) */ *(?<gerYear>[12]\\d{3})\\b"
            + "|\\b(?<seriesName>SOG|BVGE|GER) (?<year>[12]\\d{3})(?: Nr\\. *| */ *)(?<issue>\\d+)\\b" + PAGE
            + "|\\b(?<court>\\d[A-Z]{1,3}_ *\\d+ */ *\\d{4}|(?:VWBES|VB)[. ]\\d{4}\\.\\d+|[A-G]-\\d+/\\d{4})\\b" + WHEN
            + "|\\b(?<prefix>Ziff\\.|Ziffern?|Erw\\.|E\\.) *(?<paths>" + PATH
            + "(?:" + SEP + "(?!" + REPORT + ")" + PATH + ")*)(?![\\p{L}\\d])(?: (?<follow>ff?)\\.)?" + PAGE
            + "|(?<=\\()s\\. *(?<see>[1-9]\\d*(?:\\.\\d+)+)(?=\\))|\\((?<bare>[1-9]\\d*(?:\\.\\d+){2,})\\)");
    private static final Pattern BGE = Pattern.compile(REPORT);
    private static final Pattern ALIAS_BEFORE = Pattern.compile("\\b(" + CODE + ")(?:\\)|])?(?: vom " + DATE + ")? *[,;] *$");
    private static final Pattern SEPARATE_ALIAS = Pattern.compile(
            "\\((" + CODE + ")\\) vom " + DATE + " *\\($");
    private static final Pattern ALIAS_AFTER = Pattern.compile(" *[;,] *(" + CODE + ")(?= *[)\\]])");
    private static final Pattern TITLE = Pattern.compile(
            "(?:des |der |dem |das |im |kantonale[ns]? |kant\\. )*([\\p{Lu}][\\p{L} /,–-]*(?: (?:vom )?" + DATE + "(?:, [A-ZÄÖÜ][\\p{L}-]+)?)?[,]? *)?[\\[(]? *");
    private static final Pattern STAND = Pattern.compile(
            " (?:\\((?:[^()]{0,75}; )?)?Stand:?(?: vom)? (" + DATE + "|[12]\\d{3}\\b)\\)?| ([12]\\d{3})\\b(?!/)");
    private static final DateTimeFormatter GERMAN = DateTimeFormatter.ofPattern("d. MMMM uuuu", Locale.GERMAN)
            .withResolverStyle(ResolverStyle.STRICT);

    private final String ownRrb;
    private final SourceText.Reading reading;
    private final String text;
    private final List<Hit> hits = new ArrayList<>();
    private int start, end;
    private int previousEnd;
    private int previousGroup;

    private Citations(SourceText source, GerInput ger) {
        ownRrb = ger != null && ger.type().equals("RRB") ? ger.number() : null;
        reading = source.reading();
        text = reading.text();
    }

    static List<Hit> scan(SourceText source, Set<String> headings) {
        return scan(source, headings, null);
    }

    static List<Hit> scan(SourceText source, Set<String> headings, GerInput ger) {
        var scanner = new Citations(source, ger);
        scanner.find(headings, ger == null ? null : ger.publication());
        return scanner.hits;
    }

    // Matcher offsets are UTF-16. Only original code point coordinates leave this class.
    private SourceText.Span original(int from, int to) {
        return reading.original(text.codePointCount(0, from), text.codePointCount(0, to));
    }

    private void find(Set<String> headings, String publication) {
        Matcher m = START.matcher(text);
        while (m.find(end)) {
            start = m.start();
            end = m.end();
            int group = hits.size();
            if (m.group("norm") != null || m.group("implicit") != null) {
                boolean implicit = m.group("implicit") != null;
                var parsed = NormParser.parse(text, implicit ? start : end,
                        implicit ? "§" : m.group("norm"));
                if (parsed == null) continue;
                end = parsed.end();
                var edition = edition(parsed.code());
                for (var norm : parsed.norms()) add(norm, edition, -1);
            } else if (m.group("collection") != null) {
                law(m);
            } else if (m.group("series") != null) {
                for (String number : m.group("series").split(SEP)) rrb(number);
            } else if (m.group("rrb") != null) {
                rrb(m.group("rrb"));
            } else if (m.group("old") != null) {
                var date = m.group("date");
                rrb(date.substring(date.length() - 4) + "/" + m.group("old"));
            } else if (m.group("court") != null) {
                court(m.group("court"));
            } else if (m.group("report") != null || m.group("nextBand") != null) {
                if (m.group("nextBand") != null && !precedingBge()) continue;
                Matcher bge = BGE.matcher(m.group());
                while (bge.find()) {
                    String[] parts = bge.group().split(" ");
                    add(new Publication("BGE", parts[0], parts[1], parts[2], null, null), null, -1);
                }
            } else if (m.group("gerIssue") != null) {
                if ((m.group("gerIssue") + "/" + m.group("gerYear")).equals(publication)) continue;
                add(new Publication("GER", null, null, null, m.group("gerYear"), m.group("gerIssue")), null, -1);
            } else if (m.group("seriesName") != null) {
                if ("GER".equals(m.group("seriesName"))
                        && (m.group("issue") + "/" + m.group("year")).equals(publication)) continue;
                add(new Publication(m.group("seriesName"), null, null, null, m.group("year"), m.group("issue")), null, -1);
            } else if (m.group("prefix") != null) {
                locations(m);
            } else {
                String path = m.group("see") != null ? m.group("see") : m.group("bare");
                if (headings.contains(path))
                    add(new Location(Range.parse(path), null, null, "Unklar"), null, -1);
            }
            if (hits.size() > group) {
                previousEnd = end;
                previousGroup = group;
            }
        }
    }

    private boolean precedingBge() {
        if (hits.isEmpty() || !Set.of(" und ", ", ").contains(text.substring(previousEnd, start))) return false;
        Hit last = hits.getLast();
        if (last.decision >= 0) last = hits.get(last.decision);
        return last.target instanceof Publication p && p.series.equals("BGE");
    }

    private void rrb(String number) {
        // The closing attribution identifies the published decision itself.
        String id = number.replace(" ", "");
        if (!id.equals(ownRrb)) add(new Decision("RRB", id, "Regierungsrat"), null, -1);
    }

    private void court(String raw) {
        String number = raw.replaceFirst("^(VWBES|VB) ", "$1.").replace(" ", "");
        String context = text.substring(Math.max(0, start - 100), start);
        String court = "Bundesgericht";
        if (!Character.isDigit(number.charAt(0))) {
            // An open proceeding can carry the same kind of file number as a judgment.
            if (!context.matches("(?s).*\\b(?:Urteil|Entscheid|Beschluss)\\b[^;:()]{0,85} *\\(?$")
                    && !text.substring(end).startsWith(" E.")) return;
            court = number.startsWith("VWBES.") ? "Verwaltungsgericht des Kantons Solothurn"
                    : number.startsWith("VB.") ? "Verwaltungsgericht des Kantons Zürich" : "Bundesverwaltungsgericht";
        }
        add(new Decision("Gerichtsentscheid", number, court), null, -1);
    }

    private void locations(Matcher m) {
        String form = m.group("prefix").startsWith("E") ? "Erwaegung" : "Ziffer";
        int parent = -1;
        if (hits.size() == previousGroup + 1
                && (hits.getLast().target instanceof Decision || hits.getLast().target instanceof Publication)) {
            String between = text.substring(previousEnd, start);
            if (between.matches(" *[,;(]? *") || form.equals("Erwaegung") && between.matches(",? in "))
                parent = previousGroup;
        }
        String scope = parent >= 0 ? "AnderesDokument" : documentScope();
        String[] paths = m.group("paths").split(SEP);
        for (int i = 0; i < paths.length; i++) {
            var range = Range.parse(paths[i]);
            String suffix = i == paths.length - 1 && range.last == null ? follow(m.group("follow")) : null;
            add(new Location(range, form, suffix, scope), null, parent);
        }
    }

    private static final Pattern INTERNAL = Pattern.compile(
            "(?iu)\\b(?:(?:vor|nach)stehend(?:e[nrms]?)?|oben|unten|hiervor|hiernach)"
            + "(?: (?:Ausführungen|Erwägungen|Ausgeführten))?(?: in| unter| \\(vgl\\.)?(?: Erw\\.)? $");
    private static final Pattern EXTERNAL = Pattern.compile(
            "(?iu)(?: auf Seite \\d+)? (?:der|des) (?:Beschwerde|Protokoll|Bericht|Raumplanungsbericht|Urteil|"
            + "Verfügung|Eingabe|Einsprache|Dispositivs der Verfügung)");

    private String documentScope() {
        String before = text.substring(Math.max(0, start - 130), start);
        String after = text.substring(end, Math.min(text.length(), end + 90));
        // Direct qualifiers take precedence over a report mentioned earlier in the sentence.
        if (EXTERNAL.matcher(after).lookingAt()) return "AnderesDokument";
        if (INTERNAL.matcher(before).find()
                || after.matches("(?i) (?:dieses Beschlusses|hiervor|hiernach|vorstehend|nachstehend)\\b.*"))
            return "EigenesDokument";
        if (before.matches("(?i).*(?:Raumplanungsbericht|Protokollauszug)(?:(?!\\d{4}\\. |;).){0,85}[, ]+"))
            return "AnderesDokument";
        return "Unklar";
    }

    private void law(Matcher m) {
        String gap = text.substring(previousEnd, start);
        Matcher before = ALIAS_BEFORE.matcher(gap);
        Matcher separate = SEPARATE_ALIAS.matcher(gap);
        Matcher after = ALIAS_AFTER.matcher(text).region(end, text.length());
        String alias = null;
        int left = start, right = end;
        if (before.find()) {
            alias = before.group(1);
            left = previousEnd + before.start(1);
        } else if (separate.find()) {
            alias = separate.group(1);
            left = previousEnd + separate.start();
        } else if (after.lookingAt()) {
            alias = after.group(1);
            right = after.end();
        }
        if (alias == null && gap.matches(" *[,;] *") && !hits.isEmpty()
                && hits.getLast().target instanceof Norm n && n.code != null && text.substring(0, previousEnd).endsWith(n.code)) {
            alias = n.code;
            left = previousEnd - alias.length();
        }
        if (right < text.length() && ")]".indexOf(text.charAt(right)) >= 0) right++;
        if (left > 0 && "([".indexOf(text.charAt(left - 1)) >= 0) left--;
        if (alias != null && left >= previousEnd && left > 0 && text.charAt(left - 1) == ' ') {
            int opening = Math.max(text.lastIndexOf('(', left), text.lastIndexOf('[', left));
            if (opening >= previousEnd && left - opening < 95 && text.substring(opening, left).matches("[\\[(][^();\\[\\]]+, *"))
                left = opening;
        }
        int index = hits.size();
        if (previousGroup < index && hits.get(previousGroup).target instanceof Norm && gap.length() < 200) {
            String title = text.substring(previousEnd, Math.max(previousEnd, left)).strip();
            if (TITLE.matcher(title).matches() && (title.isEmpty() || alias != null || title.matches(".*(?:gesetz|verordnung).*"))) {
                for (int i = previousGroup; i < index; i++) {
                    Hit h = hits.get(i);
                    if (h.target instanceof Norm n && (n.code == null || alias == null || n.code.equals(alias)))
                        hits.set(i, new Hit(h.span, n, h.edition, -1, index));
                }
                if (!title.isEmpty()) left = previousEnd + gap.indexOf(title);
            }
        }
        var definition = alias == null ? null : original(left, right);
        add(new Law(m.group("collection"), m.group("code"), alias, definition), edition(null), -1);
    }

    private Edition edition(String code) {
        var m = STAND.matcher(text).region(end, text.length());
        if (m.lookingAt() && (m.group(1) != null || code != null)) {
            end = m.end();
            String value = m.group(1) == null ? m.group(2) : m.group(1);
            if (value.length() == 4) return new Edition("Jahresangabe", value, null);
            try {
                return new Edition("Stichtag", null, LocalDate.parse(value.replaceFirst("\\. *", ". "), GERMAN).toString());
            } catch (DateTimeException ignored) {
                return new Edition("Unklar", null, null);
            }
        }
        if (code != null && (code.startsWith("a") || code.startsWith("n")))
            return new Edition(code.startsWith("a") ? "Alt" : "Neu", null, null);
        return null;
    }

    static String follow(String token) {
        return token == null ? null : token.equals("f") ? "EineFolgende" : "MehrereFolgende";
    }

    private void add(Target target, Edition edition, int decision) {
        hits.add(new Hit(original(start, end), target, edition, decision, -1));
    }

    static final class NormParser {
        private static final String NO = "\\d{1,4}(?:[a-z]?(?:bis|ter|quater)|[a-z])?(?=Abs\\.|Ziff\\.|lit\\.|Bst\\.|[^\\p{L}\\d]|$)";
        private static final String RANGE = NO + "(?:" + RANGE_SEPARATOR + NO + ")?";
        private static final String LETTER_NO = "[a-z](?:bis|ter|quater)?\\b";
        private static final String LETTER = LETTER_NO + "(?: *[-–] *" + LETTER_NO + ")?";
        private static final Pattern CONTINUATION = Pattern.compile(" (?:und|sowie) (Art\\.|Artikeln?\\b|§§?+) *");
        private static final Pattern SEPARATOR = Pattern.compile(SEP);
        private static final Pattern ITEM = Pattern.compile(RANGE);
        private static final Pattern PART = Pattern.compile(" *(?:(Abs\\.|Absatz|Absätze|Ziff\\.|Ziffern?) *("
                + RANGE + ")|(lit\\.|Bst\\.|Buchstabe[n]?) *(" + LETTER + "))");
        private static final Pattern MORE = Pattern.compile(SEP + "(" + RANGE + "|" + LETTER + ")");
        private static final Pattern FOLLOW = Pattern.compile(" (ff?)\\.");
        private static final Pattern SUFFIX = Pattern.compile("(?: |-)(?!BGS\\b|SR\\b|RRB\\b|BGE\\b|SOG\\b|BVGE\\b)(" + CODE + ")(?!\\p{L})");
        record Parsed(List<Norm> norms, int end, String code) {}

        private static String partKind(Matcher detail) {
            if (detail.group(1) == null) return "Buchstabe";
            return detail.group(1).startsWith("Z") ? "Ziffer" : "Absatz";
        }

        static Parsed parse(String text, int pos, String prefix) {
            Parsed first = clause(text, pos, prefix);
            if (first == null || first.code != null || first.norms.size() < 2) return first;
            // A shared code must be evidenced by the same span as the preceding list.
            var continuation = CONTINUATION.matcher(text).region(first.end, text.length());
            if (!continuation.lookingAt() || continuation.group(1).startsWith("§") != prefix.startsWith("§"))
                return first;
            Parsed last = clause(text, continuation.end(), continuation.group(1));
            if (last == null || last.code == null) return first;
            var combined = new ArrayList<Norm>();
            for (var n : first.norms) combined.add(new Norm(n.kind, n.number, n.parts, n.follow, last.code));
            combined.addAll(last.norms);
            return new Parsed(combined, last.end, last.code);
        }

        private static Parsed clause(String text, int pos, String prefix) {
            String kind = prefix.startsWith("§") ? "Paragraph" : "Artikel";
            Matcher first = ITEM.matcher(text).region(pos, text.length());
            if (!first.lookingAt()) return null;
            var number = Range.parse(first.group());
            pos = first.end();
            var parts = new ArrayList<Part>();
            var norms = new ArrayList<Norm>();
            while (true) {
                Matcher detail = PART.matcher(text).region(pos, text.length());
                while (detail.lookingAt()) {
                    String value = detail.group(1) == null ? detail.group(4) : detail.group(2);
                    parts.add(new Part(partKind(detail), Range.parse(value)));
                    pos = detail.end();
                    detail.region(pos, text.length());
                }
                Matcher follow = FOLLOW.matcher(text).region(pos, text.length());
                String next = null;
                if (number.last == null && follow.lookingAt()) {
                    next = follow(follow.group(1));
                    pos = follow.end();
                }
                norms.add(new Norm(kind, number, List.copyOf(parts), next, null));
                // In "Abs. 1 und Abs. 2 lit. abis und lit. b" restart at the named level.
                Matcher separator = SEPARATOR.matcher(text).region(pos, text.length());
                if (!parts.isEmpty() && separator.lookingAt()
                        && detail.region(separator.end(), text.length()).lookingAt()) {
                    String level = partKind(detail);
                    int index = 0;
                    while (index < parts.size() && !parts.get(index).kind.equals(level)) index++;
                    if (index < parts.size()) {
                        parts.subList(index, parts.size()).clear();
                        pos = separator.end();
                        continue;
                    }
                }
                Matcher more = MORE.matcher(text).region(pos, text.length());
                if (!more.lookingAt()) break;
                String value = more.group(1);
                boolean letter = Character.isLetter(value.charAt(0));
                boolean repeatPart = !parts.isEmpty() && !prefix.equals("§§")
                        && letter == parts.getLast().kind.equals("Buchstabe")
                        && !text.startsWith(" Abs", more.end());
                if (letter && !repeatPart) break;
                if (repeatPart) {
                    var previous = parts.removeLast();
                    parts.add(new Part(previous.kind, Range.parse(value)));
                } else {
                    number = Range.parse(value);
                    parts.clear();
                }
                pos = more.end();
            }
            // A terminal dot can be the ordinal marker of a numbered subpart.
            int suffixStart = pos;
            if (!parts.isEmpty() && parts.getLast().kind.equals("Ziffer") && text.startsWith(".", pos))
                suffixStart++;
            Matcher suffix = SUFFIX.matcher(text).region(suffixStart, text.length());
            String code = suffix.lookingAt() ? suffix.group(1) : null;
            if (code != null) {
                pos = suffix.end();
                norms.replaceAll(n -> new Norm(n.kind, n.number, n.parts, n.follow, code));
            }
            return new Parsed(norms, pos, code);
        }
    }
}
