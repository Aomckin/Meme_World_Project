package world;

import java.security.Principal;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/exhibitions")
class Exhibitions {
    record Summary(long id, String owner, String title, String intro, boolean published, int count, Long coverId) {}
    record Wall(long id, String owner, String title, String intro, boolean published, List<Piece> items, long version) {}
    record Piece(long artifactId, String title, String contributor, boolean thumbnailReady, String caption, String frame,
                 int width, int height) {}
    record Draft(String title, String intro, List<Placement> items, Long expectedVersion) {}
    record Placement(long artifactId, String caption, String frame) {}
    record Saved(long id, long version) {}
    record Expected(Long expectedVersion) {}
    record Change(int position, Long artifactId, String caption, String frame) {}
    record Patch(java.util.UUID requestId, Long expectedVersion, String title, String intro, List<Change> changes) {}

    private static final Set<String> FRAMES = Set.of("walnut", "ivory", "black");
    private final JdbcTemplate db;
    private final NamedParameterJdbcTemplate named;

    Exhibitions(JdbcTemplate db, NamedParameterJdbcTemplate named) {
        this.db = db;
        this.named = named;
    }

    private static Problem missingShow() { return new Problem(404, "找不到这场展览，或尚未公开。"); }
    private static String viewer(Principal user) { return user == null ? null : user.getName(); }

    // Both directories use the same visible item count and first active cover, but not the same audience.
    static List<Summary> summaries(JdbcTemplate db, String username, boolean museum) {
        return listings(db, museum ? "WHERE e.published AND e.owner=? ORDER BY e.id DESC" :
            "WHERE e.published OR e.owner=? ORDER BY e.id DESC", username);
    }

    static List<Summary> openings(JdbcTemplate db) {
        return listings(db, """
            LEFT JOIN exhibition_opening o ON e.id=o.exhibition_id
            WHERE e.published HAVING visible_count>0 ORDER BY o.opened_at DESC,e.id DESC LIMIT 3
            """);
    }

    private static List<Summary> listings(JdbcTemplate db, String clause, Object... args) {
        return db.query("""
            SELECT e.id,e.owner,e.title,e.intro,e.published,
              (SELECT COUNT(*) FROM exhibit x JOIN artifact a ON a.id=x.artifact_id
                WHERE x.exhibition_id=e.id AND a.active) AS visible_count,
              (SELECT x.artifact_id FROM exhibit x JOIN artifact a ON a.id=x.artifact_id
                WHERE x.exhibition_id=e.id AND a.active ORDER BY x.position_no LIMIT 1) AS cover_id
            FROM exhibition e %s
            """.formatted(clause), (r,i) -> new Summary(r.getLong(1), r.getString(2), r.getString(3), r.getString(4),
                r.getBoolean(5), r.getInt(6), r.getObject(7, Long.class)), args);
    }

    @GetMapping
    List<Summary> browse(Principal user) { return summaries(db, viewer(user), false); }

    @GetMapping("/{id}")
    Wall wall(Principal user, @PathVariable long id) {
        // Read the visibility flag, placards and current artifact status in one snapshot.
        return db.query("""
            SELECT e.owner,e.title,e.intro,e.published,a.id,a.title,a.contributor,
                   j.output_key IS NOT NULL,x.caption,x.frame,s.width,s.height,COALESCE(v.revision,1)
            FROM exhibition e LEFT JOIN exhibition_revision v ON v.exhibition_id=e.id
            LEFT JOIN (exhibit x JOIN artifact a ON a.id=x.artifact_id AND a.active) ON x.exhibition_id=e.id
            LEFT JOIN asset s ON s.sha256=a.sha256
            LEFT JOIN media_job j ON j.source_key=s.object_key AND j.kind='THUMB' AND j.state='SUCCEEDED'
            WHERE e.id=? AND (e.published OR e.owner=?) ORDER BY x.position_no
            """, r -> {
                if (!r.next()) throw missingShow();
                List<Piece> pieces = new ArrayList<>();
                Wall wall = new Wall(id, r.getString(1), r.getString(2), r.getString(3), r.getBoolean(4), pieces, r.getLong(13));
                do {
                    if (r.getObject(5) != null) pieces.add(new Piece(r.getLong(5), r.getString(6), r.getString(7),
                        r.getBoolean(8), r.getString(9), r.getString(10), r.getInt(11), r.getInt(12)));
                } while (r.next());
                return wall;
            }, id, viewer(user));
    }

