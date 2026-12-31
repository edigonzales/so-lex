package ch.so.agi.solex.rrb;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GerInputTest {
    private static final GerInput GER = new GerInput("4/2014", "2014-02-25", "RRB",
            "Regierungsrat", "2014/345", "Planbeständigkeit", "https://ger.so.ch/example.pdf",
            "2026-12-29", "a".repeat(64));

    private static RrbText text(String... values) {
        var lines = new ArrayList<PdfExtractor.Line>();
        for (String value : values) lines.add(new PdfExtractor.Line(1, lines.size(), value, value,
                0, 0, 0, 0, 10, "test", false, List.of()));
        var profile = new PdfExtractor.Profile(1, lines, 10, 10);
        return RrbText.assemble(profile, GerInput.structure(profile));
    }

    @Test void independentPublicationAndSharedLeadElement() {
        var input = new RrbInput(GER.number(), GER.date(), GER.title(), null, List.of(
                new RrbInput.Document(RrbInput.Role.Haupttext, GER.url(), "application/pdf",
                        GER.retrieved(), GER.sha256(), null)));
        var text = text("GER 4/2014", "- Planbeständigkeit (E. 2.1)", "- Mitwirkung (E. 2.2)",
                "1. Feststellungen", "1.1. Sachverhalt", "2. Erwägungen", "2.1. Erste Frage",
                "2.2 Weitere Frage", "(RRB 2014/345 vom 25. Februar 2014)");
        var data = new RrbMapping(input, text, GER);
        assertEquals("ger-2014-4", GER.dataset());
        assertEquals("GER:4/2014", data.core.getFirst().getattrvalue("Schluessel"));
        assertNotEquals(new RrbMapping(input, text).core.getFirst().getobjectoid(), data.core.getFirst().getobjectoid());
        assertEquals("2014/345", data.decisions.getFirst().getattrvalue("Geschaeftsnummer"));
        var leads = data.structure.stream().filter(o -> "Leitsatz".equals(o.getattrvalue("Abschnittsrolle"))).toList();
        assertEquals(1, leads.size());
        assertEquals(List.of("1", "2"), data.structure.stream().filter(o -> o.getobjecttag().endsWith(".Textabschnitt"))
                .filter(o -> leads.getFirst().getobjectoid().equals(o.getattrobj("Element", 0).getobjectrefoid()))
                .map(o -> o.getattrvalue("Position")).toList());
        assertEquals(2, data.citations.size());
        assertTrue(data.citations.stream().allMatch(o -> "EigenesDokument".equals(o.getattrvalue("Dokumentbezug"))));
    }

    @Test void oldAndNewCitationsAreDistinctFromRunningHeaders() {
        var text = "GER 2014 Nr. 4, GER 1993 Nr. 24, GER 2/2009, RRB 2014/346";
        var source = new SourceText(text, List.of(new SourceText.PageRange(1, 0, text.length())));
        var hits = Citations.scan(source, Set.of(), GER);
        assertEquals(3, hits.size());
        assertEquals("24", ((Citations.Publication) hits.get(0).target()).number());
        assertEquals("2009", ((Citations.Publication) hits.get(1).target()).year());
        assertEquals("2014/346", ((Citations.Decision) hits.get(2).target()).number());
    }

    @Test void unnumberedExtractIsNotAnInventedConsideration() {
        var extract = text("GER 1997 Nr. 6", "Titel", "Zusammenfassender Auszug");
        assertEquals(1, extract.sections().size());
        assertEquals("preamble", extract.sections().getFirst().type());
    }
}
