package ch.so.agi.solex.gretl;

import ch.so.agi.gretl.runtime.api.ConfigBuilder;
import ch.so.agi.gretl.runtime.api.Fields;
import ch.so.agi.gretl.runtime.api.OperationType;
import ch.so.agi.solex.search.IndexGeneration;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

public record SoLexIndexCleanup(Path directory, boolean dryRun) {
    private static final class Builder implements ConfigBuilder<SoLexIndexCleanup> {
        Path directory;
        boolean dryRun = true;
        public SoLexIndexCleanup build() { return new SoLexIndexCleanup(directory, dryRun); }
    }

    static OperationType<SoLexIndexCleanup, Void> type() {
        return new OperationType<>("solex.index-cleanup", "SoLexIndexCleanup",
                "Preview or remove old index generations with readers stopped",
                SoLexIndexCleanup.class, Void.class, Builder::new, () -> (request, context) -> {
                    IndexGeneration.cleanup(request.directory(), request.dryRun(), context.log()::info);
                    return null;
                }, List.of(
                    Fields.requiredPath("directory", "Index root", Builder.class, (b,v) -> b.directory = v),
                    Fields.input("dryRun", "boolean", "Only list obsolete generations", false, Optional.of(true),
                            List.of(), "dryRun = true", Builder.class, Boolean.class::cast, (b,v) -> b.dryRun = v)
                ), List.of(), """
                task('cleanupIndexes', SoLexIndexCleanup) {
                    directory = file('indexes')
                    dryRun = true
                }
                """);
    }
}
