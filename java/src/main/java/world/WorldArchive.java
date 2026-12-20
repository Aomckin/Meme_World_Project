package world;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.sql.*;
import java.util.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/** Offline only. The archive contains data, never SQL, connection settings or paths to extract. */
final class WorldArchive {
    private static final Path RUNTIME = Path.of("../.runtime").toAbsolutePath().normalize();
    private static final ClassPathResource SCHEMA = new ClassPathResource("schema.sql");
    private static final String MAGIC = "Meme World / server / 1";
    // Foreign keys stay enabled during restore. New tables must be reviewed before changing the format.
    private static final List<String> TABLES = List.of("world_registrar", "world_member", "asset", "artifact", "collection_entry",
        "collection_time", "collection_tag", "collection_folder", "folder_entry", "exhibition", "exhibit",
        "upload_attempt", "media_job", "exhibition_revision", "curation_hint", "curation_request", "museum", "artifact_report", "moderation_action",
        "museum_style", "pilot_feedback", "artifact_accession", "exhibition_opening", "collection_reflection", "museum_identity");

    static void run(String[] args) {
        try {
            if (args.length==2 && args[1].equals("schema")) {
                System.out.println(schemaId());
                return;
            }
            boolean initialize = args[0].equals("init-registrar");
            require(args.length == 3 || (!initialize && args.length == 4), "Expected archive backup|check|restore FILE [instance] or init-registrar INSTANCE NAME");
            Path file = initialize ? null : Path.of(args[2]).toAbsolutePath().normalize();
            if (!initialize && args[1].equals("check")) { check(file); return; }
            boolean restore = !initialize && args[1].equals("restore");
            require(initialize || restore || args[1].equals("backup"), "Unknown operation");
            String instance = initialize ? args[1] : args.length == 4 ? args[3] : "main";
            boolean test = instance.matches("browser-[0-9a-f]{32}");
            boolean pilot = instance.equals("pilot");
            boolean recovered = instance.matches("copy-[a-z0-9][a-z0-9_-]{0,39}");
            require(instance.equals("main") || pilot || test || recovered, "Invalid instance name");
            require(!initialize || pilot, "Registrar initialization requires an isolated pilot");
            require(!restore || recovered, "Restore is restricted to a new recovery instance");
            if (restore) check(file);
            Path root = recovered || pilot ? RUNTIME.resolve(instance) : RUNTIME;
            Path mysql = root.resolve("java-mysql");
            Path media = root.resolve(test ? instance : "java-media");
            int port = pilot ? 13319 : recovered ? 13318 : 13317;
            String schema = pilot ? "world_java_pilot" : test ? "world_java_test" : "world_java_demo";
            var settings = new Properties();
            try (var in = Files.newInputStream(mysql.resolve("client.properties"))) { settings.load(in); }
            String url = "jdbc:mysql://127.0.0.1:" + port + "/" + schema
                + "?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&tinyInt1isBit=false&connectTimeout=5000";
            try (var db = DriverManager.getConnection(url,"world",settings.getProperty("spring.datasource.password"));
                 var sql = db.createStatement()) {
                // MySQL on Windows can report a lossy @@datadir for non-ASCII paths. Compare the instance UUID instead.
                var identity = new Properties();
                try (var in = Files.newInputStream(mysql.resolve("data/auto.cnf"))) { identity.load(in); }
                try (var row = sql.executeQuery("SELECT DATABASE(), @@port, CURRENT_USER(), @@server_uuid")) {
                    require(row.next() && schema.equals(row.getString(1)) && row.getInt(2) == port
                        && "world@127.0.0.1".equals(row.getString(3)) && row.getString(4).equals(identity.getProperty("server-uuid")),
                        "Wrong MySQL instance");
                }
                if (initialize) {
                    ScriptUtils.executeSqlScript(db,SCHEMA);
                    try (var rows = sql.executeQuery("SELECT EXISTS(SELECT 1 FROM world_registrar) OR EXISTS(SELECT 1 FROM world_member) OR EXISTS(SELECT 1 FROM artifact)")) {
                        require(rows.next() && !rows.getBoolean(1),"Registrar already initialized or gallery is not empty; no changes made");
                    }
                    String name = Members.handle(args[2]);
                    require(name != null && !Members.RESERVED.contains(name), "Invalid or reserved registrar name");
                    // The launcher reads and confirms the password with masked input. Never pass it as a JVM argument.
                    require(System.console()==null, "Use pilot.ps1 init from an interactive terminal");
                    String password = new BufferedReader(new InputStreamReader(System.in,StandardCharsets.UTF_8)).readLine();
                    require(Members.validNewPassword(password), "Use at least 12 characters and at most 72 UTF-8 bytes");
                    try (var insert = db.prepareStatement("INSERT INTO world_registrar(slot,username,password_hash) VALUES(1,?,?)")) {
                        insert.setString(1,name);
                        insert.setString(2,new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode(password));
                        insert.executeUpdate();
                    }
                    System.out.println("Registrar initialized. No demo logins available.");
                } else if (restore) restore(db,media,file);
                else backup(db,media,file);
            }
        } catch (Exception failure) {
            // Do not print JDBC diagnostics containing row data or credentials.
            String reason = failure.getClass() == IOException.class ? failure.getMessage() : failure.getClass().getSimpleName();
            System.err.println("Offline operation failed: " + reason);
            System.exit(1);
        }
    }

