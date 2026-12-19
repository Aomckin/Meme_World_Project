package world;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/museums")
class Museums {
    record Listing(String owner, String name, String intro, int count, Long coverId) {}
    record Home(String owner, String name, String intro, boolean published, List<Exhibitions.Summary> shows) {}
    record Profile(String name, String intro, JsonNode published) {}
    private final JdbcTemplate db;

    Museums(JdbcTemplate db) { this.db = db; }

    @GetMapping
    List<Listing> directory() {
        return db.query("""
            SELECT m.owner,m.name,m.intro,
              (SELECT COUNT(*) FROM exhibition e WHERE e.owner=m.owner AND e.published),
              (SELECT x.artifact_id FROM exhibition e JOIN exhibit x ON x.exhibition_id=e.id
               JOIN artifact a ON a.id=x.artifact_id WHERE e.owner=m.owner AND e.published AND a.active
               ORDER BY e.id DESC,x.position_no LIMIT 1)
            FROM museum m WHERE m.published ORDER BY m.name,m.owner
            """, (r,i) -> new Listing(r.getString(1),r.getString(2),r.getString(3),r.getInt(4),r.getObject(5,Long.class)));
    }

    @GetMapping("/{owner}")
    Home view(HttpServletRequest request, @PathVariable String owner) {
        boolean mine = request.isUserInRole("MEMBER") && owner.equals(request.getRemoteUser());
        record Details(String name, String intro, boolean published) {}
        var profiles = db.query("SELECT name,intro,published FROM museum WHERE owner=? AND (published OR ?)",
            (r,i) -> new Details(r.getString(1), r.getString(2), r.getBoolean(3)), owner, mine);
        if (profiles.isEmpty() && !mine) throw new Problem(404, "这间展馆尚未开放。");
        var profile = profiles.isEmpty() ? new Details(owner + " 的展馆", "", false) : profiles.getFirst();
        var shows = Exhibitions.summaries(db, owner, true);
        return new Home(owner, profile.name(), profile.intro(), profile.published(), shows);
    }

    @PutMapping("/me")
    void update(Principal user, @RequestBody Profile input) {
        if (input.name()==null || input.name().isBlank() || input.name().strip().length()>60
                || input.intro()==null || input.intro().length()>600 || (input.published()!=null && !input.published().isBoolean())) {
            throw new Problem(422, "馆名限 1–60 字，简介限 600 字，请确认开放状态。");
        }
        boolean publish = input.published()!=null && input.published().booleanValue();
        db.update("""
            INSERT INTO museum(owner,name,intro,published) VALUES(?,?,?,?)
            ON DUPLICATE KEY UPDATE name=?,intro=?,published=?
            """, user.getName(),input.name().strip(),input.intro().strip(),publish,input.name().strip(),input.intro().strip(),publish);
    }
}
