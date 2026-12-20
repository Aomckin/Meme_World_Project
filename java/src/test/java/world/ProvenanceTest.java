package world;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"world.worker.enabled=false", "world.redis.port=0", "world.upload.shared=false",
    "spring.datasource.url=jdbc:mysql://127.0.0.1:13317/world_java_test?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"})
@AutoConfigureMockMvc(print=MockMvcPrint.NONE)
class ProvenanceTest {
    @TempDir static Path root;
    @DynamicPropertySource static void storage(DynamicPropertyRegistry registry) {
        registry.add("world.media", () -> root.toString());
    }
    @Autowired JdbcTemplate db;
    @Autowired MockMvc web;
    @Autowired ObjectMapper json;
    @Autowired Intake intake;
    private MockHttpSession member, other;
    private long id;
    private String history, entry, reflection;

    @BeforeEach void setup() throws Exception {
        GalleryTest.resetTestSchema(db);
        GalleryTest.fixture();
        member=login("curator","gallery-a");
        other=login("visitor","gallery-b");
        id=intake.contribute("curator",UUID.randomUUID(),"合成图",GalleryTest.image).artifactId();
        history="/api/holdings/"+id+"/history";
        entry="/api/collection/"+id;
        reflection=entry+"/reflection";
    }
    @AfterEach void clean() { GalleryTest.resetTestSchema(db); }

    private MockHttpSession login(String name, String password) throws Exception {
        var result=send(post("/api/login"),new MockHttpSession(),new SessionApi.Login(name,password))
            .andExpect(status().isOk()).andReturn();
        return (MockHttpSession)result.getRequest().getSession(false);
    }

    private ResultActions send(MockHttpServletRequestBuilder request, MockHttpSession session, Object body) throws Exception {
        if (body!=null) request.contentType("application/json").content(json.writeValueAsBytes(body));
        return web.perform(request.session(session).header("X-World-Client","java-mvp"));
    }

