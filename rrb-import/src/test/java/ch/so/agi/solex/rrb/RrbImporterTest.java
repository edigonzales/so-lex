package ch.so.agi.solex.rrb;

import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static ch.so.agi.solex.rrb.RrbInput.Role.*;
import static org.junit.jupiter.api.Assertions.*;

class RrbImporterTest {
    @TempDir Path root;
    private static final String MAIN = "<a class='rrb_download' href='/main?fn=rrb'>RRB</a>";
    private static final String EXTRA = "<a class='rrb_download' href='/plan'>RRB-Beilage</a>";

    private byte[] pdf(String... pages) throws IOException {
        try (var doc = new PDDocument(); var bytes = new ByteArrayOutputStream()) {
            var font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (String text : pages) {
                var page = new PDPage();
                doc.addPage(page);
                if (text.isEmpty()) continue;
                try (var content = new PDPageContentStream(doc, page)) {
                    content.beginText();
                    content.setFont(font, 12);
                    content.newLineAtOffset(72, 700);
                    for (var line : text.split("\n")) {
                        content.showText(line);
                        content.newLineAtOffset(0, -24);
                    }
                    content.endText();
                }
            }
            doc.save(bytes);
            return bytes.toByteArray();
        }
    }

    private RrbInput.Document store(RrbInput.Role role, String name, byte[] data) throws Exception {
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        var file = new RrbInput.Document(role, "https://example.org/" + name,
                role == Metadaten ? "text/html" : "application/pdf", "2025-05-05", hash, null);
        Path dir = Files.createDirectories(root.resolve(hash.substring(0, 2)));
        Files.write(dir.resolve(hash + ".bin"), data);
        return file;
    }

    private Path input(String links, byte[] main) throws Exception {
        String html = """
                <table class="detailview">
                <tr><td>Beschluss-Nr.</td><td>2025/42</td></tr>
                <tr><td>Sitzungsdatum</td><td>01.04.2025</td></tr>
                <tr><td>Traktandentitel</td><td>Überprüfung</td></tr></table>
                """ + links;
        var input = new RrbInput("2025/42", "2025-04-01", "Überprüfung", null, List.of(
                store(Einzelanhang, "plan", pdf("Beilage")),
                store(Metadaten, "page", html.getBytes(StandardCharsets.UTF_8)),
                store(Haupttext, "main", main)));
        Path file = root.resolve("rrb-2025-42.json");
        new JsonMapper().writeValue(file.toFile(), input);
        return file;
    }

    @Test void usesOnlyMainTextAndPreservesPhysicalPagesAndParents() throws Exception {
        input(EXTRA + MAIN, pdf("Regierungsratsbeschluss vom 1. April 2025\nNr. 2025/42\n1. Erwägungen\n1.1 Zulässigkeit\n\nDie Rüge.", "", "Fortsetzung."));
        var results = new ArrayList<RrbText>();
        new RrbImporter(root).extract(root, (in, text) -> results.add(text));
        assertEquals(1, results.size());
        var result = results.getFirst();
        assertEquals(3, result.pageCount());
        var child = result.sections().getLast();
        assertEquals("1.1", child.number());
        assertEquals(2, child.parentPosition());
        assertEquals(List.of("1 Erwägungen", "1.1 Zulässigkeit"), child.path());
        assertEquals("1.1 Zulässigkeit\nDie Rüge.\nFortsetzung.", child.text());
        assertEquals(3, child.lastPage());
        assertEquals(3, child.origins().getLast().page());
        assertEquals(child.text().length(), child.origins().getLast().end());
    }

    @Test void retainsTextWhenSpacingDoesNotSeparateTheTitle() throws Exception {
        Path path = root.resolve("compact.pdf");
        Files.write(path, pdf("1. Erwägungen\n1.1 Zulässigkeit\nDie Rüge."));
        var child = RrbText.extract(path).sections().getLast();
        assertEquals("1.1", child.number());
        assertEquals("1.1 Zulässigkeit\nDie Rüge.", child.text());
    }

