package ch.so.agi.solex.rrb;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Physical pages are one-based. Each section owns only its direct text. */
public record RrbText(int pageCount, List<Section> sections, List<PageNotice> pageNotices, List<String> issues) {
    public enum NoticeKind { KeinText, WenigText, Ersatzzeichen }
    public record PageNotice(int page, NoticeKind kind) {}

    static List<PageNotice> notices(PdfExtractor.Profile profile) {
        var notices = new ArrayList<PageNotice>();
        int index = 0;
        for (int page = 1; page <= profile.pageCount(); page++) {
            int letters = 0;
            boolean content = false, replacement = false;
            while (index < profile.lines().size() && profile.lines().get(index).page() == page) {
                String line = profile.lines().get(index++).text();
                for (int i = 0; i < line.length();) {
                    int cp = line.codePointAt(i);
                    i += Character.charCount(cp);
                    if (!Character.isWhitespace(cp) && !Character.isSpaceChar(cp)) content = true;
                    if (Character.isLetter(cp)) letters++;
                    if (cp == 0xfffd) replacement = true;
                }
            }
            if (!content) notices.add(new PageNotice(page, NoticeKind.KeinText));
            else if (letters < 30) notices.add(new PageNotice(page, NoticeKind.WenigText));
            if (replacement) notices.add(new PageNotice(page, NoticeKind.Ersatzzeichen));
        }
        return List.copyOf(notices);
    }

    /** Half-open offsets in Unicode code points, except for the explicit UTF-16 offsets. */
    public record Origin(int block, int utf16Start, int utf16End, int blockStart,
                         int blockEnd, int start, int end, int page) {}

    public record Section(int position, Integer parentPosition, String number, String title,
                          String type, List<String> path, int firstPage, int lastPage,
                          String text, List<Origin> origins) {}

    public static RrbText extract(Path pdf) throws IOException {
        return assemble(PdfExtractor.extract(pdf));
    }

    static RrbText assemble(PdfExtractor.Profile profile) {
        return assemble(profile, StructureBuilder.build(profile));
    }

    static RrbText assemble(PdfExtractor.Profile profile, StructureBuilder.Structure structure) {
        var notices = notices(profile);
        var headings = structure.nodes();
        var lines = profile.lines();
        var sections = new ArrayList<Section>();
        Map<Integer, Section> parents = new HashMap<>();
        int block = 0;
        // The preamble and every heading own the range up to the next heading.
        for (int i = -1; i < headings.size(); i++) {
            Heading heading = i < 0 ? null : headings.get(i);
            int limit = i + 1 == headings.size() ? lines.size() : headings.get(i + 1).line();
            var origins = new ArrayList<Origin>();
            var text = new StringBuilder();
            int at = 0;
            while (block < limit) {
                var line = lines.get(block);
                String raw = line.text();
                if (raw.isEmpty() || line.ordinal() != block
                        || line.page() < 1 || line.page() > profile.pageCount())
                    throw new IllegalStateException("Invalid source range in line " + block);
                if (!origins.isEmpty()) {
                    text.append('\n');
                    at++;
                }
                int length = TextNormalizer.codepointCount(raw);
                origins.add(new Origin(block, 0, raw.length(), 0, length, at, at + length, line.page()));
                text.append(raw);
                at += length;
                block++;
            }
            if (origins.isEmpty() && heading == null) continue;
            if (origins.isEmpty()) throw new IllegalStateException("Empty section " + heading.line());
            Section parent = heading == null ? null : parents.get(heading.parentLine());
            if (heading != null && heading.parentLine() != null && parent == null)
                throw new IllegalStateException("Missing parent for " + heading.line());
            String type = heading == null ? "preamble" : heading.type();
            String number = heading == null ? null : heading.number();
            String title = heading == null || type.equals("numbered_paragraph") ? null : heading.title();
            List<String> path = new ArrayList<>();
            if (parent != null) path.addAll(parent.path());
            if (heading != null)
                path.add(title == null ? number : number == null ? title : number + " " + title);
            var section = new Section(sections.size() + 1, parent == null ? null : parent.position(),
                    number, title, type, List.copyOf(path), origins.getFirst().page(),
                    origins.getLast().page(), text.toString(), List.copyOf(origins));
            sections.add(section);
            if (heading != null) parents.put(heading.line(), section);
        }
        return new RrbText(profile.pageCount(), List.copyOf(sections), notices, structure.issues());
    }
}
