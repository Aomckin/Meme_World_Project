package world;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/museums")
class Museums {
    record Listing(String owner, String name, String intro, int count, Long coverId, String theme, String emblem, String motto) {}
    record Home(String owner, String name, String intro, boolean published, List<Exhibitions.Summary> shows, String theme,
                String emblem, String motto, Long coverId, Long featuredId) {}
    record Link(long id, String title) {}
    record Cover(long id, String title, boolean selected) {}
    record Desk(List<Link> recent, Link draft, List<Cover> covers) {}
    private final JdbcTemplate db;

    Museums(JdbcTemplate db) { this.db = db; }

    // The identity row stores a preference, never an independent grant to display the work.
    private static final String APPEARANCE = """
        FROM museum m LEFT JOIN museum_style s ON s.owner=m.owner
        LEFT JOIN museum_identity i ON i.owner=m.owner
        """;
    private static final String COVER = """
        (SELECT x.artifact_id FROM exhibition e JOIN exhibit x ON x.exhibition_id=e.id
         JOIN artifact a ON a.id=x.artifact_id WHERE e.owner=m.owner AND e.published AND a.active
         AND x.artifact_id=i.cover_id LIMIT 1)
        """;

    @GetMapping
    List<Listing> directory() {
        return db.query("""
            SELECT m.owner,m.name,m.intro,
              (SELECT COUNT(*) FROM exhibition e WHERE e.owner=m.owner AND e.published),
              COALESCE(%s,(SELECT x.artifact_id FROM exhibition e JOIN exhibit x ON x.exhibition_id=e.id
               JOIN artifact a ON a.id=x.artifact_id WHERE e.owner=m.owner AND e.published AND a.active
               ORDER BY e.id DESC,x.position_no LIMIT 1)),
              COALESCE(s.theme,'linen'),COALESCE(i.emblem,'arch'),COALESCE(i.motto,'')
            """.formatted(COVER) + APPEARANCE + " WHERE m.published ORDER BY m.name,m.owner",
            (r,i) -> new Listing(r.getString(1),r.getString(2),r.getString(3),r.getInt(4),r.getObject(5,Long.class),
                r.getString(6),r.getString(7),r.getString(8)));
    }

    private static boolean owns(HttpServletRequest request, String owner) {
        return request.isUserInRole("MEMBER") && owner.equals(request.getRemoteUser());
    }

    @GetMapping("/{owner}")
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Home view(HttpServletRequest request, @PathVariable String owner) {
        boolean mine = owns(request,owner);
        record Details(String name, String intro, boolean published, String theme, String emblem, String motto,
                       Long coverId, Long featuredId) {}
        var profiles = db.query("""
            SELECT m.name,m.intro,m.published,COALESCE(s.theme,'linen'),COALESCE(i.emblem,'arch'),COALESCE(i.motto,''),
                   %s,f.id
            """.formatted(COVER) + APPEARANCE + """
            LEFT JOIN exhibition f ON f.id=i.featured_id AND f.owner=m.owner AND f.published
            WHERE m.owner=? AND (m.published OR ?)
            """, (r,i) -> new Details(r.getString(1),r.getString(2),r.getBoolean(3),r.getString(4),r.getString(5),
                r.getString(6),r.getObject(7,Long.class),r.getObject(8,Long.class)),owner,mine);
        if (profiles.isEmpty() && !mine) throw new Problem(404, "这间展馆尚未开放。");
        var profile = profiles.isEmpty() ? new Details(owner + " 的展馆", "", false,"linen","arch","",null,null) : profiles.getFirst();
        var shows = Exhibitions.summaries(db, owner, true);
        Long cover = profile.coverId();
        if (cover == null) cover = shows.stream().map(Exhibitions.Summary::coverId).filter(id -> id != null).findFirst().orElse(null);
        return new Home(owner,profile.name(),profile.intro(),profile.published(),shows,profile.theme(),
            profile.emblem(),profile.motto(),cover,profile.featuredId());
    }

