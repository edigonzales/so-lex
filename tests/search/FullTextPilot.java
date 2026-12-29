import ch.so.agi.solex.search.FullText;
import java.nio.file.Path;
import java.time.LocalDate;
import static ch.so.agi.solex.search.FullText.Corpus.*;

/** Read-only smoke test on the pilot generation. */
class FullTextPilot {
    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]);
        try (var decisions = new FullText(root, RRB); var laws = new FullText(root, BGS)) {
            var results = decisions.decisions("Nichteinzonung Reservezonenanteils 1865", null, 10);
            var first = results.getFirst().hits().getFirst();
            check(results.stream().map(FullText.Decision::number).distinct().count() == results.size(), "duplicate RRB");
            check(first.number().equals("2024/460") && first.norm().equals("3.2.2.5")
                    && first.sources().getFirst().firstPage() == 17, "Balsthal");
            var sight = decisions.decisions(
                    "Wann kann der Regierungsrat auf die Durchführung eines Augenscheins verzichten?", null, 1)
                    .getFirst();
            check(sight.number().equals("2024/260") && sight.hits().size() == 3, "Augenschein");
            check(sight.hits().stream().map(FullText.Hit::elementId).distinct().count() == 3, "duplicate element");
            check(sight.hits().stream().anyMatch(h -> "3.3.11.2.3".equals(h.norm())
                    && h.sources().getFirst().firstPage() == 106), "missing assessment");
            String query = "Industriereservezone Eigenbedarf Unternehmen";
            var old = laws.provisions(query, LocalDate.of(2005, 1, 1), 10).getFirst();
            check(old.number().equals("711.1") && old.version().equals("LexWork:1067")
                    && old.norm().equals("27") && old.paragraph().equals("3")
                    && old.sources().getLast().firstPage() == 7, "historical PDF");
            check(laws.provisions(query, LocalDate.of(2008, 1, 1), 10).stream()
                    .noneMatch(hit -> hit.versionId().equals(old.versionId())), "expired version");
            var current = laws.provisions("Abstellplätze Neubau verkehrsintensive Anlagen Personenwagen",
                    LocalDate.of(2026, 12, 28), 10).getFirst();
            check(current.number().equals("711.1") && current.norm().equals("147")
                    && current.paragraph().equals("4bis") && current.sources().getLast().firstPage() == null,
                    "structured version");
            System.out.printf("OK (%d RRB windows, %d BGS units)%n", decisions.size(), laws.size());
        }
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
