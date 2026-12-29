package ch.so.agi.solex.bgs;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PdfHeadingsTest {
    private static NativePdf pdf(String... lines) {
        var input = new ArrayList<NativePdf.Line>();
        for (String text : lines) {
            boolean title = text.startsWith("#");
            input.add(new NativePdf.Line(1, 70, 60 + input.size()*20, title ? 12 : 8,
                    title ? "Black" : "X+TT73", title ? text.substring(1) : text));
        }
        return new NativePdf(1, input);
    }

    private static List<Transfer.Row> elements(NativePdf pdf, String kind) {
        var data = new Transfer();
        PdfTree.load(data, data.add("Core.Quelldokument", "source"), pdf);
        return data.rows.stream().filter(row -> kind.equals(row.get("Art"))).toList();
    }

    @Test void recognisesShortLawAndPreservesNumbers() {
        var doc = pdf("§ 1. Geltungsbereich", "§ 2.4) Reglemente", "§ 2 bis. 1) Verfahren",
                      "§ 3. GAV-Kommission", "§ 36 Abs. 3 VRG, Akteneinsicht);");
        var provisions = elements(doc, "Paragraph");
        assertEquals(List.of("1","2","2bis","3"), provisions.stream().map(x -> x.get("Nummer")).toList());
        assertEquals("Reglemente", provisions.get(1).get("Titel"));
        assertEquals("Verfahren", provisions.get(2).get("Titel"));
        assertEquals(2, elements(pdf("§ 1. Inhalt", "§ 2. Inkrafttreten"),"Paragraph").size());
    }

    @Test void recognisesBothArticleForms() {
        assertEquals(2, elements(pdf("Art. 1. Zweck", "Art. 2. Inhalt"), "Artikel").size());
        var articles = elements(pdf("Artikel 1", "#Zweck", "Text", "Artikel 2", "#Inhalt"), "Artikel");
        assertEquals(List.of("Zweck","Inhalt"), articles.stream().map(x -> x.get("Titel")).toList());
    }

    @Test void excludesCitationsAmendmentsAndOrdinaryLists() {
        assertTrue(elements(pdf("§ 1 Abs. 2 VRG", "§ 2 VRG", "§ 36 Abs. 3 VRG"), "Paragraph").isEmpty());
        assertTrue(elements(pdf("§ 1 lautet neu:", "§ 1. Vorgaben", "§ 2 lautet neu:", "§ 2. Regeln"),
                "Paragraph").isEmpty());
        assertTrue(elements(pdf("1. A", "2. B", "3. C"), "Abschnitt").isEmpty());
        assertEquals(3, elements(pdf("1. Titel", "2. Einleitung", "3. Eintritt", "3.1 Text"), "Abschnitt").size());
        assertTrue(elements(pdf("Änderungstabelle", "§ 1. Alt", "§ 2. Neu"), "Paragraph").isEmpty());
    }

    @Test void preservesEstablishedOutline() {
        var doc = pdf("§ 1. Einleitung", "§ 2. Zweck", "#§ 3. Titel");
        var found = elements(doc, "Paragraph");
        assertEquals(List.of("3"), found.stream().map(x -> x.get("Nummer")).toList());
    }
}
