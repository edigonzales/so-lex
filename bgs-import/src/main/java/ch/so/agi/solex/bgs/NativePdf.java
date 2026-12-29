package ch.so.agi.solex.bgs;
import java.io.IOException;
import java.util.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.text.*;

/** One PDFBox pass. Keep the first glyph's properties and the original line text. */
record NativePdf(int pages, List<Line> lines) {
    record Line(int page, float x, float y, float size, String font, String text) {}

    static final class Reader extends PDFTextStripper {
        final List<Line> lines = new ArrayList<>();
        private final StringBuilder line = new StringBuilder();
        private TextPosition first;

        @Override protected void writeString(String text,List<TextPosition> chars) {
            if (first==null && !chars.isEmpty()) first=chars.getFirst();
            line.append(text);
        }
        @Override protected void writeWordSeparator() { line.append(' '); }
        @Override protected void writeLineSeparator() { flushLine(); }
        @Override protected void endPage(PDPage page) { flushLine(); }

        private void flushLine() {
            if (first!=null) lines.add(new Line(getCurrentPageNo(),first.getXDirAdj(),first.getYDirAdj(),
                first.getFontSizeInPt(),first.getFont().getName(),line.toString()));
            line.setLength(0);
            first=null;
        }
    }

    static NativePdf extract(byte[] pdf) throws IOException {
        try (var doc=Loader.loadPDF(pdf)) {
            var reader=new Reader();
            reader.getText(doc);
            return new NativePdf(doc.getNumberOfPages(),reader.lines);
        }
    }
}
