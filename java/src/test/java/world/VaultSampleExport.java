package world;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.sql.DriverManager;
import java.util.*;

/** One explicitly requested offline snapshot, never invoked by the application or normal tests. */
final class VaultSampleExport {
    @Test
    @EnabledIfSystemProperty(named="world.export", matches="originals-200")
    void export() throws Exception {
        Path base = Path.of("..").toRealPath();
        Path vault = base.resolveSibling("Meme Vault").resolve("data");
        Path runtime = base.resolve(".runtime");
        Path target = runtime.resolve("java-study");
        if (!base.endsWith("Meme World Project") || !plain(runtime, true) || !plain(vault, true)
                || !plain(vault.resolve("images"), true) || !Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Expected local folders and an unused study destination");
        }
        Path db = vault.resolve("meme_vault.db");
        var before = snapshot(db);
        var stage = Files.createTempDirectory(runtime, "study-pending-");
        var list = new ArrayList<Study.Piece>();
        var hashes = new HashSet<String>();
        long bytes = 0;
        // Only indexed images of the default meme vault, not thumbnails, other vaults or attachments.
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + db.toUri().toASCIIString() + "?mode=ro&immutable=1");
             var select = connection.createStatement()) {
            select.execute("PRAGMA query_only=ON");
            select.execute("PRAGMA trusted_schema=OFF");
            select.execute("PRAGMA temp_store=MEMORY");
            try (var rows = select.executeQuery("""
                SELECT i.stored_filename, i.file_hash FROM meme_images i
                JOIN memes m ON m.id=i.meme_id AND m.vault_id=i.vault_id
                JOIN vaults v ON v.id=m.vault_id
                WHERE TRIM(COALESCE(v.storage_path,''))='' AND i.mime_type IN ('image/png','image/jpeg')
                  AND i.width>0 AND i.height>0 AND i.width*i.height<=12000000
                  AND MAX(i.width,i.height)<=3*MIN(i.width,i.height) AND i.file_size BETWEEN 1 AND 8388608
                ORDER BY random()
                """)) {
                while (list.size() < Study.COUNT && rows.next()) {
                    String filename = rows.getString(1);
                    if (!filename.matches("[a-f0-9]{32}\\.(jpg|png)")) continue;
                    Path file = vault.resolve("images").resolve(filename);
                    if (!plain(file, false) || Files.size(file) > 8_388_608) continue;
                    byte[] data;
                    try (var in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) { data = in.readNBytes(8_388_609); }
                    Pictures.Info info;
                    try { info = Pictures.verify(data); }
                    catch (Problem invalidImage) { continue; }
                    if (!Study.fits(info.width(), info.height()) || !info.digest().equals(rows.getString(2))
                            || !hashes.add(info.digest())) continue;
                    int id = list.size() + 1;
                    Path original = stage.resolve(id + ".original");
                    Files.write(original, data, StandardOpenOption.CREATE_NEW);
                    if (Files.mismatch(original, file) != -1) throw new IOException("Original changed during export");
                    Files.write(stage.resolve(id + ".png"), Pictures.thumbnail(data), StandardOpenOption.CREATE_NEW);
                    list.add(new Study.Piece(id, info.width(), info.height(), info.mime()));
                    bytes += data.length;
                }
            }
        }
        if (!before.equals(snapshot(db)) || list.size() != Study.COUNT) {
            throw new IOException("Source changed or insufficient suitable originals. Snapshot not published.");
        }
        new ObjectMapper().writeValue(stage.resolve("manifest.json").toFile(), list);
        if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException("Existing study");
        Files.move(stage, target, StandardCopyOption.ATOMIC_MOVE);
        System.out.printf(Locale.ROOT, "PASS %d distinct originals, %d bytes, longest ratio %.3f, source unchanged%n",
            list.size(), bytes, list.stream().mapToDouble(p -> (double)Math.max(p.width(),p.height()) / Math.min(p.width(),p.height())).max().orElseThrow());
    }

    private static boolean plain(Path path, boolean directory) throws IOException {
        return (directory ? Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) : Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
            && path.toRealPath().equals(path);
    }

    private static List<?> snapshot(Path db) throws IOException {
        for (String suffix : List.of("-wal", "-shm", "-journal")) {
            if (!Files.notExists(db.resolveSibling(db.getFileName()+suffix), LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Close Vault before sampling. Do not remove transaction files.");
        }
        if (!plain(db, false)) throw new IOException("Expected unlinked Vault database");
        var a = Files.readAttributes(db, BasicFileAttributes.class);
        try (var in = Files.newInputStream(db)) {
            return Arrays.asList(a.fileKey(), a.size(), a.lastModifiedTime(), HexFormat.of().formatHex(in.readNBytes(100)));
        }
    }
}
