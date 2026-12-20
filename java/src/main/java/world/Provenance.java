package world;

import com.fasterxml.jackson.databind.JsonNode;
import java.security.Principal;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
class Provenance {
    private final JdbcTemplate db;
    Provenance(JdbcTemplate db) { this.db = db; }

    record Show(long id, String title, String owner) {}
    record History(long id, String title, String contributor, int width, int height, String mime,
                   String createdAt, List<Show> shows) {}

    @GetMapping("/api/holdings/{id}/history")
    History history(@PathVariable long id) {
        // One snapshot of the active work and its public walls, independent of museum visibility.
        return db.query("""
            SELECT a.title,a.contributor,s.width,s.height,s.mime,
                   DATE_FORMAT(t.created_at,'%Y-%m-%dT%H:%i:%s.%fZ'),e.id,e.title,e.owner
            FROM artifact a JOIN asset s ON s.sha256=a.sha256
            LEFT JOIN artifact_accession t ON t.artifact_id=a.id
            LEFT JOIN (exhibit x JOIN exhibition e ON e.id=x.exhibition_id AND e.published)
              ON x.artifact_id=a.id
            WHERE a.id=? AND a.active ORDER BY e.id DESC
            """, r -> {
                if (!r.next()) throw Problem.missing();
                List<Show> shows = new ArrayList<>();
                var history = new History(id, r.getString(1), r.getString(2), r.getInt(3), r.getInt(4),
                    r.getString(5), r.getString(6), shows);
                do {
                    if (r.getObject(7) != null) shows.add(new Show(r.getLong(7), r.getString(8), r.getString(9)));
                } while (r.next());
                return history;
            }, id);
    }

    @PutMapping("/api/collection/{id}/reflection")
    @Transactional
    void reflect(Principal member, @PathVariable long id, @RequestBody JsonNode input) {
        String text = input.path("reflection").textValue();
        if (text == null || text.codePointCount(0, text.length()) > 500)
            throw new Problem(422, "私人感想须为不超过 500 字的文本。");
        String owner = member.getName();
        if (db.queryForList("""
                SELECT c.artifact_id FROM collection_entry c JOIN artifact a ON a.id=c.artifact_id
                WHERE c.username=? AND c.artifact_id=? AND a.active FOR SHARE
                """, Long.class, owner, id).isEmpty()) throw Problem.missing();
        if (text.isBlank()) {
            db.update("DELETE FROM collection_reflection WHERE username=? AND artifact_id=?", owner, id);
        } else {
            db.update("""
                INSERT INTO collection_reflection(username,artifact_id,reflection) VALUES(?,?,?)
                ON DUPLICATE KEY UPDATE reflection=?
                """, owner, id, text, text);
        }
    }
}
