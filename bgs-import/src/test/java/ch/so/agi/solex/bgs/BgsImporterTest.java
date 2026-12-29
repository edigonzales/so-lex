package ch.so.agi.solex.bgs;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class BgsImporterTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BASE = "https://example.org/api/de/";
    @TempDir Path dir;

    private BgsInput.Document save(String path, String format, byte[] bytes) throws Exception {
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        var doc = new BgsInput.Document(BASE+path, format, "2026-01-01", hash, null);
        var file = doc.original(dir);
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
        return doc;
    }

    private ObjectNode version(int id) {
        return JSON.createObjectNode().put("id", id).put("version_dates_str", id == 1
                ? "Version in Kraft von: 01.01.2000 bis: 31.12.2009"
                : "Aktuelle Version in Kraft seit: 01.01.2010");
    }

    private List<BgsInput.Document> documents(String title) throws Exception {
        var list = new ArrayList<BgsInput.Document>();
        for (int id : List.of(1, 2)) {
            String path = "versions/"+id+"/pdf_file";
            try (var pdf = new PDDocument(); var bytes = new ByteArrayOutputStream()) {
                pdf.addPage(new PDPage());
                pdf.save(bytes);
                list.add(save(path, "application/pdf", bytes.toByteArray()));
            }
            var raw = JSON.createObjectNode();
            var law = raw.putObject("text_of_law").put("systematic_number","1.2").put("title","Test")
                    .put("date_of_decision","1999-12-01").put("enactment","2000-01-01");
            law.set("current_version", version(2));
            law.putArray("old_versions").add(version(1));
            law.putArray("future_versions");
            var selected = version(id).put("pdf_link_tol", BASE+path).put("title", "Test");
            law.set("selected_version", selected);
            if (id == 1) selected.putNull("json_content");
            else {
                var content = selected.putObject("json_content");
                var document = content.putObject("document");
                document.putObject("header").put("de",title+"<a class='footnote' href='#n1'>[1]</a>");
                document.putObject("content").put("uid","root").putArray("children");
                content.putObject("footnotes").put("de","<li><a class='footnote' id='n1'>[1]</a>Hinweis</li>");
            }
            list.add(save("texts_of_law/1.2/"+(id==1 ? "versions/1/" : "")+"show_as_json",
                    "application/json", JSON.writeValueAsBytes(raw)));
        }
        return list;
    }

    private Path input(List<BgsInput.Document> docs) throws IOException {
        var input = Files.createDirectories(dir.resolve("Eingaben mit Leerzeichen"));
        JSON.writeValue(input.resolve("bgs-1.2.json").toFile(), new BgsInput("1.2", docs));
        return input;
    }

    @Test void importsBothFormatsDeterministicallyAndEmbedsFootnote() throws Exception {
        var importer = new BgsImporter(dir);
        var docs = documents("Änderung");
        Path output = dir.resolve("xtf");
        importer.writeXtf(input(docs),Path.of("../model"),output);
        var first = Files.readString(output.resolve("bgs-1.2.xtf"));
        assertTrue(first.contains(">Druckausgabe<"));
        assertTrue(first.contains(">Amtlich<"));
        assertTrue(first.contains(">Rekonstruiert<"));
        assertTrue(first.contains(">KeinText<"));
        assertTrue(first.contains(":Fussnotentext "));
        assertFalse(first.contains(":Fussnotenbezug "));
        Collections.reverse(docs);
        var second = dir.resolve("again");
        importer.writeXtf(input(docs),Path.of("../model"),second);
        assertEquals(first, Files.readString(second.resolve("bgs-1.2.xtf")));
        assertThrows(IllegalArgumentException.class, () -> importer.writeXtf(input(docs), Path.of("../model"),output));
    }

    @Test void refusesMissingHistoricalVersionOrMissingPrint() throws Exception {
        var importer = new BgsImporter(dir);
        var docs = documents("Text");
        assertThrows(IOException.class, () -> importer.checkInputs(input(docs.subList(2,4))));
        docs.remove(2);
        assertThrows(IOException.class, () -> importer.checkInputs(input(docs)));
    }

    @Test void reportsMultipleFailuresBeforeWritingAnything() throws Exception {
        var docs = documents("A");
        Files.writeString(docs.getFirst().original(dir), "changed");
        var input = input(docs);
        Files.writeString(input.resolve("bgs-2.json"), "{\"number\":\"2\",\"unknown\":true}");
        var output = dir.resolve("out");
        var error = assertThrows(IOException.class, () -> new BgsImporter(dir).writeXtf(input,Path.of("../model"),output));
        assertTrue(error.getMessage().contains("SHA-256"));
        assertTrue(error.getMessage().contains("unknown"));
        assertFalse(Files.exists(output));
    }

    @Test void correctionKeepsEditionIdentityAndInvalidatesEvidence() throws Exception {
        var importer = new BgsImporter(dir);
        var before = documents("Original");
        var after = new ArrayList<>(before);
        after.set(3, documents("Korrektur").get(3));
        var a = LexWork.load(importer, new BgsInput("1.2",before)).map(importer);
        var b = LexWork.load(importer, new BgsInput("1.2",after)).map(importer);
        assertEquals(ids(a, "Fassung"), ids(b, "Fassung"));
        assertEquals(ids(a, "Quelldokument").getFirst(), ids(b, "Quelldokument").getFirst());
        assertNotEquals(ids(a, "Fundstelle"), ids(b, "Fundstelle"));
    }

    private static List<String> ids(Transfer data, String name) {
        return data.rows.stream().filter(o -> o.tag().endsWith("."+name)).map(Transfer.Row::id).toList();
    }

    @Test void convertsInclusiveDatesOnce() {
        assertEquals("2024-03-01", Period.parse("Version in Kraft von: 01.02.2024 bis: 29.02.2024").until().toString());
        assertFalse(Period.parse("Version in Kraft von: 01.02.2023 bis: 29.02.2023").error().isEmpty());
    }
}
