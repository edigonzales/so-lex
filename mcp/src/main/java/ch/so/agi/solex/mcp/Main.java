package ch.so.agi.solex.mcp;

import ch.so.agi.solex.search.FullText;
import ch.so.agi.solex.search.IndexGeneration;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema.*;
import java.nio.file.Path;
import java.util.Map;

public final class Main {
    public static void main(String[] args) throws Exception {
        var json = McpJsonDefaults.getMapper();
        String directory = System.getenv("SOLEX_INDEX_DIR");
        var generation = directory == null ? null : IndexGeneration.current(Path.of(directory));
        var search = generation == null ? null : generation.open(FullText.Corpus.RRB);
        final FullText bgs;
        try {
            bgs = generation == null ? null : generation.open(FullText.Corpus.BGS);
        } catch (Exception failure) {
            if (search != null) search.close();
            throw failure;
        }
        var db = new Database(required("SOLEX_JDBC_URL"), required("SOLEX_USER"),
                System.getenv("SOLEX_PASSWORD"), required("SOLEX_SCHEMA"));
        var builder = McpServer.sync(new StdioServerTransportProvider(json))
                .serverInfo("so-lex", "0.1.0")
                .capabilities(ServerCapabilities.builder().tools(false).build());
        if (search != null) {
            var tool = new SearchRrb(search, db);
            builder.toolCall(SearchRrb.definition(), (exchange, request) ->
                    invoke("search_rrb", () -> tool.call(request.arguments()),
                            "Expected a non-empty query and an optional integer limit from 1 to 10."));
        }
        for (var tool : Bgs.values()) {
            if (tool == Bgs.SEARCH && bgs == null) continue;
            builder.toolCall(tool.definition(), (exchange, request) ->
                    invoke(tool.toolName(), () -> tool.call(db, bgs, request.arguments()),
                            "Invalid arguments for " + tool.toolName()));
        }
        builder.toolCall(RrbCatalog.metadataTool(), (exchange, request) ->
                invoke("rrb_metadata", () -> RrbCatalog.metadata(db, request.arguments()),
                        "Expected optional metadata filters, inclusive ISO dates and page >= 1."));
        builder.toolCall(RrbCatalog.documentsTool(), (exchange, request) ->
                invoke("get_rrb_documents", () -> RrbCatalog.documents(db, request.arguments()),
                        "Expected a non-empty rrb."));
        for (var document : RrbDocument.values()) {
            builder.toolCall(document.definition(), (exchange, request) ->
                    invoke(document.name(), () -> document.call(db, request.arguments()),
                            "Invalid arguments. Check rrb and the number or element_id selector."));
        }
        builder.toolCall(LegalLookup.referencesTool(), (exchange, request) ->
                invoke("get_rrb_references", () -> LegalLookup.references(db, request.arguments()),
                        "Expected rrb, optional element_id and optional boolean include_children."));
        builder.toolCall(LegalLookup.provisionTool(), (exchange, request) ->
                invoke("read_provision", () -> LegalLookup.provision(db, request.arguments()),
                        "Expected version_id and either element_id or a provision address."));
        for (var tool : Incoming.values()) {
            builder.toolCall(tool.definition(), (exchange, request) ->
                    invoke(tool.name(), () -> tool.call(db, request.arguments()),
                            "Invalid arguments for " + tool.name()));
        }
        for (var tool : Related.values()) {
            builder.toolCall(tool.definition(), (exchange, request) ->
                    invoke(tool.name(), () -> tool.call(db, request.arguments()),
                            "Invalid arguments for " + tool.name()));
        }
        var server = builder.build();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.close();
            try (search; bgs) { } catch (java.io.IOException e) { System.err.println("Index close failed"); }
        }));
    }

    private static CallToolResult invoke(String name, java.util.concurrent.Callable<Map<String, Object>> action,
                                         String invalid) {
        try {
            var result = action.call();
            return CallToolResult.builder().structuredContent(result)
                    .addTextContent(McpJsonDefaults.getMapper().writeValueAsString(result)).isError(false).build();
        } catch (IllegalArgumentException e) {
            return error(invalid);
        } catch (Exception e) {
            System.err.println(name + " failed (" + e.getClass().getSimpleName() + ")");
            return error("SO-LEX lookup failed. Check PostgreSQL and, for search, the active index generation.");
        }
    }

    private static CallToolResult error(String message) {
        return CallToolResult.builder().isError(true).addTextContent(message).build();
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException("Missing " + name);
        return value;
    }
}
