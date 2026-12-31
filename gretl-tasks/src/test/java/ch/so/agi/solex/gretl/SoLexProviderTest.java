package ch.so.agi.solex.gretl;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.xml.stream.XMLInputFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertThrows;

class SoLexProviderTest {
    @Test
    void checksKeyBeforeUsingFileNameAsDataset(@TempDir Path directory) throws Exception {
        var xml = XMLInputFactory.newDefaultFactory();
        var law = directory.resolve("bgs-711.1.xtf");
        var decision = directory.resolve("rrb-2024-460.xtf");
        String key = "<m:Schluessel xmlns:m='urn:model'>RRB:2024/460</m:Schluessel>";
        SoLexProvider.checkKey(xml, Files.writeString(decision, key));
        var publication = directory.resolve("ger-2014-4.xtf");
        SoLexProvider.checkKey(xml, Files.writeString(publication, "<Schluessel>GER:4/2014</Schluessel>"));
        Files.writeString(publication, key);
        assertThrows(IOException.class, () -> SoLexProvider.checkKey(xml, publication));
        Files.writeString(law, key);
        assertThrows(IOException.class, () -> SoLexProvider.checkKey(xml, law));
        SoLexProvider.checkKey(xml, Files.writeString(law, "<Schluessel>SO:BGS:711.1</Schluessel>"));
        Files.writeString(decision, "<data>" + key + key + "</data>");
        assertThrows(IOException.class, () -> SoLexProvider.checkKey(xml, decision));
        Files.writeString(decision, "<data/>");
        assertThrows(IOException.class, () -> SoLexProvider.checkKey(xml, decision));
    }
}
