package ch.so.agi.solex.search;

import ch.so.agi.solex.rrb.SourceText;
import ch.so.agi.solex.rrb.SourceText.PageRange;
import java.io.IOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;
import org.apache.lucene.document.*;
import org.apache.lucene.index.IndexWriter;

/** One main document at a time, in numeric path order. */
final class IndexSource {
    private static final Pattern SPACES = Pattern.compile("(?U)\\s+");
    private static final Pattern PLACEHOLDER = Pattern.compile(
            "(?i)^(?:(?:§|Art\\.?|Artikel)\\s*)?(?:\\d+[a-z]*|[a-z])?[.)*\\s]*(?:…|\\.{3})[*.\\s]*$");
    private record Node(String id, String path, String kind, String number) {}
    private record Part(String text, String reference) {}
    private final List<Node> ancestors = new ArrayList<>();
    private final Map<Node, Map<Node, List<Part>>> provisions = new LinkedHashMap<>();
    private final List<Section> sections = new ArrayList<>();
    private record Section(Node node, String id, SourceText source, boolean headingOnly) {}
    private final String number, url, digest, version, versionId;
    private final LocalDate from, until;
    private final boolean decision;
    private boolean hasNorm;

    IndexSource(ResultSet row) throws SQLException {
        decision = row.getString("rrb") != null;
        number = row.getString(decision ? "rrb" : "bgs");
        url = row.getString("adresse");
        digest = row.getString("sha256");
        versionId = row.getString("version_id");
        version = row.getString("versionskennung");
        from = date(row.getString("gueltigab"));
        until = date(row.getString("until_date"));
    }

    private static LocalDate date(String value) { return value == null ? null : LocalDate.parse(value); }

    void read(ResultSet row) throws SQLException {
        // Numeric path ordering keeps all descendants adjacent even after ili2pg replaces IDs.
        var node = new Node(row.getString("element"), row.getString("pfad"),
                row.getString("art"), row.getString("nummer"));
        while (!ancestors.isEmpty() && !node.path.startsWith(ancestors.getLast().path + "/"))
            ancestors.removeLast();
        ancestors.add(node);
        Node norm = null, paragraph = null;
        for (Node parent : ancestors) {
            switch (parent.kind) {
                case "Artikel", "Paragraph" -> { norm = parent; paragraph = null; hasNorm = true; }
                case "Absatz" -> paragraph = parent;
            }
        }
        String id = row.getString("section"), raw = row.getString("inhalt");
        if (id == null || raw.isBlank()) return;
        int length = raw.codePointCount(0, raw.length());
        int first = row.getInt("seitevon"), last = row.getInt("seitebis");
        SourceText source = null;
        if (first > 0) {
            var pages = new ArrayList<PageRange>();
            String ranges = row.getString("ranges");
            if (ranges == null) pages.add(new PageRange(first, 0, length));
            else for (String range : ranges.split(",")) {
                String[] values = range.split(":");
                pages.add(new PageRange(Integer.parseInt(values[0]), Integer.parseInt(values[1]),
                        Integer.parseInt(values[2])));
            }
            if (pages.getFirst().page() != first || pages.getLast().page() != last)
                throw new IllegalArgumentException("Inconsistent page coverage for " + id);
            source = new SourceText(raw, pages);
        }
        if (decision || norm == null) {
            if (decision || !hasNorm) {
                boolean heading = decision && source != null
                        && headingOnly(source.reading().text(), node.number, row.getString("heading"));
                sections.add(new Section(node, id, source, heading));
            }
            return;
        }
        String text = source == null ? SPACES.matcher(raw).replaceAll(" ").strip() : source.reading().text();
        if (!text.isBlank() && !PLACEHOLDER.matcher(text).matches()) {
            provisions.computeIfAbsent(norm, k -> new LinkedHashMap<>())
                    .computeIfAbsent(paragraph, k -> new ArrayList<>())
                    .add(new Part(text, reference(id, node.path, 0, length, first, last)));
        }
    }

    // Classify the complete section before splitting it into overlapping windows.
    static boolean headingOnly(String text, String number, String heading) {
        if (heading == null || heading.isBlank()) return false;
        String label = number == null ? heading : number + " " + heading;
        return SPACES.matcher(text).replaceAll(" ").strip().equals(SPACES.matcher(label).replaceAll(" ").strip());
    }

    private static String reference(String id, String path, int start, int end, int first, int last) {
        return String.join(":", id, path, "" + start, "" + end, "" + first, "" + last);
    }

    void write(IndexWriter rrb, IndexWriter bgs) throws IOException {
        if (decision || !hasNorm) {
            for (Section s : sections) {
                if (s.source == null) throw new IOException("Missing physical pages for " + s.id);
                for (var w : Windows.of(s.source)) {
                    var part = new Part(w.text(), reference(s.id, s.node.path, w.start(), w.end(), w.first(), w.last()));
                    add(decision ? rrb : bgs, s.node, null, List.of(part), s.headingOnly);
                }
            }
            return;
        }
        for (var entry : provisions.entrySet()) {
            var parts = entry.getValue();
            // Text directly under the provision (heading or introduction) belongs to every child.
            var common = parts.getOrDefault(null, List.of());
            parts.remove(null);
            if (parts.isEmpty()) add(bgs, entry.getKey(), null, common, false);
            for (var paragraph : parts.entrySet()) {
                var all = new ArrayList<>(common);
                all.addAll(paragraph.getValue());
                add(bgs, entry.getKey(), paragraph.getKey(), all, false);
            }
        }
    }

    private void add(IndexWriter writer, Node root, Node paragraph, List<Part> parts, boolean headingOnly) throws IOException {
        var doc = new Document();
        doc.add(new StringField("number", number, Field.Store.YES));
        doc.add(new StoredField("url", url));
        doc.add(new StoredField("sha256", digest));
        doc.add(new StringField("versionId", versionId, Field.Store.YES));
        doc.add(new StoredField("element", root.id));
        doc.add(new StoredField("kind", root.kind));
        if (root.number != null) doc.add(new StoredField("norm", root.number));
        if (paragraph != null && paragraph.number != null) doc.add(new StoredField("paragraph", paragraph.number));
        if (decision) {
            doc.add(new StringField("path", root.path, Field.Store.NO));
            doc.add(new StringField("headingOnly", Boolean.toString(headingOnly), Field.Store.NO));
        } else {
            if (version != null) doc.add(new StoredField("version", version));
            doc.add(new LongPoint("from", from.toEpochDay()));
            doc.add(new LongPoint("until", until == null ? Long.MAX_VALUE : until.toEpochDay()));
        }
        var text = new StringJoiner(" ");
        for (Part part : parts) {
            doc.add(new StoredField("source", part.reference));
            text.add(part.text);
        }
        doc.add(new TextField("text", text.toString(), Field.Store.YES));
        writer.addDocument(doc);
    }
}
