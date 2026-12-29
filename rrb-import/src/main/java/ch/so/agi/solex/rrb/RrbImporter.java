package ch.so.agi.solex.rrb;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.type.LogicalType;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

import static ch.so.agi.solex.rrb.RrbInput.Role.*;

/** Checks the entire selection before extracting the first PDF. */
public final class RrbImporter {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .withCoercionConfig(LogicalType.Textual, config -> {
                for (var shape : List.of(CoercionInputShape.Integer, CoercionInputShape.Float, CoercionInputShape.Boolean))
                    config.setCoercion(shape, CoercionAction.Fail);
            }).build();
    private static final Pattern HEADER = Pattern.compile(
            "^Regierungsratsbeschluss vom (\\d{1,2}\\. \\p{L}+ \\d{4})");
    private static final Pattern NUMBER = Pattern.compile("^(?:Regierungsratsbeschluss vom [^\\n]{0,45}? )?Nr\\. (\\d{4}/\\d+)\\b");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d. MMMM uuuu", Locale.GERMAN)
            .withResolverStyle(ResolverStyle.STRICT);

    private final Path archive;

    public RrbImporter(Path archive) {
        this.archive = Objects.requireNonNull(archive);
    }

    public List<RrbInput> checkInputs(Path directory) throws IOException {
        var inputs = new ArrayList<RrbInput>();
        var errors = new ArrayList<String>();
        var datasets = new HashSet<String>();
        try (var paths = Files.list(directory)) {
            for (var file : paths.filter(p -> p.toString().endsWith(".json")).sorted().toList()) {
                var problems = new ArrayList<String>();
                try {
                    var input = JSON.readValue(file.toFile(), RrbInput.class);
                    if (input == null) throw new IllegalArgumentException("Missing RRB");
                    String dataset = input.dataset();
                    if (!datasets.add(dataset)) problems.add("Duplicate dataset " + dataset);
                    if (!file.getFileName().toString().equals(dataset + ".json"))
                        problems.add("Expected " + dataset + ".json");
                    validate(input, problems);
                    if (problems.isEmpty()) {
                        Portal.check(input, document(input, Metadaten).original(archive));
                        inputs.add(new RrbInput(input.number(), input.date(), input.title(),
                                input.department(), List.copyOf(input.documents())));
                    }
                } catch (IOException | IllegalArgumentException e) {
                    problems.add(e.getMessage());
                }
                for (String problem : problems) errors.add(file.getFileName() + ": " + problem);
            }
        }
        if (!errors.isEmpty()) throw new IOException(String.join(System.lineSeparator(), errors));
        return List.copyOf(inputs);
    }

    /** One callback per RRB. The caller can process and release each result immediately. */
    public void extract(Path directory, BiConsumer<RrbInput, RrbText> consumer) throws IOException {
        process(checkInputs(directory), consumer::accept);
    }

    /** Publish one complete selection into a new or empty output directory. */
    public void writeXtf(Path directory, Path modelDirectory, Path output) throws IOException {
        var inputs = checkInputs(directory);
        Files.createDirectories(output);
        try (var paths = Files.list(output)) {
            if (paths.findAny().isPresent()) throw new IOException("Output directory must be empty: " + output);
        }
        if (inputs.isEmpty()) return;
        var transfer = new RrbTransfer(modelDirectory);
        Path stage = Files.createTempDirectory(output, ".rrb-");
        try {
            process(inputs, (input, text) -> transfer.write(stage, input.dataset(), new RrbMapping(input, text)));
            for (var input : inputs) {
                String name = input.dataset() + ".xtf";
                Files.move(stage.resolve(name), output.resolve(name));
            }
        } finally {
            for (var input : inputs) Files.deleteIfExists(stage.resolve(input.dataset() + ".xtf"));
            Files.delete(stage);
        }
    }

    @FunctionalInterface
    private interface ResultConsumer {
        void accept(RrbInput input, RrbText text) throws IOException;
    }

    private void process(List<RrbInput> inputs, ResultConsumer consumer) throws IOException {
        for (var input : inputs) {
            var pdf = document(input, Haupttext).original(archive);
            try {
                var result = RrbText.extract(pdf);
                checkHeader(input, result);
                consumer.accept(input, result);
            } catch (IOException e) {
                throw new IOException(input.number() + ": " + e.getMessage(), e);
            }
        }
    }

    private static RrbInput.Document document(RrbInput input, RrbInput.Role role) {
        return input.documents().stream().filter(d -> d.role() == role).findFirst().orElseThrow();
    }

    private void validate(RrbInput input, List<String> errors) {
        checkDate(input.date(), "date", errors);
        if (blank(input.title())) errors.add("Missing title");
        if (input.department() != null && input.department().length() > 200) errors.add("Invalid department");
        if (input.documents() == null) {
            errors.add("Missing documents");
            return;
        }
        var urls = new HashSet<String>();
        var roles = new ArrayList<RrbInput.Role>();
        for (var d : input.documents()) {
            if (d == null) {
                errors.add("Null document");
                continue;
            }
            roles.add(d.role());
            if (d.role() == null) errors.add("Missing role");
            if (!validUrl(d.url()) || !urls.add(d.url()))
                errors.add("Invalid or duplicate url: " + d.url());
            if (blank(d.format()) || d.format().length() > 100
                    || d.role() == Haupttext && !"application/pdf".equals(d.format())
                    || d.role() == Metadaten && !"text/html".equals(d.format()))
                errors.add("Invalid format for " + d.url());
            checkDate(d.retrieved(), "retrieved for " + d.url(), errors);
            try {
                if (!digest(d.original(archive)).equals(d.sha256())) errors.add("Wrong sha256 for " + d.url());
            } catch (IOException | IllegalArgumentException e) {
                errors.add(d.url() + ": " + e.getMessage());
            }
        }
        for (var role : List.of(Haupttext, Metadaten))
            if (Collections.frequency(roles, role) != 1) errors.add("Expected exactly one " + role);
    }

    private static boolean validUrl(String value) {
        if (blank(value)) return false;
        try {
            URI uri = URI.create(value);
            return uri.getHost() != null && ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static void checkDate(String value, String field, List<String> errors) {
        try {
            if (!blank(value) && value.matches("\\d{4}-\\d{2}-\\d{2}")) {
                LocalDate.parse(value);
                return;
            }
        } catch (java.time.DateTimeException ignored) {
            // Collect all invalid fields before reporting.
        }
        errors.add("Invalid " + field);
    }

    private static String digest(Path file) throws IOException {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var in = new java.security.DigestInputStream(Files.newInputStream(file), digest)) {
                in.transferTo(java.io.OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static void checkHeader(RrbInput input, RrbText result) throws IOException {
        if (result.sections().isEmpty()) return;
        var first = result.sections().getFirst();
        if (first.firstPage() != 1) return;
        String header = first.text().replaceAll("(?U)\\s+", " ").strip();
        var number = NUMBER.matcher(header);
        var date = HEADER.matcher(header);
        if (number.find() && !input.number().equals(number.group(1)))
            throw new IOException("PDF number mismatch: " + number.group(1));
        if (date.find()) {
            try {
                if (!LocalDate.parse(date.group(1), DATE).toString().equals(input.date()))
                    throw new IOException("PDF date mismatch: " + date.group(1));
            } catch (java.time.DateTimeException e) {
                throw new IOException("Invalid PDF date: " + date.group(1), e);
            }
        }
    }
}
