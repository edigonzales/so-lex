package ch.so.agi.solex.gretl.fetch;

import ch.so.agi.solex.gretl.archive.SourceArchive;
import ch.so.agi.solex.rrb.RrbInput;
import ch.so.agi.solex.rrb.RrbInput.Role;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.*;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;

final class RrbPortal {
    static final String BASE = "https://rrb.so.ch";
    private static final Pattern RANGE = Pattern.compile("Zeige Ergebnisse (\\d+) bis (\\d+) von (\\d+)\\.?");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.uuuu")
            .withResolverStyle(ResolverStyle.STRICT);

    interface Download {
        byte[] get(String url) throws IOException, InterruptedException;
    }

    private final Download download;

    RrbPortal(Download download) { this.download = download; }

    static RrbPortal online(HttpClient client, Runnable checkCancellation) {
        PortalHttp http = PortalHttp.online(client, checkCancellation, 200);
        return new RrbPortal(url -> http.get(url, null).body());
    }

    record Hit(String number, LocalDate date, boolean restricted) {}

    List<Hit> search(LocalDate from, LocalDate to) throws IOException, InterruptedException {
        String filter = from.format(DateTimeFormatter.BASIC_ISO_DATE) + "0000-"
                + to.format(DateTimeFormatter.BASIC_ISO_DATE) + "0000";
        var hits = new LinkedHashMap<String, Hit>();
        int total = -1;
        for (int page = 1; ; page++) {
            // Setting resultsPerPage together with page can reset the portal to page one.
            String url = BASE + "/?tx_solr%5Bfilter%5D%5B0%5D=dateRange%3A" + filter
                    + "&tx_solr%5Bpage%5D=" + page;
            var html = Jsoup.parse(new String(download.get(url), UTF_8));
            var rows = html.select("#tx-solr-results tbody tr");
            if (page == 1 && rows.isEmpty() && html.select("strong").eachText()
                    .contains("Es wurden keine Ergebnisse gefunden.")) return List.of();
            var range = RANGE.matcher(html.select(".result-range").text());
            if (rows.isEmpty() || !range.matches()) throw new IOException("Missing result range: " + url);
            int first = Integer.parseInt(range.group(1));
            int last = Integer.parseInt(range.group(2));
            int count = Integer.parseInt(range.group(3));
            if (page == 1) total = count;
            if (count != total || first != hits.size() + 1 || last > total || rows.size() != last - first + 1)
                throw new IOException("Inconsistent result range: " + url);
            for (var row : rows) {
                var cells = row.select("td");
                if (cells.size() != 5) throw new IOException("Unexpected result row: " + url);
                String number = cells.get(1).text();
                LocalDate date = LocalDate.parse(cells.first().text(), DATE);
                boolean restricted = cells.stream().anyMatch(c -> restricted(c.text()));
                if (!number.matches("[0-9]{4}/[0-9]+") || date.isBefore(from) || date.isAfter(to)
                        || (!restricted && !cells.get(1).select("a").attr("href").equals(path(number)))
                        || hits.put(number, new Hit(number, date, restricted)) != null)
                    throw new IOException("Inconsistent result: " + number + " on page " + page);
            }
            if (hits.size() == total) return List.copyOf(hits.values());
        }
    }

    private static String path(String number) {
        return "/beschlussnummer/" + number.replace('/', '_') + "/";
    }

    private static boolean restricted(String text) {
        return text.matches("(?iu)(?:RRB |Beschluss |Dieser Beschluss ist )?nicht[ -]öffentlich[.]?");
    }

    private static String required(Map<String, String> fields, String key) throws IOException {
        String value = fields.get(key);
        if (value == null || value.isBlank()) throw new IOException("Missing field " + key);
        return value;
    }

    Optional<RrbInput> fetch(Hit hit, SourceArchive archive, LocalDate today)
            throws IOException, InterruptedException {
        String number = hit.number();
        String url = BASE + path(number);
        byte[] bytes = download.get(url);
        Element table = Jsoup.parse(new String(bytes, UTF_8)).selectFirst("table.detailview");
        if (table == null) throw new IOException("Missing RRB detail: " + url);
        var fields = new HashMap<String, String>();
        for (var row : table.select("tr")) {
            var cells = row.select("td");
            if (cells.size() != 2 || fields.put(cells.first().text(), cells.last().text()) != null)
                throw new IOException("Ambiguous RRB detail: " + url);
        }
        if (!number.equals(required(fields, "Beschluss-Nr."))) throw new IOException("Wrong RRB: " + url);
        LocalDate date = LocalDate.parse(required(fields, "Sitzungsdatum"), DATE);
        if (hit.date() != null && !date.equals(hit.date())) throw new IOException("Wrong date: " + url);
        if (fields.values().stream().anyMatch(RrbPortal::restricted)) return Optional.empty();
        String title = required(fields, "Traktandentitel");
        String department = fields.get("Federführung");
        if (department != null && department.isBlank()) department = null;
        var links = table.select("a.rrb_download");
        if (table.select("a[href*=/download/]").size() != links.size())
            throw new IOException("Unrecognised download link: " + url);
        if (links.stream().filter(l -> l.text().equals("RRB")).count() != 1)
            throw new IOException("Expected one main document: " + url);
        var documents = new ArrayList<RrbInput.Document>();
        documents.add(new RrbInput.Document(Role.Metadaten, url, "text/html", today.toString(),
                archive.store(new ByteArrayInputStream(bytes)), null));
        var seen = new HashSet<String>();
        for (var link : links) {
            String href = link.attr("href").split("[?]", 2)[0];
            if (!href.matches(path(number) + "download/[a-zA-Z0-9]+/") || !seen.add(href))
                throw new IOException("Unexpected download link: " + url);
            String label = link.text();
            Role role = label.equals("RRB") ? Role.Haupttext
                    : label.startsWith("RRB-Beilage") ? Role.Einzelanhang : Role.Sonstiges;
            byte[] pdf = download.get(BASE + href);
            int tail = Math.min(4096, pdf.length);
            if (pdf.length < 10 || !new String(pdf, 0, 5, ISO_8859_1).equals("%PDF-")
                    || !new String(pdf, pdf.length - tail, tail, ISO_8859_1).contains("%%EOF"))
                throw new IOException("Invalid or incomplete PDF: " + href);
            documents.add(new RrbInput.Document(role, BASE + href, "application/pdf", today.toString(),
                    archive.store(new ByteArrayInputStream(pdf)), role == Role.Haupttext || label.isBlank() ? null : label));
        }
        documents.sort(Comparator.comparing(d -> d.role() == Role.Metadaten ? 0 : d.role() == Role.Haupttext ? 1 : 2));
        return Optional.of(new RrbInput(number, date.toString(), title, department, documents));
    }
}