    @PostMapping
    @Transactional
    Saved create(Principal user, @RequestBody Draft input) {
        String owner = user.getName();
        validate(owner, input);
        var key = new GeneratedKeyHolder();
        db.update(conn -> {
            var s = conn.prepareStatement("INSERT INTO exhibition(owner,title,intro) VALUES(?,?,?)", Statement.RETURN_GENERATED_KEYS);
            s.setString(1, owner);
            s.setString(2, input.title().strip());
            s.setString(3, input.intro().strip());
            return s;
        }, key);
        long id = key.getKey().longValue();
        place(id, owner, input.items());
        return new Saved(id, 1);
    }

    @PutMapping("/{id}")
    @Transactional
    Saved revise(Principal user, @PathVariable long id, @RequestBody Draft input) {
        String owner = user.getName();
        if (lockOwned(id, owner)) throw new Problem(409, "请先撤回展览，修改后再预览并公开。");
        checkVersion(id, input.expectedVersion());
        return replace(id, owner, input);
    }

    private Saved replace(long id, String owner, Draft input) {
        validate(owner, input);
        db.update("UPDATE exhibition SET title=?,intro=? WHERE id=?", input.title().strip(), input.intro().strip(), id);
        db.update("DELETE FROM exhibit WHERE exhibition_id=?", id);
        place(id, owner, input.items());
        bump(db, id);
        return new Saved(id, input.expectedVersion()+1);
    }

    // Agent positions always refer to a complete private wall. Never silently compress a gap.
    Wall privateWall(Principal user, long id) {
        if (lockOwned(id, user.getName())) throw missingShow();
        var wall = wall(user, id);
        if (wall.items().isEmpty() || wall.items().size() != db.queryForObject(
                "SELECT COUNT(*) FROM exhibit WHERE exhibition_id=?", Integer.class, id)) {
            throw new Problem(409, "INCOMPLETE_DRAFT", "草稿为空或含不可用展项，请先在网页核对布展。");
        }
        return wall;
    }

    Saved patch(Principal user, long id, Patch patch) {
        Wall current = privateWall(user, id);
        checkVersion(id, patch.expectedVersion());
        if (patch.changes()==null || patch.changes().size()>30 ||
            (patch.changes().isEmpty() && patch.title()==null && patch.intro()==null)) {
            throw new Problem(422, "请指定要更改的展项、标题或序言。");
        }
        var items = new ArrayList<Placement>();
        for (var item : current.items()) items.add(new Placement(item.artifactId(), item.caption(), item.frame()));
        var positions = new java.util.HashSet<Integer>();
        for (var change : patch.changes()) {
            if (change==null || change.position()<1 || change.position()>items.size() || !positions.add(change.position())
                || (change.artifactId()==null && change.frame()==null && change.caption()==null)) {
                throw new Problem(422, "展项序号从 1 开始，不得重复，每项至少修改一个字段。");
            }
            var old = items.get(change.position()-1);
            items.set(change.position()-1, new Placement(change.artifactId()==null ? old.artifactId() : change.artifactId(),
                change.caption()==null ? old.caption() : change.caption(), change.frame()==null ? old.frame() : change.frame()));
        }
        return replace(id, user.getName(), new Draft(patch.title()==null ? current.title() : patch.title(),
            patch.intro()==null ? current.intro() : patch.intro(), items, current.version()));
    }

