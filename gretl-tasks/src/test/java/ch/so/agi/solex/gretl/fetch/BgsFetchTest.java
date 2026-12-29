package ch.so.agi.solex.gretl.fetch;

import ch.so.agi.solex.bgs.BgsInput;
import ch.so.agi.solex.gretl.archive.SourceArchive;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class BgsFetchTest {
    @TempDir Path root;
    private static final String API = "https://bgs.so.ch/api/de/";
    private static final String LAW = API + "texts_of_law/711.1/";
    private static final String PDF = API + "versions/1/pdf_file";
    private static final String TAG = "W/\"abc\"";
    private final List<String> requests = new ArrayList<>();
    private String index = "711.1";
    private String previous = "1";
    private boolean conditional;
    private boolean correction;

    private PortalHttp.Response get(String url, String etag) {
        requests.add(url);
        String body;
        if (url.endsWith("?show_abrogated=true")) {
            body = "{\"a\":[{\"systematic_number\":\"" + index + "\"}]}";
        } else if (conditional && etag != null && !(correction && url.equals(PDF))) {
            assertEquals(TAG, etag);
            return new PortalHttp.Response(304, new byte[0], null);
        } else if (url.endsWith("show_as_json")) {
            String id = url.contains("/versions/") ? previous : "2";
            body = """
                    {"text_of_law":{"systematic_number":"711.1","current_version":{"id":2},
                    "old_versions":[{"id":%s}],"future_versions":[],
                    "selected_version":{"id":%s,"annex_documents":[],
                    "pdf_link_tol":"https://bgs.so.ch/api/de/versions/%s/pdf_file"}}}
                    """.formatted(previous, id, id);
        } else {
            body = "%PDF-1.4\n" + (correction && url.equals(PDF) ? "changed" : url) + "\n%%EOF";
        }
        return new PortalHttp.Response(200, body.getBytes(UTF_8), TAG);
    }

    private BgsFetch.Result run(String out, boolean force, boolean offline) throws Exception {
        var request = new BgsFetch.Request(root.resolve("csv"), root.resolve("archive"), root.resolve(out),
                List.of(), force, offline);
        requests.clear();
        return BgsFetch.run(request, offline ? null : new BgsPortal(this::get), LocalDate.of(2026,1,1), () -> {});
    }

    private BgsInput baseline() throws Exception {
        Files.createFile(root.resolve("csv"));
        assertEquals(1, run("initial", false, false).written());
        var law = read("initial");
        try (var csv = new CSVPrinter(Files.newBufferedWriter(root.resolve("csv")), CSVFormat.RFC4180)) {
            csv.printRecord("etag","format","number","retrieved","sha256","url");
            for (var d : law.documents().reversed())
                csv.printRecord(d.etag(),d.format(),law.number(),"2025-06-01",d.sha256(),d.url());
        }
        return law;
    }

    private BgsInput read(String out) throws IOException {
        return new ObjectMapper().readValue(root.resolve(out + "/bgs-711.1.json").toFile(), BgsInput.class);
    }

    @Test void checksAllUrlsAndDetectsAnIsolatedHistoricalCorrection() throws Exception {
        baseline();
        conditional = true;
        assertEquals(0, run("same",false,false).written());
        assertEquals(5, requests.size());
        assertTrue(requests.contains(LAW + "versions/1/show_as_json"));
        assertEquals(1, run("force",true,false).written());
        assertTrue(read("force").documents().stream().allMatch(d -> d.retrieved().equals("2025-06-01")));
        correction = true;
        assertEquals(1, run("changed",false,false).written());
        assertEquals(4, read("changed").documents().size());
        assertEquals(1, read("changed").documents().stream().filter(d -> d.retrieved().equals("2026-01-01")).count());
    }

    @Test void disappearanceAbortsEvenWhenForcedOrVersionCountUnchanged() throws Exception {
        baseline();
        index = "800.1";
        assertThrows(IOException.class, () -> run("missing",true,false));
        assertFalse(Files.exists(root.resolve("missing")));
        index = "711.1";
        previous = "3";
        assertThrows(IOException.class, () -> run("missingVersion",false,false));
        assertFalse(Files.exists(root.resolve("missingVersion")));
    }

    @Test void offlineAndCorruptOriginal() throws Exception {
        var law = baseline();
        assertEquals(0, run("verify",false,true).written());
        assertEquals(1, run("offline",true,true).written());
        assertTrue(requests.isEmpty());
        var archive = new SourceArchive(root.resolve("archive"));
        var hash = law.documents().stream().filter(d -> d.url().equals(PDF)).findFirst().orElseThrow().sha256();
        Files.writeString(archive.resolve(hash),"broken");
        assertThrows(IOException.class, () -> run("broken",false,true));
        conditional = true;
        assertEquals(0, run("repair",false,false).written());
        assertTrue(archive.verify(hash));
    }

    @Test void noPartialPublicationIfSecondSelectedLawDisappears() throws Exception {
        Files.createFile(root.resolve("csv"));
        var request = new BgsFetch.Request(root.resolve("csv"), root.resolve("archive"), root.resolve("out"),
                List.of("711.1", "999.99"), false, false);
        var portal = new BgsPortal((url, tag) -> {
            if (url.contains("/999.99/")) throw new IOException("HTTP 404");
            return get(url, tag);
        });
        var failure = assertThrows(IOException.class,
                () -> BgsFetch.run(request, portal, LocalDate.now(), () -> {}));
        assertEquals("HTTP 404", failure.getMessage());
        assertEquals(4, requests.size());
        assertFalse(Files.exists(request.output()));
        try (var files = Files.list(root)) {
            assertTrue(files.noneMatch(p -> p.getFileName().toString().startsWith(".solex-fetch")));
        }
    }

    @Test void readsFutureVersionsAndActiveAnnexes() throws Exception {
        Files.createFile(root.resolve("csv"));
        var request = new BgsFetch.Request(root.resolve("csv"), root.resolve("archive"), root.resolve("out"),
                List.of("711.1"), false, false);
        var portal = new BgsPortal((url, tag) -> {
            var response = get(url, tag);
            if (!url.endsWith("show_as_json")) return response;
            String data = new String(response.body(), UTF_8)
                    .replace("\"old_versions\":[{\"id\":1}],\"future_versions\":[]",
                            "\"old_versions\":[],\"future_versions\":[{\"id\":1}]");
            if (url.contains("/versions/"))
                data = data.replace("\"annex_documents\":[]",
                        "\"annex_documents\":[{\"id\":6},{\"id\":9,\"abrogated\":true}]");
            return new PortalHttp.Response(200, data.getBytes(UTF_8), TAG);
        });
        BgsFetch.run(request, portal, LocalDate.now(), () -> {});
        assertEquals(5, read("out").documents().size());
        assertTrue(requests.contains("https://bgs.so.ch/api/annex_document_dictionaries/6"));
        assertFalse(requests.contains("https://bgs.so.ch/api/annex_document_dictionaries/9"));
    }

    @Test void malformedInventoryAndInvalidSelectionFailClosed() throws Exception {
        Files.writeString(root.resolve("csv"), "number,url\n");
        assertThrows(IOException.class, () -> run("broken",false,false));
        assertTrue(requests.isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new BgsFetch.Request(root, root, root,
                List.of("711.1", "711.1"), false, false));
        assertThrows(IllegalArgumentException.class, () -> new BgsFetch.Request(root, root, root,
                List.of("../"), false, false));
    }
}
