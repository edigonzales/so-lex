package ch.so.agi.solex.rrb;

import ch.interlis.iom.IomObject;
import ch.interlis.iom_j.Iom_jObject;
import java.util.*;

import static ch.so.agi.solex.rrb.RrbIds.*;

final class RrbMapping {
    static final String MODEL = "SO_AGI_Legal_20261222";
    final List<IomObject> core = new ArrayList<>();
    final List<IomObject> decisions = new ArrayList<>();
    final List<IomObject> structure = new ArrayList<>();

    final List<IomObject> citations = new ArrayList<>();

    private record Context(IomObject paragraph, SourceText source) {}
    private final Map<Integer, Context> contexts = new HashMap<>();
    private final Map<String, IomObject> passages = new HashMap<>();

    RrbMapping(RrbInput input, RrbText text) {
        this(input, text, null);
    }

    RrbMapping(RrbInput input, RrbText text, GerInput ger) {
        String key = ger == null ? "RRB:" + input.number() : "GER:" + ger.publication();
        var object = add(core, "Core.Informationsobjekt", key);
        object.setattrvalue("Schluessel", key);
        object.setattrvalue("Titel", input.title());

        var pdf = input.documents().stream().filter(d -> d.role() == RrbInput.Role.Haupttext)
                .findFirst().orElseThrow();
        String editionKey = key + "/" + pdf.sha256();
        var edition = add(core, "Core.Fassung", editionKey);
        edition.setattrvalue("Titel", input.title());
        ref(edition, "Objekt", object);
        for (var doc : input.documents()) {
            String documentKey = switch (doc.role()) {
                case Haupttext -> editionKey;
                case Metadaten -> editionKey + "/Metadaten/" + doc.sha256();
                case Einzelanhang, Sonstiges -> editionKey + "/" + doc.role() + "/" + doc.sha256() + "/" + doc.url();
            };
            var source = add(core, "Core.Quelldokument", documentKey);
            source.setattrvalue("Adresse", doc.url());
            source.setattrvalue("Format", doc.format());
            source.setattrvalue("Rolle", doc.role().name());
            if (doc == pdf) source.setattrvalue("Gliederungsherkunft", "Rekonstruiert");
            optional(source, "Bezeichnung", doc.label());
            source.setattrvalue("Sprache", "de");
            source.setattrvalue("Abrufdatum", doc.retrieved());
            source.setattrvalue("SHA256", doc.sha256());
            ref(source, "Dokumentfassung", edition);
            if (doc == pdf) mapStructure(source, editionKey, input.title(), text);
        }

        var decision = add(decisions, "Decisions.Entscheid", key);
        decision.setattrvalue("Art", ger == null ? "RRB" : ger.type());
        optional(decision, "Geschaeftsnummer", input.number());
        optional(decision, "Entscheiddatum", input.date());
        decision.setattrvalue("Instanz", ger == null ? "Regierungsrat" : ger.authority());
        if (ger != null) {
            decision.setattrvalue("Entscheidsammlung", "GER");
            decision.setattrvalue("Publikationsjahr", ger.publication().split("/")[1]);
            decision.setattrvalue("Publikationsnummer", ger.publication().split("/")[0]);
        }
        optional(decision, "Federfuehrung", input.department());
        ref(decision, "Entscheidstamm", object);
        mapCitations(text, ger);
    }

