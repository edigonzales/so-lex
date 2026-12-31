package ch.so.agi.solex.rrb;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.BitSet;
import java.util.List;
import java.util.Map;

final class PdfExtractor {
    private PdfExtractor() {
    }

    record Word(String text, float x0, float y0, float x1, float y1, float fontSize) {
    }

    record Line(
            int page,
            int ordinal,
            String text,
            String normalized,
            float x0,
            float y0,
            float x1,
            float y1,
            float fontSize,
            String fontName,
            boolean bold,
            List<Word> words) {
    }

    record Profile(int pageCount, List<Line> lines, float bodyFontSize, float baseLineGap) {}

    static Profile extract(Path pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf.toFile())) {
            int pageCount = document.getNumberOfPages();
            if (pageCount < 1) throw new IOException("PDF has no pages");
            // PDFTextStripper skips pages without content streams. Keep their physical numbers.
            BitSet pending = new BitSet();
            int pageNumber = 0;
            for (PDPage page : document.getPages()) {
                pageNumber++;
                if (page.hasContents()) pending.set(pageNumber);
            }
            if (pageNumber != pageCount) throw new IOException("Inconsistent PDF page count");
            List<Line> lines = new ArrayList<>();
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                public void processPage(PDPage page) throws IOException {
                    super.processPage(page);
                    pending.clear(getCurrentPageNo());
                }

                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    if (positions == null || positions.isEmpty()) return;
                    String clean = text.replace("\r", "").replace("\n", "").strip();
                    // Mark unmapped control glyphs before computing any evidence offsets (XML 1.0).
                    clean = clean.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]", "\uFFFD");
                    if (clean.isEmpty()) return;
                    lines.add(makeLine(getCurrentPageNo(), lines.size(), clean, positions));
                }
            };
            stripper.setSortByPosition(true);
            stripper.setStartPage(1);
            stripper.setEndPage(pageCount);
            stripper.writeText(document, java.io.Writer.nullWriter());
            checkProcessed(pending);
            return new Profile(pageCount, List.copyOf(lines), bodyFontSize(lines), baseLineGap(lines));
        }
    }

    static void checkProcessed(BitSet pending) throws IOException {
        if (!pending.isEmpty()) throw new IOException("Skipped pages: " + pending);
    }

    private static Line makeLine(int page, int ordinal, String text, List<TextPosition> positions) {
        float x0 = Float.POSITIVE_INFINITY, x1 = Float.NEGATIVE_INFINITY;
        float y0 = Float.POSITIVE_INFINITY, y1 = Float.NEGATIVE_INFINITY;
        double weightedSize = 0;
        int chars = 0;
        int boldChars = 0;
        Map<String, Integer> fontCounts = new HashMap<>();
        List<Word> words = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        float wx0 = 0, wx1 = 0, wy0 = 0, wy1 = 0, wsize = 0;
        int wchars = 0;
        for (TextPosition position : positions) {
            String unicode = position.getUnicode() == null ? "" : position.getUnicode();
            if (unicode.isBlank()) {
                if (!word.isEmpty()) {
                    words.add(new Word(word.toString(), wx0, wy0, wx1, wy1, wchars == 0 ? wsize : wsize / wchars));
                    word.setLength(0);
                    wchars = 0;
                    wsize = 0;
                }
                continue;
            }
            float px0 = position.getXDirAdj();
            float py0 = position.getYDirAdj();
            float px1 = px0 + position.getWidthDirAdj();
            float py1 = py0 + position.getHeightDir();
            x0 = Math.min(x0, px0);
            x1 = Math.max(x1, px1);
            y0 = Math.min(y0, py0);
            y1 = Math.max(y1, py1);
            String font = position.getFont() == null || position.getFont().getName() == null
                    ? "" : position.getFont().getName();
            float size = position.getFontSizeInPt();
            int count = Math.max(1, unicode.codePointCount(0, unicode.length()));
            weightedSize += size * count;
            chars += count;
            fontCounts.merge(font, count, Integer::sum);
            if (isBold(font)) boldChars += count;
            if (word.isEmpty()) {
                wx0 = px0;
                wy0 = py0;
                wx1 = px1;
                wy1 = py1;
            } else {
                wx1 = Math.max(wx1, px1);
                wy1 = Math.max(wy1, py1);
            }
            word.append(unicode);
            wchars += count;
            wsize += size * count;
        }
        if (!word.isEmpty()) {
            words.add(new Word(word.toString(), wx0, wy0, wx1, wy1, wchars == 0 ? wsize : wsize / wchars));
        }
        String dominantFont = fontCounts.entrySet().stream()
                .max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse("");
        float fontSize = chars == 0 ? 0 : (float) (weightedSize / chars);
        return new Line(page, ordinal, text, TextNormalizer.normalized(text),
                finite(x0), finite(y0), finite(x1), finite(y1), fontSize, dominantFont,
                chars > 0 && boldChars / (double) chars >= 0.6, List.copyOf(words));
    }

    private static float finite(float value) {
        return Float.isFinite(value) ? value : 0;
    }

    private static boolean isBold(String fontName) {
        String lower = fontName.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("bold") || lower.contains("black") || lower.contains("demi")
                || lower.contains("semibold");
    }

    private static float bodyFontSize(List<Line> lines) {
        Map<Integer, Long> weights = new HashMap<>();
        for (Line line : lines) {
            int count = TextNormalizer.codepointCount(line.normalized().replace(" ", ""));
            weights.merge(Math.round(line.fontSize() * 100), (long) count, Long::sum);
        }
        return weights.entrySet().stream().max(Map.Entry.comparingByValue())
                .map(entry -> entry.getKey() / 100.0f).orElse(0f);
    }

    /**
     * Lower quartile of positive gaps, not the median: short decisions often
     * have more paragraph gaps than wrapped lines, which would make a median
     * unusable as the normal wrapped-line spacing.
     */
    private static float baseLineGap(List<Line> lines) {
        List<Float> gaps = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            Line previous = lines.get(i - 1);
            Line current = lines.get(i);
            if (previous.page() != current.page()) continue;
            float gap = Math.abs(current.y0() - previous.y0());
            if (gap > 0.1f && gap < 200f) gaps.add(gap);
        }
        gaps.sort(Float::compare);
        return gaps.isEmpty() ? 0 : gaps.get(gaps.size() / 4);
    }

}
