package world;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** The entrance is a public projection, including for a signed-in curator. */
@RestController
class Lobby {
    private final JdbcTemplate db;
    private final Catalog catalog;
    private final Museums museums;

    Lobby(JdbcTemplate db, Catalog catalog, Museums museums) {
        this.db = db;
        this.catalog = catalog;
        this.museums = museums;
    }

    record Front(List<Exhibitions.Summary> shows, List<Catalog.Card> recent, List<Museums.Listing> museums) {}
    record Destination(Long exhibition, String museum) {}

    @GetMapping("/api/lobby")
    @Transactional(readOnly=true)
    Front browse() {
        return new Front(Exhibitions.openings(db), catalog.recent(), museums.directory().stream().limit(3).toList());
    }

    @GetMapping("/api/lobby/surprise")
    Destination surprise() {
        // Draw from the full public directories, not just the three front-page suggestions.
        return db.query("""
            SELECT e.id,NULL FROM exhibition e WHERE e.published AND EXISTS (
               SELECT 1 FROM exhibit x JOIN artifact a ON a.id=x.artifact_id
               WHERE x.exhibition_id=e.id AND a.active)
            UNION ALL SELECT NULL,m.owner FROM museum m WHERE m.published
            ORDER BY RAND() LIMIT 1
            """, (r,i) -> new Destination(r.getObject(1,Long.class),r.getString(2)))
            .stream().findFirst().orElseThrow(() -> new Problem(404,"还没有开放的展馆或在展作品，先去公共馆藏逛逛吧。"));
    }
}
