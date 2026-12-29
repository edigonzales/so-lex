package ch.so.agi.solex.gretl;

import ch.so.agi.gretl.runtime.api.*;
import ch.so.agi.solex.search.Reindex;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import java.util.Optional;

public record SoLexReindex(String database, String schema, Path directory) {
    private static final class Builder implements ConfigBuilder<SoLexReindex> {
        String database, schema;
        Path directory;
        public SoLexReindex build() { return new SoLexReindex(database, schema, directory); }
    }

    static OperationType<SoLexReindex, Void> type() {
        return new OperationType<>("solex.reindex", "SoLexReindex", "Build and publish both Lucene indexes",
                SoLexReindex.class, Void.class, Builder::new, () -> (request, context) -> {
                    var cfg = context.config(request.database());
                    String secret = (String) cfg.get("passwordSecret");
                    try (var db = DriverManager.getConnection((String) cfg.get("jdbcUrl"), (String) cfg.get("user"),
                            secret == null ? null : context.secret(secret).reveal())) {
                        Reindex.build(db, request.schema(), request.directory(),
                                context.cancellation()::isCancellationRequested);
                    }
                    return null;
                }, List.of(
                    Fields.input("database", "string", "Database alias", true, Optional.empty(), List.of(),
                            "'solex'", Builder.class, String.class::cast, (b, v) -> b.database = v),
                    Fields.input("schema", "string", "INTERLIS schema", true, Optional.empty(), List.of(),
                            "'solex'", Builder.class, String.class::cast, (b, v) -> b.schema = v),
                    Fields.requiredPath("directory", "Persistent index directory", Builder.class, (b, v) -> b.directory = v)
                ), List.of(), """
                task('reindex', SoLexReindex) {
                    database = 'solex'
                    schema = 'solex'
                    directory = file('indexes')
                }
                """);
    }
}
