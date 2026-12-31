package ch.so.agi.solex.gretl;

import ch.so.agi.gretl.runtime.api.ConfigBuilder;
import ch.so.agi.gretl.runtime.api.Fields;
import ch.so.agi.gretl.runtime.api.OperationProvider;
import ch.so.agi.gretl.runtime.api.OperationType;
import ch.so.agi.solex.bgs.BgsImporter;
import ch.so.agi.solex.gretl.fetch.BgsFetch;
import ch.so.agi.solex.gretl.fetch.RrbFetch;
import ch.so.agi.solex.gretl.fetch.GerFetch;
import ch.so.agi.solex.rrb.GerInput;
import ch.so.agi.solex.gretl.fetch.SoLexArchiveCleanup;
import ch.so.agi.solex.rrb.RrbImporter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamException;

import static ch.so.agi.gretl.runtime.api.Fields.requiredPath;

public final class SoLexProvider implements OperationProvider {
    public record Inputs(Path archive, Path rrb, Path bgs, Path ger) {}
    public record Import(Path archive, Path input, Path models) {}
    public record Transfers(List<Path> files) {}

    private static final class CheckBuilder implements ConfigBuilder<Inputs> {
        Path archive, rrb, bgs, ger;
        public Inputs build() { return new Inputs(archive, rrb, bgs, ger); }
    }

    private static final class ImportBuilder implements ConfigBuilder<Import> {
        Path archive, input, models;
        public Import build() { return new Import(archive, input, models); }
    }

    @Override
    public Collection<OperationType<?, ?>> operations() {
        return List.of(SoLexArchiveCleanup.type(), SoLexIndexCleanup.type(), SoLexReindex.type(),
                GerFetch.type(), BgsFetch.type(), RrbFetch.type(),
                new OperationType<>("solex.check-inputs", "SoLexCheckInputs",
                "Check selected input directories before extraction", Inputs.class, Void.class,
                CheckBuilder::new, () -> (request, context) -> {
                    List<String> errors = new ArrayList<>();
                    try {
                        new RrbImporter(request.archive()).checkInputs(request.rrb());
                    } catch (IOException e) {
                        errors.add("RRB: " + e.getMessage());
                    }
                    try {
                        new BgsImporter(request.archive()).checkInputs(request.bgs());
                    } catch (IOException e) {
                        errors.add("BGS: " + e.getMessage());
                    }
                    try {
                        GerInput.checkInputs(request.archive().resolve("ger"), request.ger());
                    } catch (IOException e) {
                        errors.add("GER: " + e.getMessage());
                    }
                    if (!errors.isEmpty()) throw new IOException(String.join(System.lineSeparator(), errors));
                    return null;
                }, List.of(
                    requiredPath("archive", "Original files", CheckBuilder.class, (b, p) -> b.archive = p),
                    requiredPath("rrbInput", "RRB JSON directory", CheckBuilder.class, (b, p) -> b.rrb = p),
                    requiredPath("gerInput", "GER JSON directory", CheckBuilder.class, (b, p) -> b.ger = p),
                    requiredPath("bgsInput", "BGS JSON directory", CheckBuilder.class, (b, p) -> b.bgs = p)),
                List.of(), """
                task('check', SoLexCheckInputs) {
                    archive = file('archive')
                    rrbInput = file('rrb')
                    bgsInput = file('bgs')
                    gerInput = file('ger')
                }
                """),
                importer("ger", "SoLexGerImport", (r, out) ->
                        GerInput.writeXtf(r.archive(), r.input(), r.models(), out)),
                importer("rrb", "SoLexRrbImport", (r, out) ->
                        new RrbImporter(r.archive()).writeXtf(r.input(), r.models(), out)),
                importer("bgs", "SoLexBgsImport", (r, out) ->
                        new BgsImporter(r.archive()).writeXtf(r.input(), r.models(), out)));
    }

    @FunctionalInterface
    private interface Writer {
        void write(Import request, Path output) throws IOException;
    }

    private static OperationType<Import, Transfers> importer(String source, String symbol, Writer writer) {
        return new OperationType<>("solex." + source + "-import", symbol, "Convert JSON inputs to XTF",
                Import.class, Transfers.class, ImportBuilder::new, () -> (request, context) -> {
                    Path output = context.workPath("xtf");
                    List<Path> expected;
                    try (var files = Files.list(request.input())) {
                        expected = files.map(p -> p.getFileName().toString())
                                .filter(name -> name.endsWith(".json"))
                                .map(name -> output.resolve(name.substring(0, name.length() - 5) + ".xtf"))
                                .sorted().toList();
                    }
                    if (expected.isEmpty()) return new Transfers(List.of());
                    writer.write(request, output);
                    try (var files = Files.list(output)) {
                        if (!files.sorted().toList().equals(expected))
                            throw new IOException("Unexpected XTF names for " + source);
                    }
                    var xml = XMLInputFactory.newDefaultFactory();
                    xml.setProperty(XMLInputFactory.SUPPORT_DTD, false);
                    xml.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
                    for (var file : expected) checkKey(xml, file);
                    return new Transfers(expected);
                }, List.of(
                    requiredPath("archive", "Original files", ImportBuilder.class, (b, p) -> b.archive = p),
                    requiredPath("input", "JSON directory", ImportBuilder.class, (b, p) -> b.input = p),
                    requiredPath("modelDirectory", "INTERLIS models", ImportBuilder.class, (b, p) -> b.models = p)),
                List.of(Fields.output("files", "list", "Generated transfers", false, Transfers::files)),
                """
                task('convert', %s) {
                    archive = file('archive')
                    input = file('%s')
                    modelDirectory = file('model')
                }
                """.formatted(symbol, source));
    }

    // ili2pg derives the dataset to replace from the file name.
    static void checkKey(XMLInputFactory xml, Path file) throws IOException, XMLStreamException {
        String name = file.getFileName().toString();
        String number = name.substring(4, name.length() - 4);
        String expected = name.startsWith("rrb-") ? "RRB:" + number.replace('-', '/') : "SO:BGS:" + number;
        if (name.startsWith("ger-")) {
            String[] parts = number.split("-");
            if (parts.length != 2) throw new IOException("Invalid GER name " + name);
            expected = "GER:" + parts[1] + "/" + parts[0];
        }
        int keys = 0;
        try (var in = Files.newInputStream(file)) {
            var reader = xml.createXMLStreamReader(in);
            try {
                while (reader.hasNext()) {
                    reader.next();
                    if (reader.isStartElement() && reader.getLocalName().equals("Schluessel")) {
                        if (!expected.equals(reader.getElementText()))
                            throw new IOException("Expected " + expected + " in " + name);
                        keys++;
                    }
                }
            } finally {
                reader.close();
            }
        }
        if (keys != 1) throw new IOException("Expected one Schluessel in " + name);
    }
}