    void validate(String owner, Draft input) {
        if (input.title() == null || input.title().isBlank() || input.title().strip().length() > 80 ||
                input.intro() == null || input.intro().length() > 500) {
            throw new Problem(422, "展名限 1–80 字，序言限 500 字。");
        }
        var items = input.items();
        if (items == null || items.isEmpty() || items.size() > 30) throw new Problem(422, "请选择 1–30 件收藏。");
        for (var item : items) {
            if (item == null || item.artifactId() < 1 || item.frame() == null || !FRAMES.contains(item.frame()) ||
                    item.caption() == null || item.caption().length() > 200) {
                throw new Problem(422, "请检查画框选择及铭牌内容（最多 200 字）。");
            }
        }
        var ids = items.stream().map(Placement::artifactId).distinct().toList();
        if (ids.size() != items.size()) throw new Problem(422, "一件作品在同一场展览中只能挂一次。");
        var available = named.queryForList("""
            SELECT c.artifact_id FROM collection_entry c JOIN artifact a ON a.id=c.artifact_id
            WHERE c.username=:owner AND c.artifact_id IN (:ids) AND a.active ORDER BY c.artifact_id FOR SHARE
            """, Map.of("owner", owner, "ids", ids), Long.class);
        if (available.size() != ids.size()) throw new Problem(409, "ARTIFACT_UNAVAILABLE",
            "只能布置自己收藏中仍在架的作品，请刷新收藏。", ids.stream().filter(id -> !available.contains(id)).toList());
    }

    private void place(long id, String owner, List<Placement> items) {
        List<Object[]> rows = new ArrayList<>();
        for (var item : items) {
            rows.add(new Object[]{id, owner, item.artifactId(), rows.size(), item.caption().strip(), item.frame()});
        }
        db.batchUpdate("INSERT INTO exhibit(exhibition_id,owner,artifact_id,position_no,caption,frame) VALUES(?,?,?,?,?,?)", rows);
    }

    private boolean lockOwned(long id, String owner) {
        var state = db.queryForList("SELECT published FROM exhibition WHERE id=? AND owner=? FOR UPDATE", Boolean.class, id, owner);
        if (state.isEmpty()) throw missingShow();
        return state.getFirst();
    }

    // Serialize all edits on the parent row, including cascade removals of a collection entry.
    private void checkVersion(long id, Long expected) {
        long version = db.queryForObject("SELECT COALESCE((SELECT revision FROM exhibition_revision WHERE exhibition_id=?),1)",
            Long.class, id);
        if (expected==null || expected!=version) throw new Problem(409, "VERSION_CONFLICT",
            "展览已变化或缺少版本号，请重新读取最新预览，核对后再操作。");
    }

    static void bump(JdbcTemplate db, long id) {
        db.update("INSERT INTO exhibition_revision(exhibition_id,revision) VALUES(?,2) ON DUPLICATE KEY UPDATE revision=revision+1", id);
    }

    @PostMapping("/{id}/publish")
    @Transactional
    void publish(Principal user, @PathVariable long id, @RequestBody(required=false) Expected expected) {
        if (lockOwned(id, user.getName())) return;
        checkVersion(id, expected==null ? null : expected.expectedVersion());
        // Never publish just the visible subset of a draft. Lock through the visibility change.
        var status = db.queryForList("""
            SELECT a.active FROM exhibit x JOIN artifact a ON a.id=x.artifact_id
            WHERE x.exhibition_id=? ORDER BY a.id FOR SHARE
            """, Boolean.class, id);
        if (status.isEmpty() || status.contains(false)) throw new Problem(409, "有展项已下架或展墙为空，请重新布展。");
        db.update("UPDATE exhibition SET published=TRUE WHERE id=?", id);
        db.update("""
            INSERT INTO exhibition_opening(exhibition_id) VALUES(?)
            ON DUPLICATE KEY UPDATE opened_at=CURRENT_TIMESTAMP(6)
            """, id);
        bump(db, id);
    }

    @PostMapping("/{id}/withdraw")
    @Transactional
    void withdraw(Principal user, @PathVariable long id, @RequestBody(required=false) Expected expected) {
        if (!lockOwned(id, user.getName())) return;
        checkVersion(id, expected==null ? null : expected.expectedVersion());
        db.update("UPDATE exhibition SET published=FALSE WHERE id=?", id);
        bump(db, id);
    }
}
