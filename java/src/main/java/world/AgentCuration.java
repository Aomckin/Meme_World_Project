package world;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.Principal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** A narrow text projection of the member's active collection. Never reuse the private note DTO here. */
@RestController
@RequestMapping("/api/agent")
class AgentCuration {
    record Candidate(long id, String title, int width, int height, String description, String scene, String mood) {}
    record Page<T>(List<T> items, boolean hasMore) {}
    record Show(long id, String title, long version, int count) {}
    record Item(long artifactId, String title, String caption, String frame) {}
    record Preview(long id, String title, String intro, long version, boolean published, List<Item> items, String previewUrl) {}
    record Plan(UUID requestId, String title, String intro, List<Exhibitions.Placement> items) {
        Exhibitions.Draft draft() { return new Exhibitions.Draft(title, intro, items, null); }
    }
    record Receipt(long id, long version, String previewUrl, boolean replayed) {}
    private final JdbcTemplate db;
    private final Exhibitions shows;
    private final ObjectMapper json;

    AgentCuration(JdbcTemplate db, Exhibitions shows, ObjectMapper json) {
        this.db = db;
        this.shows = shows;
        this.json = json.copy();
        this.json.coercionConfigFor(LogicalType.Integer).setCoercion(CoercionInputShape.String, CoercionAction.Fail);
        var text = this.json.coercionConfigFor(LogicalType.Textual);
        for (var shape : List.of(CoercionInputShape.Integer, CoercionInputShape.Float, CoercionInputShape.Boolean)) {
            text.setCoercion(shape, CoercionAction.Fail);
        }
    }

    private static void bounds(int limit, int offset) {
        if (limit<1 || limit>30 || offset<0) throw new Problem(422, "每页 1–30 件，起始偏移不能为负。");
    }

    private List<Candidate> candidates(String owner, Long id, String query, int limit, int offset) {
        bounds(limit, offset);
        if (query.length()>100) throw new Problem(422, "检索词合计不超过 100 字。");
        var terms = query.isBlank() ? List.<String>of() : List.of(query.strip().split("(?U)\\s+"));
        if (terms.size()>8) throw new Problem(422, "一次最多检索 8 个词。");
        var args = new ArrayList<Object>();
        args.add(owner);
        var sql = new StringBuilder("""
            SELECT a.id,a.title,s.width,s.height,COALESCE(h.description,''),COALESCE(h.scene,''),COALESCE(h.mood,'')
            FROM collection_entry c JOIN artifact a ON a.id=c.artifact_id JOIN asset s ON s.sha256=a.sha256
            LEFT JOIN curation_hint h ON h.username=c.username AND h.artifact_id=c.artifact_id
            WHERE c.username=? AND a.active
            """);
        if (id!=null) { sql.append(" AND a.id=?"); args.add(id); }
        if (!terms.isEmpty()) {
            // Literal text recall; semantic selection is the model's job. No private-note fallback.
            String contains = "LOCATE(?,CONCAT_WS(' ',a.title,h.description,h.scene,h.mood))>0";
            sql.append(" AND (").append(String.join(" OR ", java.util.Collections.nCopies(terms.size(),contains))).append(")");
            args.addAll(terms);
        }
        sql.append(" ORDER BY a.id DESC LIMIT ? OFFSET ?");
        args.add(limit+1);
        args.add(offset);
        return db.query(sql.toString(), (r,n)->new Candidate(r.getLong(1),r.getString(2),r.getInt(3),r.getInt(4),
            r.getString(5),r.getString(6),r.getString(7)),args.toArray());
    }

    @GetMapping("/collection")
    Page<Candidate> search(Principal user, @RequestParam(defaultValue="") String q,
            @RequestParam(defaultValue="20") int limit, @RequestParam(defaultValue="0") int offset) {
        var list = candidates(user.getName(), null, q, limit, offset);
        return new Page<>(list.stream().limit(limit).toList(), list.size()>limit);
    }

    @GetMapping("/collection/{id}")
    Candidate inspect(Principal user, @PathVariable long id) {
        return candidates(user.getName(), id, "", 1, 0).stream().findFirst().orElseThrow(Problem::missing);
    }

