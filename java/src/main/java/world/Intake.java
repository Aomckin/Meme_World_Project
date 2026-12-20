package world;

import java.io.IOException;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class Intake {
    record Receipt(long artifactId, boolean matched) {}
    record Attempt(String key, String digest, String title, String state, Long artifact) {}

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final Catalog catalog;
    private final PrivateStore store;
    private final MediaJobs jobs;

    Intake(JdbcTemplate db, TransactionTemplate tx, Catalog catalog, PrivateStore store, MediaJobs jobs) {
        this.db = db;
        this.tx = tx;
        this.catalog = catalog;
        this.store = store;
        this.jobs = jobs;
    }

    Receipt contribute(String user, UUID requestId, String title, byte[] content) throws IOException {
        title = title.strip();
        if (title.isEmpty() || title.length() > 120) throw new Problem(422, "标题需为 1–120 字。");
        var image = Pictures.verify(content);
        var key = UUID.randomUUID().toString();
        var request = requestId.toString();
        String finalTitle = title;
        // The attempt must outlive a rollback or process death after the external write.
        Attempt attempt = tx.execute(status -> {
            db.update("""
                INSERT INTO upload_attempt(username,request_id,object_key,sha256,title,state,expires_at)
                VALUES(?,?,?,?,?,'WRITING',CURRENT_TIMESTAMP(6)+INTERVAL 5 MINUTE)
                ON DUPLICATE KEY UPDATE request_id=request_id
                """, user, request, key, image.digest(), finalTitle);
            return lock(user, request);
        });
        if (!key.equals(attempt.key())) return replay(attempt, image.digest(), title);

        try {
            store.put(key, content);
        } catch (MediaCapacity.Refusal refused) {
            // Preflight did not create a file. Other I/O failures still need the reaper.
            db.update("""
                DELETE FROM upload_attempt WHERE username=? AND request_id=? AND object_key=? AND state='WRITING'
                """, user, request, key);
            throw refused.problem;
        }
        // Never delete on a commit exception: the server may already have committed.
        Receipt result = tx.execute(status -> publish(user, request, key, image, content.length));
        if (result == null) throw blocked(); // BLOCKED and cleanup were committed, not rolled back.
        return result;
    }

    private Attempt lock(String user, String request) {
        return db.queryForObject("""
            SELECT object_key,sha256,title,state,artifact_id FROM upload_attempt
            WHERE username=? AND request_id=? FOR UPDATE
            """, (r, i) -> new Attempt(r.getString(1), r.getString(2), r.getString(3), r.getString(4),
                r.getObject(5, Long.class)), user, request);
    }

    private Receipt replay(Attempt attempt, String digest, String title) {
        if (!attempt.digest().equals(digest) || !attempt.title().equals(title)) {
            throw new Problem(409, "同一请求号不能用于不同的图片或标题。");
        }
        return switch (attempt.state()) {
            case "PUBLISHED", "MATCHED" -> {
                Artifact artifact = catalog.selectById(attempt.artifact());
                if (!artifact.active) throw blocked();
                yield new Receipt(artifact.id, attempt.state().equals("MATCHED"));
            }
            case "BLOCKED" -> throw blocked();
            case "WRITING" -> throw new Problem(409, "上次贡献仍在处理，请稍后重试。");
            default -> throw new Problem(409, "上次贡献未完成，请重新发起。");
        };
    }

    private static Problem blocked() { return new Problem(409, "该文件暂不能入藏。"); }

    private Receipt publish(String user, String request, String key, Pictures.Info info, int length) {
        var attempt = lock(user, request);
        if (!attempt.state().equals("WRITING")) {
            // A slow external write can finish after the reaper already removed its key.
            jobs.reopenCleanup(key);
            return null;
        }
        // InnoDB arbitrates identical uploads. A duplicate writer holds the same asset row lock.
        db.update("""
            INSERT INTO asset(sha256,object_key,mime,width,height,byte_size) VALUES(?,?,?,?,?,?)
            ON DUPLICATE KEY UPDATE sha256=sha256
            """, info.digest(), key, info.mime(), info.width(), info.height(), length);
        var artifact = catalog.lockByDigest(info.digest());
        boolean matched = artifact != null;
        if (!matched) {
            artifact = new Artifact();
            artifact.sha256 = info.digest();
            artifact.title = attempt.title();
            artifact.contributor = user;
            artifact.active = true;
            catalog.insert(artifact);
            db.update("INSERT INTO artifact_accession(artifact_id) VALUES(?)",artifact.id);
            jobs.enqueue("THUMB", key);
        } else {
            jobs.enqueue("DELETE", key);
        }
        if (artifact.active) catalog.collect(user, artifact.id);
        String state = !artifact.active ? "BLOCKED" : matched ? "MATCHED" : "PUBLISHED";
        db.update("UPDATE upload_attempt SET state=?,artifact_id=? WHERE object_key=?", state, artifact.id, key);
        return artifact.active ? new Receipt(artifact.id, matched) : null;
    }
}
