package ch.so.agi.solex.bgs;
import java.nio.file.Path;
import java.util.List;

public record BgsInput(String number, List<Document> documents) {
    public String dataset() {
        if (number == null || !number.matches("[0-9]+(?:[.][0-9]+)*") || number.length() > 100)
            throw new IllegalArgumentException("Invalid BGS number: " + number);
        return "bgs-" + number;
    }

    public record Document(String url, String format, String retrieved, String sha256, String etag) {
        Path original(Path archive) {
            if (sha256 == null || !sha256.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("Invalid SHA-256");
            return archive.resolve(sha256.substring(0, 2)).resolve(sha256 + ".bin");
        }
    }
}
