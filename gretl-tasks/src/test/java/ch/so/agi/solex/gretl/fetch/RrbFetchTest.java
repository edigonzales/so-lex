package ch.so.agi.solex.gretl.fetch;

import ch.so.agi.solex.rrb.RrbImporter;
import ch.so.agi.solex.rrb.RrbInput;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class RrbFetchTest {
    @TempDir Path root;
    private static final LocalDate DATE = LocalDate.parse("2024-03-26");
    private static final String NUMBER = "2024/460";
    private static final String PAGE = """
            <table class="detailview">
            <tr><td>Beschluss-Nr.</td><td>2024/460</td></tr>
            <tr><td>Sitzungsdatum</td><td>26.03.2024</td></tr>
            <tr><td>Traktandentitel</td><td>Plan, &quot;Änderung&quot;</td></tr>
            <tr><td>Federführung</td><td>Staatskanzlei</td></tr>
            <tr><td>Dokumente</td><td>
            <a class="rrb_download" href="/beschlussnummer/2024_460/download/aa/?fn=change">RRB-Beilage 1</a>
            <a class="rrb_download" href="/beschlussnummer/2024_460/download/bb/">RRB</a>
            <a class="rrb_download" href="/beschlussnummer/2024_460/download/cc/">Medienmitteilung</a>
            </td></tr></table>
            """;
    private static final String PDF = "%PDF-1.4\ntest\n%%EOF";
    private final List<String> warnings = new ArrayList<>();

    private RrbPortal portal(String html, String attachment) {
        return new RrbPortal(url -> (url.endsWith("aa/") ? attachment :
                url.contains("/download/") ? PDF : html).getBytes(UTF_8));
    }

    private RrbFetch.Result run(String output, RrbPortal portal, boolean force) throws Exception {
        var request = new RrbFetch.Request(root.resolve("inventory"), root.resolve("archive"), root.resolve(output),
                List.of(NUMBER), null, null, force, portal == null);
        return RrbFetch.run(request, portal, DATE, () -> {}, warnings::add);
    }

    private RrbInput baseline() throws Exception {
        Files.createFile(root.resolve("inventory"));
        var result = run("initial", portal(PAGE, PDF), false);
        assertEquals(1, result.written());
        var input = new RrbImporter(root.resolve("archive")).checkInputs(result.output()).getFirst();
        assertEquals(List.of("Metadaten", "Haupttext", "Einzelanhang", "Sonstiges"),
                input.documents().stream().map(d -> d.role().name()).toList());
        try (var csv = new CSVPrinter(Files.newBufferedWriter(root.resolve("inventory")), CSVFormat.RFC4180)) {
            csv.printRecord("date","department","format","label","number","retrieved","role","sha256","title","url");
            for (var d : input.documents().reversed())
                csv.printRecord(input.date(),input.department(),d.format(),d.label(),NUMBER,"2024-03-27",
                        d.role(),d.sha256(),input.title(),d.url());
        }
        return input;
    }

    @Test void semanticComparisonIgnoresHtmlAndRetrievalButChecksAllDocuments() throws Exception {
        baseline();
        assertEquals(0, run("same", portal("<!--layout-->" + PAGE, PDF), false).written());
        assertEquals(1, run("forced", portal(PAGE, PDF), true).written());
        assertEquals(1, run("department", portal(PAGE.replace("Staatskanzlei", "BJD"), PDF), false).written());
        assertEquals(1, run("label", portal(PAGE.replace("Beilage 1", "Beilage 2"), PDF), false).written());
        assertEquals(1, run("pdf", portal(PAGE, PDF.replace("test","other")), false).written());
        assertEquals(1, run("removed", portal(PAGE.replaceAll(".*Medienmitteilung.*", ""), PDF), false).written());
    }

    @Test void offlineOnlyUsesInventoryAndVerifiedOriginals() throws Exception {
        var initial = baseline();
        assertEquals(0, run("verify", null, false).written());
        var result = run("offline", null, true);
        var saved = new ObjectMapper().readValue(result.output().resolve(initial.dataset()+".json").toFile(), RrbInput.class);
        assertEquals(RrbInventory.read(root.resolve("inventory")).get(NUMBER), saved);
        var hash = saved.documents().getFirst().sha256();
        Files.writeString(root.resolve("archive").resolve(hash.substring(0,2)).resolve(hash+".bin"), "bad");
        assertThrows(IOException.class, () -> run("damaged", null, false));
        assertThrows(IOException.class, () -> run("damaged", null, true));
        assertFalse(Files.exists(root.resolve("damaged")));
    }

    @Test void explicitlyPrivateDecisionIsSkippedButMissingOrAmbiguousPublicPdfFails() throws Exception {
        Files.createFile(root.resolve("inventory"));
        var restricted = PAGE.replaceAll("(?s)<a class=.*</a>", "nicht öffentlich");
        var result = run("private", portal(restricted, PDF), false);
        assertEquals(1, result.restricted());
        assertEquals(0, result.written());
        for (var html : List.of(PAGE.replace(">RRB<", ">Other<"), PAGE.replace("Medienmitteilung","RRB"),
                PAGE.replace("2024/460","2024/461"),PAGE.replace("2024_460","2024_999")))
            assertThrows(IOException.class, () -> run("fail", portal(html, PDF), false));
        assertThrows(IOException.class, () -> run("fail", portal(PAGE, "not PDF"), false));
        assertFalse(Files.exists(root.resolve("fail")));
    }

    private static String page(int position, String number, String title) {
        return "<span class='result-range'>Zeige Ergebnisse "+position+" bis "+position+" von 2.</span>"
                + "<div id='tx-solr-results'><table><tr><td>26.03.2024</td><td><a href='/beschlussnummer/2024_"
                + number + "/'>2024/" + number + "</a></td><td>RRB</td><td>BJD</td><td>"+title+"</td></tr></table></div>";
    }

    @Test void dateSelectionChecksPaginationAndDoesNotPublishAPartialRun() throws Exception {
        Files.createFile(root.resolve("inventory"));
        var request = new RrbFetch.Request(root.resolve("inventory"), root.resolve("archive"), root.resolve("out"),
                List.of(), DATE, DATE, false, false);
        var api = new RrbPortal(url -> {
            if (url.contains("dateRange")) {
                assertTrue(url.contains("202403260000-202403260000"));
                return (url.endsWith("=1") ? page(1,"460","Plan") : page(2,"461","Public")).getBytes(UTF_8);
            }
            if (url.contains("2024_461")) throw new IOException("Missing second decision");
            return (url.contains("download") ? PDF : PAGE).getBytes(UTF_8);
        });
        assertThrows(IOException.class, () -> RrbFetch.run(request, api, DATE, () -> {}, warnings::add));
        assertEquals(1, warnings.size());
        assertFalse(Files.exists(request.output()));
        var repeated = new RrbPortal(url -> page(1,"460","Plan").getBytes(UTF_8));
        assertThrows(IOException.class, () -> repeated.search(DATE, DATE));
        var secondPrivate = new RrbPortal(url -> (url.endsWith("=1") ? page(1,"460","Plan")
                : page(2,"461","nicht öffentlich")).getBytes(UTF_8));
        assertTrue(secondPrivate.search(DATE,DATE).getLast().restricted());
    }

    @Test void rejectsConflictingSelectionAndMalformedInventory() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> new RrbFetch.Request(root,root,root,
                List.of(NUMBER), DATE,DATE,false,false));
        assertThrows(IllegalArgumentException.class, () -> new RrbFetch.Request(root,root,root,
                List.of(), DATE,DATE.minusDays(1),false,false));
        assertThrows(IOException.class, () -> run("missing", null, false));
        Files.writeString(root.resolve("inventory"),"wrong,header\n");
        assertThrows(IOException.class, () -> run("invalid", null, false));
    }
}
