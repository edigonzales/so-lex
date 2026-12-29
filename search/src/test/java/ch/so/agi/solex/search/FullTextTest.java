package ch.so.agi.solex.search;

import java.io.IOException;
import java.nio.file.*;
import java.time.LocalDate;
import org.apache.lucene.document.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static ch.so.agi.solex.search.FullText.Corpus.*;
import static org.junit.jupiter.api.Assertions.*;

class FullTextTest {
    @TempDir Path root;

    private Document part(String number, String element, String text) {
        var d = new Document();
        d.add(new StringField("number", number, Field.Store.YES));
        d.add(new StoredField("element", element));
        d.add(new StoredField("source", "section:1/2:3:12:4:5"));
        d.add(new TextField("text", text, Field.Store.YES));
        return d;
    }

    private Document scoped(String number, String element, String path, boolean title) {
        var doc = part(number, element, "Gehör");
        doc.add(new StringField("path", path, Field.Store.NO));
        doc.add(new StringField("headingOnly", Boolean.toString(title), Field.Store.NO));
        return doc;
    }

    @Test void localWeightAndPathBoundary() throws Exception {
        assertTrue(IndexSource.headingOnly("3.2 Rechtliches Gehör", "3.2", "Rechtliches\nGehör"));
        assertFalse(IndexSource.headingOnly("3.2 Rechtliches Gehör Weitere Gründe", "3.2", "Rechtliches Gehör"));
        Reindex.publish(root, () -> false, (rrb, bgs) -> {
            rrb.addDocument(scoped("2024/1", "heading", "1/3", true));
            rrb.addDocument(scoped("2024/1", "sibling", "1/30", false));
            rrb.addDocument(scoped("2024/2", "other", "1/3", false));
            for (int i = 0; i < 130; i++) rrb.addDocument(scoped("2024/1", "body", "1/3/1", false));
        });
        try (var search = new FullText(root, RRB)) {
            assertEquals("heading", search.decisions("Gehör", null, 1).getFirst().hits().getFirst().elementId());
            var local = search.withinDecision("Gehör", "2024/1", "1/3", 10);
            assertEquals(2, local.total());
            assertEquals("body", local.hits().getFirst().elementId());
            assertEquals("heading", local.hits().getLast().elementId());
            assertEquals(local.hits().getFirst().score() * 0.5f, local.hits().getLast().score());
            assertEquals(2, search.withinDecision("Gehör", "2024/1", "1/3", 1).total());
            assertEquals(3, search.withinDecision("Gehör", "2024/1", null, 10).total());
            assertEquals(0, search.withinDecision("und oder", "2024/1", null, 10).total());
        }
    }

    @Test void groupsAcrossResultPagesAndExcludesOrigin() throws Exception {
        Reindex.publish(root, () -> false, (rrb, bgs) -> {
            for (int i = 0; i < 80; i++) rrb.addDocument(part("2024/1", "s" + i, "Bauzone"));
            rrb.addDocument(part("2024/2", "s", "Bauzone mit Gestaltungsplan"));
        });
        try (var search = new FullText(root, RRB)) {
            assertEquals(2, search.decisions("Bauzone", null, 10).size());
            var matches = search.decisions("Bauzone", "2024/1", 10);
            assertEquals(1, matches.size());
            assertEquals("2024/2", matches.getFirst().number());
            assertEquals(new FullText.Source("section", "1/2", 3, 12, 4, 5),
                    matches.getFirst().hits().getFirst().sources().getFirst());
            assertTrue(search.decisions("und oder", null, 10).isEmpty());
            assertThrows(IllegalArgumentException.class, () -> search.decisions("Bauzone", null, 11));
        }
    }

