package ch.so.agi.solex.gretl.fetch;

import ch.so.agi.solex.bgs.BgsInput;
import ch.so.agi.solex.bgs.BgsInput.Document;
import ch.so.agi.solex.gretl.archive.SourceArchive;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.*;

final class BgsPortal {
    private static final String API = "https://bgs.so.ch/api/";
    private static final String LAWS = API + "de/texts_of_law/";
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final PortalHttp http;

    BgsPortal(PortalHttp http) { this.http = http; }

    static String lawUrl(String number) { return LAWS + number + "/"; }

    Set<String> index() throws IOException, InterruptedException {
        var data = JSON.readTree(http.get(LAWS + "lightweight_index?show_abrogated=true", null).body());
        if (!data.isObject()) throw new IOException("Invalid LexWork index");
        Set<String> numbers = new TreeSet<>();
        for (var group : data) {
            if (!group.isArray()) throw new IOException("Invalid LexWork index group");
            for (var row : group) {
                String number = row.path("systematic_number").asText("");
                new BgsInput(number, List.of()).dataset();
                if (!numbers.add(number)) throw new IOException("Duplicate BGS number " + number);
            }
        }
        if (numbers.isEmpty()) throw new IOException("Empty LexWork index");
        return numbers;
    }

    private static String id(JsonNode node) throws IOException {
        String id = node.path("id").asText("");
        if (!id.matches("[0-9]+")) throw new IOException("Missing or invalid LexWork ID");
        return id;
    }

    private static Set<String> versions(JsonNode law) throws IOException {
        var ids = new LinkedHashSet<String>();
        ids.add(id(law.path("current_version")));
        for (String key : List.of("old_versions", "future_versions")) {
            if (!law.path(key).isArray()) throw new IOException("Missing " + key);
            for (var entry : law.path(key))
                if (!ids.add(id(entry))) throw new IOException("Duplicate version " + id(entry));
        }
        return ids;
    }

    BgsInput fetch(String number, BgsInput previous, SourceArchive archive, LocalDate today)
            throws IOException, InterruptedException {
        var known = new HashMap<String,Document>();
        if (previous != null) for (var doc : previous.documents()) known.put(doc.url(), doc);
        var docs = new LinkedHashMap<String,Document>();
        var base = lawUrl(number);
        var main = get(base + "show_as_json", known, docs, archive, today);
        String current = id(main.path("current_version"));
        var ids = versions(main);
        if (previous != null) {
            var lost = BgsInventory.versions(previous);
            lost.removeAll(ids);
            if (!lost.isEmpty()) throw new IOException("BGS " + number + " lost versions " + lost);
        }
        for (String version : ids) {
            var law = version.equals(current) ? main :
                    get(base + "versions/" + version + "/show_as_json", known, docs, archive, today);
            var selected = law.path("selected_version");
            if (!number.equals(law.path("systematic_number").asText()) || !version.equals(id(selected))
                    || !current.equals(id(law.path("current_version"))) || !ids.equals(versions(law)))
                throw new IOException("Inconsistent LexWork catalogue: " + number + "/" + version);
            String pdf = API + "de/versions/" + version + "/pdf_file";
            if (!pdf.equals(selected.path("pdf_link_tol").asText()))
                throw new IOException("Missing or unexpected PDF for " + number + "/" + version);
            get(pdf, known, docs, archive, today);
            var annexes = selected.path("annex_documents");
            if (!annexes.isNull() && !annexes.isMissingNode() && !annexes.isArray())
                throw new IOException("Invalid annex list for " + number + "/" + version);
            for (var annex : annexes) {
                if (!annex.path("abrogated").asBoolean())
                    get(API + "annex_document_dictionaries/" + id(annex), known, docs, archive, today);
            }
        }
        return new BgsInput(number, List.copyOf(docs.values()));
    }

    // Return the law for a JSON response. PDF bodies are archived but never parsed here.
    private JsonNode get(String url, Map<String,Document> known, Map<String,Document> docs,
                         SourceArchive archive, LocalDate today) throws IOException, InterruptedException {
        if (docs.containsKey(url)) throw new IOException("Duplicate source " + url);
        boolean json = url.endsWith("/show_as_json");
        var old = known.get(url);
        String tag = old != null && old.etag() != null && archive.verify(old.sha256()) ? old.etag() : null;
        var response = http.get(url, tag);
        byte[] bytes;
        if (response.status() == 304 && tag != null) {
            docs.put(url, old);
            if (!json) return null;
            bytes = archive.read(old.sha256());
        } else {
            if (response.status() != 200) throw new IOException("HTTP " + response.status() + ": " + url);
            bytes = response.body();
            if (!json && (bytes.length < 5 || bytes[0] != '%' || bytes[1] != 'P' || bytes[2] != 'D'
                    || bytes[3] != 'F' || bytes[4] != '-')) throw new IOException("Expected PDF: " + url);
            var hash = archive.store(new ByteArrayInputStream(bytes));
            docs.put(url, new Document(url, json ? "application/json" : "application/pdf",
                    today.toString(), hash, response.etag()));
        }
        return json ? JSON.readTree(bytes).path("text_of_law") : null;
    }
}
