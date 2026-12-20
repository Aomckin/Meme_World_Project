package world;

import java.security.Principal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
class Moderation {
    private final JdbcTemplate db;
    Moderation(JdbcTemplate db) { this.db = db; }

    record Submission(long artifactId, String category, String detail) {}
    record Receipt(long id) {}
    record Decision(String outcome, String reason) {}
    record Reason(String reason) {}
    record Report(long id, long artifactId, String title, String category, String detail, String createdAt,
                  String outcome, String reason, String handledAt) {}
    record Action(long id, Long reportId, long artifactId, String reviewer, String outcome, String reason, String handledAt) {}

    // Serialize submissions, reviews and direct shelf changes on the same artifact.
    private boolean lock(long id) {
        var rows = db.queryForList("SELECT active FROM artifact WHERE id=? FOR UPDATE", Boolean.class, id);
        if (rows.isEmpty()) throw Problem.missing();
        return rows.getFirst();
    }

    @PostMapping("/api/reports")
    @Transactional
    Receipt submit(Principal member, @RequestBody Submission input) {
        if (input.category()==null || !Set.of("PRIVACY","RIGHTS","CONTENT","OTHER").contains(input.category()))
            throw new Problem(422,"请选择举报原因。");
        String detail = input.detail()==null ? "" : input.detail().strip();
        if (detail.length()>500) throw new Problem(422,"举报说明最多 500 字。");
        if (!lock(input.artifactId())) throw Problem.missing();
        if (db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM artifact_report r LEFT JOIN moderation_action m ON m.report_id=r.id
                WHERE r.artifact_id=? AND r.reporter=? AND m.id IS NULL)
                """, Boolean.class,input.artifactId(),member.getName()))
            throw new Problem(409,"你已举报过这件作品，请在「我的举报」查看处理进度。");
        db.update("INSERT INTO artifact_report(artifact_id,reporter,category,detail) VALUES(?,?,?,?)",
            input.artifactId(),member.getName(),input.category(),detail);
        return new Receipt(db.queryForObject("SELECT LAST_INSERT_ID()",Long.class));
    }

    // The member and review views never include the reporter's identity, collection or private notes.
    private static final String REPORTS = """
        SELECT r.id,r.artifact_id,IF(a.active,a.title,NULL),r.category,r.detail,
               DATE_FORMAT(r.created_at,'%Y-%m-%dT%H:%i:%s.%fZ'),m.outcome,m.reason,
               DATE_FORMAT(m.handled_at,'%Y-%m-%dT%H:%i:%s.%fZ')
        FROM artifact_report r JOIN artifact a ON a.id=r.artifact_id
        LEFT JOIN moderation_action m ON m.report_id=r.id
        """;
    private static Report report(ResultSet r, int row) throws SQLException {
        return new Report(r.getLong(1),r.getLong(2),r.getString(3),r.getString(4),r.getString(5),
            r.getString(6),r.getString(7),r.getString(8),r.getString(9));
    }

    @GetMapping("/api/reports")
    List<Report> mine(Principal member) {
        return db.query(REPORTS+" WHERE r.reporter=? ORDER BY r.id DESC",Moderation::report,member.getName());
    }

    @GetMapping("/api/admin/reports")
    List<Report> reviewQueue() {
        return db.query(REPORTS+" ORDER BY (m.id IS NULL) DESC,r.id DESC",Moderation::report);
    }

    @GetMapping("/api/admin/actions")
    List<Action> history() {
        return db.query("""
            SELECT id,report_id,artifact_id,reviewer,outcome,reason,DATE_FORMAT(handled_at,'%Y-%m-%dT%H:%i:%s.%fZ')
            FROM moderation_action ORDER BY id DESC LIMIT 100
            """, (r,i) -> new Action(r.getLong(1),r.getObject(2,Long.class),r.getLong(3),r.getString(4),
                r.getString(5),r.getString(6),r.getString(7)));
    }

    @PostMapping("/api/admin/reports/{id}/decision")
    @Transactional
    void decide(Principal staff, @PathVariable long id, @RequestBody Decision decision) {
        var ids = db.queryForList("SELECT artifact_id FROM artifact_report WHERE id=?",Long.class,id);
        if (ids.isEmpty()) throw new Problem(404,"未找到举报记录。");
        long artifact = ids.getFirst();
        boolean active = lock(artifact);
        if (db.queryForObject("SELECT EXISTS(SELECT 1 FROM moderation_action WHERE report_id=?)",Boolean.class,id))
            throw new Problem(409,"该举报已处理，请刷新查看结果。");
        String outcome = decision.outcome();
        if (!"DISMISSED".equals(outcome)) {
            if (!"SUSPENDED".equals(outcome) && !"ALREADY_SUSPENDED".equals(outcome)) throw new Problem(422,"请选择处理结果。");
            if (active != "SUSPENDED".equals(outcome)) throw new Problem(409,"作品状态已变化，请刷新后重新核对。");
        }
        recordAction(staff,id,artifact,outcome,decision.reason());
    }

    @PostMapping("/api/admin/holdings/{id}/{action:suspend|restore}")
    @Transactional
    void manage(Principal staff, @PathVariable long id, @PathVariable String action, @RequestBody(required=false) Reason input) {
        boolean restore = action.equals("restore");
        if (lock(id)==restore) throw new Problem(409,"作品状态已变化，请刷新后再试。");
        recordAction(staff,null,id,restore ? "RESTORED" : "SUSPENDED",input==null ? "馆员直接操作（未附说明）" : input.reason());
    }

    private void recordAction(Principal staff, Long report, long artifact, String outcome, String reason) {
        if (reason==null || reason.isBlank() || reason.strip().length()>500) throw new Problem(422,"请填写 1–500 字处理理由。");
        if (outcome.equals("SUSPENDED") || outcome.equals("RESTORED"))
            db.update("UPDATE artifact SET active=? WHERE id=?",outcome.equals("RESTORED"),artifact);
        db.update("INSERT INTO moderation_action(report_id,artifact_id,reviewer,outcome,reason) VALUES(?,?,?,?,?)",
            report,artifact,staff.getName(),outcome,reason.strip());
    }
}