    @Test void convertsUtf16OffsetsToCodePoints() {
        String text = "A😀B";
        var line = new PdfExtractor.Line(1, 0, text, text, 0, 0, 42, 10, 10, "", false, List.of());
        var result = RrbText.assemble(new PdfExtractor.Profile(1, List.of(line), 10, 10));
        var origin = result.sections().getFirst().origins().getFirst();
        assertEquals(4, origin.utf16End());
        assertEquals(3, origin.end());
    }

    @Test void acceptsBlankPagesWithUniqueDownload() throws Exception {
        input(MAIN + EXTRA, pdf("", ""));
        new RrbImporter(root).extract(root, (in, text) -> {
            assertEquals(2, text.pageCount());
            assertTrue(text.sections().isEmpty());
        });
    }

    @Test void rejectsAmbiguousMainDownload() throws Exception {
        input(MAIN + MAIN.replace("/main", "/other") + EXTRA, pdf(""));
        assertTrue(assertThrows(IOException.class, () -> new RrbImporter(root).checkInputs(root))
                .getMessage().contains("unambiguous"));
    }

    @Test void rejectsReadableContradictions() throws Exception {
        for (String header : List.of("Regierungsratsbeschluss vom 2. April 2025", "Nr. 2025/43")) {
            input(MAIN + EXTRA, pdf(header));
            assertTrue(assertThrows(IOException.class, () ->
                    new RrbImporter(root).extract(root, (in, text) -> fail())).getMessage().contains("mismatch"));
        }
    }

    @Test void reportsBrokenFilesTogetherBeforeExtraction() throws Exception {
        Path file = input(MAIN + EXTRA, pdf("Text"));
        var importer = new RrbImporter(root);
        var documents = importer.checkInputs(root).getFirst().documents();
        Files.writeString(documents.getFirst().original(root), "changed");
        Files.delete(documents.getLast().original(root));
        Files.writeString(root.resolve("second.json"), Files.readString(file).replace("department", "departement"));
        Files.copy(file, root.resolve("wrong.json"));
        var failure = assertThrows(IOException.class, () -> importer.extract(root, (in, text) -> fail()));
        for (String part : List.of("Wrong sha256", "main", "departement", "second.json", "wrong.json", "Duplicate dataset"))
            assertTrue(failure.getMessage().contains(part), failure.getMessage());
    }

    @Test void writesOneTransferPerDatasetAndRejectsStaleOutput() throws Exception {
        input(MAIN + EXTRA, pdf("1. Erwägungen\n1.1 Zulässigkeit\nDie Rüge."));
        var importer = new RrbImporter(root);
        var output = root.resolve("new output");
        Path model = Path.of("../model");
        importer.writeXtf(root, model, output);
        Path xtf = output.resolve("rrb-2025-42.xtf");
        var xml = javax.xml.parsers.DocumentBuilderFactory.newNSInstance()
                .newDocumentBuilder().parse(xtf.toFile());
        assertEquals(3, xml.getElementsByTagNameNS("*", "Quelldokument").getLength());
        assertEquals("RRB:2025/42", xml.getElementsByTagNameNS("*", "Schluessel").item(0).getTextContent());
        assertEquals("1.1 Zulässigkeit\nDie Rüge.", xml.getElementsByTagNameNS("*", "Inhalt").item(1).getTextContent());
        assertThrows(IOException.class, () -> importer.writeXtf(root, model, output));
        var repeat = root.resolve("repeat");
        importer.writeXtf(root, model, repeat);
        assertEquals(-1, Files.mismatch(xtf, repeat.resolve(xtf.getFileName())));
    }

    @Test void keepsPhysicalPagesAcrossBlankPageInTransfer() throws Exception {
        input(MAIN + EXTRA, pdf("Anfang", "", "Schluss"));
        Path out = root.resolve("out");
        new RrbImporter(root).writeXtf(root, Path.of("../model"), out);
        var xml = javax.xml.parsers.DocumentBuilderFactory.newNSInstance()
                .newDocumentBuilder().parse(out.resolve("rrb-2025-42.xtf").toFile());
        var notices = xml.getElementsByTagNameNS("*", "Seitenhinweis");
        assertEquals(3, notices.getLength());
        var blank = (org.w3c.dom.Element) notices.item(1);
        assertEquals("KeinText", blank.getElementsByTagNameNS("*", "Art").item(0).getTextContent());
        assertEquals("2", blank.getElementsByTagNameNS("*", "Seite").item(0).getTextContent());
        var ranges = xml.getElementsByTagNameNS("*", "Seitenbereich");
        assertEquals(2, ranges.getLength());
        var last = (org.w3c.dom.Element) ranges.item(1);
        assertEquals("3", last.getElementsByTagNameNS("*", "Seite").item(0).getTextContent());
    }

