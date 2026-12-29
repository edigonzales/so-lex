package ch.so.agi.solex.search;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Locale;

public final class SearchCli {
    public static void main(String[] args) throws Exception {
        if (args.length < 3 || args.length > 4)
            throw new IllegalArgumentException("search INDEX_DIR rrb|bgs QUERY [excluded-RRB|YYYY-MM-DD]");
        var corpus = FullText.Corpus.valueOf(args[1].toUpperCase(Locale.ROOT));
        try (var index = new FullText(Path.of(args[0]), corpus)) {
            var hits = corpus == FullText.Corpus.RRB
                    ? index.decisions(args[2], args.length == 4 ? args[3] : null, 10)
                    : index.provisions(args[2], args.length == 4 ? LocalDate.parse(args[3]) : LocalDate.now(), 10);
            for (var hit : hits) System.out.println(hit);
        }
    }
}
