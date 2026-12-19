package world;

import com.fasterxml.jackson.databind.JsonNode;
import java.security.Principal;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** The member UI manages a separate, revocable delegation. No grants survive process exit. */
@RestController
class CurationAccess {
    record Grant(String owner, boolean writable, Instant expiresAt) {}
    record Status(boolean active, boolean writable, Instant expiresAt, String token) {}
    record Hint(String description, String scene, String mood) {}
    private final Map<String, Grant> grants = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final JdbcTemplate db;
    private final Catalog catalog;

    CurationAccess(JdbcTemplate db, Catalog catalog) { this.db = db; this.catalog = catalog; }

    private static String digest(String token) {
        try {
            var bytes = token.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    Grant resolve(String header, Instant now) {
        if (header == null || !header.matches("Bearer [0-9a-f]{64}")) return null;
        Grant grant = grants.get(digest(header.substring(7)));
        return grant != null && grant.expiresAt().isAfter(now) ? grant : null;
    }

    @GetMapping("/api/curation/grant")
    synchronized Status status(Principal member) {
        for (Grant grant : grants.values()) {
            if (grant.owner().equals(member.getName()) && grant.expiresAt().isAfter(Instant.now()))
                return new Status(true, grant.writable(), grant.expiresAt(), null);
        }
        return new Status(false, false, null, null);
    }

    @PostMapping("/api/curation/grant")
    synchronized Status issue(Principal member, @RequestBody JsonNode input) {
        if (!input.path("writable").isBoolean()) throw new Problem(422, "请明确选择只读或允许编辑草稿。");
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String token = HexFormat.of().formatHex(raw);
        var grant = new Grant(member.getName(), input.get("writable").booleanValue(), Instant.now().plusSeconds(3600));
        revoke(member);
        grants.put(digest(token), grant);
        return new Status(true, grant.writable(), grant.expiresAt(), token);
    }

    @DeleteMapping("/api/curation/grant")
    synchronized void revoke(Principal member) {
        grants.values().removeIf(g -> g.owner().equals(member.getName()));
    }

    @PutMapping("/api/collection/{id}/curation")
    @Transactional
    void describe(Principal member, @PathVariable long id, @RequestBody Hint hint) {
        if (hint.description()==null || hint.description().length()>240 || hint.scene()==null || hint.scene().length()>60
            || hint.mood()==null || hint.mood().length()>60) throw new Problem(422, "描述最多 240 字，场景和情绪各最多 60 字。");
        String owner = member.getName();
        if (db.queryForList("""
                SELECT c.artifact_id FROM collection_entry c JOIN artifact a ON a.id=c.artifact_id
                WHERE c.username=? AND c.artifact_id=? AND a.active FOR SHARE
                """, Long.class, owner, id).isEmpty()) throw Problem.missing();
        String description = hint.description().strip(), scene = hint.scene().strip(), mood = hint.mood().strip();
        if (description.isEmpty() && scene.isEmpty() && mood.isEmpty()) {
            db.update("DELETE FROM curation_hint WHERE username=? AND artifact_id=?", owner, id);
        } else {
            db.update("""
                INSERT INTO curation_hint(username,artifact_id,description,scene,mood) VALUES(?,?,?,?,?)
                ON DUPLICATE KEY UPDATE description=?,scene=?,mood=?
                """, owner, id, description, scene, mood, description, scene, mood);
        }
    }

    @DeleteMapping("/api/collection/{id}")
    @Transactional
    void remove(Principal user, @PathVariable long id) {
        // A cascading delete also changes draft positions. Invalidate any outstanding plans.
        String owner = user.getName();
        if (db.queryForList("SELECT artifact_id FROM collection_entry WHERE username=? AND artifact_id=? FOR UPDATE",
                Long.class, owner, id).isEmpty()) throw Problem.missing();
        var affected = db.queryForList("""
            SELECT e.id FROM exhibition e JOIN exhibit x ON e.id=x.exhibition_id
            WHERE x.owner=? AND x.artifact_id=? ORDER BY e.id FOR UPDATE
            """, Long.class, owner, id);
        for (long show : affected) Exhibitions.bump(db, show);
        catalog.remove(owner, id);
    }
}