    @GetMapping("/exhibitions")
    Page<Show> drafts(Principal user, @RequestParam(defaultValue="20") int limit, @RequestParam(defaultValue="0") int offset) {
        bounds(limit, offset);
        var list = db.query("""
            SELECT e.id,e.title,COALESCE(v.revision,1),
              (SELECT COUNT(*) FROM exhibit x JOIN artifact a ON a.id=x.artifact_id WHERE x.exhibition_id=e.id AND a.active)
            FROM exhibition e LEFT JOIN exhibition_revision v ON v.exhibition_id=e.id
            WHERE e.owner=? AND NOT e.published ORDER BY e.id DESC LIMIT ? OFFSET ?
            """, (r,i)->new Show(r.getLong(1),r.getString(2),r.getLong(3),r.getInt(4)),user.getName(),limit+1,offset);
        return new Page<>(list.stream().limit(limit).toList(), list.size()>limit);
    }

    private static String preview(long id) { return "/walk.html?exhibition="+id; }

    @Transactional
    @GetMapping("/exhibitions/{id}")
    Preview read(Principal user, @PathVariable long id) {
        var show = shows.privateWall(user, id);
        var items = show.items().stream().map(p -> new Item(p.artifactId(),p.title(),p.caption(),p.frame())).toList();
        return new Preview(id,show.title(),show.intro(),show.version(),false,items,preview(id));
    }

    private <T> T parse(JsonNode body, Class<T> type) {
        if (!body.isObject()) throw new Problem(422, "请输入结构化的展览方案。");
        if (body.has("requestId") && !body.path("requestId").asText().matches(
                "(?i)[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")) throw new Problem(422, "请使用标准 UUID 请求号。");
        try {
            return json.readerFor(type).with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT).readValue(body);
        } catch (java.io.IOException invalid) {
            throw new Problem(422, "请检查展览字段、位置及请求号，工具不能设置公开状态或操作账号。");
        }
    }

    @PostMapping("/exhibitions/validate")
    @Transactional
    Map<String,Boolean> validate(Principal user, @RequestBody JsonNode input) {
        shows.validate(user.getName(), parse(input, Plan.class).draft());
        return Map.of("valid", true);
    }

    @PostMapping("/exhibitions")
    @Transactional
    Receipt create(Principal user, @RequestBody JsonNode input) {
        var plan = parse(input, Plan.class);
        return once(user.getName(), plan.requestId(), "create", plan, () -> shows.create(user, plan.draft()));
    }

    @PatchMapping("/exhibitions/{id}")
    @Transactional
    Receipt change(Principal user, @PathVariable long id, @RequestBody JsonNode input) {
        var patch = parse(input, Exhibitions.Patch.class);
        return once(user.getName(), patch.requestId(), "patch:"+id, patch, () -> shows.patch(user,id,patch));
    }

    // Claim and receipt share the exhibition transaction. Rollback releases the id for a corrected request.
    private Receipt once(String owner, UUID requestId, String action, Object input, Supplier<Exhibitions.Saved> write) {
        if (requestId==null) throw new Problem(422, "写入必须提供 UUID 请求号。");
        byte[] fingerprint;
        try {
            fingerprint = MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(List.of(action,input)));
        } catch (JsonProcessingException | NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
        String key = requestId.toString();
        db.update("""
            INSERT INTO curation_request(owner,request_id,fingerprint) VALUES(?,?,?)
            ON DUPLICATE KEY UPDATE request_id=request_id
            """, owner,key,fingerprint);
        var previous = db.queryForObject("""
            SELECT fingerprint,exhibition_id,revision FROM curation_request WHERE owner=? AND request_id=? FOR UPDATE
            """, (r,n) -> {
                if (!MessageDigest.isEqual(fingerprint,r.getBytes(1)))
                    throw new Problem(409,"IDEMPOTENCY_CONFLICT","同一个请求号不能用于不同的策展操作。");
                Long id = r.getObject(2,Long.class);
                return id==null ? null : new Receipt(id,r.getLong(3),preview(id),true);
            }, owner,key);
        if (previous!=null) return previous;
        var saved = write.get();
        db.update("UPDATE curation_request SET exhibition_id=?,revision=? WHERE owner=? AND request_id=?",
            saved.id(), saved.version(), owner, key);
        return new Receipt(saved.id(),saved.version(),preview(saved.id()),false);
    }
}
