package world;

import com.fasterxml.jackson.databind.JsonNode;
import java.security.Principal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
class Feedback {
    private final JdbcTemplate db;
    Feedback(JdbcTemplate db) { this.db = db; }

    record Receipt(long id) {}
    record Entry(long id, String category, String detail, Long reportId, String createdAt,
                 String reply, String repliedAt, String author) {}

    private static String text(JsonNode field, String label) {
        String value = field.isTextual() ? field.textValue().strip() : "";
        if (value.isEmpty() || value.codePointCount(0,value.length())>500)
            throw new Problem(422,"请填写 1–500 字"+label+"。");
        return value;
    }

    @PostMapping("/api/feedback")
    @Transactional
    Receipt submit(Principal member, @RequestBody JsonNode input) {
        String category = input.path("category").textValue();
        if (category==null || !Set.of("IDEA","BUG","DISPUTE").contains(category))
            throw new Problem(422,"请选择反馈类型。");
        String detail = text(input.path("detail"),"反馈内容");
        Long reportId = null;
        if (input.hasNonNull("reportId")) {
            JsonNode id = input.get("reportId");
            if (!category.equals("DISPUTE") || !id.isIntegralNumber() || !id.canConvertToLong() || id.longValue()<=0)
                throw new Problem(422,"仅争议反馈可关联举报，编号须为正整数。");
            reportId = id.longValue();
            // Check ownership and a recorded decision before testing the unique link.
            if (!db.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM artifact_report r JOIN moderation_action m ON m.report_id=r.id
                    WHERE r.id=? AND r.reporter=?)
                    """,Boolean.class,reportId,member.getName()))
                throw new Problem(404,"未找到可关联的已处理举报。");
        }
        try {
            db.update("INSERT INTO pilot_feedback(author,category,detail,report_id) VALUES(?,?,?,?)",
                member.getName(),category,detail,reportId);
        } catch (DuplicateKeyException duplicate) {
            throw new Problem(409,"该举报已有争议反馈，请查看原记录。");
        }
        return new Receipt(db.queryForObject("SELECT LAST_INSERT_ID()",Long.class));
    }

    private static final String ENTRIES = """
        SELECT id,category,detail,report_id,DATE_FORMAT(created_at,'%Y-%m-%dT%H:%i:%s.%fZ'),
               reply,DATE_FORMAT(replied_at,'%Y-%m-%dT%H:%i:%s.%fZ'),author
        FROM pilot_feedback
        """;
    private static final String ORDER = " ORDER BY (reply IS NULL) DESC,created_at DESC,id DESC";

    private static Entry entry(ResultSet r, int row) throws SQLException {
        return new Entry(r.getLong(1),r.getString(2),r.getString(3),r.getObject(4,Long.class),
            r.getString(5),r.getString(6),r.getString(7),r.getString(8));
    }

    @GetMapping("/api/feedback")
    List<Entry> mine(Principal member) {
        return db.query(ENTRIES+" WHERE author=?"+ORDER,Feedback::entry,member.getName());
    }

    @GetMapping("/api/admin/feedback")
    List<Entry> reviewQueue() {
        return db.query(ENTRIES+ORDER,Feedback::entry);
    }

    @PostMapping("/api/admin/feedback/{id}/reply")
    void reply(Principal staff, @PathVariable long id, @RequestBody JsonNode input) {
        String reply = text(input.path("reply"),"回复内容");
        if (db.update("""
                UPDATE pilot_feedback SET reply=?,reviewer=?,replied_at=CURRENT_TIMESTAMP(6)
                WHERE id=? AND reply IS NULL
                """,reply,staff.getName(),id)==0) {
            if (!db.queryForObject("SELECT EXISTS(SELECT 1 FROM pilot_feedback WHERE id=?)",Boolean.class,id))
                throw new Problem(404,"未找到反馈记录。");
            throw new Problem(409,"该反馈已有回复，请刷新查看结果。");
        }
    }
}
