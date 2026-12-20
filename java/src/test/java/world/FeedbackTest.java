package world;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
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
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"world.worker.enabled=false", "world.redis.port=0", "world.upload.shared=false",
    "spring.datasource.url=jdbc:mysql://127.0.0.1:13317/world_java_test?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"})
@AutoConfigureMockMvc(print=MockMvcPrint.NONE)
class FeedbackTest {
    @TempDir static Path root;
    @DynamicPropertySource static void storage(DynamicPropertyRegistry registry) {
        registry.add("world.media", () -> root.toString());
    }
    @Autowired JdbcTemplate db;
    @Autowired MockMvc web;
    @Autowired ObjectMapper json;
    @Autowired Intake intake;
    private static final String MINE="/api/feedback", QUEUE="/api/admin/feedback";
    private MockHttpSession member, other, staff;

    @BeforeEach void setup() throws Exception {
        GalleryTest.resetTestSchema(db);
        member=login("curator","gallery-a");
        other=login("visitor","gallery-b");
        staff=login("operator","gallery-ops");
    }
    @AfterEach void clean() { GalleryTest.resetTestSchema(db); }

    private MockHttpSession login(String name, String password) throws Exception {
        var result=send(new MockHttpSession(),"/api/login",new SessionApi.Login(name,password))
            .andExpect(status().isOk()).andReturn();
        return (MockHttpSession)result.getRequest().getSession(false);
    }

    private ResultActions send(MockHttpSession session, String path, Object body) throws Exception {
        return web.perform(post(path).session(session).header("X-World-Client","java-mvp")
            .contentType("application/json").content(json.writeValueAsBytes(body)));
    }

