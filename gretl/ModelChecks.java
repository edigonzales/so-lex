import ch.ehi.basics.logging.EhiLogger;
import ch.ehi.basics.logging.LogEvent;
import ch.ehi.basics.settings.Settings;
import org.interlis2.validator.Validator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

// Run as a Java source file with GRETL's own validator libraries.
// Each negative test must fail for the expected reason, not just return false.
class ModelChecks {
    private static final String PREFIX = "00000000-0000-4000-8000-000000000";
    private final List<String> errors = new ArrayList<>();
    private int accepted, rejected;

    public static void main(String[] args) throws IOException {
        new ModelChecks().run();
    }

    private void run() throws IOException {
        EhiLogger.getInstance().addListener(event -> {
            if (event.getEventKind() == LogEvent.ERROR) errors.add(event.getEventMsg());
        });
        String rrb = fixture("rrb-1");
        String law = fixture("bgs");
        String register = fixture("kuerzelregister");
        check(rrb);
        check(law);
        check(register);
        check(law.replace("</Inkrafttreten>", "</Inkrafttreten><AufgehobenAb>2025-01-01</AufgehobenAb>"));
        check(law.replace("</Inkrafttreten>", "</Inkrafttreten><AufgehobenAb>2020-01-01</AufgehobenAb>"), "Erlass");
        check(law.replace(">2024-10-01</GueltigBisExklusiv>", ">2020-01-01</GueltigBisExklusiv>"), "Fassung");
        check(rrb.replace(">Haupttext</Rolle>", ">Sonstiges</Rolle>"), "GenauEinHaupttext");
        check(rrb.replace(">Metadaten</Rolle>", ">Haupttext</Rolle>"), "GenauEinHaupttext");
        check(rrb.replaceFirst("<Titel>Testbeschluss 1</Titel>", ""), "Titel");
        check(rrb.replace("<Titel>Testbeschluss 1</Titel>\n        <Objekt", "<Objekt"), "Titel");
        check(rrb.replace("<Abrufdatum>2026-12-22</Abrufdatum>", ""), "Abrufdatum");
        probeRoleKey(duplicate(rrb, "Gliederungselement"), "Gliederungselement");
        probeRoleKey(duplicate(rrb, "Fundstelle"), "Fundstelle");
        probeRoleKey(rrb.replace("Ersatzzeichen", "WenigText"), "Seitenhinweis");
        check(duplicate(rrb, "Informationsobjekt"), "unique");
        check(duplicate(law, "Erlass"), "unique");
        check(rrb.replaceFirst("<SeiteVon>1</SeiteVon>", ""), "Textabschnitt");
        check(rrb.replace("<SeiteVon>1</SeiteVon>", "<SeiteVon>2</SeiteVon>"), "Fundstelle");
        check(rrb.replace("<Beginn>7</Beginn>", "<Beginn>15</Beginn>"), "Fundstelle");
        check(rrb.replace("<Beginn>0</Beginn>", "<Beginn>29</Beginn>"), "Seitenbereich");
        check(duplicate(register, "Federfuehrungskuerzel"), "unique");
        check(register.replace("<Normart>Paragraph</Normart>", ""), "Normart");
        check(register.replace("</GueltigAb>", "</GueltigAb><GueltigBisExklusiv>2019-01-01</GueltigBisExklusiv>"), "Kuerzelregel");
        citations(rrb);
        links(rrb);
        System.out.printf("Model checks passed: %d accepted, %d rejected as expected.%n", accepted, rejected);
    }