    // The visitor preview uses view() alone, even for an owner whose museum isn't open yet.
    @GetMapping("/{owner}/desk")
    Desk desk(HttpServletRequest request, @PathVariable String owner) {
        if (!owns(request,owner)) throw new Problem(403,"只有馆主能查看自己的工作台。");
        var recent = db.query("""
            SELECT a.id,a.title FROM collection_entry c JOIN artifact a ON a.id=c.artifact_id
            LEFT JOIN collection_time t ON t.username=c.username AND t.artifact_id=c.artifact_id
            WHERE c.username=? AND a.active ORDER BY t.collected_at DESC,a.id DESC LIMIT 4
            """, (r,i) -> new Link(r.getLong(1),r.getString(2)),owner);
        var drafts = db.query("SELECT id,title FROM exhibition WHERE owner=? AND NOT published ORDER BY id DESC LIMIT 1",
            (r,i) -> new Link(r.getLong(1),r.getString(2)),owner);
        var covers = db.query("""
            SELECT DISTINCT a.id,a.title,a.id=i.cover_id FROM exhibition e JOIN exhibit x ON x.exhibition_id=e.id
            JOIN artifact a ON a.id=x.artifact_id LEFT JOIN museum_identity i ON i.owner=e.owner
            WHERE e.owner=? AND e.published AND a.active ORDER BY a.id DESC
            """, (r,i) -> new Cover(r.getLong(1),r.getString(2),r.getBoolean(3)),owner);
        return new Desk(recent,drafts.isEmpty() ? null : drafts.getFirst(),covers);
    }

    private static Long selection(JsonNode value) {
        if (value == null || value.isNull()) return null;
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 1)
            throw new Problem(422,"请从可选的封面和展览中选择。");
        return value.longValue();
    }

    @PutMapping("/me")
    @Transactional
    public void update(Principal user, @RequestBody JsonNode input) {
        String owner = user.getName();
        String name = input.path("name").textValue(), intro = input.path("intro").textValue();
        String theme = input.path("theme").textValue();
        if (input.hasNonNull("theme") && (theme==null || !List.of("linen","pine","dusk").contains(theme)))
            throw new Problem(422,"请从展馆提供的三种主题中选择。");
        if (name==null || name.isBlank() || name.strip().length()>60 || intro==null || intro.length()>600
                || (input.has("published") && !input.get("published").isBoolean())) {
            throw new Problem(422,"馆名限 1–60 字，简介限 600 字，请确认开放状态。");
        }
        boolean publish = input.path("published").booleanValue();
        db.update("""
            INSERT INTO museum(owner,name,intro,published) VALUES(?,?,?,?)
            ON DUPLICATE KEY UPDATE name=?,intro=?,published=?
            """,owner,name.strip(),intro.strip(),publish,name.strip(),intro.strip(),publish);
        if (theme!=null) db.update("""
            INSERT INTO museum_style(owner,theme) VALUES(?,?) ON DUPLICATE KEY UPDATE theme=?
            """,owner,theme,theme);
        if (!input.has("emblem") && !input.has("motto") && !input.has("coverId") && !input.has("featuredId")) return;

        String emblem = input.path("emblem").textValue(), motto = input.path("motto").textValue();
        if (input.has("emblem") && (emblem==null || !List.of("arch","sprout","orbit","reed").contains(emblem)))
            throw new Problem(422,"请选择预设馆徽。");
        if (input.has("motto")) {
            if (motto==null) throw new Problem(422,"签名须为文字。");
            motto = motto.strip();
            if (motto.codePointCount(0,motto.length())>100) throw new Problem(422,"签名最多 100 字。");
        }
        Long cover = selection(input.get("coverId")), featured = selection(input.get("featuredId"));
        if (cover!=null && db.queryForList("""
                SELECT a.id FROM exhibition e JOIN exhibit x ON x.exhibition_id=e.id JOIN artifact a ON a.id=x.artifact_id
                WHERE e.owner=? AND e.published AND a.active AND a.id=? LIMIT 1 FOR SHARE
                """,Long.class,owner,cover).isEmpty())
            throw new Problem(422,"封面只能选本人公开展览中的在架作品，请刷新后重选。");
        if (featured!=null && db.queryForList("SELECT id FROM exhibition WHERE owner=? AND published AND id=? FOR SHARE",
                Long.class,owner,featured).isEmpty())
            throw new Problem(422,"只能主推本人已公开的展览，请刷新后重选。");
        // Omitted fields belong to an older/partial form; explicit null resets a selection.
        db.update("""
            INSERT INTO museum_identity(owner,emblem,motto,cover_id,featured_id) VALUES(?,COALESCE(?,'arch'),COALESCE(?,''),?,?)
            ON DUPLICATE KEY UPDATE emblem=COALESCE(?,emblem),motto=COALESCE(?,motto),
              cover_id=IF(?,?,cover_id),featured_id=IF(?,?,featured_id)
            """,owner,emblem,motto,cover,featured,emblem,motto,input.has("coverId"),cover,input.has("featuredId"),featured);
    }
}
