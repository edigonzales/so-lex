package ch.so.agi.solex.gretl.fetch;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Publish all selected inputs together, including an empty directory for an unchanged run. */
final class FetchOutput implements AutoCloseable {
    private static final JsonMapper JSON = JsonMapper.builder().defaultPropertyInclusion(
            JsonInclude.Value.construct(JsonInclude.Include.NON_NULL, JsonInclude.Include.ALWAYS)).build();
    private final Path target;
    private final Path stage;
    private boolean published;

    FetchOutput(Path output) throws IOException {
        target = output.toAbsolutePath();
        if (Files.exists(target, java.nio.file.LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Output already exists: " + target);
        Files.createDirectories(target.getParent());
        stage = Files.createTempDirectory(target.getParent(), ".solex-fetch-");
    }

    void write(String dataset, Object input) throws IOException {
        JSON.writeValue(stage.resolve(dataset + ".json").toFile(), input);
    }

    Path publish() throws IOException {
        Files.move(stage, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        published = true;
        return target;
    }

    @Override public void close() throws IOException {
        if (!published) {
            try (var files = Files.list(stage)) {
                for (var file : files.toList()) Files.delete(file);
            }
            Files.delete(stage);
        }
    }
}
