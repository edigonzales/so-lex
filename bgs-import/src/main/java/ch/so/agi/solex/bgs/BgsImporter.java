package ch.so.agi.solex.bgs;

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
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.*;
import java.util.function.BiConsumer;

import static ch.so.agi.solex.bgs.Transfer.require;

public final class BgsImporter {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .withCoercionConfig(LogicalType.Textual, config -> {
                for (var shape : List.of(CoercionInputShape.Integer, CoercionInputShape.Float, CoercionInputShape.Boolean))
                    config.setCoercion(shape, CoercionAction.Fail);
            }).build();

    private final Path archive;

    public BgsImporter(Path archive) {
        this.archive = Objects.requireNonNull(archive);
    }

    byte[] read(BgsInput.Document doc) throws IOException {
        byte[] bytes = Files.readAllBytes(doc.original(archive));
        try {
            var hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            require(hash.equals(doc.sha256()), "SHA-256 mismatch");
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        return bytes;
    }

    void verifySize(BgsInput.Document file, long expected) throws IOException {
        if (expected > 0)
            require(Files.size(file.original(archive)) == expected, "Unexpected PDF size " + file.url());
    }

    public List<BgsInput> checkInputs(Path directory) throws IOException {
        var inputs = new ArrayList<BgsInput>();
        var errors = new ArrayList<String>();
        var names = new HashSet<String>();
        try (var paths = Files.list(directory)) {
            for (var file : paths.filter(p -> p.toString().endsWith(".json")).sorted().toList()) {
                try {
                    int before = errors.size();
                    var input = JSON.readValue(file.toFile(), BgsInput.class);
                    require(input != null, "Empty input");
                    var name = input.dataset();
                    if (!names.add(name)) errors.add("Duplicate dataset " + name);
                    if (!file.getFileName().toString().equals(name + ".json"))
                        errors.add(file + ": expected " + name + ".json");
                    require(input.documents() != null && !input.documents().isEmpty(), "Missing documents");
                    var urls = new HashSet<String>();
                    for (var doc : input.documents()) {
                        try {
                            require(doc != null && doc.url() != null, "Missing document URL");
                            var uri = URI.create(doc.url());
                            require("https".equals(uri.getScheme()) && uri.getHost() != null, "Invalid URL");
                            require(urls.add(doc.url()), "Duplicate URL");
                            require(doc.retrieved() != null && LocalDate.parse(doc.retrieved()).getYear() > 0,
                                    "Missing retrieval date");
                            require("application/json".equals(doc.format()) || "application/pdf".equals(doc.format()),
                                    "Unknown media type");
                            if ("application/pdf".equals(doc.format())) {
                                var bytes = read(doc);
                                require(bytes.length >= 5 && new String(bytes, 0, 5,
                                        java.nio.charset.StandardCharsets.US_ASCII).equals("%PDF-"), "Invalid PDF");
                            } else {
                                JSON.readTree(read(doc));
                            }
                        } catch (IOException | RuntimeException e) {
                            errors.add(name + " " + (doc == null ? "" : doc.url()) + ": " + e.getMessage());
                        }
                    }
                    if (before == errors.size()) {
                        LexWork.load(this, input);
                        inputs.add(new BgsInput(input.number(), List.copyOf(input.documents())));
                    }
                } catch (IOException | RuntimeException e) {
                    errors.add(file.getFileName() + ": " + e.getMessage());
                }
            }
        }
        if (!errors.isEmpty()) throw new IOException(String.join(System.lineSeparator(), errors));
        return List.copyOf(inputs);
    }

    public void writeXtf(Path directory, Path model, Path output) throws IOException {
        writeXtf(directory, model, output, (law, ms) -> {});
    }

    private void writeXtf(Path directory, Path model, Path output, BiConsumer<LexWork,Long> report) throws IOException {
        var inputs = checkInputs(directory);
        var td = Transfer.compile(model);
        if (Files.exists(output, LinkOption.NOFOLLOW_LINKS)) {
            require(!Files.isSymbolicLink(output), "Output must not be a symlink");
            try (var files = Files.list(output)) {
                require(files.findAny().isEmpty(), "Output must be empty");
            }
        }
        var target = output.toAbsolutePath();
        Files.createDirectories(target.getParent());
        var stage = Files.createTempDirectory(target.getParent(), ".bgs-");
        try {
            for (var input : inputs) {
                long start = System.nanoTime();
                try {
                    var law = LexWork.load(this, input);
                    law.map(this).write(stage.resolve(input.dataset() + ".xtf"), td);
                    report.accept(law, (System.nanoTime() - start) / 1_000_000);
                } catch (Exception e) {
                    throw new IOException(input.dataset() + ": " + e.getMessage(), e);
                }
            }
            Files.move(stage, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            if (Files.exists(stage)) {
                try (var files = Files.list(stage)) {
                    for (var path : files.toList()) Files.delete(path);
                }
                Files.delete(stage);
            }
        }
    }

    public static void main(String[] args) throws IOException {
        if (args.length == 3 && args[0].equals("check"))
            new BgsImporter(Path.of(args[2])).checkInputs(Path.of(args[1]));
        else if (args.length == 5 && args[0].equals("import"))
            new BgsImporter(Path.of(args[2])).writeXtf(Path.of(args[1]), Path.of(args[3]), Path.of(args[4]),
                    (law, ms) -> System.out.printf("bgs-%s versions=%d ms=%d%n", law.number(), law.versions().size(), ms));
        else throw new IllegalArgumentException("check INPUT ARCHIVE | import INPUT ARCHIVE MODEL OUTPUT");
    }
}
