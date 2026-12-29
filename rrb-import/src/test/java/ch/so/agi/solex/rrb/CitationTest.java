package ch.so.agi.solex.rrb;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CitationTest {
    private RrbMapping map(String text) {
        int length = text.codePointCount(0, text.length());
        var s = new RrbText.Section(1, null, null, null, "preamble", List.of(), 1, 1, text,
                List.of(new RrbText.Origin(0, 0, text.length(), 0, length, 0, length, 1)));
        var doc = new RrbInput.Document(RrbInput.Role.Haupttext, "https://example.org", "application/pdf",
                "2025-01-01", "abc", null);
        return new RrbMapping(new RrbInput("2025/1", "2025-01-01", "Test", null, List.of(doc)),
                new RrbText(1, List.of(s), List.of(), List.of()));
    }

    @Test void keepsIntroductoryActDistinctFromFederalLaw() {
        var m = map("Art. 680 ZGB [ZGB; SR 210]; § 254 EG ZGB [EG ZGB; BGS 211.1].");
        var refs = m.citations.stream().filter(o -> o.getobjecttag().endsWith(".Verweis")).toList();
        assertEquals(4, refs.size());
        assertEquals("ZGB", refs.get(1).getattrvalue("DefiniertesKuerzel"));
        assertEquals("EG ZGB", refs.get(2).getattrvalue("ZitiertesKuerzel"));
        assertEquals("EG ZGB", refs.get(3).getattrvalue("DefiniertesKuerzel"));
        assertEquals("211.1", refs.get(3).getattrvalue("Erlassnummer"));
    }

    @Test void sharesLawAcrossWrittenRangeAndSeparateProvision() {
        var m = map("§§ 23 bis 25 und 27 des Gesetzes über den Rechtsschutz in Verwaltungssachen "
                + "vom 15. November 1970 (Verwaltungsrechtspflegegesetz, VRG; BGS 124.11)");
        var refs = m.citations.stream().filter(o -> o.getobjecttag().endsWith(".Verweis")).toList();
        assertEquals(3, refs.size());
        assertEquals("23", refs.getFirst().getattrvalue("Normnummer"));
        assertEquals("25", refs.getFirst().getattrvalue("NormnummerBis"));
        assertEquals("27", refs.get(1).getattrvalue("Normnummer"));
        for (var norm : refs.subList(0, 2))
            assertEquals(refs.getLast().getobjectoid(), norm.getattrobj("Erlassangabe", 0).getobjectrefoid());
        assertEquals("36bis", map("§ 36bis VRG").citations.getFirst().getattrvalue("Normnummer"));
    }

    @Test void attachesDatedTitleWithCommaBeforeDefinition() {
        var m = map("§ 30 Abs. 1 des Verwaltungsrechtspflegegesetzes vom 15. November 1970, VRG; BGS 124.11");
        var refs = m.citations.stream().filter(o -> o.getobjecttag().endsWith(".Verweis")).toList();
        assertEquals(2, refs.size());
        assertEquals(refs.getLast().getobjectoid(), refs.getFirst().getattrobj("Erlassangabe",0).getobjectrefoid());
    }

    @Test void attachesFullTitleWithAlternativeNameAndCantonalAdjective() {
        for (String text : List.of(
                "§ 32 Abs. 3 des Gesetzes über den Rechtsschutz in Verwaltungssachen vom 15. November 1970 [Verwaltungsrechtspflegegesetz, VRG; BGS 124.11]",
                "§ 36bis Abs. 1 des Gesetzes über den Rechtsschutz in Verwaltungssachen vom 15. November 1970, Verwaltungsrechtspflegegesetz, VRG; BGS 124.11",
                "§ 4 ff. kantonales Waldgesetz (WaGSO; BGS 931.11)")) {
            var refs = map(text).citations.stream().filter(o -> o.getobjecttag().endsWith(".Verweis")).toList();
            assertEquals(refs.getLast().getobjectoid(), refs.getFirst().getattrobj("Erlassangabe", 0).getobjectrefoid(), text);
        }
    }

    @Test void attachesCollectionAndPreservesDefinitionAndOriginalOffsets() {
        var m = map("🔎 §§ 18 Abs. 3 und 19 Abs. 1 Planungs- und Baugesetz vom 3. Dezember 1978 (PBG; BGS 711.1)");
        var vs = m.citations.stream().filter(o -> o.getobjecttag().endsWith(".Verweis")).toList();
        assertEquals(3, vs.size());
        var law = vs.getLast();
        assertEquals("PBG", law.getattrvalue("DefiniertesKuerzel"));
        assertEquals("711.1", law.getattrvalue("Erlassnummer"));
        for (var norm : vs.subList(0, 2))
            assertEquals(law.getobjectoid(), norm.getattrobj("Erlassangabe",0).getobjectrefoid());
        assertEquals(vs.getFirst().getattrobj("Zitatstelle",0).getobjectrefoid(),
                vs.get(1).getattrobj("Zitatstelle",0).getobjectrefoid());
        assertEquals("Planungs- und Baugesetz vom 3. Dezember 1978 (PBG; BGS 711.1)",
                m.structure.getLast().getattrvalue("Wortlaut"));
    }

    @Test void distinguishesNewBandFromRepeatedConsideration() {
        var m = map("BGE 142 I 49 E. 9.1 und 140 I 2 E. 9.2.2");
        assertEquals(4, m.citations.size());
        for (int i : List.of(0, 2))
            assertEquals(m.citations.get(i).getobjectoid(), m.citations.get(i + 1)
                    .getattrobj("Bezugsentscheid", 0).getobjectrefoid());
        assertEquals("140", m.citations.get(2).getattrvalue("Band"));
    }

    @Test void preservesSubdivisionsAndSeparatesRangeFromList() {
        var m = map("§ 56 Abs. 1 Bst. b Ziffer 3 GG, § 3 lit. a-c nZR, § 26 Abs. 1 lit. a und b ZR");
        assertEquals(List.of("Norm","Absatz","Buchstabe","Ziffer","Norm","Buchstabe",
                        "Norm","Absatz","Buchstabe","Norm","Absatz","Buchstabe"),
                m.citations.stream().map(o -> o.getattrvalue("Art")).toList());
        assertEquals("GG", m.citations.getFirst().getattrvalue("ZitiertesKuerzel"));
        assertEquals("Neu", m.citations.get(4).getattrvalue("Fassungshinweis"));
        assertEquals("c", m.citations.get(5).getattrvalue("NummerBis"));
        assertEquals("b", m.citations.getLast().getattrvalue("Nummer"));
    }

    @Test void keepsFootnoteOutOfCodeAndDoesNotTurnParagraphIntoArticle() {
        var m = map("Art. 77 Abs. 2 BPR3) und Art. 15 Abs. 1 und 4 lit. b RPG");
        assertEquals("BPR", m.citations.getFirst().getattrvalue("ZitiertesKuerzel"));
        assertEquals("15", m.citations.get(4).getattrvalue("Normnummer"));
        assertEquals("4", m.citations.get(5).getattrvalue("Nummer"));
        assertEquals("b", m.citations.get(6).getattrvalue("Nummer"));
    }

    @Test void supportsFederalCollectionsReverseDefinitionsAndExplicitDates() {
        var m = map("(EMRK; SR 0.101), SR. 784.10, (BGS 131.1; GG), § 95 GG 1871, "
                + "§ 9 Abs. 3 PBG (in Kraft getreten am 1. Januar 2008; Stand 1. Juli 2018)");
        assertEquals("0.101", m.citations.getFirst().getattrvalue("Erlassnummer"));
        assertEquals("784.10", m.citations.get(1).getattrvalue("Erlassnummer"));
        assertEquals("GG", m.citations.get(2).getattrvalue("DefiniertesKuerzel"));
        assertEquals("1871", m.citations.get(3).getattrvalue("ZitiertesJahr"));
        assertEquals("2018-07-01", m.citations.get(4).getattrvalue("ZitierterStand"));
    }

    @Test void distinguishesCourtJudgmentsAndPendingCases() {
        var m = map("Verfahren VWBES.2022.12 ist hängig. Urteil des Verwaltungsgerichts VWBES.2018.253 "
                + "vom 10. Juli 2019, E. 4.3; SOG 1983 Nr. 30 und BVGE 2012/13.");
        assertEquals(4, m.citations.size());
        assertEquals("VWBES.2018.253", m.citations.getFirst().getattrvalue("Geschaeftsnummer"));
        assertEquals("AnderesDokument", m.citations.get(1).getattrvalue("Dokumentbezug"));
        assertEquals("30", m.citations.get(2).getattrvalue("Publikationsnummer"));
        assertEquals("2012", m.citations.get(3).getattrvalue("Publikationsjahr"));
    }

    @Test void keepsExternalAndAmbiguousLocationsOutOfInternalLinks() {
        var m = map("Ziff. 3.1 auf Seite 36 des Protokollauszugs vom 22. Februar 2022. "
                + "Siehe vorstehend in Ziff. 3.3.5.3. Ziff. 14-20 der Beschwerdebegründung. Ziff. 2 ff.");
        assertEquals(List.of("AnderesDokument", "EigenesDokument", "AnderesDokument", "Unklar"),
                m.citations.stream().map(o -> o.getattrvalue("Dokumentbezug")).toList());
        assertEquals("20", m.citations.get(2).getattrvalue("GliederungsnummerBis"));
        assertEquals("MehrereFolgende", m.citations.getLast().getattrvalue("Folge"));
    }

    @Test void preservesCaseDatesAndSharedEvidence() {
        var m = map("RRB Nr. 2398 vom\n3. Dezember 2002, RRB Nr. 2007/1555 vom 11. Septem-\nber 2007. "
                + "BGE 138 I 61 E. 7.1 und 7.3");
        assertEquals("2002/2398", m.citations.getFirst().getattrvalue("Geschaeftsnummer"));
        assertEquals("RRB Nr. 2007/1555 vom 11. Septem-\nber 2007",
                m.structure.get(4).getattrvalue("Wortlaut"));
        for (int i : List.of(3, 4))
            assertEquals(m.citations.get(2).getobjectoid(), m.citations.get(i)
                    .getattrobj("Bezugsentscheid", 0).getobjectrefoid());
    }

    @Test void associatesOnlyDirectDecisionReferencesAndKeepsCompletePageSuffix() {
        var m = map("BGE 135 II 286 E. 4.2.3\nS. 291 f. Ein anderer Fall E. 2.3. RRB Nr. 2021/1710 vom 23. November 2021 E. 2.5.7");
        assertEquals("E. 4.2.3\nS. 291 f.", m.structure.get(4).getattrvalue("Wortlaut"));
        assertEquals("Unklar", m.citations.get(2).getattrvalue("Dokumentbezug"));
        assertEquals(m.citations.get(3).getobjectoid(), m.citations.get(4).getattrobj("Bezugsentscheid",0).getobjectrefoid());
    }

    @Test void doesNotInventTargetsFromBareNumbers() {
        assertTrue(map("Nr. 2024/460, Fr. 711.10, GB Nr. 422, ISOS (4.1.2)").citations.isEmpty());
    }

    @Test void keepsFollowSeparateFromRanges() {
        var m = map("§§ 23 f. VRG und §§ 92 ff. GO, §§ 29–34 PBG und Art. 36 Abs. 1 - 3 BV");
        assertEquals("EineFolgende", m.citations.getFirst().getattrvalue("Folge"));
        assertEquals("MehrereFolgende", m.citations.get(1).getattrvalue("Folge"));
        assertEquals("34", m.citations.get(2).getattrvalue("NormnummerBis"));
        assertEquals("3", m.citations.getLast().getattrvalue("NummerBis"));
    }

    @Test void keepsInsertedLettersInListsAndRanges() {
        var m = map("Art. 1 Abs. 2 lit. abis und b RPG");
        assertEquals(List.of("Norm", "Absatz", "Buchstabe", "Norm", "Absatz", "Buchstabe"),
                m.citations.stream().map(o -> o.getattrvalue("Art")).toList());
        for (int i : List.of(0, 3)) {
            assertEquals("RPG", m.citations.get(i).getattrvalue("ZitiertesKuerzel"));
            assertEquals("2", m.citations.get(i + 1).getattrvalue("Nummer"));
        }
        assertEquals("abis", m.citations.get(2).getattrvalue("Nummer"));
        assertEquals("b", m.citations.getLast().getattrvalue("Nummer"));
        assertEquals("Art. 1 Abs. 2 lit. abis und b RPG", m.structure.getLast().getattrvalue("Wortlaut"));
        var range = map("§ 7 Bst. ater–aquater GG").citations.getLast();
        assertEquals("ater", range.getattrvalue("Nummer"));
        assertEquals("aquater", range.getattrvalue("NummerBis"));
        var repeated = map("Art. 1 Abs. 1 und Abs. 2 lit. abis und lit. b RPG");
        assertEquals(8, repeated.citations.size());
        assertEquals("abis", repeated.citations.get(4).getattrvalue("Nummer"));
        assertEquals("b", repeated.citations.getLast().getattrvalue("Nummer"));
    }

    @Test void distinguishesNearbyReportFromDirectReferenceToReport() {
        var m = map("Raumplanungsbericht 1 (vgl. vorstehende Erw. 3.2.2.1). "
                + "Raumplanungsbericht vom 29. Juli 2022, Ziff. 1.1. "
                + "Vgl. nachstehende Erw. 3.3.1.1. Ziff. 1 des Berichts.");
        assertEquals(List.of("EigenesDokument", "AnderesDokument", "EigenesDokument", "AnderesDokument"),
                m.citations.stream().map(o -> o.getattrvalue("Dokumentbezug")).toList());
    }

    @Test void keepsSubpointWithOriginalHeadingAndExcludesRunningText() {
        var m = map("Auf die vorstehenden Ausführungen in Erw. 3.2.3.2.2 / a verwiesen. "
                + "Vgl. nachstehende Erw. 3.2.3.2.2/c. Erw. 3.2 / andere.");
        assertEquals(List.of("3.2.3.2.2 / a", "3.2.3.2.2/c", "3.2"),
                m.citations.stream().map(o -> o.getattrvalue("Gliederungsnummer")).toList());
        assertEquals("EigenesDokument", m.citations.getFirst().getattrvalue("Dokumentbezug"));
        assertEquals("2.2.3.a", map("Ziff. 2.2.3.a) verwiesen").citations.getFirst().getattrvalue("Gliederungsnummer"));
        assertEquals("Erw. 3.2.3.2.2 / a", m.structure.get(3).getattrvalue("Wortlaut"));
    }

    @Test void followOnlyQualifiesLastListedLocation() {
        var m = map("1C_488/2015 vom 24. August 2016 E. 4.3 und 4.5.3 ff.");
        assertNull(m.citations.get(1).getattrvalue("Folge"));
        assertEquals("MehrereFolgende", m.citations.get(2).getattrvalue("Folge"));
        for (int i : List.of(1, 2))
            assertEquals(m.citations.getFirst().getobjectoid(),
                    m.citations.get(i).getattrobj("Bezugsentscheid", 0).getobjectrefoid());
        assertEquals("EineFolgende", map("Ziff. 3 f.").citations.getFirst().getattrvalue("Folge"));
        assertNull(map("Ziff. 3–5 ff.").citations.getFirst().getattrvalue("Folge"));
    }

    @Test void linksConsiderationAcrossInOnlyForDirectlyCitedJudgment() {
        var m = map("Urteil VWBES.2018.404 vom 9. Januar 2019 in Erw. 2.2 das Folgende");
        assertEquals(m.citations.getFirst().getobjectoid(),
                m.citations.getLast().getattrobj("Bezugsentscheid", 0).getobjectrefoid());
        assertEquals("AnderesDokument", m.citations.getLast().getattrvalue("Dokumentbezug"));
        assertEquals("VWBES.2018.404 vom 9. Januar 2019",
                m.structure.get(3).getattrvalue("Wortlaut"));
        for (String s : List.of("Urteil VWBES.2018.404. In Erw. 2.2", "Hängiges Verfahren VWBES.2022.12 in Erw. 2.2",
                "RRB Nr. 2021/123 und ein weiteres Urteil in Erw. 2.2")) {
            assertNull(map(s).citations.getLast().getattrobj("Bezugsentscheid", 0));
        }
    }

    @Test void sharesExplicitTrailingCodeAcrossCoordinatedArticlesOnly() {
        var m = map("Art. 1 Abs. 1 und Abs. 2 lit. abis und lit. b sowie Art. 3 Abs. 3 lit. abis RPG");
        var norms = m.citations.stream().filter(o -> "Norm".equals(o.getattrvalue("Art"))).toList();
        assertEquals(4, norms.size());
        for (var n : norms) {
            assertEquals("RPG", n.getattrvalue("ZitiertesKuerzel"));
            assertEquals(norms.getFirst().getattrobj("Zitatstelle",0).getobjectrefoid(),
                    n.getattrobj("Zitatstelle",0).getobjectrefoid());
        }
        assertEquals("BV", map("Art. 75 BV sowie Art. 1 RPG").citations.getFirst().getattrvalue("ZitiertesKuerzel"));
        for (String gap : List.of(". ", "; ", " im Vergleich zu "))
            assertNull(map("Art. 1 Abs. 2 lit. abis und b" + gap + "Art. 3 RPG")
                    .citations.getFirst().getattrvalue("ZitiertesKuerzel"));
        assertNull(map("§ 18 sowie Art. 1 RPG").citations.getFirst().getattrvalue("ZitiertesKuerzel"));
    }
}
