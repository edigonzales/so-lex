package ch.so.agi.solex.bgs;

import java.util.*;
import java.util.regex.Pattern;

/** Recover repeated heading styles in PDFs with no provision recognised by Outline. */
final class PdfHeadings {
    private static final Pattern NORM = Pattern.compile(
        "^(§|Art[.]|Artikel) *(\\d{1,5})( (?:bis|ter|quater)(?=[.])|[a-z]*)(?=[ .*…]|$)(?:[.]\\d+\\)|[.])? *");
    private static final Pattern REFERENCE = Pattern.compile(
        "^(?:Abs[.]|Absatz|lit[.]|Bst[.]|Ziff[.]|ff?[.]|bis |und |des |der |vom |lautet neu|wird aufgehoben|[A-ZÄÖÜ]{2,}(?= |[.,;)]|$))");
    private static final Pattern DECIMAL = Pattern.compile("^(\\d{1,3})[.] +[A-ZÄÖÜ]");
    private static final Pattern CHILD = Pattern.compile("^(\\d{1,3})[.]1[.]? +");

    private record Style(String marker, String font, float size) {}
    private record Candidate(int row, NativePdf.Line line, int number, String suffix, String path) {}

    static String title(String text) {
        return NORM.matcher(text).replaceFirst("").replaceFirst("^\\d+[)] +", "");
    }

    static Map<Integer,String> detect(NativePdf pdf) {
        var styles = new LinkedHashMap<Style,List<Candidate>>();
        var subdivisions = new HashSet<Integer>();
        int notes = -1;
        for (int i=0; i<pdf.lines().size(); i++) {
            var line = pdf.lines().get(i);
            String text = Outline.norm(line.text());
            if (text.startsWith("Änderungstabelle") || text.startsWith("* Änderungstabelle") || text.startsWith("*Änderungstabelle")) break;
            if (text.matches("_{4,}.*") || line.size()<=5 && text.matches("\\d+\\).*"))
                notes = line.page();
            if (line.page()==notes || line.size()<8) continue;

            var child = CHILD.matcher(text);
            if (child.find()) subdivisions.add(Integer.parseInt(child.group(1)));
            var m = NORM.matcher(text);
            var decimal = DECIMAL.matcher(text);
            String marker, number, suffix, path;
            if (m.find()) {
                // An amendment quotes the replacement provision on the next line.
                if (i>0 && Outline.norm(pdf.lines().get(i-1).text()).endsWith("lautet neu:")) continue;
                if (REFERENCE.matcher(text.substring(m.end())).find()) continue;
                marker = m.group(1);
                number = m.group(2);
                suffix = m.group(3).strip();
                path = (marker.equals("§") ? "§" : "Art.") + number + suffix;
            } else if (decimal.find() && line.size()<9) {
                marker = "section";
                number = decimal.group(1);
                suffix = "";
                path = "T:" + number + ".";
            } else continue;
            var style = new Style(marker, line.font(), line.size());
            styles.computeIfAbsent(style, k -> new ArrayList<>())
                  .add(new Candidate(i,line,Integer.parseInt(number),suffix,path));
        }

        var result = new HashMap<Integer,String>();
        for (var entry : styles.entrySet()) {
            if (!entry.getKey().marker.equals("section"))
                recover(entry.getValue(),result,false,subdivisions);
        }
        // A sequence of ordinary list items alone does not imply a decimal outline.
        if (result.isEmpty()) {
            for (var entry : styles.entrySet()) {
                if (entry.getKey().marker.equals("section"))
                    recover(entry.getValue(),result,true,subdivisions);
            }
        }
        return result;
    }

    private static void recover(List<Candidate> candidates, Map<Integer,String> result,
                                boolean decimal, Set<Integer> subdivisions) {
        // Start with adjacent numbers of the same style. Mirrored pages can
        // have different left margins, hence a separate anchor per parity.
        for (int i=0; i+1<candidates.size(); i++) {
            var first=candidates.get(i);
            var second=candidates.get(i+1);
            if (first.number!=1 || second.number!=2 || !first.suffix.isEmpty()) continue;
            var margins = new HashMap<Integer,Float>();
            var sequence = new ArrayList<Candidate>();
            int previous=0;
            for (int j=i; j<candidates.size(); j++) {
                var c=candidates.get(j);
                if (c.number<previous || (c.number==previous && c.suffix.isEmpty())) continue;
                int side=c.line.page()%2;
                Float margin=margins.get(side);
                if (margin!=null && Math.abs(c.line.x()-margin)>3) continue;
                if (!sequence.isEmpty()) {
                    var last=sequence.getLast().line;
                    if (c.line.page()==last.page() && c.line.y()-last.y()<lineGap(c.line)) continue;
                }
                margins.putIfAbsent(side,c.line.x());
                sequence.add(c);
                previous=c.number;
            }
            if (sequence.size()<2 || sequence.get(1)!=second) continue;
            if (decimal && (sequence.size()<3 || sequence.get(2).number!=3 ||
                sequence.stream().noneMatch(c -> subdivisions.contains(c.number)))) continue;
            for (var c : sequence) result.put(c.row,c.path);
            return;
        }
    }

    private static float lineGap(NativePdf.Line line) {
        return line.size()*1.25f;
    }
}