    private void citations(String rrb) throws IOException {
        String norm = "<Art>Norm</Art><Normart>Paragraph</Normart><Normnummer>18</Normnummer>";
        String law = "<Art>Erlass</Art><Sammlung>BGS</Sammlung><Erlassnummer>999.99</Erlassnummer>";
        String decision = "<Art>Entscheid</Art><ZitierteEntscheidart>RRB</ZitierteEntscheidart>"
                + "<Geschaeftsnummer>2020/42</Geschaeftsnummer>";
        String published = "<Art>PublizierterEntscheid</Art>";
        String bge = published + "<Entscheidsammlung>BGE</Entscheidsammlung><Band>140</Band>"
                + "<Abteilung>II</Abteilung><Publikationsseite>1</Publikationsseite>";
        String sog = published + "<Entscheidsammlung>SOG</Entscheidsammlung>"
                + "<Publikationsjahr>2024</Publikationsjahr><Publikationsnummer>2</Publikationsnummer>";
        String section = "<Art>Gliederungsstelle</Art><Gliederungsnummer>3.2</Gliederungsnummer>"
                + "<Dokumentbezug>EigenesDokument</Dokumentbezug>";
        String year = "<Fassungshinweis>Jahresangabe</Fassungshinweis>";
        String day = "<Fassungshinweis>Stichtag</Fassungshinweis>";
        String range = "<NormnummerBis>20</NormnummerBis>";
        String suffix = "<Folge>EineFolgende</Folge>";
        String template = rrb.substring(0, rrb.indexOf("<Art>Norm")) + "@citation"
                + rrb.substring(rrb.indexOf("<Zitatstelle "));
        for (String fields : List.of(norm + range, norm + suffix, law, decision, bge, sog, section,
                norm + year + "<ZitiertesJahr>2020</ZitiertesJahr>",
                law + day + "<ZitierterStand>2024-01-01</ZitierterStand>")) {
            check(template.replace("@citation", fields));
        }
        for (String fields : List.of(norm + range + suffix, norm + year, law + day,
                norm.replace("<Normnummer>18</Normnummer>", ""),
                law.replace("<Sammlung>BGS</Sammlung>", ""), law + "<DefiniertesKuerzel>TGX</DefiniertesKuerzel>",
                decision.replace("<ZitierteEntscheidart>RRB</ZitierteEntscheidart>", ""),
                bge.replace("<Abteilung>II</Abteilung>", ""), sog.replace("<Publikationsjahr>2024</Publikationsjahr>", ""),
                section.replace("<Dokumentbezug>EigenesDokument</Dokumentbezug>", ""))) {
            check(template.replace("@citation", fields), "Verweis");
        }
        String defined = template.replace("@citation", law + "<DefiniertesKuerzel>TGX</DefiniertesKuerzel>")
                .replace("</Verweis>", ref("Definitionsstelle", 416) + "</Verweis>");
        check(defined);
        check(defined.replace("<DefiniertesKuerzel>TGX</DefiniertesKuerzel>", ""), "Verweis");

        String paired = template.replace("</Verweis>", "@role</Verweis>")
                .replace("</Citations>", element("Verweis", 422, "@other" + ref("Zitatstelle", 416)) + "</Citations>");
        String withLaw = paired.replace("@citation", norm).replace("@role", ref("Erlassangabe", 422));
        check(withLaw.replace("@other", law));
        check(withLaw.replace("@other", decision), "Verweis");
        String withDecision = paired.replace("@citation", section.replace("EigenesDokument", "AnderesDokument"))
                .replace("@role", ref("Bezugsentscheid", 422));
        check(withDecision.replace("@other", decision));
        check(withDecision.replace("@other", law), "Verweis");

        String part = element("Normteil", 420, "<Position>1</Position><Art>Absatz</Art><Nummer>2</Nummer>"
                + ref("Normverweis", 415));
        String withPart = template.replace("</Citations>", part + "</Citations>");
        check(withPart.replace("@citation", norm));
        check(withPart.replace("@citation", law), "Normteil");
        probeRoleKey(duplicate(withPart.replace("@citation", norm), "Normteil"), "Normteil");
    }

