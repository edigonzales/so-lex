package ch.so.agi.solex.rrb;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.StringJoiner;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;

final class RrbIds {
    private RrbIds() {}

    static String uuid(String key) {
        return UUID.nameUUIDFromBytes(("so-lex/rrb/" + key).getBytes(UTF_8)).toString();
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    static String pageRanges(SourceText source) {
        var ranges = new StringJoiner(",");
        for (var r : source.pages()) ranges.add(r.page() + ":" + r.start() + "-" + r.end());
        return ranges.toString();
    }
}