    private void mapStructure(IomObject pdf, String editionKey, String title, RrbText text) {
        for (var notice : text.pageNotices()) {
            String key = pdf.getobjectoid() + "/" + notice.page() + "/" + notice.kind();
            var hint = add(structure, "Structure.Seitenhinweis", key);
            hint.setattrvalue("Seite", Integer.toString(notice.page()));
            hint.setattrvalue("Art", notice.kind().name());
            ref(hint, "Quelle", pdf);
        }
        var root = add(structure, "Structure.Gliederungselement", editionKey);
        root.setattrvalue("Art", "Dokument");
        root.setattrvalue("Titel", title);
        root.setattrvalue("Pfad", "1");
        root.setattrvalue("Position", "1");
        ref(root, "Quelle", pdf);
        var elements = new HashMap<Integer, IomObject>();
        var positions = new HashMap<Integer, Integer>();
        var occurrences = new HashMap<String, Integer>();
        elements.put(null, root);
        IomObject leadElement = null;
        int leadCount = 0;
        for (var section : text.sections()) {
            boolean lead = section.type().equals("lead");
            if (!lead || leadElement == null) {
                var parent = Objects.requireNonNull(elements.get(section.parentPosition()), "Missing parent");
                int position = positions.merge(section.parentPosition(), 1, Integer::sum);
                String label = section.number() != null ? section.number() : sha256(Objects.toString(section.title(), ""));
                String anchor = parent.getobjectoid() + "/" + section.type() + "/" + label;
                String key = anchor + "/" + occurrences.merge(anchor, 1, Integer::sum);
                var element = add(structure, "Structure.Gliederungselement", key);
                element.setattrvalue("Art", kind(section, parent.getattrvalue("Art")));
                optional(element, "Nummer", section.number());
                optional(element, "Titel", section.title());
                element.setattrvalue("Pfad", parent.getattrvalue("Pfad") + "/" + position);
                element.setattrvalue("Position", Integer.toString(position));
                optional(element, "Abschnittsrolle", section.type().equals("lead") ? "Leitsatz" : role(section.title()));
                ref(element, "Quelle", pdf);
                ref(element, "Elternteil", parent);
                elements.put(section.position(), element);
                // Direct text occupies position 1 before the first child heading.
                positions.put(section.position(), 1);
                if (lead) leadElement = element;
            }
            var element = lead ? leadElement : elements.get(section.position());
            int paragraphPosition = lead ? ++leadCount : 1;
            var source = SourceText.from(section);
            String textKey = element.getobjectoid() + "/" + paragraphPosition + "/" + sha256(section.text()) + "/" + pageRanges(source);
            var paragraph = add(structure, "Structure.Textabschnitt", textKey);
            paragraph.setattrvalue("Position", Integer.toString(paragraphPosition));
            paragraph.setattrvalue("Inhalt", section.text());
            paragraph.setattrvalue("SeiteVon", Integer.toString(section.firstPage()));
            paragraph.setattrvalue("SeiteBis", Integer.toString(section.lastPage()));
            ref(paragraph, "Element", element);
            contexts.put(section.position(), new Context(paragraph, source));
            if (source.pages().size() > 1) {
                for (var page : source.pages()) {
                    String rangeKey = paragraph.getobjectoid() + "/" + page.page() + "/" + page.start() + "/" + page.end();
                    var range = add(structure, "Structure.Seitenbereich", rangeKey);
                    range.setattrvalue("Seite", Integer.toString(page.page()));
                    range.setattrvalue("Beginn", Integer.toString(page.start()));
                    range.setattrvalue("EndeExklusiv", Integer.toString(page.end()));
                    ref(range, "Abschnitt", paragraph);
                }
            }
        }
    }

    private void mapCitations(RrbText text, GerInput ger) {
        Set<String> headings = new HashSet<>();
        for (var section : text.sections()) if (section.number() != null) headings.add(section.number());
        for (var section : text.sections()) {
            int position = section.position();
            var hits = Citations.scan(contexts.get(position).source(), headings, ger);
            var objects = new ArrayList<IomObject>();
            var occurrences = new HashMap<String, Integer>();
            for (var hit : hits) {
                var span = hit.span();
                var evidence = getOrCreateFundstelle(position, span.start(), span.end());
                String anchor = evidence.getobjectoid();
                var object = add(citations, "Citations.Verweis", anchor + "/" + occurrences.merge(anchor, 1, Integer::sum));
                objects.add(object);
                ref(object, "Zitatstelle", evidence);
                if (hit.edition() != null) {
                    object.setattrvalue("Fassungshinweis", hit.edition().hint());
                    optional(object, "ZitiertesJahr", hit.edition().year());
                    optional(object, "ZitierterStand", hit.edition().date());
                }
                switch (hit.target()) {
                    case Citations.Norm n -> mapNorm(object, n);
                    case Citations.Law law -> {
                        object.setattrvalue("Art", "Erlass");
                        object.setattrvalue("Sammlung", law.collection());
                        object.setattrvalue("Erlassnummer", law.number());
                        if (law.alias() != null) {
                            object.setattrvalue("DefiniertesKuerzel", law.alias());
                            var d = law.definition();
                            ref(object, "Definitionsstelle", getOrCreateFundstelle(position, d.start(), d.end()));
                        }
                    }
                    case Citations.Decision d -> {
                        object.setattrvalue("Art", "Entscheid");
                        object.setattrvalue("ZitierteEntscheidart", d.kind());
                        object.setattrvalue("Geschaeftsnummer", d.number());
                        optional(object, "ZitierteInstanz", d.court());
                    }
                    case Citations.Publication p -> {
                        object.setattrvalue("Art", "PublizierterEntscheid");
                        object.setattrvalue("Entscheidsammlung", p.series());
                        optional(object, "Band", p.band());
                        optional(object, "Abteilung", p.division());
                        optional(object, "Publikationsseite", p.page());
                        optional(object, "Publikationsjahr", p.year());
                        optional(object, "Publikationsnummer", p.number());
                    }
                    case Citations.Location loc -> {
                        object.setattrvalue("Art", "Gliederungsstelle");
                        object.setattrvalue("Gliederungsnummer", loc.number().first());
                        optional(object, "GliederungsnummerBis", loc.number().last());
                        optional(object, "Zitierform", loc.form());
                        optional(object, "Folge", loc.follow());
                        boolean own = section.type().equals("lead") && loc.scope().equals("Unklar")
                                && headings.contains(loc.number().first());
                        object.setattrvalue("Dokumentbezug", own ? "EigenesDokument" : loc.scope());
                    }
                }
            }
            // Inline law declarations can follow a group of norms.
            for (int i = 0; i < hits.size(); i++) {
                var hit = hits.get(i);
                if (hit.decision() >= 0) ref(objects.get(i), "Bezugsentscheid", objects.get(hit.decision()));
                if (hit.law() >= 0) ref(objects.get(i), "Erlassangabe", objects.get(hit.law()));
            }
        }
    }

