package world;

import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;
import org.springframework.boot.SpringApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Child JVM only. Stop without shutdown hooks at a known durable boundary. */
public class RecoveryProbe {
    public static void main(String[] args) throws Exception {
        String mode = args[0];
        String key = UUID.fromString(args[1]).toString();
        String root = Path.of(args[2]).toAbsolutePath().toString();
        try (var context = SpringApplication.run(World.class,
            "--spring.datasource.url=jdbc:mysql://127.0.0.1:13317/world_java_test?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
            "--world.worker.enabled=false", "--server.port=0", "--world.media=" + root,
            "--spring.main.banner-mode=off", "--logging.level.root=WARN")) {
            var db = context.getBean(JdbcTemplate.class);
            if (!"world_java_test:13317:world@127.0.0.1".equals(db.queryForObject(
                    "SELECT CONCAT(DATABASE(),':',@@port,':',CURRENT_USER())", String.class))) {
                throw new IllegalStateException("Not the isolated test database");
            }
            if (mode.equals("interrupt")) {
                var faultyStore = new PrivateStore(root) {
                    @Override void delete(String source) throws IOException { throw new IOException("injected first cleanup failure"); }
                };
                var jobs = new MediaJobs(db, context.getBean(TransactionTemplate.class), faultyStore);
                faultyStore.put(key, new byte[]{1,2,3});
                jobs.enqueue("DELETE", key);
                jobs.runOne();
                if (!jobs.status().getFirst().state().equals("RETRY_WAIT")) throw new IllegalStateException("Did not persist failure");
                Runtime.getRuntime().halt(81);
            }
            if (!mode.equals("recover")) throw new IllegalArgumentException(mode);
            var jobs = context.getBean(MediaJobs.class);
            if (!jobs.runOne() || !jobs.status().getFirst().state().equals("SUCCEEDED")) {
                throw new IllegalStateException("Persisted cleanup did not complete");
            }
        }
    }
}
