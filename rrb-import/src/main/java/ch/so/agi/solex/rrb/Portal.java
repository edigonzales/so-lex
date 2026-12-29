package ch.so.agi.solex.rrb;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.*;
import org.jsoup.Jsoup;

/** Cross-check the archived detail page without contacting the portal. */
final class Portal {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.uuuu")
            .withResolverStyle(ResolverStyle.STRICT);

    static void check(RrbInput input, Path html) throws IOException {
        var page = input.documents().stream().filter(d -> d.role() == RrbInput.Role.Metadaten)
                .findFirst().orElseThrow();
        var doc = Jsoup.parse(html.toFile(), "UTF-8", page.url());
        Map<String, String> fields = new HashMap<>();
        for (var row : doc.select("table.detailview tr")) {
            var cells = row.select("td");
            if (cells.size() != 2) continue;
            String key = cells.first().text();
            if (Set.of("Beschluss-Nr.", "Sitzungsdatum", "Traktandentitel", "Federführung").contains(key)
                    && fields.put(key, cells.last().text()) != null)
                throw new IOException("Duplicate detail field " + key);
        }
        var expected = Map.of("Beschluss-Nr.", input.number(), "Sitzungsdatum", DATE.format(LocalDate.parse(input.date())),
                "Traktandentitel", input.title(), "Federführung", Objects.toString(input.department(), ""));
        for (var entry : expected.entrySet()) {
            if (!entry.getValue().equals(fields.getOrDefault(entry.getKey(), "")))
                throw new IOException("Detail page mismatch: " + entry.getKey());
        }
        Map<String, RrbInput.Role> downloads = new HashMap<>();
        for (var link : doc.select("a.rrb_download[href]")) {
            String address = address(link.absUrl("href"));
            String label = link.text();
            var role = label.equals("RRB") ? RrbInput.Role.Haupttext
                    : label.startsWith("RRB-Beilage") ? RrbInput.Role.Einzelanhang : RrbInput.Role.Sonstiges;
            var previous = downloads.put(address, role);
            if (previous != null && previous != role) throw new IOException("Conflicting roles for " + address);
        }
        if (Collections.frequency(downloads.values(), RrbInput.Role.Haupttext) != 1)
            throw new IOException("Expected one unambiguous RRB download");
        for (var d : input.documents()) {
            if (d.role() != RrbInput.Role.Metadaten && downloads.remove(address(d.url())) != d.role())
                throw new IOException("Download mismatch: " + d.url());
        }
        if (!downloads.isEmpty()) throw new IOException("Missing downloads: " + downloads.keySet());
    }

    // The portal adds an optional display filename to each stable download path.
    private static String address(String url) {
        URI uri = URI.create(url);
        if ("fn".equals(Objects.toString(uri.getRawQuery(), "").split("=", 2)[0]))
            return url.substring(0, url.indexOf('?'));
        return url;
    }
}