    private void mapNorm(IomObject object, Citations.Norm norm) {
        object.setattrvalue("Art", "Norm");
        object.setattrvalue("Normart", norm.kind());
        object.setattrvalue("Normnummer", norm.number().first());
        optional(object, "NormnummerBis", norm.number().last());
        optional(object, "ZitiertesKuerzel", norm.code());
        optional(object, "Folge", norm.follow());
        int position = 0;
        for (var part : norm.parts()) {
            var child = add(citations, "Citations.Normteil", object.getobjectoid() + "/" + ++position);
            child.setattrvalue("Position", Integer.toString(position));
            child.setattrvalue("Art", part.kind());
            child.setattrvalue("Nummer", part.number().first());
            optional(child, "NummerBis", part.number().last());
            ref(child, "Normverweis", object);
        }
    }

    // Called only for actual evidence. Several citations may share the same original span.
    IomObject getOrCreateFundstelle(int sectionPosition, int start, int end) {
        var context = contexts.get(sectionPosition);
        if (context == null) throw new IllegalArgumentException("Unknown section " + sectionPosition);
        String key = context.paragraph.getobjectoid() + "/" + start + "/" + end;
        return passages.computeIfAbsent(key, id -> {
            var passage = context.source.passage(start, end);
            var evidence = add(structure, "Structure.Fundstelle", id);
            evidence.setattrvalue("Beginn", Integer.toString(start));
            evidence.setattrvalue("EndeExklusiv", Integer.toString(end));
            evidence.setattrvalue("Wortlaut", passage.wording());
            evidence.setattrvalue("SeiteVon", Integer.toString(passage.firstPage()));
            evidence.setattrvalue("SeiteBis", Integer.toString(passage.lastPage()));
            ref(evidence, "Textquelle", context.paragraph);
            return evidence;
        });
    }

    private static IomObject add(List<IomObject> basket, String tag, String key) {
        var object = new Iom_jObject(MODEL + "." + tag, uuid(tag + "/" + key));
        basket.add(object);
        return object;
    }

    private static void optional(IomObject object, String name, String value) {
        if (value != null && !value.isBlank()) object.setattrvalue(name, value);
    }

    private static void ref(IomObject object, String name, IomObject target) {
        var ref = new Iom_jObject("REF", null);
        ref.setobjectrefoid(target.getobjectoid());
        object.addattrobj(name, ref);
    }

    static String role(String title) {
        return switch (title) {
            case "Ausgangslage", "Sachverhalt" -> title;
            case "Feststellungen" -> "Sachverhalt";
            case "Verfügung", "Entscheid", "Dispositiv" -> "Dispositiv";
            case "Würdigung" -> "Wuerdigung";
            case "Vorbringen der Parteien", "Vorbringen der Beschwerdeführer",
                 "Vorbringen der Beschwerdeführerinnen", "Vorbringen des Beschwerdeführers",
                 "Vorbringen der Beschwerdeführerin" -> "Parteivorbringen";
            case "Rechtsgrundlagen", "Rechtsgrundlage" -> "Rechtsgrundlage";
            case "Beschluss" -> "Dispositiv";
            case "Rechtsmittelbelehrung" -> "Rechtsmittel";
            case null, default -> null;
        };
    }

    private static String kind(RrbText.Section e, String parent) {
        return switch (e.type()) {
            case "lead", "section" -> "Abschnitt";
            case "reason" -> "Erwaegung";
            case "preamble" -> "Sonstiges";
            case "numbered_paragraph" -> "Absatz";
            case "subpoint" -> e.number().matches("[a-z]") ? "Buchstabe" : "Ziffer";
            case "heading", "unnumbered_heading" ->
                    "Erwägungen".equals(e.title()) || "Erwaegung".equals(parent)
                            ? "Erwaegung" : "Abschnitt";
            default -> throw new IllegalArgumentException("Unknown section type " + e.type());
        };
    }

}