    private void links(String rrb) throws IOException {
        String start = rrb.replace("</ili:datasection>", "<Links ili:bid=\"" + PREFIX + "100\">@links</Links></ili:datasection>");
        String target = element("Verweisziel", 421, "<Zuordnungsregel>TEST</Zuordnungsregel>"
                + ref("AufloesungRef", 420) + ref("ReferenziertesObjekt", 401));
        for (String status : List.of("Aufgeloest", "TeilweiseAufgeloest", "Offen", "KeinTreffer", "Mehrdeutig")) {
            boolean resolved = status.equals("Aufgeloest");
            boolean hasTarget = resolved || status.equals("TeilweiseAufgeloest");
            String result = element("Aufloesung", 420, "<Status>" + status + "</Status>"
                    + (resolved ? "" : "<Grund>TEST</Grund>") + ref("Ausgangsverweis", 415));
            String valid = start.replace("@links", result + (hasTarget ? target : ""));
            check(valid);
            check(start.replace("@links", result + (hasTarget ? "" : target)), "Aufloesung");
            check(resolved ? valid.replace("</Status>", "</Status><Grund>TEST</Grund>")
                    : valid.replace("<Grund>TEST</Grund>", ""), "Aufloesung");
            if (resolved) {
                check(valid.replace("</Verweisziel>", ref("ReferenzierteFassung", 402) + "</Verweisziel>"), "Verweisziel");
                check(valid.replace("</Verweisziel>", ref("ReferenziertesElement", 408) + "</Verweisziel>"), "Verweisziel");
            }
        }
    }

    private static String fixture(String name) throws IOException {
        return Files.readString(Path.of("gretl/testdata", name + ".xtf"));
    }

    private static String ref(String role, int id) {
        return "<" + role + " ili:ref=\"" + PREFIX + id + "\"/>";
    }

    private static String element(String name, int id, String content) {
        return "<" + name + " ili:tid=\"" + PREFIX + id + "\">" + content + "</" + name + ">";
    }

    private static String duplicate(String xml, String name) {
        int start = xml.indexOf("<" + name + " ili:tid=");
        int end = xml.indexOf("</" + name + ">", start) + name.length() + 3;
        String copy = xml.substring(start, end).replaceFirst(PREFIX + "[0-9]{3}", PREFIX + "999");
        return xml.substring(0, end) + copy + xml.substring(end);
    }

    // Diagnostic only. SQL must independently reject all four in checks/duplicates.sql.
    private void probeRoleKey(String xml, String table) throws IOException {
        boolean valid = validate(xml);
        if (!valid && !hasError("unique")) throw new AssertionError(table + ": " + errors);
        System.out.println("Role key " + table + ": duplicate " + (valid ? "accepted" : "rejected") + " by validator");
    }

    private boolean hasError(String expected) {
        return errors.stream().anyMatch(message -> message.toLowerCase().contains(expected.toLowerCase()));
    }

    private void check(String xml, String... expected) throws IOException {
        boolean valid = validate(xml);
        if (expected.length == 0 && valid) {
            accepted++;
        } else if (expected.length == 1 && !valid && hasError(expected[0])) {
            rejected++;
        } else {
            throw new AssertionError("Case " + (accepted + rejected + 1) + " expected "
                    + (expected.length == 0 ? "valid" : expected[0]) + ", errors " + errors);
        }
    }

    private boolean validate(String xml) throws IOException {
        Path file = Files.createTempFile("m1-", ".xtf");
        try {
            Files.writeString(file, xml);
            var settings = new Settings();
            settings.setValue(Validator.SETTING_ILIDIRS, Path.of("model").toAbsolutePath().toString());
            settings.setValue(Validator.SETTING_ALL_OBJECTS_ACCESSIBLE, Validator.TRUE);
            settings.setValue(Validator.SETTING_DISABLE_STD_LOGGER, Validator.TRUE);
            errors.clear();
            return Validator.runValidation(file.toString(), settings);
        } finally {
            Files.deleteIfExists(file);
        }
    }
}
