package ch.so.agi.solex.rrb;

import java.nio.file.Path;
import java.util.List;

public record RrbInput(String number, String date, String title, String department, List<Document> documents) {
    public enum Role { Haupttext, Metadaten, Einzelanhang, Sonstiges }

    public record Document(Role role, String url, String format, String retrieved, String sha256, String label) {
        Path original(Path archive) {
            if (sha256 == null || !sha256.matches("[a-f0-9]{64}"))
                throw new IllegalArgumentException("Invalid sha256");
            return archive.resolve(sha256.substring(0, 2)).resolve(sha256 + ".bin");
        }
    }

    public String dataset() {
        if (number == null || !number.matches("[0-9]{4}/[0-9]+"))
            throw new IllegalArgumentException("Invalid RRB number: " + number);
        return "rrb-" + number.replace('/', '-');
    }
}