    @Test void retainsBestWindowPerElementAcrossPagesWithoutChangingDecisionOrder() throws Exception {
        Reindex.publish(root, () -> false, (rrb, bgs) -> {
            for (int i = 0; i < 80; i++) rrb.addDocument(part("2024/1", "a", "Bauzone"));
            rrb.addDocument(part("2024/2", "x", "Bauzone"));
            rrb.addDocument(part("2024/3", "y", "Bauzone"));
            rrb.addDocument(part("2024/1", "a", "Bauzone mit Gestaltungsplan"));
            for (String id : new String[]{"b", "c", "d"})
                rrb.addDocument(part("2024/1", id, "Bauzone mit Gestaltungsplan"));
        });
        try (var search = new FullText(root, RRB)) {
            var results = search.decisions("Bauzone", null, 2);
            assertEquals(java.util.List.of("2024/1", "2024/2"),
                    results.stream().map(FullText.Decision::number).toList());
            var hits = results.getFirst().hits();
            assertEquals(java.util.List.of("a", "b", "c"), hits.stream().map(FullText.Hit::elementId).toList());
            assertEquals("Bauzone", hits.getFirst().reading());
            assertEquals(1, results.getLast().hits().size());
            assertEquals(hits, search.decisions("Bauzone", null, 1).getFirst().hits());
        }
    }

    @Test void datesAreHalfOpenAndParagraphsGroupedByProvision() throws Exception {
        var start = LocalDate.of(2005, 1, 1);
        Reindex.publish(root, () -> false, (rrb, bgs) -> {
            for (String element : new String[]{"a", "a", "b"}) {
                var d = part("711.1", element, "Bauzone");
                d.add(new LongPoint("from", start.toEpochDay()));
                d.add(new LongPoint("until", start.plusDays(1).toEpochDay()));
                bgs.addDocument(d);
            }
        });
        try (var search = new FullText(root, BGS)) {
            assertTrue(search.provisions("Bauzone", start.minusDays(1), 10).isEmpty());
            assertEquals(2, search.provisions("Bauzone", start, 10).size());
            assertTrue(search.provisions("Bauzone", start.plusDays(1), 10).isEmpty());
        }
    }

    @Test void explicitVersionFiltersBeforeRankingWithoutDateRestriction() throws Exception {
        var edition = java.util.UUID.randomUUID();
        Reindex.publish(root, () -> false, (rrb, bgs) -> {
            for (int i = 0; i < 80; i++) {
                var d = part("711.1", "p" + i, "Bauzone");
                var id = i == 79 ? edition : java.util.UUID.randomUUID();
                d.add(new StringField("versionId", id.toString(), Field.Store.YES));
                bgs.addDocument(d);
            }
        });
        try (var search = new FullText(root, BGS)) {
            assertEquals("p79", search.provisionsInVersion("Bauzone", edition, 1).getFirst().elementId());
            assertTrue(search.provisionsInVersion("Bauzone", java.util.UUID.randomUUID(), 1).isEmpty());
        }
    }

    @Test void failedAndCancelledBuildPreserveCurrentPair() throws Exception {
        Reindex.publish(root, () -> false, (r, b) -> r.addDocument(part("2024/1", "a", "Bauzone")));
        String before = Files.readString(root.resolve("CURRENT"));
        assertThrows(IOException.class, () -> Reindex.publish(root, () -> false, (r, b) -> {
            r.addDocument(part("2024/2", "b", "Bauzone"));
            throw new IOException("broken");
        }));
        assertThrows(IOException.class, () -> Reindex.publish(root, () -> true, (r, b) -> {}));
        assertEquals(before, Files.readString(root.resolve("CURRENT")));
        try (var files = Files.list(root)) { assertEquals(2, files.filter(p -> !p.endsWith(IndexGeneration.LOCK)).count()); }
        try (var old = new FullText(root, RRB)) {
            Reindex.publish(root, () -> false, (r, b) -> {});
            try (var current = new FullText(root, RRB)) {
                assertEquals(0, current.size());
                assertEquals(1, old.size());
            }
        }
    }
}
