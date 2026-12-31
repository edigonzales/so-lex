package ch.so.agi.solex.search;

import java.io.IOException;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.*;
import org.apache.lucene.analysis.de.GermanAnalyzer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.LongPoint;
import org.apache.lucene.index.*;
import org.apache.lucene.search.*;
import org.apache.lucene.queries.function.FunctionScoreQuery;
import org.apache.lucene.search.similarities.BM25Similarity;
import org.apache.lucene.store.FSDirectory;

/** A reader stays on its generation until closed. Open a new reader after reindex. */
public final class FullText implements AutoCloseable {
    public enum Corpus { RRB, BGS }
    /** Code point offsets in the original Textabschnitt, end exclusive. JSON has no pages. */
    public record Source(String sectionId, String path, int start, int end, Integer firstPage, Integer lastPage) {
        static Source decode(String value) {
            String[] a = value.split(":");
            return new Source(a[0], a[1], Integer.parseInt(a[2]), Integer.parseInt(a[3]),
                    page(a[4]), page(a[5]));
        }
        private static Integer page(String value) { return value.equals("0") ? null : Integer.valueOf(value); }
    }
    public record Hit(String number, String versionId, String version, String elementId, String kind,
                      String norm, String paragraph, String url, String sha256, String reading,
                      List<Source> sources, float score) {}

    /** Ranked by the first hit. Each hit represents a different Gliederungselement. */
    public record Decision(String number, List<Hit> hits) {
        public Decision { hits = List.copyOf(hits); }
    }

    private final Corpus corpus;
    private final FSDirectory directory;
    private final DirectoryReader reader;
    private final IndexSearcher searcher;
    private final GermanAnalyzer analyzer = new GermanAnalyzer();

    public FullText(Path root, Corpus corpus) throws IOException {
        this(IndexGeneration.current(root), corpus);
    }

    FullText(IndexGeneration generation, Corpus corpus) throws IOException {
        this.corpus = Objects.requireNonNull(corpus);
        directory = FSDirectory.open(generation.directory(corpus));
        try {
            reader = DirectoryReader.open(directory);
        } catch (IOException failure) {
            directory.close();
            throw failure;
        }
        searcher = new IndexSearcher(reader);
        searcher.setSimilarity(new BM25Similarity(1.2f, 0.75f));
    }

    public int size() { return reader.numDocs(); }

    public Excerpts excerpts(String text) throws IOException {
        return new Excerpts(analyzer, reader, terms(text).build());
    }

    public List<Decision> decisions(String text, String excludeNumber, int limit) throws IOException {
        return decisions(text, excludeNumber, limit, null);
    }

    public List<Decision> decisions(String text, String excludeNumber, int limit, Set<String> allowed) throws IOException {
        if (corpus != Corpus.RRB) throw new IllegalStateException("Requires RRB index");
        var query = terms(text);
        if (allowed != null) query.add(new TermInSetQuery("number", allowed.stream()
                .map(org.apache.lucene.util.BytesRef::new).toList()), BooleanClause.Occur.FILTER);
        if (excludeNumber != null) query.add(new TermQuery(new Term("number", excludeNumber)), BooleanClause.Occur.MUST_NOT);
        return grouped(query.build(), limit, 3).stream()
                .map(hits -> new Decision(hits.getFirst().number(), hits)).toList();
    }

    public record LocalResult(int total, List<Hit> hits) {}

    /** Rank windows within one decision, retaining the best window per distinct element. */
    public LocalResult withinDecision(String text, String number, String path, int limit) throws IOException {
        if (corpus != Corpus.RRB) throw new IllegalStateException("Requires RRB index");
        if (number == null || number.isBlank() || limit < 1 || limit > 10)
            throw new IllegalArgumentException("Expected RRB number and limit 1 to 10");
        if (reader.numDocs() > 0 && (reader.getDocCount("path") != reader.numDocs()
                || reader.getDocCount("headingOnly") != reader.numDocs()))
            throw new IOException("Reindex required for scoped RRB search");
        var query = terms(text).add(new TermQuery(new Term("number", number)), BooleanClause.Occur.FILTER);
        if (path != null) {
            var subtree = new BooleanQuery.Builder()
                    .add(new TermQuery(new Term("path", path)), BooleanClause.Occur.SHOULD)
                    .add(new PrefixQuery(new Term("path", path + "/")), BooleanClause.Occur.SHOULD).build();
            query.add(subtree, BooleanClause.Occur.FILTER);
        }
        var ranked = FunctionScoreQuery.boostByQuery(query.build(),
                new TermQuery(new Term("headingOnly", "true")), 0.5f);
        var fields = reader.storedFields();
        var elements = new HashSet<String>();
        var hits = new ArrayList<Hit>();
        ScoreDoc after = null;
        // Count all elements for total_matches, loading full texts only for the returned hits.
        while (true) {
            var page = searcher.searchAfter(after, ranked, 128).scoreDocs;
            for (var item : page) {
                String element = fields.document(item.doc, Set.of("element")).get("element");
                if (elements.add(element) && hits.size() < limit)
                    hits.add(hit(fields.document(item.doc), item.score));
            }
            if (page.length < 128) break;
            after = page[page.length - 1];
        }
        return new LocalResult(elements.size(), List.copyOf(hits));
    }

