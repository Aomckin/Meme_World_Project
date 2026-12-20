package world;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.file.*;
import java.time.*;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Local control files are scoped to one launch. There are no maintenance HTTP endpoints. */
@Component
@Order(-150)
@ConditionalOnProperty(name="world.host.run")
class PilotRuntime extends OncePerRequestFilter {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(PilotRuntime.class);
    private final ReentrantReadWriteLock gate = new ReentrantReadWriteLock(true);
    private final ConfigurableApplicationContext app;
    private final ObjectMapper json;
    private final JdbcTemplate db;
    private final Path root, control;
    private final String release;
    private final PilotBackup backups;
    private final long reserve;
    private volatile boolean ready;
    private LocalDate lastAttempt;
    private record Health(long pid, String release, boolean database, boolean media, long freeBytes,
                          boolean lowDisk, String phase, Instant checkedAt) {}
    private record Snapshot(String request, String status, String file, LocalDate date) {}

    PilotRuntime(ConfigurableApplicationContext app, ObjectMapper json, JdbcTemplate db, Members members,
                 @Value("${world.host.run}") UUID run, @Value("${world.host.release}") String release,
                 @Value("${world.instance}") String instance, @Value("${world.backup.time:}") String time,
                 @Value("${world.backup.mirror:}") String mirror,
                 @Value("${world.media.min-free-bytes:2147483648}") long reserve) throws IOException {
        this.root=Path.of(instance).toAbsolutePath().normalize();
        if (!members.pilot() || !root.equals(Path.of("../.runtime/pilot").toAbsolutePath().normalize())
                || !release.matches("[a-zA-Z0-9_-]{1,64}")) throw new IllegalStateException("Expected an independent pilot release");
        this.control=root.resolve("runs").resolve(run.toString());
        this.app=app;
        this.json=json;
        this.db=db;
        this.release=release;
        this.reserve=reserve;
        backups=new PilotBackup(root,db.getDataSource(),time,mirror,reserve);
        Path last=root.resolve("backup.json");
        if (Files.isRegularFile(last)) lastAttempt=json.readValue(last.toFile(),Snapshot.class).date();
    }

    @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
            throws IOException,ServletException {
        if (!ready || gate.isWriteLocked() || gate.hasQueuedThreads() || !gate.readLock().tryLock()) {
            res.setStatus(503);
            res.setHeader("Retry-After","15");
            res.setContentType("application/json;charset=UTF-8");
            res.getWriter().write("{\"message\":\"展馆正在维护，请稍后再试。\"}");
            return;
        }
        try { chain.doFilter(req,res); }
        finally { gate.readLock().unlock(); }
    }

    private void write(Path file, Object value) throws IOException {
        Path temporary=file.resolveSibling(file.getFileName()+".tmp");
        Files.write(temporary,json.writeValueAsBytes(value));
        Files.move(temporary,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    }

    private boolean heartbeat(String phase) throws IOException {
        boolean database;
        try { database=Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM world_registrar WHERE slot=1)",Boolean.class)); }
        catch (org.springframework.dao.DataAccessException e) { database=false; }
        Path media=root.resolve("java-media");
        boolean storage=Files.isDirectory(media,LinkOption.NOFOLLOW_LINKS) && Files.isReadable(media) && Files.isWritable(media);
        long free=Files.getFileStore(root).getUsableSpace();
        write(control.resolve("health.json"),new Health(ProcessHandle.current().pid(),release,database,storage,free,
            free<reserve,phase,Instant.now()));
        return database && storage;
    }

    @EventListener(ApplicationReadyEvent.class)
    void online() throws IOException {
        // Sample one registered original locally. No user password, session, or media URL in the probe.
        var sample=db.queryForList("SELECT object_key,sha256 FROM asset ORDER BY sha256 LIMIT 1");
        if (!sample.isEmpty()) {
            var row=sample.getFirst();
            var key=UUID.fromString((String)row.get("object_key"));
            Path original=root.resolve("java-media").resolve(key.toString());
            if (!Files.isRegularFile(original,LinkOption.NOFOLLOW_LINKS) || Files.size(original)>8388608
                    || !Pictures.verify(Files.readAllBytes(original)).digest().equals(row.get("sha256")))
                throw new IllegalStateException("Pilot media check failed");
        }
        if (!heartbeat("ready")) throw new IllegalStateException("Pilot health check failed");
        ready=true;
        LOG.info("Pilot release {} ready",release);
    }

    // Use the same single scheduler as MediaWorker. No media lease can begin while this method runs.
    @Scheduled(fixedDelay=1500)
    void maintain() throws IOException {
        if (!ready) return;
        if (Files.isRegularFile(control.resolve("stop"))) {
            ready=false;
            LOG.info("Pilot release {} stopping",release);
            Thread.ofPlatform().name("pilot-stop").start(app::close);
            return;
        }
        if (!heartbeat("ready")) return;
        var now=LocalDateTime.now();
        var command=control.resolve("backup");
        boolean manual=Files.isRegularFile(command);
        if (!manual && !backups.due(now,lastAttempt)) return;
        String request=manual ? UUID.fromString(Files.readString(command).strip()).toString() : "daily";
        if (manual) Files.delete(command);
        lastAttempt=now.toLocalDate();
        heartbeat("backup");
        Path file=null;
        String result="failed";
        try {
            gate.writeLock().lock();
            try { file=backups.snapshot(now,release); }
            finally { gate.writeLock().unlock(); }
            result="mirror-failed";
            backups.mirror(file);
            result="ok";
            LOG.info("Verified pilot backup {}",file.getFileName());
        } catch (Exception failure) {
            LOG.error("Pilot backup {}: {}",result,failure.getClass().getSimpleName());
        }
        var receipt=new Snapshot(request,result,file==null ? null : file.getFileName().toString(),lastAttempt);
        write(root.resolve("backup.json"),receipt);
        if (manual) write(control.resolve(request+".json"),receipt);
        heartbeat("ready");
    }
}
