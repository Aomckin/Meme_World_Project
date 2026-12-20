package world;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(properties = {"world.worker.enabled=false", "world.redis.port=0", "world.upload.shared=false",
    "spring.datasource.url=jdbc:mysql://127.0.0.1:13317/world_java_test?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"})
@AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE)
class CurationTest {
    @TempDir static Path root;
    @DynamicPropertySource static void storage(DynamicPropertyRegistry registry) {
        registry.add("world.media", () -> root.toString());
    }
    @Autowired JdbcTemplate db;
    @Autowired Intake intake;
    @Autowired Catalog catalog;
    @Autowired MockMvc web;
    @Autowired ObjectMapper json;
    MockHttpSession a, b;
    long first, second, third;
    static final String GRANT="/api/curation/grant", SEARCH="/api/agent/collection", SHOWS="/api/agent/exhibitions";

    @BeforeEach void setup() throws Exception {
        GalleryTest.resetTestSchema(db);
        a=login("curator","gallery-a"); b=login("visitor","gallery-b");
        first=art(1); second=art(2); third=art(3);
    }
    @AfterEach void clean() { GalleryTest.resetTestSchema(db); }
    long art(int n) throws Exception {
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(32+n,20,BufferedImage.TYPE_INT_RGB),"png",out);
        return intake.contribute("curator", UUID.randomUUID(), "合成图"+n,out.toByteArray()).artifactId();
    }
    MockHttpSession login(String name,String password) throws Exception {
        var r=web.perform(post("/api/login").header("X-World-Client","java-mvp").contentType("application/json")
            .content(json.writeValueAsBytes(new SessionApi.Login(name,password)))).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return (MockHttpSession)r.getRequest().getSession();
    }
    JsonNode call(MockHttpServletRequestBuilder request, int status) throws Exception {
        var response=web.perform(request.contentType("application/json")).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(status);
        return json.readTree(response.getContentAsByteArray());
    }
    MockHttpServletRequestBuilder member(MockHttpServletRequestBuilder req,MockHttpSession session) {
        return req.session(session).header("X-World-Client","java-mvp");
    }
    String grant(MockHttpSession session,boolean write) throws Exception {
        var response=call(member(post(GRANT),session).content("{\"writable\":"+write+"}"),200);
        assertThat(response.path("token").asText().matches("[0-9a-f]{64}")).isTrue();
        return "Bearer "+response.get("token").asText();
    }
    MockHttpServletRequestBuilder via(MockHttpServletRequestBuilder req,String grant) {
        return req.header("Authorization",grant);
    }
    String plan(UUID request) {
        return """
            {"requestId":"%s","title":"展览","intro":"序言","items":[{"artifactId":%d,"caption":"甲","frame":"black"},
             {"artifactId":%d,"caption":"乙","frame":"ivory"}]}
            """.formatted(request,first,second);
    }
    String patchBody(long version,long replacement) {
        return """
           {"requestId":"%s","expectedVersion":%d,"changes":[{"position":2,"artifactId":%d,"caption":"换一张"}]}
           """.formatted(UUID.randomUUID(),version,replacement);
    }

    @Test void grantExpiresAtDeadlineAndDoesNotSurviveRestart() {
        var access = new CurationAccess(db, catalog);
        var status = access.issue(() -> "visitor", json.createObjectNode().put("writable",true));
        String header = "Bearer "+status.token();
        assertThat(access.resolve(header,status.expiresAt().minusSeconds(1))).isNotNull();
        assertThat(access.resolve(header,status.expiresAt())).isNull();
        assertThat(new CurationAccess(db,catalog).resolve(header,status.expiresAt().minusSeconds(1))).isNull();
    }

    @Test void delegationIsExplicitScopedRotatableAndNotABrowserSession() throws Exception {
        var admin=login("operator","gallery-ops");
        call(member(post(GRANT),admin).content("{\"writable\":true}"),403);
        call(member(post(GRANT),a).content("{\"writable\":\"true\"}"),422);
        call(member(get(SEARCH),a),401);
        var read=grant(a,false);
        assertThat(call(member(get(GRANT),a),200).path("token").isNull()).isTrue();
        call(via(get(SEARCH),read),200);
        assertThat(call(via(get(SEARCH).session(b),read),200).get("items").size()).isEqualTo(3);
        assertThat(call(member(get("/api/collection"),b),200).size()).isZero();
        var content=plan(UUID.randomUUID());
        call(via(post(SHOWS+"/validate"),read).content(content),200);
        call(via(post(SHOWS),read).content(content),403);
        var write=grant(a,true);
        call(via(get(SEARCH),read),401);
        call(via(get("/api/collection"),write),401);
        call(via(post("/api/exhibitions/123/publish").header("X-World-Client","java-mvp"),write),401);
        call(via(post(SHOWS),write).content(content.replace("{\"requestId\"","{\"published\":true,\"requestId\"")),422);
        call(via(post(SHOWS),write).content(content.replace("\"甲\"","42")),422);
        call(via(post(SHOWS+"/1/publish"),write),403);
        call(via(delete(SEARCH+"/"+first),write),403);
        call(post(GRANT).session(a).content("{\"writable\":true}"),403);
        call(member(delete(GRANT),a),200);
        call(via(get(SEARCH),write),401);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM exhibition",Integer.class)).isZero();
    }

    @Test void searchOnlyReadsOwnExplicitHintsNeverNotesOrInactiveContent() throws Exception {
        String token=grant(a,false), other=grant(b,true);
        String path="/api/collection/"+first+"/curation";
        String hint="{\"description\":\"夜车\",\"scene\":\"期末复习\",\"mood\":\"紧张\"}";
        catalog.edit("curator",first,"SECRET_NOTE");
        call(member(put(path),b).content(hint),404);
        call(member(put(path),a).content(hint),200);
        var matches=call(via(get(SEARCH).param("q","期末 落日"),token),200).get("items");
        assertThat(matches.size()).isOne();
        assertThat(matches.get(0).path("id").asLong()).isEqualTo(first);
        assertThat(matches.toString()).doesNotContain("SECRET_NOTE","note","contributor");
        assertThat(call(via(get(SEARCH).param("q","SECRET_NOTE"),token),200).get("items").size()).isZero();
        assertThat(call(via(get(SEARCH).param("limit","1"),token),200).get("hasMore").booleanValue()).isTrue();
        assertThat(call(via(get(SEARCH).param("q","%"),token),200).get("items").size()).isZero();
        call(via(get(SEARCH+"/"+first),other),404);
        catalog.collect("visitor",first);
        assertThat(call(via(get(SEARCH+"/"+first),other),200).get("description").asText()).isEmpty();
        db.update("UPDATE artifact SET active=false WHERE id=?",first);
        call(via(get(SEARCH+"/"+first),token),404);
        assertThat(call(via(get(SEARCH).param("q","期末"),token),200).get("items").size()).isZero();
        var failed=call(via(post(SHOWS+"/validate"),token).content(plan(UUID.randomUUID())),409);
        assertThat(failed.path("code").asText()).isEqualTo("ARTIFACT_UNAVAILABLE");
        assertThat(failed.get("unavailableItemIds").get(0).asLong()).isEqualTo(first);
    }

    @Test void organizationIsPrivateEvenWhenTheSamePieceIsCollectedAndDelegated() throws Exception {
        String base="/api/collection/", index=base+"organization", folders=base+"folders";
        call(get(index),401);
        call(member(get(index),login("operator","gallery-ops")),403);
        var name="{\"name\":\"一人一册\"}";
        long folder=call(member(post(folders),a).content(name),200).get("id").asLong();
        call(member(post(folders),a).content(name),409);
        call(member(post(folders),b).content(name),200);
        call(member(put(folders+"/"+folder),b).content(name),404);
        call(member(put(folders+"/"+folder),a).content("{\"name\":\"私人夏日\"}"),200);
        catalog.collect("visitor",first);
        String tag="{\"ids\":["+first+","+second+"],\"add\":true,\"tag\":\"仅甲可见\"}";
        String file="{\"ids\":["+first+"],\"add\":true,\"folderId\":"+folder+"}";
        call(member(post(base+"organize"),b).content(file),404);
        call(member(post(base+"organize"),b).content(tag),409);
        for (String body : java.util.List.of(tag,file,tag,file)) call(member(post(base+"organize"),a).content(body),200);
        var mine=call(member(get(index),a),200);
        assertThat(mine.path("tags").size()).isEqualTo(2);
        assertThat(mine.path("tags").get(""+first).size()).isOne();
        assertThat(mine.path("memberships").get(""+first).get(0).asLong()).isEqualTo(folder);
        assertThat(mine.toString()).contains("私人夏日","仅甲可见");
        String token=grant(a,false);
        for (var result:java.util.List.of(call(member(get(index),b),200),call(get("/api/holdings"),200),
                call(via(get(SEARCH),token),200))) assertThat(result.toString()).doesNotContain("私人夏日","仅甲可见");
        assertThat(call(via(get(SEARCH).param("q","仅甲可见"),token),200).path("items").size()).isZero();
        call(member(post(base+"organize"),a).content(file.replace("true","false")),200);
        assertThat(call(member(get(index),a),200).get("memberships").size()).isZero();
        assertThat(catalog.savedIds("curator")).contains(first);
        call(member(post(base+"organize"),a).content(file),200);
        db.update("UPDATE artifact SET active=false WHERE id=?",first);
        call(member(post(base+"organize"),a).content(tag.replace("true","false")),409);
        var filtered=call(member(get(index),a),200);
        assertThat(filtered.get("memberships").size()).isZero();
        assertThat(filtered.get("tags").has(""+second)).isTrue();
        assertThat(filtered.get("tags").has(""+first)).isFalse();
        db.update("UPDATE artifact SET active=true WHERE id=?",first);
        call(member(delete(base+first),a),200);
        catalog.collect("curator",first);
        var after=call(member(get(index),a),200);
        assertThat(after.get("memberships").size()).isZero();
        assertThat(after.get("tags").has(""+first)).isFalse();
        call(member(post(base+"organize"),a).content(tag.replace("true","false")),200);
        assertThat(call(member(get(index),a),200).get("tags").size()).isZero();
    }

    @Test void newFolderWithInitialSelectionIsAllOrNothing() throws Exception {
        String base="/api/collection/";
        String body="{\"name\":\"双人游\",\"ids\":["+first+","+second+"]}";
        call(member(post(base+"folders"),b).content(body),409);
        assertThat(call(member(get(base+"organization"),b),200).get("folders").size()).isZero();
        call(member(post(base+"folders"),a).content(body),200);
        assertThat(call(member(get(base+"organization"),a),200).get("memberships").size()).isEqualTo(2);
    }

    @Test void collectionTimeIsPersonalStableAndNeverBackfilledForLegacyEntries() throws Exception {
        String base="/api/collection";
        call(member(post(base+"/"+third),b),200);
        call(member(post(base+"/"+first),b),200);
        var entry=call(member(get(base),b),200).get(0);
        assertThat(entry.get("id").asLong()).isEqualTo(first);
        var stamp=java.time.Instant.parse(entry.get("collectedAt").asText());
        call(member(post(base+"/"+first),b),200);
        assertThat(catalog.collection("visitor").getFirst().collectedAt()).isEqualTo(entry.get("collectedAt").asText());
        assertThat(stamp).isAfter(java.time.Instant.parse(catalog.collection("curator").getLast().collectedAt()));
        db.update("DELETE FROM collection_time WHERE username='visitor' AND artifact_id=?",first);
        call(member(post(base+"/"+first),b),200);
        assertThat(catalog.collection("visitor").getLast().collectedAt()).isNull();
        call(member(delete(base+"/"+first),b),200);
        call(member(post(base+"/"+first),b),200);
        assertThat(java.time.Instant.parse(catalog.collection("visitor").getFirst().collectedAt())).isAfter(stamp);
    }

    @Test void collectionFromAnExhibitionChecksItsCurrentWall() throws Exception {
        var draft=call(member(post("/api/exhibitions"),a).content(plan(UUID.randomUUID())),200);
        long id=draft.get("id").asLong();
        String show="/api/exhibitions/"+id, from="?exhibitionId="+id;
        String work="/api/collection/"+first;
        call(member(post(work+from),b),404);
        call(member(post(show+"/publish"),a).content("{\"expectedVersion\":1}"),200);
        call(member(post("/api/collection/"+third+from),b),404);
        call(member(post(work+from),b),200);
        call(member(post(show+"/withdraw"),a).content("{\"expectedVersion\":2}"),200);
        call(member(post("/api/collection/"+second+from),b),404);
        assertThat(call(member(get("/api/collection/ids"),b),200).toString()).isEqualTo("["+first+"]");
    }

    @Test void aRejectedPlanLeavesNoReservationAndCanBeCorrected() throws Exception {
        String token=grant(a,true), request=plan(UUID.randomUUID());
        call(via(post(SHOWS),token).content(request.replace("\"artifactId\":"+second,"\"artifactId\":"+first)),422);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM curation_request",Integer.class)).isZero();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM exhibition",Integer.class)).isZero();
        assertThat(call(via(post(SHOWS),token).content(request),200).get("replayed").booleanValue()).isFalse();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM exhibit",Integer.class)).isEqualTo(2);
    }

    @Test void simultaneousCreatesShareReceiptButDifferentContentDoesNot() throws Exception {
        String token=grant(a,true), request=plan(UUID.randomUUID());
        var gate=new CyclicBarrier(2);
        Callable<JsonNode> create=()->{gate.await(4,TimeUnit.SECONDS);return call(via(post(SHOWS),token).content(request),200);};
        try (var pool=Executors.newFixedThreadPool(2)) {
            var left=pool.submit(create); var right=pool.submit(create);
            var l=left.get(12,TimeUnit.SECONDS); var r=right.get(12,TimeUnit.SECONDS);
            assertThat(l.get("id")).isEqualTo(r.get("id"));
            assertThat(l.get("replayed")).isNotEqualTo(r.get("replayed"));
        }
        assertThat(call(via(post(SHOWS),token).content(request.replace("序言","重写")),409).get("code").asText())
            .isEqualTo("IDEMPOTENCY_CONFLICT");
        assertThat(call(via(get(SHOWS),token),200).get("items").size()).isOne();
        assertThat(call(get("/api/exhibitions"),200).size()).isZero();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM curation_request",Integer.class)).isOne();
    }

    @Test void updateOnlyTouchesRequestedPositionAndOldBrowserCannotPublishOrOverwrite() throws Exception {
        String token=grant(a,true), other=grant(b,true);
        long id=call(via(post(SHOWS),token).content(plan(UUID.randomUUID())),200).get("id").asLong();
        String path=SHOWS+"/"+id, browser="/api/exhibitions/"+id;
        call(via(get(path),other),404);
        call(via(patch(path),other).content(patchBody(1,third)),404);
        String changes=patchBody(1,third);
        call(via(patch(path),token).content(changes),200);
        assertThat(call(via(patch(path),token).content(changes),200).get("replayed").booleanValue()).isTrue();
        var after=call(via(get(path),token),200);
        assertThat(after.get("version").asInt()).isEqualTo(2);
        assertThat(after.get("items").get(0).get("caption").asText()).isEqualTo("甲");
        assertThat(after.get("items").get(1).get("artifactId").asLong()).isEqualTo(third);
        assertThat(after.get("items").get(1).get("frame").asText()).isEqualTo("ivory");
        call(member(post(browser+"/publish"),a).content("{\"expectedVersion\":1}"),409);
        call(member(put(browser),a).content(plan(UUID.randomUUID())),409);
        call(member(put(browser),a).content(plan(UUID.randomUUID()).replace("{\"requestId\"","{\"expectedVersion\":2,\"requestId\"")),200);
        assertThat(call(via(patch(path),token).content(patchBody(2,second)),409).path("code").asText()).isEqualTo("VERSION_CONFLICT");
        call(member(post(browser+"/publish"),a).content("{\"expectedVersion\":3}"),200);
        call(via(get(path),token),404);
        call(via(patch(path),token).content(patchBody(4,third)),404);
    }

    @Test void hiddenOrRemovedItemsCannotShiftTheTargetOfAnEdit() throws Exception {
        String token=grant(a,true);
        long id=call(via(post(SHOWS),token).content(plan(UUID.randomUUID())),200).get("id").asLong();
        String path=SHOWS+"/"+id;
        db.update("UPDATE artifact SET active=false WHERE id=?",first);
        assertThat(call(via(get(path),token),409).path("code").asText()).isEqualTo("INCOMPLETE_DRAFT");
        call(via(patch(path),token).content(patchBody(1,third)),409);
        call(member(delete("/api/collection/"+first),a),200);
        var result=call(via(get(path),token),200);
        assertThat(result.get("version").asInt()).isEqualTo(2);
        assertThat(result.get("items").get(0).get("artifactId").asLong()).isEqualTo(second);
        assertThat(call(via(patch(path),token).content(patchBody(1,third)),409).path("code").asText()).isEqualTo("VERSION_CONFLICT");
    }
}