    private static Hit hit(Document doc, float score) {
        String element = doc.get("element");
        return new Hit(doc.get("number"), doc.get("versionId"), doc.get("version"),
                element, doc.get("kind"), doc.get("norm"), doc.get("paragraph"),
                doc.get("url"), doc.get("sha256"), doc.get("text"),
                Arrays.stream(doc.getValues("source")).map(Source::decode).toList(), score);
    }

    public List<Hit> provisions(String text, LocalDate date, int limit) throws IOException {
        if (corpus != Corpus.BGS) throw new IllegalStateException("Requires BGS index");
        long day = date.toEpochDay();
        var query = terms(text)
                .add(LongPoint.newRangeQuery("from", Long.MIN_VALUE, day), BooleanClause.Occur.FILTER)
                .add(LongPoint.newRangeQuery("until", day + 1, Long.MAX_VALUE), BooleanClause.Occur.FILTER);
        return grouped(query.build(), limit, 1).stream().map(List::getFirst).toList();
    }

    public List<Hit> provisionsInVersion(String text, UUID version, int limit) throws IOException {
        if (corpus != Corpus.BGS) throw new IllegalStateException("Requires BGS index");
        if (reader.numDocs() > 0 && reader.getDocCount("versionId") != reader.numDocs())
            throw new IOException("Reindex required for version filtering");
        var query = terms(text).add(new TermQuery(new Term("versionId", version.toString())),
                BooleanClause.Occur.FILTER);
        return grouped(query.build(), limit, 1).stream().map(List::getFirst).toList();
    }

    private BooleanQuery.Builder terms(String text) throws IOException {
        Map<String, Integer> counts = new HashMap<>();
        try (var stream = analyzer.tokenStream("text", text)) {
            var term = stream.addAttribute(CharTermAttribute.class);
            stream.reset();
            while (stream.incrementToken()) counts.merge(term.toString(), 1, Integer::sum);
            stream.end();
        }
        Map<String, Double> weights = new HashMap<>();
        for (var word : counts.entrySet()) {
            int df = reader.docFreq(new Term("text", word.getKey()));
            if (df > 0) weights.put(word.getKey(),
                    (1 + Math.log(word.getValue())) * Math.log((reader.numDocs() + 1.) / (df + .5)));
        }
        var query = new BooleanQuery.Builder().setMinimumNumberShouldMatch(1);
        weights.keySet().stream().sorted(Comparator.<String>comparingDouble(weights::get).reversed()
                .thenComparing(Comparator.naturalOrder())).limit(64)
                .forEach(w -> query.add(new TermQuery(new Term("text", w)), BooleanClause.Occur.SHOULD));
        return query;
    }

    private List<List<Hit>> grouped(Query query, int limit, int perGroup) throws IOException {
        if (limit < 1 || limit > 10) throw new IllegalArgumentException("Expected 1 to 10 results");
        var fields = reader.storedFields();
        var groups = new LinkedHashMap<String, List<Hit>>();
        ScoreDoc after = null;
        int full = 0;
        Query active = query;
        while (full < limit) {
            var page = searcher.searchAfter(after, active, 64).scoreDocs;
            for (var hit : page) {
                Document doc = fields.document(hit.doc);
                String key = doc.get(corpus == Corpus.RRB ? "number" : "element");
                if (groups.size() == limit && !groups.containsKey(key)) continue;
                var hits = groups.computeIfAbsent(key, ignored -> new ArrayList<>(perGroup));
                if (hits.size() == perGroup) continue;
                String element = doc.get("element");
                if (hits.stream().anyMatch(previous -> previous.elementId().equals(element))) continue;
                hits.add(hit(doc, hit.score));
                if (hits.size() == perGroup) full++;
                if (full == limit) break;
            }
            if (page.length < 64 || full == limit) break;
            after = page[page.length - 1];
            // Once the RRB order is fixed, page only through decisions still missing hits.
            // FILTER keeps the original scores and the searchAfter cursor valid.
            if (corpus == Corpus.RRB && groups.size() == limit) {
                var remaining = new BooleanQuery.Builder();
                groups.forEach((number, hits) -> {
                    if (hits.size() < perGroup)
                        remaining.add(new TermQuery(new Term("number", number)), BooleanClause.Occur.SHOULD);
                });
                active = new BooleanQuery.Builder().add(query, BooleanClause.Occur.MUST)
                        .add(remaining.build(), BooleanClause.Occur.FILTER).build();
            }
        }
        return List.copyOf(groups.values());
    }

    @Override public void close() throws IOException {
        try (directory; reader; analyzer) { }
    }
}