    private static void require(boolean ok, String reason) throws IOException {
        if (!ok) throw new IOException(reason);
    }

    private static MessageDigest sha() throws NoSuchAlgorithmException { return MessageDigest.getInstance("SHA-256"); }

    static String schemaId() throws Exception {
        String schema = SCHEMA.getContentAsString(StandardCharsets.UTF_8).replace("\r\n","\n");
        return HexFormat.of().formatHex(sha().digest(schema.getBytes(StandardCharsets.UTF_8)));
    }

    private static void header(DataInputStream in) throws Exception {
        require(MAGIC.equals(in.readUTF()) && schemaId().equals(in.readUTF()), "Unexpected archive format or schema version");
    }

    // Early, database-free integrity check. The restore stream is independently checked before commit.
    static void check(Path file) throws Exception {
        require(Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS), "Not a regular backup file");
        long remaining = Files.size(file)-32;
        var hash = sha();
        try (var data = new DigestInputStream(new BufferedInputStream(Files.newInputStream(file)),hash);
             var in = new DataInputStream(data)) {
            byte[] block = new byte[65536];
            while (remaining > 0) {
                int n = (int)Math.min(remaining,block.length);
                in.readFully(block,0,n);
                remaining -= n;
            }
            checksum(in,data);
        }
        try (var in = new DataInputStream(Files.newInputStream(file))) { header(in); }
        System.out.println("PASS archive header and SHA-256 (integrity only, not authenticity)");
    }

    private static void checksum(DataInputStream in, DigestInputStream data) throws IOException {
        data.on(false);
        require(MessageDigest.isEqual(data.getMessageDigest().digest(),in.readNBytes(32)) && in.read() == -1,
            "Archive is damaged or incomplete");
    }

    private static Set<String> tables(Connection db) throws SQLException {
        var result = new HashSet<String>();
        try (var s = db.createStatement(); var rows = s.executeQuery("SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE()")) {
            while (rows.next()) result.add(rows.getString(1));
        }
        return result;
    }

    static void backup(Connection db, Path media, Path file) throws Exception {
        require(Files.isDirectory(media,LinkOption.NOFOLLOW_LINKS) && media.toRealPath().equals(media.toAbsolutePath().normalize()), "Missing or linked media directory");
        require(tables(db).equals(Set.copyOf(TABLES)), "Unexpected table set; use the matching version of World");
        Path destination = file.toAbsolutePath().normalize();
        Path directory = destination.getParent().toRealPath();
        require(directory.equals(destination.getParent()) && Files.notExists(destination,LinkOption.NOFOLLOW_LINKS),
            "Expected a new backup name in a real directory");
        // Never give an interrupted write a final filename. Only our checked, private staging file may be removed.
        Path stage = Files.createTempFile(directory,"world-",".mwworld.partial");
        require(stage.toRealPath().getParent().equals(directory) && !stage.equals(destination), "Unexpected staging path");
        try {
            snapshot(db,media,stage);
            check(stage);
            Files.move(stage,destination); // same directory, no REPLACE_EXISTING
        } catch (Exception failure) {
            if (Files.isRegularFile(stage,LinkOption.NOFOLLOW_LINKS) && stage.toRealPath().equals(stage)) Files.delete(stage);
            throw failure;
        }
        System.out.println("PASS paired backup: " + TABLES.size() + " tables and referenced media");
    }

    private static void snapshot(Connection db, Path media, Path stage) throws Exception {
        db.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
        db.setReadOnly(true);
        db.setAutoCommit(false);
        try (var s = db.createStatement()) {
            try (var rows = s.executeQuery("SELECT EXISTS(SELECT 1 FROM upload_attempt WHERE state='WRITING') OR EXISTS(SELECT 1 FROM media_job WHERE state='RUNNING')")) {
                rows.next();
                require(!rows.getBoolean(1), "Unfinished writes or leases; run the gallery until settled, then stop it and retry");
            }
            var hash = sha();
            try (var data = new DigestOutputStream(new BufferedOutputStream(Files.newOutputStream(stage,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)),hash);
                 var out = new DataOutputStream(data)) {
                out.writeUTF(MAGIC);
                out.writeUTF(schemaId());
                for (String table : TABLES) writeTable(s,table,out);
                files(s,media,out,null);
                data.on(false);
                out.write(hash.digest());
            }
        } finally { db.rollback(); }
    }

    private static void writeTable(Statement s, String table, DataOutputStream out) throws Exception {
        out.writeUTF(table);
        try (var rows = s.executeQuery("SELECT * FROM " + table)) {
            var meta = rows.getMetaData();
            int n = meta.getColumnCount();
            out.writeInt(n);
            for (int i=1; i<=n; i++) out.writeUTF(meta.getColumnName(i));
            while (rows.next()) {
                out.writeBoolean(true);
                for (int i=1; i<=n; i++) {
                    // The pilot's pooled connector maps MySQL BOOLEAN to BIT, unlike the offline connection.
                    String value = switch (meta.getColumnType(i)) {
                        case Types.BINARY -> HexFormat.of().formatHex(rows.getBytes(i));
                        case Types.BIT, Types.BOOLEAN -> rows.getBoolean(i) ? "1" : "0";
                        default -> rows.getString(i);
                    };
                    out.writeBoolean(value != null);
                    if (value != null) out.writeUTF(value);
                }
            }
            out.writeBoolean(false);
        }
    }

    static void restore(Connection db, Path media, Path file) throws Exception {
        require(tables(db).isEmpty() && Files.notExists(media,LinkOption.NOFOLLOW_LINKS), "Restore requires an unused database and media destination");
        try (var data = new DigestInputStream(new BufferedInputStream(Files.newInputStream(file)),sha());
             var in = new DataInputStream(data)) {
            header(in);
            Files.createDirectory(media);
            ScriptUtils.executeSqlScript(db,SCHEMA);
            db.setAutoCommit(false);
            try (var s = db.createStatement()) {
                for (String table : TABLES) readTable(db,table,in);
                files(s,media,null,in);
                checksum(in,data);
                db.commit();
            } catch (Exception e) {
                db.rollback();
                throw e;
            }
        }
        System.out.println("PASS restored " + TABLES.size() + " tables; foreign keys and media verified");
    }

    private static void readTable(Connection db, String table, DataInputStream in) throws Exception {
        require(in.readUTF().equals(table), "Unexpected table order");
        int n = in.readInt();
        Set<Integer> binary = new HashSet<>();
        try (var s = db.createStatement(); var empty = s.executeQuery("SELECT * FROM " + table + " LIMIT 0")) {
            var meta = empty.getMetaData();
            require(n == meta.getColumnCount(), "Unexpected number of columns");
            for (int i=1; i<=n; i++) {
                require(meta.getColumnName(i).equals(in.readUTF()), "Unexpected column layout");
                if (meta.getColumnType(i) == Types.BINARY) binary.add(i);
            }
        }
        String params = String.join(",", Collections.nCopies(n,"?"));
        try (var insert = db.prepareStatement("INSERT INTO " + table + " VALUES (" + params + ")")) {
            while (in.readBoolean()) {
                for (int i=1; i<=n; i++) {
                    if (!in.readBoolean()) insert.setNull(i,Types.NULL);
                    else if (binary.contains(i)) insert.setBytes(i,HexFormat.of().parseHex(in.readUTF()));
                    else insert.setString(i,in.readUTF());
                }
                require(insert.executeUpdate() == 1, "Failed to restore a row");
            }
        }
    }

    // The database, not the directory listing, defines the file set (including suspended works).
    // Files appear in deterministic order. No filenames from the archive are used as paths unchecked.
    private static void files(Statement s, Path media, DataOutputStream out, DataInputStream in) throws Exception {
        int originals = 0, thumbs = 0;
        try (var rows = s.executeQuery("""
            SELECT a.object_key,a.sha256,a.byte_size,a.mime,a.width,a.height,j.state,j.attempt_no,j.output_key
            FROM asset a LEFT JOIN media_job j ON j.kind='THUMB' AND j.source_key=a.object_key ORDER BY a.sha256
            """)) {
            while (rows.next()) {
                String key = rows.getString(1);
                require(UUID.fromString(key).toString().equals(key), "Invalid object key");
                byte[] bytes = content(media.resolve(key),in,out);
                var picture = Pictures.verify(bytes);
                require(bytes.length == rows.getInt(3) && picture.digest().equals(rows.getString(2))
                    && picture.mime().equals(rows.getString(4)) && picture.width() == rows.getInt(5) && picture.height() == rows.getInt(6),
                    "Original does not match its asset record");
                originals++;
                require(rows.getString(7) != null, "Missing thumbnail task");
                if ("SUCCEEDED".equals(rows.getString(7))) {
                    String thumb = key + "-" + rows.getInt(8) + ".png";
                    require(thumb.equals(rows.getString(9)), "Unexpected thumbnail key");
                    var preview = Pictures.verify(content(media.resolve(thumb),in,out));
                    require(preview.mime().equals("image/png") && Math.max(preview.width(),preview.height()) <= 640, "Invalid thumbnail");
                    thumbs++;
                }
            }
        }
        System.out.printf("Media: %d original(s), %d completed thumbnail(s)%n", originals, thumbs);
    }

    private static byte[] content(Path path, DataInputStream in, DataOutputStream out) throws IOException {
        if (out != null) {
            require(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) && Files.size(path) <= 8388608, "Missing, linked or oversized media");
            byte[] bytes = Files.readAllBytes(path);
            out.writeInt(bytes.length);
            out.write(bytes);
            return bytes;
        }
        int length = in.readInt();
        require(length > 0 && length <= 8388608, "Invalid media length");
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        Files.write(path,bytes,StandardOpenOption.CREATE_NEW);
        return bytes;
    }
}
