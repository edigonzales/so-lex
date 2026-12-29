package ch.so.agi.solex.bgs;
import java.util.*;
import java.util.regex.Pattern;
import static ch.so.agi.solex.bgs.Transfer.*;

/** Reconstructed reading order. Physical page numbers always refer to the original PDF. */
final class PdfTree {
    private static final Pattern LABEL = Pattern.compile("^(?:§|Art[.]) *[0-9]+[a-z]*[.]? *");
    private static final Pattern TITLE = Pattern.compile("^([^ ]+) +(.+)$");
    private final Transfer data;
    private final Row source;
    private final NativePdf pdf;
    private final Map<String,Integer> positions = new HashMap<>();
    private final Row root;
    private Row section, article, paragraph, letter;

    private PdfTree(Transfer data, Row source, NativePdf pdf) {
        this.data = data;
        this.source = source;
        this.pdf = pdf;
        root = element(null, "Dokument", null, null);
    }

    static void load(Transfer data, Row source, NativePdf pdf) {
        var tree = new PdfTree(data, source, pdf);
        tree.pages();
        tree.contents();
    }

    private int next(Row parent) {
        return positions.merge(parent.id(), 1, Integer::sum);
    }

    private Row element(Row parent, String kind, String number, String title) {
        int position = parent == null ? 1 : next(parent);
        String path = parent == null ? "1" : parent.get("Pfad") + "/" + position;
        return data.add(STRUCT+"Gliederungselement", source.id()+"/pdf/"+path)
                .field("Position", position).field("Pfad", path).field("Art", kind)
                .field("Nummer", number).field("Titel", title).ref("Quelle", source).ref("Elternteil", parent);
    }

    private void notice(int page, String kind) {
        data.add(STRUCT+"Seitenhinweis", source.id()+"/"+page+"/"+kind)
                .field("Seite", page).field("Art", kind).ref("Quelle", source);
    }

    private void pages() {
        int[] letters = new int[pdf.pages()+1];
        boolean[] content = new boolean[letters.length], bad = new boolean[letters.length];
        for (var line : pdf.lines()) {
            int p = line.page();
            content[p] |= !line.text().isBlank();
            letters[p] += (int) line.text().codePoints().filter(Character::isLetter).count();
            bad[p] |= line.text().codePoints().anyMatch(c -> c == 0xfffd || !xmlCharacter(c));
        }
        for (int p = 1; p <= pdf.pages(); p++) {
            if (!content[p]) notice(p, "KeinText");
            else if (letters[p] < 30) notice(p, "WenigText");
            if (bad[p]) notice(p, "Ersatzzeichen");
        }
    }

    private static boolean xmlCharacter(int c) {
        return c == 9 || c == 10 || c == 13 || (c >= 32 && c != 65534 && c != 65535);
    }

    private String line(int index) {
        String raw = pdf.lines().get(index).text();
        if (raw.codePoints().allMatch(PdfTree::xmlCharacter)) return raw;
        var clean = new StringBuilder();
        raw.codePoints().forEach(c -> clean.appendCodePoint(xmlCharacter(c) ? c : 0xfffd));
        return clean.toString();
    }

    private Row open(Outline.Part part) {
        String path = part.path();
        String number = path.substring(path.lastIndexOf('/')+1);
        String first = Outline.norm(line(part.rows().getFirst()));
        return switch (part.kind()) {
            case "title" -> {
                var label = TITLE.matcher(first);
                boolean found = label.matches();
                yield section = element(root, "Abschnitt", found ? label.group(1) : first, found ? label.group(2) : null);
            }
            case "article", "recovered" -> {
                paragraph = null;
                boolean para = path.startsWith("§");
                String title = part.kind().equals("recovered") ? PdfHeadings.title(first)
                        : LABEL.matcher(first).replaceFirst("");
                if (title.isEmpty() && first.startsWith("Artikel ") && part.rows().size()>1) {
                    var next = pdf.lines().get(part.rows().get(1));
                    if (next.size()>pdf.lines().get(part.rows().getFirst()).size())
                        title = Outline.norm(next.text());
                }
                yield article = element(part.section().isEmpty() ? root : section, para ? "Paragraph" : "Artikel",
                        path.substring(para ? 1 : 4), title);
            }
            case "paragraph" -> paragraph = element(article, "Absatz", number, null);
            case "letter" -> letter = element(paragraph == null ? article : paragraph, "Buchstabe", number, null);
            case "sub" -> element(letter, "Ziffer", number, null);
            default -> root;
        };
    }

    private void contents() {
        // Keep page furniture, notes, preambles and change tables outside the legal provisions.
        var parts = Outline.read(pdf);
        var owners = new Outline.Part[pdf.lines().size()];
        for (var part : parts)
            for (int i : part.rows()) owners[i] = part;
        var elements = new IdentityHashMap<Outline.Part,Row>();
        for (int i = 0; i < owners.length;) {
            var part = owners[i];
            Row parent = part == null ? root : elements.computeIfAbsent(part, this::open);
            int end = i+1;
            while (end < owners.length && owners[end] == part &&
                    (part != null || pdf.lines().get(end).page() == pdf.lines().get(i).page())) end++;
            text(parent, i, end);
            i = end;
        }
    }

    private record Span(int page, int start, int end) {}

    private void text(Row parent, int first, int end) {
        var content = new StringBuilder();
        var ranges = new ArrayList<Span>();
        int offset = 0;
        for (int i = first; i < end;) {
            int page = pdf.lines().get(i).page();
            var block = new StringJoiner("\n");
            while (i < end && pdf.lines().get(i).page() == page) block.add(line(i++));
            String body = block.toString().strip();
            if (body.isBlank()) continue;
            if (offset > 0) {
                content.append('\n');
                offset++;
            }
            content.append(body);
            int start = offset;
            offset += body.codePointCount(0, body.length());
            ranges.add(new Span(page, start, offset));
        }
        if (ranges.isEmpty()) return;
        int position = next(parent);
        var text = data.add(STRUCT+"Textabschnitt", parent.id()+"/"+position+"/"+first+"/"+content)
                .field("Position", position).field("Inhalt", content).ref("Element", parent)
                .field("SeiteVon", ranges.getFirst().page).field("SeiteBis", ranges.getLast().page);
        for (var span : ranges)
            data.add(STRUCT+"Seitenbereich", text.id()+"/"+span.page).field("Seite", span.page)
                    .field("Beginn", span.start).field("EndeExklusiv", span.end).ref("Abschnitt", text);
    }
}