    @Test void countsLettersPerPageAndReportsEachKindOnce() {
        var lines = new ArrayList<PdfExtractor.Line>();
        for (String raw : List.of("a".repeat(29) + "\ufffd\ufffd", "a".repeat(30), "a".repeat(30) + "\ufffd")) {
            lines.add(new PdfExtractor.Line(lines.size() + 1, lines.size(), raw, raw, 0, 0, 42, 10, 10, "", false, List.of()));
        }
        var notices = RrbText.notices(new PdfExtractor.Profile(4, lines, 10, 10));
        assertEquals(List.of(
                new RrbText.PageNotice(1, RrbText.NoticeKind.WenigText),
                new RrbText.PageNotice(1, RrbText.NoticeKind.Ersatzzeichen),
                new RrbText.PageNotice(3, RrbText.NoticeKind.Ersatzzeichen),
                new RrbText.PageNotice(4, RrbText.NoticeKind.KeinText)), notices);
    }

    private byte[] imagePage(byte[] bytes, int index) throws IOException {
        try (var document = org.apache.pdfbox.Loader.loadPDF(bytes); var output = new ByteArrayOutputStream()) {
            var image = new java.awt.image.BufferedImage(320, 60, java.awt.image.BufferedImage.TYPE_INT_RGB);
            var graphics = image.createGraphics();
            graphics.setColor(java.awt.Color.WHITE);
            graphics.drawString("Nur als Bild: § 91 PBG", 10, 25);
            graphics.dispose();
            try (var page = new PDPageContentStream(document, document.getPage(index))) {
                page.drawImage(org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(document, image),
                        50, 600);
            }
            document.save(output);
            return output.toByteArray();
        }
    }

    @Test void imageOnlyDocumentUsesPortalAndDoesNotInventEvidence() throws Exception {
        input(MAIN + EXTRA, imagePage(pdf(""), 0));
        new RrbImporter(root).extract(root, (in, text) -> {
            var m = new RrbMapping(in, text);
            assertEquals("2025/42", m.decisions.getFirst().getattrvalue("Geschaeftsnummer"));
            assertEquals(List.of(new RrbText.PageNotice(1, RrbText.NoticeKind.KeinText)), text.pageNotices());
            assertTrue(text.sections().isEmpty());
            assertTrue(m.citations.isEmpty());
        });
    }

    @Test void preservesThirdPageCitationAcrossBlankOrImageOnlyPage() throws Exception {
        var bytes = pdf("Regierungsratsbeschluss vom 1. April 2025\nNr. 2025/42", "", "Nach § 18 Abs. 1 PBG gilt");
        for (byte[] file : List.of(bytes, imagePage(bytes, 1))) {
            input(MAIN + EXTRA, file);
            new RrbImporter(root).extract(root, (in, text) -> {
                assertTrue(text.pageNotices().contains(new RrbText.PageNotice(2, RrbText.NoticeKind.KeinText)));
                var m = new RrbMapping(in, text);
                var ev = m.structure.getLast();
                assertEquals("§ 18 Abs. 1 PBG", ev.getattrvalue("Wortlaut"));
                assertEquals("3", ev.getattrvalue("SeiteVon"));
                assertEquals("3", ev.getattrvalue("SeiteBis"));
                assertEquals(ev.getobjectoid(), m.citations.getFirst().getattrobj("Zitatstelle",0).getobjectrefoid());
            });
        }
    }

    @Test void skippedContentStreamFailsBeforeNoticeGeneration() {
        var pending = new BitSet();
        pending.set(2);
        assertThrows(IOException.class, () -> PdfExtractor.checkProcessed(pending));
    }
}
