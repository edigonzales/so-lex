package ch.so.agi.solex.bgs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.*;
import java.util.regex.Pattern;

import ch.so.agi.solex.bgs.BgsInput.Document;
import static ch.so.agi.solex.bgs.Transfer.*;

/** A single law, including the complete set of versions advertised by LexWork. */
record LexWork(String number, JsonNode law, LocalDate end, List<Version> versions) {
    private static final ObjectMapper JSON = new ObjectMapper();
    record Annex(JsonNode node, String number, Document file) {}
    record Version(String id, Period period, JsonNode selected, Document json, Document pdf, List<Annex> annexes) {}

    private static String value(JsonNode node, String field) {
        var text = node.path(field).asText("");
        require(!text.isBlank(), "Missing " + field);
        return text;
    }

    private static String id(JsonNode version) {
        String id = value(version, "id");
        require(id.matches("[0-9]+"), "Invalid version ID " + id);
        return id;
    }

    private static Period period(JsonNode node) {
        var p = Period.parse(value(node, "version_dates_str"));
        require(p.error().isEmpty(), p.error() + " " + id(node));
        return p;
    }

    private static Document pdf(Map<String,Document> files, String url) {
        var file = files.remove(url);
        require(file != null, "Missing or reused PDF " + url);
        return file;
    }

    private static List<Annex> annexes(BgsImporter importer, JsonNode selected, Map<String,Document> files) throws IOException {
        var nodes = selected.at("/json_content/document/annex_documents/children");
        var list = selected.path("annex_documents");
        require(nodes.size() == list.size(), "Inconsistent annex list");
        var used = new HashSet<String>();
        var result = new ArrayList<Annex>();
        for (var item : list) {
            String number = value(item, "number");
            String uid = "an-" + number.replaceAll("[. ()]", "‐");
            var matches = new ArrayList<JsonNode>();
            for (var node : nodes) if (uid.equals(node.path("uid").asText())) matches.add(node);
            require(matches.size() == 1 && used.add(uid), "Ambiguous annex " + number);
            var target = matches.getFirst();
            var link = org.jsoup.Jsoup.parse(target.at("/html_content/de").asText()).selectFirst("a");
            boolean removed = item.path("abrogated").asBoolean();
            require(link != null && link.hasClass("abrogated") == removed, "Invalid annex " + number);
            var url = link.attr("href");
            if (!removed) require(url.endsWith("/annex_document_dictionaries/" + id(item)), "Wrong annex " + number);
            Document file = removed ? null : pdf(files, url);
            if (!removed) importer.verifySize(file, item.path("pdf_size").asLong());
            result.add(new Annex(target, number, file));
        }
        return result;
    }

    static LexWork load(BgsImporter importer, BgsInput input) throws IOException {
        var files = new TreeMap<String,Document>();
        var laws = new TreeMap<String,JsonNode>();
        var sources = new HashMap<String,Document>();
        JsonNode main = null;
        for (var doc : input.documents()) {
            if ("application/pdf".equals(doc.format())) {
                files.put(doc.url(), doc);
                continue;
            }
            var law = JSON.readTree(importer.read(doc)).path("text_of_law");
            require(input.number().equals(value(law, "systematic_number")), "Foreign law " + doc.url());
            String id = id(law.path("selected_version"));
            require(laws.put(id, law) == null, "Duplicate version " + id);
            sources.put(id, doc);
            if (id.equals(id(law.path("current_version")))) {
                require(main == null, "Conflicting current versions");
                main = law;
            }
        }
        require(main != null, "Missing current version");
        String currentId = id(main.path("current_version"));
        LocalDate repeal = repeal(main);
        value(main, "title");
        require(!main.path("date_of_decision_multiple").asBoolean(), "Multiple enactment decisions");
        LocalDate.parse(value(main, "date_of_decision"));
        var enacted = LocalDate.parse(value(main, "enactment"));
        require(repeal == null || enacted.isBefore(repeal), "Invalid repeal date");
        var expected = catalogue(main);
        require(expected.keySet().equals(laws.keySet()), "Expected versions " + expected.keySet() + ", found " + laws.keySet());

        var versions = new ArrayList<Version>();
        for (var entry : laws.entrySet()) {
            String id = entry.getKey();
            var law = entry.getValue();
            var selected = law.path("selected_version");
            require(currentId.equals(id(law.path("current_version"))), "Conflicting current ID " + id);
            require(expected.equals(catalogue(law)), "Inconsistent version catalogue " + id);
            require(expected.get(id).equals(period(selected)), "Conflicting dates " + id);
            value(selected, "title");
            var content = selected.path("json_content");
            require(content.isNull() || content.at("/document/content/children").isArray(),
                    "Invalid json_content " + id);
            var address = value(selected, "pdf_link_tol");
            require(address.endsWith("/versions/" + id + "/pdf_file"), "Wrong PDF " + id);
            var file = pdf(files, address);
            importer.verifySize(file, selected.path("pdf_link_tol_size").asLong());
            versions.add(new Version(id, period(selected), selected, sources.get(id), file,
                    annexes(importer, selected, files)));
        }
        require(files.isEmpty(), "Unassigned PDFs " + files.keySet());
        versions.sort(Comparator.comparing(v -> v.period.from()));
        for (int i = 1; i < versions.size(); i++) {
            var prev = versions.get(i-1);
            var next = versions.get(i);
            require(prev.period.until() != null && !prev.period.until().isAfter(next.period.from()),
                    "Overlapping or missing end " + prev.id);
        }
        require(Objects.equals(repeal, versions.getLast().period.until()), "Inconsistent final end date");
        return new LexWork(input.number(), main, repeal, versions);
    }

