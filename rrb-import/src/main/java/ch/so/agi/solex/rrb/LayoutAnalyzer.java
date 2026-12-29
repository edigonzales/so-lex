package ch.so.agi.solex.rrb;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The common PDFBox layout profile is used only as evidence after the text
 * evidence has been gathered. Matching is page-local and deliberately simple.
 */
final class LayoutAnalyzer {
    private LayoutAnalyzer() {
    }

    static final class Index {
        record PageIndex(String compactText, int[] compactLine) {
        }

        private final PdfExtractor.Profile profile;
        private final Map<Integer, Integer> tabs = new HashMap<>();
        private final Map<Integer, Integer> margins = new HashMap<>();
        private final Map<Integer, PageIndex> pages = new HashMap<>();

        Index(PdfExtractor.Profile profile) {
            this.profile = profile;
            for (var line : profile.lines()) {
                margins.merge(Math.round(line.x0()), 1, Integer::sum);
                if (HeadingScanner.parsePrefix(line.normalized()) != null && line.words().size() > 1) {
                    tabs.merge(tab(line), 1, Integer::sum);
                }
            }
        }

        private int tab(PdfExtractor.Line line) {
            return Math.round(line.words().get(1).x0() - line.x0());
        }

        private boolean aligned(PdfExtractor.Line line) {
            return margins.getOrDefault(Math.round(line.x0()), 0) >= 2
                    && (line.bold() || line.words().size() > 1
                    && tabs.getOrDefault(tab(line), 0) >= 2 && tab(line) > 2 * profile.bodyFontSize());
        }

        private int uniqueStart(HeadingScanner.Candidate candidate) {
            if (candidate.number() == null || candidate.title().isBlank()) return -1;
            PageIndex page = page(candidate.page());
            String query = compactOf(TextNormalizer.normalized(candidate.number() + candidate.title()));
            if (query.isEmpty()) return -1;
            int start = page.compactText().indexOf(query);
            if (start < 0 || page.compactText().indexOf(query, start + query.length()) >= 0) return -1;
            return page.compactLine()[start];
        }

        /**
         * If the initial match covers only the first printed lines of a heading,
         * extend it while the vertical gap says that the following line is still
         * in the same paragraph. A new numeric prefix or a parenthetical note stops
         * the extension.
         */
        List<HeadingScanner.Candidate> extend(List<HeadingScanner.Candidate> candidates) {
            List<HeadingScanner.Candidate> result = new ArrayList<>();
            for (HeadingScanner.Candidate candidate : candidates) {
                int first = uniqueStart(candidate);
                if (first < 0) {
                    result.add(candidate);
                    continue;
                }
                var startLine = profile.lines().get(first);
                var prefix = HeadingScanner.parsePrefix(startLine.normalized());
                if (prefix == null || !prefix.number().equals(candidate.number())) {
                    result.add(candidate);
                    continue;
                }
                int last = first;
                while (last + 1 < profile.lines().size()) {
                    PdfExtractor.Line current = profile.lines().get(last);
                    PdfExtractor.Line next = profile.lines().get(last + 1);
                    if (next.page() != current.page() || next.page() != candidate.page()) break;
                    if (HeadingScanner.parsePrefix(next.normalized()) != null
                            && (!HeadingScanner.hasContinuationCue(current.normalized())
                            || HeadingScanner.isAbbreviationEnding(current.normalized()))) break;
                    if (next.normalized().startsWith("(") && !next.normalized().startsWith("(Beschwerde")) break;
                    if (endsAsParagraph(current.normalized())) break;
                    if (Math.abs(next.y0() - current.y0()) > profile.baseLineGap() * 1.5) break;
                    if (next.normalized().startsWith("–") || next.normalized().startsWith("—")) break;
                    last++;
                }
                String rebuilt = rebuildTitle(first, last);
                if (rebuilt == null || rebuilt.isEmpty()) {
                    result.add(candidate);
                    continue;
                }
                boolean changed = !rebuilt.equals(TextNormalizer.normalized(candidate.title()));
                boolean aligned = aligned(startLine);
                if (!changed && !aligned) {
                    result.add(candidate);
                    continue;
                }
                result.add(new HeadingScanner.Candidate(candidate.numberKind(), candidate.number(),
                        rebuilt, candidate.rawText(), candidate.page(), candidate.line(),
                        HeadingScanner.looksLikeTitle(rebuilt), candidate.dateLike(), candidate.valueLike(), aligned));
            }
            return result;
        }

        private String rebuildTitle(int first, int last) {
            StringBuilder joined = new StringBuilder();
            for (int i = first; i <= last; i++) {
                String line = profile.lines().get(i).normalized();
                if (joined.isEmpty()) {
                    joined.append(line);
                } else if (joined.charAt(joined.length() - 1) == '-') {
                    boolean separatedDash = joined.length() >= 2
                            && Character.isWhitespace(joined.charAt(joined.length() - 2));
                    if (separatedDash) {
                        joined.append(' ').append(line);
                    } else if (!line.isEmpty() && Character.isLowerCase(line.codePointAt(0))) {
                        joined.setLength(joined.length() - 1);
                        joined.append(line);
                    } else {
                        joined.append(line);
                    }
                } else {
                    joined.append(' ').append(line);
                }
            }
            HeadingScanner.Prefix prefix = HeadingScanner.parsePrefix(joined.toString());
            return prefix == null ? null : prefix.rest();
        }

        private PageIndex page(int page) {
            return pages.computeIfAbsent(page, ignored -> {
                StringBuilder compact = new StringBuilder();
                List<Integer> compactLines = new ArrayList<>();
                for (int i = 0; i < profile.lines().size(); i++) {
                    PdfExtractor.Line line = profile.lines().get(i);
                    if (line.page() != page) continue;
                    String exactText = line.normalized();
                    String compactText = compactOf(exactText);
                    compact.append(compactText);
                    compactLines.addAll(java.util.Collections.nCopies(compactText.length(), i));
                }
                return new PageIndex(compact.toString(), toArray(compactLines));
            });
        }

        private static int[] toArray(List<Integer> values) {
            return values.stream().mapToInt(Integer::intValue).toArray();
        }

    }

    private static String compactOf(String value) {
        return value.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private static boolean endsAsParagraph(String value) {
        if (value.isEmpty()) return false;
        char last = value.charAt(value.length() - 1);
        if (last == '?' || last == '!' || last == ';' || last == ':') return true;
        if (last == '.') return !HeadingScanner.isAbbreviationEnding(value);
        return false;
    }

}
