package world;

import java.io.IOException;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import javax.sql.DataSource;

/** A scheduled snapshot is taken with requests drained and the single media worker paused. */
final class PilotBackup {
    private final Path media;
    private final Path directory;
    private final Path mirror;
    private final LocalTime after;
    private final long reserve;
    private final DataSource db;

    PilotBackup(Path root, DataSource db, String time, String copyTo, long reserve) {
        this.media = root.resolve("java-media");
        this.directory = root.resolve("backups");
        this.after = time.isEmpty() ? null : LocalTime.parse(time,DateTimeFormatter.ofPattern("HH:mm").withResolverStyle(java.time.format.ResolverStyle.STRICT));
        this.mirror = copyTo.isEmpty() ? null : Path.of(copyTo);
        if (mirror!=null && (!mirror.isAbsolute() || mirror.getRoot().equals(root.getRoot())))
            throw new IllegalArgumentException("Backup mirror must be an absolute path on another volume");
        this.reserve = reserve;
        this.db = db;
    }

    boolean due(LocalDateTime now, LocalDate lastSuccess) {
        return after!=null && !now.toLocalTime().isBefore(after) && !now.toLocalDate().equals(lastSuccess);
    }

    Path snapshot(LocalDateTime now, String version) throws Exception {
        Files.createDirectories(directory);
        try (var connection = db.getConnection()) {
            long estimate;
            try (var statement=connection.createStatement(); var row=statement.executeQuery("SELECT COALESCE(SUM(byte_size),0) FROM asset")) {
                row.next();
                estimate = row.getLong(1) + 16L*1024*1024;
            }
            if (Files.getFileStore(directory).getUsableSpace() - estimate < reserve)
                throw new IOException("Insufficient free space to start backup");
            var destination = directory.resolve("pilot-"+now.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))+"-"+version+"-"+UUID.randomUUID()+".mwworld");
            WorldArchive.backup(connection,media,destination);
            return destination;
        }
    }

    void mirror(Path source) throws Exception {
        if (mirror==null) return;
        if (!Files.isDirectory(mirror,LinkOption.NOFOLLOW_LINKS) || !mirror.toRealPath().equals(mirror)
                || Files.getFileStore(source).equals(Files.getFileStore(mirror)))
            throw new IOException("Backup mirror unavailable or not independent");
        verifiedCopy(source,mirror);
    }

    static void verifiedCopy(Path source, Path folder) throws Exception {
        Path destination = folder.resolve(source.getFileName());
        Path stage = Files.createTempFile(folder,"pilot-",".partial");
        try {
            try (var output=Files.newOutputStream(stage,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)) {
                Files.copy(source,output);
            }
            WorldArchive.check(stage);
            if (Files.mismatch(source,stage)!=-1) throw new IOException("Backup mirror differs");
            Files.move(stage,destination);
        } finally {
            if (Files.isRegularFile(stage,LinkOption.NOFOLLOW_LINKS) && stage.toRealPath().equals(stage)) Files.delete(stage);
        }
    }
}
