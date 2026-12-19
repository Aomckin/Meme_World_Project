package world;

import java.io.IOException;
import java.util.List;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class MediaJobs {
    record Status(long id, String kind, String state, int attempts, int failures, String error) {}
    record Lease(long id, String kind, String source, int number) {
        String output() { return source + "-" + number + ".png"; }
    }

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final PrivateStore store;

    MediaJobs(JdbcTemplate db, TransactionTemplate tx, PrivateStore store) {
        this.db = db;
        this.tx = tx;
        this.store = store;
    }

    void enqueue(String kind, String source) {
        db.update("INSERT INTO media_job(kind,source_key) VALUES(?,?) ON DUPLICATE KEY UPDATE id=id", kind, source);
    }

    void reap() {
        tx.executeWithoutResult(status -> {
            List<String> keys = db.queryForList("""
                SELECT object_key FROM upload_attempt WHERE state='WRITING' AND expires_at<=CURRENT_TIMESTAMP(6)
                ORDER BY expires_at LIMIT 32 FOR UPDATE SKIP LOCKED
                """, String.class);
            for (String key : keys) {
                db.update("UPDATE upload_attempt SET state='ABANDONED' WHERE object_key=?", key);
                enqueue("DELETE", key);
            }
        });
    }

    Lease claim() {
        return tx.execute(status -> {
            var due = db.query("""
                SELECT id,kind,source_key,attempt_no FROM media_job
                WHERE state IN ('PENDING','RETRY_WAIT','RUNNING') AND due_at<=CURRENT_TIMESTAMP(6)
                ORDER BY due_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
                """, (r, i) -> new Lease(r.getLong(1), r.getString(2), r.getString(3), r.getInt(4)+1));
            if (due.isEmpty()) return null;
            Lease lease = due.getFirst();
            if (lease.kind().equals("THUMB") && lease.number() > 1) {
                // The previous attempt may have crashed between writing the image and publishing it.
                enqueue("DELETE", new Lease(lease.id(), lease.kind(), lease.source(), lease.number()-1).output());
            }
            db.update("""
                UPDATE media_job SET state='RUNNING',attempt_no=?,due_at=CURRENT_TIMESTAMP(6)+INTERVAL 60 SECOND WHERE id=?
                """, lease.number(), lease.id());
            return lease;
        });
    }

    boolean runOne() {
        Lease lease = claim();
        if (lease == null) return false;
        execute(lease);
        return true;
    }

    void execute(Lease lease) {
        String output = null;
        try {
            if (lease.kind().equals("THUMB")) {
                output = lease.output();
                store.put(output, Pictures.thumbnail(store.read(lease.source())));
            } else {
                if (referenced(lease.source())) {
                    db.update("""
                        UPDATE media_job SET state='MANUAL',last_error='REFERENCED' WHERE id=? AND attempt_no=? AND state='RUNNING'
                        """, lease.id(), lease.number());
                    return;
                }
                store.delete(lease.source());
            }
        } catch (IOException failed) {
            LoggerFactory.getLogger(MediaJobs.class).warn("Media job {} attempt {} failed: {}", lease.id(), lease.number(), failed.toString());
            db.update("""
                UPDATE media_job SET state=IF(failures>=2,'MANUAL','RETRY_WAIT'),
                  due_at=TIMESTAMPADD(SECOND, IF(failures=0,2,10), CURRENT_TIMESTAMP(6)),
                  failures=failures+1,last_error=? WHERE id=? AND attempt_no=? AND state='RUNNING'
                """, failed.getClass().getSimpleName(), lease.id(), lease.number());
            return;
        }
        int updated = db.update("""
            UPDATE media_job SET state='SUCCEEDED',output_key=?,last_error=NULL
            WHERE id=? AND attempt_no=? AND state='RUNNING'
            """, output, lease.id(), lease.number());
        if (updated == 0 && output != null && !referenced(output)) reopenCleanup(output);
    }

    private boolean referenced(String key) {
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM asset WHERE object_key=?) OR
                   EXISTS(SELECT 1 FROM media_job WHERE output_key=? AND state='SUCCEEDED') OR
                   EXISTS(SELECT 1 FROM upload_attempt WHERE object_key=? AND state='WRITING')
            """, Boolean.class, key, key, key));
    }

    void reopenCleanup(String key) {
        db.update("""
            INSERT INTO media_job(kind,source_key) VALUES('DELETE',?)
            ON DUPLICATE KEY UPDATE due_at=IF(state IN ('SUCCEEDED','RUNNING'),CURRENT_TIMESTAMP(6),due_at),
                state=IF(state IN ('SUCCEEDED','RUNNING'),'PENDING',state)
            """, key);
    }

    List<Status> status() {
        return db.query("SELECT id,kind,state,attempt_no,failures,last_error FROM media_job ORDER BY id DESC LIMIT 100",
            (r,i) -> new Status(r.getLong(1), r.getString(2), r.getString(3), r.getInt(4), r.getInt(5), r.getString(6)));
    }

    void retry(long id) {
        if (db.update("""
            UPDATE media_job SET state='PENDING',failures=0,due_at=CURRENT_TIMESTAMP(6) WHERE id=? AND state='MANUAL'
            """, id) == 0) throw new Problem(409, "仅允许重试待人工处理的任务。");
    }
}

@Component
@ConditionalOnProperty(name="world.worker.enabled", havingValue="true")
class MediaWorker {
    private final MediaJobs jobs;
    MediaWorker(MediaJobs jobs) { this.jobs = jobs; }

    @Scheduled(fixedDelayString="${world.worker.delay}")
    void tick() {
        jobs.reap();
        for (int i=0; i<16; i++) {
            if (!jobs.runOne()) break;
        }
    }
}
