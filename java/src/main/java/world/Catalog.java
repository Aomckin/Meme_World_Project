package world;

import java.util.List;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.*;

class Artifact {
    @TableId(type = IdType.AUTO) public Long id;
    public String sha256;
    public String title;
    public String contributor;
    public Boolean active;
}

@Mapper
interface Catalog extends BaseMapper<Artifact> {
    record Card(long id, String title, String contributor, int width, int height, boolean thumbnailReady, String mime) {}
    record Entry(long id, String title, String contributor, int width, int height, boolean thumbnailReady, String mime, String note,
                 String description, String scene, String mood, String collectedAt, String reflection) {}
    record Media(String original, String mime, String thumbnail) {}
    record Listing(long id, String title, boolean active) {}

    String COLUMNS = "a.id, a.title, a.contributor, s.width, s.height, j.output_key IS NOT NULL AS thumbnailReady, s.mime";
    String FROM = " FROM artifact a JOIN asset s ON s.sha256=a.sha256 " +
        "LEFT JOIN media_job j ON j.source_key=s.object_key AND j.kind='THUMB' AND j.state='SUCCEEDED' ";

    @Select("SELECT " + COLUMNS + FROM + "WHERE a.active ORDER BY a.id DESC")
    List<Card> holdings();

    @Select("SELECT " + COLUMNS + FROM + "WHERE a.active ORDER BY a.id DESC LIMIT 6")
    List<Card> recent();

    @Select("SELECT " + COLUMNS + ", c.note, COALESCE(h.description,''), COALESCE(h.scene,''), COALESCE(h.mood,''), " +
            "DATE_FORMAT(t.collected_at,'%Y-%m-%dT%H:%i:%s.%fZ'), COALESCE(r.reflection,'')" + FROM +
            "JOIN collection_entry c ON c.artifact_id=a.id " +
            "LEFT JOIN collection_reflection r ON r.username=c.username AND r.artifact_id=c.artifact_id " +
            "LEFT JOIN curation_hint h " +
            "ON h.username=c.username AND h.artifact_id=c.artifact_id LEFT JOIN collection_time t " +
            "ON t.username=c.username AND t.artifact_id=c.artifact_id WHERE a.active AND c.username=#{user} " +
            "ORDER BY t.collected_at DESC,a.id DESC")
    List<Entry> collection(String user);

    @Select("SELECT c.artifact_id FROM collection_entry c JOIN artifact a ON a.id=c.artifact_id WHERE c.username=#{user} AND a.active")
    List<Long> savedIds(String user);

    @Select("SELECT x.artifact_id FROM exhibition e JOIN exhibit x ON e.id=x.exhibition_id " +
            "WHERE e.published AND e.id=#{show} AND x.artifact_id=#{id} FOR SHARE")
    Long publicExhibit(long show, long id);

    @Select("SELECT s.object_key, s.mime, j.output_key" + FROM + "WHERE a.id=#{id} AND a.active")
    Media media(long id);

    @Select("SELECT id, title, active FROM artifact ORDER BY id DESC")
    List<Listing> listings();

    @Select("SELECT * FROM artifact WHERE sha256=#{digest} FOR UPDATE")
    Artifact lockByDigest(String digest);

    @Select("SELECT id FROM artifact WHERE id=#{id} AND active FOR UPDATE")
    Long lockActive(long id);

    // Both contribution and collection already hold the artifact lock. Only timestamp a new relation.
    @Insert("INSERT INTO collection_entry(username,artifact_id) SELECT #{user},a.id FROM artifact a " +
            "LEFT JOIN collection_entry c ON c.username=#{user} AND c.artifact_id=a.id WHERE a.id=#{id} AND c.artifact_id IS NULL")
    int addEntry(String user, long id);

    @Insert("INSERT INTO collection_time(username,artifact_id) VALUES(#{user},#{id})")
    void stamp(String user, long id);

    default void collect(String user, long id) {
        if (addEntry(user, id) == 1) stamp(user, id);
    }

    @Update("UPDATE collection_entry c JOIN artifact a ON a.id=c.artifact_id SET c.note=#{note} " +
            "WHERE c.username=#{user} AND c.artifact_id=#{id} AND a.active")
    int edit(String user, long id, String note);

    @Delete("DELETE FROM collection_entry WHERE username=#{user} AND artifact_id=#{id}")
    int remove(String user, long id);
}