    private JsonNode read(ResultActions request) throws Exception {
        var result=request.andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsByteArray());
    }

    private long draft(MockHttpSession owner, String title, long artifact) throws Exception {
        var item=new Exhibitions.Placement(artifact,"独立铭牌","ivory");
        var input=new Exhibitions.Draft(title,"序言",List.of(item),null);
        return read(send(post("/api/exhibitions"),owner,input)).get("id").longValue();
    }

    private void publish(MockHttpSession owner, long show) throws Exception {
        send(post("/api/exhibitions/"+show+"/publish"),owner,Map.of("expectedVersion",1)).andExpect(status().isOk());
    }

    @Test void onlyTheOriginalAccessionDatesTheWorkAndOldDatesStayUnknown() throws Exception {
        db.update("UPDATE artifact_accession SET created_at='2026-01-02 03:04:05.000006' WHERE artifact_id=?",id);
        intake.contribute("visitor",UUID.randomUUID(),"不改署名或时间",GalleryTest.image);
        assertThat(read(web.perform(get(history)))).isEqualTo(json.readTree("""
            {"id":%d,"title":"合成图","contributor":"curator","width":1280,"height":600,
             "mime":"image/jpeg","createdAt":"2026-01-02T03:04:05.000006Z","shows":[]}
            """.formatted(id)));
        db.update("DELETE FROM artifact_accession WHERE artifact_id=?",id);
        assertThat(read(web.perform(get(history))).path("createdAt").isNull()).isTrue();
    }

    @Test void onlyLivePublicReferencesCountEvenWhenTheMuseumIsClosed() throws Exception {
        long first=draft(member,"月台",id);
        long secondId=intake.contribute("curator",UUID.randomUUID(),"另一件",Pictures.thumbnail(GalleryTest.image)).artifactId();
        publish(member,draft(member,"无关展览",secondId));
        web.perform(get(history).session(member)).andExpect(jsonPath("$.shows").isEmpty());
        publish(member,first);
        send(put("/api/museums/me"),member,Map.of("name","月台馆","intro","","published",true))
            .andExpect(status().isOk());
        send(post(entry),other,null).andExpect(status().isOk());
        long second=draft(other,"星空",id);
        publish(other,second);
        web.perform(get("/api/museums/visitor")).andExpect(status().isNotFound());
        web.perform(get("/api/exhibitions/"+second)).andExpect(status().isOk());
        assertThat(read(web.perform(get(history))).get("shows")).isEqualTo(json.readTree("""
            [{"id":%d,"title":"星空","owner":"visitor"},{"id":%d,"title":"月台","owner":"curator"}]
            """.formatted(second,first)));
        send(post("/api/exhibitions/"+first+"/withdraw"),member,Map.of("expectedVersion",2)).andExpect(status().isOk());
        web.perform(get(history).session(member)).andExpect(jsonPath("$.shows.length()").value(1))
            .andExpect(jsonPath("$.shows[0].id").value(second));
        send(delete(entry),other,null).andExpect(status().isOk());
        web.perform(get(history)).andExpect(status().isOk()).andExpect(jsonPath("$.shows").isEmpty());
    }

    @Test void onlyMembersCanWriteTheirActiveCollectionAndSuspensionHidesTheWork() throws Exception {
        var staff=login("operator","gallery-ops");
        var input=Map.of("reflection","私人感想");
        send(put(reflection),new MockHttpSession(),input).andExpect(status().isUnauthorized());
        send(put(reflection),staff,input).andExpect(status().isForbidden());
        send(put(reflection),other,input).andExpect(status().isNotFound());
        send(put(reflection),member,input).andExpect(status().isOk());
        publish(member,draft(member,"公开展",id));
        String manage="/api/admin/holdings/"+id;
        send(post(manage+"/suspend"),staff,null).andExpect(status().isOk());
        var missing=web.perform(get("/api/holdings/0/history")).andExpect(status().isNotFound())
            .andReturn().getResponse().getContentAsByteArray();
        web.perform(get(history)).andExpect(status().isNotFound()).andExpect(content().bytes(missing));
        web.perform(get(history).session(member)).andExpect(status().isNotFound());
        web.perform(get(history).session(staff)).andExpect(status().isNotFound());
        send(put(reflection),member,Map.of("reflection","")).andExpect(status().isNotFound());
        web.perform(get("/api/collection").session(member)).andExpect(content().json("[]"));
        send(post(manage+"/restore"),staff,null).andExpect(status().isOk());
        web.perform(get(history)).andExpect(jsonPath("$.shows.length()").value(1));
        web.perform(get("/api/collection").session(member)).andExpect(jsonPath("$[0].reflection").value("私人感想"));
    }

    @Test void reflectionsArePrivateEvenWithDelegationAndClearOrCascadeOnlyForTheirOwner() throws Exception {
        String secret="PRIVATE_THOUGHT";
        send(put(reflection),member,Map.of("reflection",secret)).andExpect(status().isOk());
        send(post(entry),other,null).andExpect(status().isOk());
        web.perform(get("/api/collection").session(other)).andExpect(jsonPath("$[0].reflection").value(""));
        send(put(reflection),other,Map.of("username","curator","reflection","另一份")).andExpect(status().isOk());
        web.perform(get("/api/collection").session(member)).andExpect(jsonPath("$[0].reflection").value(secret));
        long show=draft(member,"公开展",id);
        publish(member,show);
        for (String path:List.of(history,"/api/holdings","/api/exhibitions/"+show))
            assertThat(read(web.perform(get(path))).toString()).doesNotContain(secret,"reflection");
        var grant=read(send(post("/api/curation/grant"),member,Map.of("writable",false)));
        String auth="Bearer "+grant.get("token").asText();
        assertThat(read(web.perform(get("/api/agent/collection/"+id).header("Authorization",auth))).toString())
            .doesNotContain(secret,"reflection");
        web.perform(get("/api/agent/collection").param("q",secret).header("Authorization",auth))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        send(put(reflection),member,Map.of("reflection"," \n　")).andExpect(status().isOk());
        web.perform(get("/api/collection").session(member)).andExpect(jsonPath("$[0].reflection").value(""));
        send(put(reflection),member,Map.of("reflection","")).andExpect(status().isOk());
        assertThat(db.queryForList("SELECT username FROM collection_reflection",String.class)).containsExactly("visitor");
        send(put(reflection),member,Map.of("reflection",secret)).andExpect(status().isOk());
        send(delete(entry),member,null).andExpect(status().isOk());
        send(put(reflection),member,Map.of("reflection",secret)).andExpect(status().isNotFound());
        send(post(entry),member,null).andExpect(status().isOk());
        web.perform(get("/api/collection").session(member)).andExpect(jsonPath("$[0].reflection").value(""));
        web.perform(get("/api/collection").session(other)).andExpect(jsonPath("$[0].reflection").value("另一份"));
    }

    @Test void reflectionRequiresTextAndCountsCodePointsNotUtf16Units() throws Exception {
        String full="🌱".repeat(500);
        send(put(reflection),member,Map.of("reflection","初稿")).andExpect(status().isOk());
        send(put(reflection),member,Map.of("reflection",full)).andExpect(status().isOk());
        for (Object bad:List.of(Map.of(),Map.of("reflection",42),Map.of("reflection",full+"超"),
                json.createObjectNode().putNull("reflection")))
            send(put(reflection),member,bad).andExpect(status().is(422));
        web.perform(get("/api/collection").session(member)).andExpect(jsonPath("$[0].reflection").value(full));
    }
}
