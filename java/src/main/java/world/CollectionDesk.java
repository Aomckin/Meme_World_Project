package world;

import java.security.Principal;
import java.sql.Statement;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Private organization only. Public cards, exhibit captions and delegated curation never join these tables. */
@RestController
@RequestMapping("/api/collection")
class CollectionDesk {
    record Folder(long id, String name) {}
    record Name(String name) {}
    record NewFolder(String name, List<Long> ids) {}
    record Index(List<Folder> folders, Map<Long,List<String>> tags, Map<Long,List<Long>> memberships) {}
    record Batch(List<Long> ids, String tag, Long folderId, Boolean add) {}
    private final JdbcTemplate db;
    private final NamedParameterJdbcTemplate named;

    CollectionDesk(JdbcTemplate db, NamedParameterJdbcTemplate named) {
        this.db = db;
        this.named = named;
    }

    @GetMapping("/organization")
    Index index(Principal member) {
        String owner = member.getName();
        var folders = db.query("SELECT id,name FROM collection_folder WHERE username=? ORDER BY id",
            (r,i) -> new Folder(r.getLong(1), r.getString(2)), owner);
        var tags = new LinkedHashMap<Long,List<String>>();
        db.query("""
            SELECT t.artifact_id,t.tag FROM collection_tag t JOIN artifact a ON a.id=t.artifact_id
            WHERE t.username=? AND a.active ORDER BY t.artifact_id,t.tag
            """, r -> { tags.computeIfAbsent(r.getLong(1), k -> new ArrayList<>()).add(r.getString(2)); }, owner);
        var memberships = new LinkedHashMap<Long,List<Long>>();
        db.query("""
            SELECT f.artifact_id,f.folder_id FROM folder_entry f JOIN artifact a ON a.id=f.artifact_id
            WHERE f.username=? AND a.active ORDER BY f.folder_id
            """, r -> { memberships.computeIfAbsent(r.getLong(1), k -> new ArrayList<>()).add(r.getLong(2)); }, owner);
        return new Index(folders, tags, memberships);
    }

    private static String folderName(String value) {
        if (value==null || value.isBlank() || value.strip().length()>40)
            throw new Problem(422, "请填写 1–40 字的收藏夹名。");
        return value.strip();
    }

    @PostMapping("/folders")
    @Transactional
    Folder create(Principal member, @RequestBody NewFolder input) {
        String name = folderName(input.name());
        var key = new GeneratedKeyHolder();
        try {
            db.update(conn -> {
                var s = conn.prepareStatement("INSERT INTO collection_folder(username,name) VALUES(?,?)", Statement.RETURN_GENERATED_KEYS);
                s.setString(1,member.getName());
                s.setString(2,name);
                return s;
            }, key);
        } catch (DuplicateKeyException duplicate) {
            throw new Problem(409,"已有同名收藏夹。");
        }
        long id = key.getKey().longValue();
        if (input.ids()!=null) organize(member, new Batch(input.ids(),null,id,true));
        return new Folder(id,name);
    }

    @PutMapping("/folders/{folderId}")
    Folder rename(Principal member, @PathVariable long folderId, @RequestBody Name input) {
        String name = folderName(input.name());
        try {
            if (db.update("UPDATE collection_folder SET name=? WHERE username=? AND id=?", name,member.getName(),folderId)==0)
                throw Problem.missing();
        } catch (DuplicateKeyException duplicate) {
            throw new Problem(409,"已有同名收藏夹。");
        }
        return new Folder(folderId,name);
    }

    @PostMapping("/organize")
    @Transactional
    void organize(Principal member, @RequestBody Batch input) {
        if (input.ids()==null || input.ids().isEmpty() || input.ids().size()>200 || input.ids().contains(null)
                || input.add()==null || (input.tag()==null)==(input.folderId()==null))
            throw new Problem(422,"请选择 1–200 件收藏，并指定一种整理操作。");
        var ids = input.ids().stream().distinct().toList();
        String owner = member.getName();
        var params = new HashMap<String,Object>();
        params.put("owner",owner);
        params.put("ids",ids);
        if (input.folderId()!=null) {
            if (db.queryForList("SELECT id FROM collection_folder WHERE username=? AND id=? FOR SHARE",
                    Long.class,owner,input.folderId()).isEmpty()) throw Problem.missing();
            params.put("folder",input.folderId());
        } else {
            String tag = input.tag().strip();
            if (tag.isEmpty() || tag.length()>24) throw new Problem(422,"私人标签限 1–24 字。");
            params.put("tag",tag);
        }
        // Validate the entire selection before writing; suspended or missing works fail the whole batch.
        var active = named.queryForList("""
            SELECT c.artifact_id FROM collection_entry c JOIN artifact a ON a.id=c.artifact_id
            WHERE c.username=:owner AND c.artifact_id IN (:ids) AND a.active ORDER BY c.artifact_id FOR SHARE
            """,params,Long.class);
        if (active.size()!=ids.size()) throw new Problem(409,"所选收藏已变化或下架，请刷新后重试。");
        if (input.folderId()!=null) {
            named.update(input.add() ? """
                INSERT INTO folder_entry(username,folder_id,artifact_id)
                SELECT username,:folder,artifact_id FROM collection_entry WHERE username=:owner AND artifact_id IN (:ids)
                ON DUPLICATE KEY UPDATE folder_id=:folder
                """ : "DELETE FROM folder_entry WHERE username=:owner AND folder_id=:folder AND artifact_id IN (:ids)",params);
        } else {
            named.update(input.add() ? """
                INSERT INTO collection_tag(username,tag,artifact_id)
                SELECT username,:tag,artifact_id FROM collection_entry WHERE username=:owner AND artifact_id IN (:ids)
                ON DUPLICATE KEY UPDATE tag=:tag
                """ : "DELETE FROM collection_tag WHERE username=:owner AND tag=:tag AND artifact_id IN (:ids)",params);
        }
    }
}