    private static Map<String,Period> catalogue(JsonNode law) {
        var map = new HashMap<String,Period>();
        var current = law.path("current_version");
        map.put(id(current), period(current));
        for (String field : List.of("old_versions", "future_versions")) {
            require(law.path(field).isArray(), "Missing " + field);
            for (var node : law.path(field))
                require(map.put(id(node), period(node)) == null, "Duplicate catalogue ID " + id(node));
        }
        return map;
    }
    static LocalDate repeal(JsonNode law) {
        if (!law.path("abrogated").asBoolean() && !law.path("abrogated_scheduled").asBoolean()) return null;
        String field=law.path("abrogated").asBoolean()?"abrogated_dates_str":"abrogated_scheduled_date_str";
        var match=Pattern.compile("per (\\d{2}\\.\\d{2}\\.\\d{4})").matcher(law.path(field).asText());
        require(match.find(),"Unknown repeal date "+law.path("number"));
        return LocalDate.parse(match.group(1),DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(ResolverStyle.STRICT));
    }

    private static Row document(Transfer data, Row edition, Document file, String role, String origin) {
        return data.add(CORE+"Quelldokument", edition.id()+"/"+file.url()+"/"+file.sha256())
                .field("Adresse", file.url()).field("Format", file.format()).field("Rolle", role)
                .field("Sprache", "de").field("Abrufdatum", file.retrieved()).field("SHA256", file.sha256())
                .field("ETag", file.etag()).field("Gliederungsherkunft", origin).ref("Dokumentfassung", edition);
    }

    Transfer map(BgsImporter importer) throws IOException {
        var data = new Transfer();
        String key = "SO:BGS:" + number;
        var object = data.add(CORE+"Informationsobjekt", key).field("Schluessel", key).field("Titel", value(law, "title"));
        data.add(LAW+"Erlass", key).ref("Stamm", object).field("Sammlung", "BGS").field("Nummer", number)
                .field("Inkrafttreten", value(law, "enactment")).field("AufgehobenAb", end)
                .field("Erlassdatum", value(law, "date_of_decision"))
                .field("Kurzbezeichnung", law.path("abbreviation").asText(null));
        for (var v : versions) {
            var edition = data.add(CORE+"Fassung", object.id()+"/"+v.id).field("Versionskennung","LexWork:"+v.id)
                    .field("Titel", value(v.selected,"title")).field("Kurzbezeichnung", v.selected.path("abbreviation").asText(null))
                    .field("GueltigAb", v.period.from()).field("GueltigBisExklusiv", v.period.until()).ref("Objekt", object);
            if (v.selected.hasNonNull("json_content")) {
                var source = document(data, edition, v.json, "Haupttext", "Amtlich");
                document(data, edition, v.pdf, "Druckausgabe", null);
                var tree = new Tree(data, source);
                tree.load(v.selected.get("json_content"));
                for (var a : v.annexes) {
                    var element = tree.annex(a.node, a.number, a.file == null);
                    if (a.file != null) {
                        var file = document(data, edition, a.file, "Einzelanhang", null);
                        element.ref("Anhangdatei", file);
                    }
                }
            } else {
                document(data, edition, v.json, "Metadaten", null);
                var source = document(data, edition, v.pdf, "Haupttext", "Rekonstruiert");
                PdfTree.load(data, source, NativePdf.extract(importer.read(v.pdf)));
            }
        }
        return data;
    }
}