    private long receipt(ResultActions request) throws Exception {
        var result=request.andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsByteArray()).get("id").longValue();
    }

    @Test void onlyAuthorAndStaffSeeTheConversationAndPendingComesFirst() throws Exception {
        var idea=Map.of("category","IDEA","detail","  增添画框  ","author","visitor","reply","冒充回复");
        web.perform(get(MINE)).andExpect(status().isUnauthorized());
        web.perform(get(QUEUE)).andExpect(status().isUnauthorized());
        web.perform(get(MINE).session(staff)).andExpect(status().isForbidden());
        send(staff,MINE,idea).andExpect(status().isForbidden());
        web.perform(get(QUEUE).session(member)).andExpect(status().isForbidden());
        long first=receipt(send(member,MINE,idea));
        long second=receipt(send(other,MINE,Map.of("category","BUG","detail","窄屏错位")));
        long third=receipt(send(member,MINE,Map.of("category","DISPUTE","detail","无关联争议")));
        db.update("UPDATE pilot_feedback SET created_at='2026-01-01 00:00:00.000001' WHERE id IN (?,?)",first,second);
        db.update("UPDATE pilot_feedback SET created_at='2026-01-01 00:00:00' WHERE id=?",third);
        web.perform(get(QUEUE).session(staff)).andExpect(jsonPath("$[0].id").value(second))
            .andExpect(jsonPath("$[1].id").value(first)).andExpect(jsonPath("$[2].id").value(third));
        String path=QUEUE+"/"+first+"/reply";
        var response=Map.of("reply"," 已收到 ");
        send(other,path,response).andExpect(status().isForbidden());
        send(staff,path,response).andExpect(status().isOk());
        web.perform(get(QUEUE).session(staff)).andExpect(jsonPath("$.length()").value(3))
            .andExpect(jsonPath("$[0].id").value(second)).andExpect(jsonPath("$[0].author").value("visitor"))
            .andExpect(jsonPath("$[1].id").value(third)).andExpect(jsonPath("$[2].id").value(first));
        web.perform(get(MINE+"?author=curator").session(other)).andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].id").value(second));
        web.perform(get(MINE).session(member)).andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[0].id").value(third)).andExpect(jsonPath("$[0].reply").isEmpty())
            .andExpect(jsonPath("$[0].reportId").isEmpty()).andExpect(jsonPath("$[1].category").value("IDEA"))
            .andExpect(jsonPath("$[1].author").value("curator")).andExpect(jsonPath("$[1].detail").value("增添画框"))
            .andExpect(jsonPath("$[1].createdAt").value("2026-01-01T00:00:00.000001Z"))
            .andExpect(jsonPath("$[1].reply").value("已收到"))
            .andExpect(jsonPath("$[1].repliedAt").isNotEmpty()).andExpect(jsonPath("$[1].reviewer").doesNotExist());
    }

    @Test void validatesTextAndOnlyAcceptsPositiveIntegerReportIdsForDisputes() throws Exception {
        String full="🌱".repeat(500);
        long id=receipt(send(member,MINE,Map.of("category","BUG","detail",full)));
        String path=QUEUE+"/"+id+"/reply";
        for (Object bad:List.of("  \n",full+"超",42)) {
            send(member,MINE,Map.of("category","IDEA","detail",bad)).andExpect(status().is(422));
            send(staff,path,Map.of("reply",bad)).andExpect(status().is(422));
        }
        send(member,MINE,Map.of("category","OTHER","detail","问题")).andExpect(status().is(422));
        send(member,MINE,Map.of("category","IDEA","detail","问题","reportId",1)).andExpect(status().is(422));
        for (Object bad:List.of(0,-1,1.5,"1"))
            send(member,MINE,Map.of("category","DISPUTE","detail","问题","reportId",bad)).andExpect(status().is(422));
        send(staff,QUEUE+"/0/reply",Map.of("reply","确认")).andExpect(status().isNotFound());
        send(staff,path,Map.of("reply",full)).andExpect(status().isOk());
        web.perform(get(MINE).session(member)).andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].detail").value(full)).andExpect(jsonPath("$[0].reply").value(full));
    }

    private Map<String,?> race(MockHttpSession session, String path, Map<String,?> left, Map<String,?> right) throws Exception {
        try (var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(()->send(session,path,left).andReturn().getResponse().getStatus());
            var b=pool.submit(()->send(session,path,right).andReturn().getResponse().getStatus());
            int first=a.get(10,TimeUnit.SECONDS), second=b.get(10,TimeUnit.SECONDS);
            assertThat(List.of(first,second)).containsExactlyInAnyOrder(200,409);
            return first==200 ? left : right;
        }
    }

    @Test void oneDisputePerOwnDecidedReportAndOneReplyWithoutChangingModeration() throws Exception {
        GalleryTest.fixture();
        long artifact=intake.contribute("curator",UUID.randomUUID(),"合成图",GalleryTest.image).artifactId();
        long report=receipt(send(member,"/api/reports",Map.of("artifactId",artifact,"category","OTHER")));
        var dispute=Map.of("category","DISPUTE","detail","请核对","reportId",report);
        var missing=send(other,MINE,Map.of("category","DISPUTE","detail","请核对","reportId",report+1))
            .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsByteArray();
        send(member,MINE,dispute).andExpect(status().isNotFound()).andExpect(content().bytes(missing));
        send(staff,"/api/admin/reports/"+report+"/decision",Map.of("outcome","SUSPENDED","reason","已核对"))
            .andExpect(status().isOk());
        send(other,MINE,dispute).andExpect(status().isNotFound()).andExpect(content().bytes(missing));
        race(member,MINE,dispute,dispute);
        send(other,MINE,dispute).andExpect(status().isNotFound()).andExpect(content().bytes(missing));
        long id=db.queryForObject("SELECT id FROM pilot_feedback",Long.class);
        String path=QUEUE+"/"+id+"/reply";
        var winner=race(staff,path,Map.of("reply","回复甲"),Map.of("reply","回复乙"));
        send(staff,path,Map.of("reply","覆盖")).andExpect(status().isConflict());
        send(member,MINE,dispute).andExpect(status().isConflict());
        web.perform(get(MINE).session(member)).andExpect(jsonPath("$[0].reportId").value(report))
            .andExpect(jsonPath("$[0].reply").value(winner.get("reply")));
        assertThat(db.queryForObject("SELECT reviewer FROM pilot_feedback",String.class)).isEqualTo("operator");
        web.perform(get("/api/admin/actions").session(staff)).andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].outcome").value("SUSPENDED")).andExpect(jsonPath("$[0].reason").value("已核对"));
        web.perform(get("/api/holdings")).andExpect(content().json("[]"));
    }
}
