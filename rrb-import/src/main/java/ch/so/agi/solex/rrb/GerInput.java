package ch.so.agi.solex.rrb;

import java.io.IOException;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;

/** A publication has its own identity even when a separate RRB exists. */
public record GerInput(String publication, String date, String type, String authority,
                       String number, String title, String url, String retrieved, String sha256) {
    public GerInput {
        if (publication == null || title == null || authority == null || type == null || url == null
                || sha256 == null || retrieved == null || title.isBlank() || authority.isBlank()
                || !publication.matches("[1-9][0-9]*/[12][0-9]{3}")
                || !Set.of("RRB", "Beschwerdeentscheid", "SonstigerEntscheid").contains(type)
                || !url.startsWith("https://ger.so.ch/") || !sha256.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Invalid GER publication " + publication);
        if (date != null) LocalDate.parse(date);
        LocalDate.parse(retrieved);
    }

    public String dataset() {
        String[] parts = publication.split("/");
        return "ger-" + parts[1] + "-" + parts[0];
    }

    private RrbInput.Document pdf() {
        return new RrbInput.Document(RrbInput.Role.Haupttext, url, "application/pdf", retrieved, sha256, null);
    }

    public static List<GerInput> checkInputs(Path archive, Path input) throws IOException {
        var selected = new ArrayList<GerInput>();
        var errors = new ArrayList<String>();
        try (var files = Files.list(input)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".json")).sorted().toList()) {
                try {
                    var ger = RrbImporter.JSON.readValue(file.toFile(), GerInput.class);
                    if (ger == null || !file.getFileName().toString().equals(ger.dataset() + ".json"))
                        throw new IOException("Unexpected GER dataset name");
                    if (!RrbImporter.digest(ger.pdf().original(archive)).equals(ger.sha256))
                        throw new IOException("Wrong GER digest");
                    selected.add(ger);
                } catch (IOException | IllegalArgumentException e) {
                    errors.add(file.getFileName() + ": " + e.getMessage());
                }
            }
        }
        if (!errors.isEmpty()) throw new IOException(String.join(System.lineSeparator(), errors));
        return List.copyOf(selected);
    }

    public static void writeXtf(Path archive, Path input, Path models, Path output) throws IOException {
        var selected = checkInputs(archive, input);
        var transfer = new RrbTransfer(models);
        Files.createDirectories(output);
        for (var g : selected) {
            var doc = g.pdf();
            var data = new RrbInput(g.number, g.date, g.title, null, List.of(doc));
            var profile = PdfExtractor.extract(doc.original(archive));
            var text = RrbText.assemble(profile, structure(profile));
            transfer.write(output, g.dataset(), new RrbMapping(data, text, g));
        }
    }

    private static final Pattern NUMBER = Pattern.compile(
            "^([1-9]\\d?\\.\\d+(?:\\.\\d+)*\\.?|[1-9]\\d?\\.|[IVX]+\\.)(?:\\s+(.*))?$");

    static StructureBuilder.Structure structure(PdfExtractor.Profile profile) {
        var nodes = new ArrayList<Heading>();
        var parents = new HashMap<String, Integer>();
        var kinds = new HashMap<Integer, String>();
        boolean body = false;
        for (var line : profile.lines()) {
            String value = line.text().strip();
            if (!body && value.matches("[-–•−](?:\\s+.*)?")) {
                nodes.add(new Heading(line.ordinal(), null, "Leitsätze", "lead", 1, null));
                continue;
            }
            var match = NUMBER.matcher(value);
            if (!match.matches() || value.matches("\\d+\\. (Januar|Februar|März|April|Mai|Juni|Juli|August|September|Oktober|November|Dezember) .*"))
                continue;
            body = true;
            String number = match.group(1).replaceFirst("\\.$", "");
            int dot = number.lastIndexOf('.');
            Integer parent = dot < 0 ? null : parents.get(number.substring(0, dot));
            String title = match.group(2);
            // A line after the number often starts the reasoning itself.
            if (title != null && (title.length() > 60 || title.matches(".*[.,;:…\\[\\]].*")
                    || title.endsWith("-") || title.split(" ").length > 6)) title = null;
            String kind = parent == null ? "reason" : kinds.get(parent);
            if (title != null && RrbMapping.role(title) != null) kind = "section";
            if ("Erwägungen".equals(title)) kind = "reason";
            kinds.put(line.ordinal(), kind);
            nodes.add(new Heading(line.ordinal(), number, title, kind, number.split("\\.").length, parent));
            parents.put(number, line.ordinal());
        }
        // Older single-line title layout with an unbulleted summary before section 1.
        if (!nodes.isEmpty() && nodes.getFirst().line() > 2 && !nodes.getFirst().type().equals("lead")
                && profile.lines().getFirst().text().matches("GER \\d{4} Nr\\. \\d+"))
            nodes.addFirst(new Heading(2, null, "Leitsätze", "lead", 1, null));
        return new StructureBuilder.Structure(nodes, List.of());
    }
}
