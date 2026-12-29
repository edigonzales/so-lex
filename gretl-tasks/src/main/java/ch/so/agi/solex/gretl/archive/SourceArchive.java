package ch.so.agi.solex.gretl.archive;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

/** Shared by the GRETL fetch and cleanup tasks. Only one writing job may run at a time. */
public final class SourceArchive {
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");
    private final Path root;

    public SourceArchive(Path root) {
        this.root = root;
    }

    private static void checkHash(String hash) {
        if (!HASH.matcher(hash).matches()) throw new IllegalArgumentException("Invalid SHA-256: " + hash);
    }

    public Path resolve(String hash) throws IOException {
        checkHash(hash);
        Path bucket = root.resolve(hash.substring(0, 2));
        if (Files.isSymbolicLink(bucket)) throw new IOException("Linked archive directory: " + bucket);
        return bucket.resolve(hash + ".bin");
    }

    /** The caller owns the input stream. A failed download never publishes a partial file. */
    public String store(InputStream input) throws IOException {
        Files.createDirectories(root);
        Path temp = Files.createTempFile(root, ".download-", ".part");
        try {
            String hash;
            try (var out = Files.newOutputStream(temp)) {
                hash = copyAndHash(input, out);
            }
            Path target = resolve(hash);
            if (!verify(hash)) {
                Files.createDirectories(target.getParent());
                Files.move(temp, target, ATOMIC_MOVE, REPLACE_EXISTING);
            }
            return hash;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public boolean verify(String hash) throws IOException {
        Path file = resolve(hash);
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) return false;
        try (var in = Files.newInputStream(file, NOFOLLOW_LINKS)) {
            return hash.equals(copyAndHash(in, OutputStream.nullOutputStream()));
        }
    }

    public byte[] read(String hash) throws IOException {
        try (var input = Files.newInputStream(resolve(hash), NOFOLLOW_LINKS)) {
            byte[] bytes = input.readAllBytes();
            if (!hash.equals(HexFormat.of().formatHex(sha256().digest(bytes))))
                throw new IOException("Archive checksum mismatch: " + hash);
            return bytes;
        }
    }

    private static String copyAndHash(InputStream in, OutputStream out) throws IOException {
        var digest = sha256();
        in.transferTo(new DigestOutputStream(out, digest));
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    /** Both sets must come from complete, successful inventory exports. */
    public Set<String> unreferenced(Set<String> rrb, Set<String> bgs) throws IOException {
        rrb.forEach(SourceArchive::checkHash);
        bgs.forEach(SourceArchive::checkHash);
        var candidates = new TreeSet<String>();
        try (var paths = Files.find(root, 2, (path, attrs) -> attrs.isRegularFile())) {
            for (var it = paths.iterator(); it.hasNext();) {
                Path file = it.next();
                String name = file.getFileName().toString();
                if (!name.endsWith(".bin")) continue;
                String hash = name.substring(0, name.length() - 4);
                if (HASH.matcher(hash).matches() && file.getParent().equals(root.resolve(hash.substring(0, 2)))
                        && !rrb.contains(hash) && !bgs.contains(hash)) candidates.add(hash);
            }
        }
        return candidates;
    }

    /** Recheck the preview against both current inventories before deleting anything. */
    public Set<String> removeUnreferenced(Set<String> preview, Set<String> rrb, Set<String> bgs)
            throws IOException {
        preview.forEach(SourceArchive::checkHash);
        var candidates = unreferenced(rrb, bgs);
        candidates.retainAll(preview);
        for (String hash : candidates) Files.delete(resolve(hash));
        return candidates;
    }
}
