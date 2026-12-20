package world;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"world.worker.enabled=false", "world.redis.port=0", "world.upload.shared=false",
    "spring.datasource.url=jdbc:mysql://127.0.0.1:13317/world_java_test?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"})
@AutoConfigureMockMvc(print=MockMvcPrint.NONE)
class MembersTest {
    private static final String ONE=code(), TWO=code(), PASS="synthetic-only/雪山";
    private static String code() { return UUID.randomUUID().toString().replace("-",""); }
    @DynamicPropertySource static void invitations(DynamicPropertyRegistry registry) {
        registry.add("world.invite.digests", () -> Members.digest(ONE)+","+Members.digest(TWO));
    }
    @Autowired JdbcTemplate db;
    @Autowired MockMvc web;
    @Autowired ObjectMapper json;
    @Autowired Members members;
    @Autowired PasswordEncoder passwords;
    @BeforeEach @AfterEach void clean() { GalleryTest.resetTestSchema(db); }

    private ResultActions join(String name,String password,String invitation) throws Exception {
        return web.perform(post("/api/register").contentType("application/json").header("X-World-Client","java-mvp")
            .content(json.writeValueAsBytes(Map.of("username",name,"password",password,"invitation",invitation,"admin",true))));
    }

    @Test void onlyAnInvitedGuestCanRegisterAndChooseAnUnusedHandle() throws Exception {
        web.perform(post("/api/register").contentType("application/json").content("{}")).andExpect(status().isForbidden());
        join("raven",PASS,code()).andExpect(status().isUnprocessableEntity());
        join("a/b",PASS,ONE).andExpect(status().isUnprocessableEntity());
        join("raven","short",ONE).andExpect(status().isUnprocessableEntity());
        join("raven","雪".repeat(25),ONE).andExpect(status().isUnprocessableEntity());
        for (String fixture:List.of("Curator","VISITOR","operator")) join(fixture,PASS,ONE).andExpect(status().isConflict());
        var result=join("Raven",PASS,ONE).andExpect(status().isOk()).andExpect(jsonPath("$.admin").value(false))
            .andExpect(jsonPath("$.username").value("raven")).andReturn();
        var session=(MockHttpSession)result.getRequest().getSession(false);
        web.perform(get("/api/admin/jobs").session(session)).andExpect(status().isForbidden());
        web.perform(post("/api/register").session(session).header("X-World-Client","java-mvp").contentType("application/json")
            .content("{}")).andExpect(status().isForbidden());
        join("FiNch",PASS,ONE).andExpect(status().isUnprocessableEntity());
        join("RAVEN",PASS,TWO).andExpect(status().isConflict());
        join("finch",PASS,TWO).andExpect(status().isOk());
    }

    @Test void returningMemberNeedsOnlyAPasswordAndGetsASeparateSession() throws Exception {
        var old=new MockHttpSession();
        var response=web.perform(post("/api/register").session(old).header("X-World-Client","java-mvp").contentType("application/json")
            .content(json.writeValueAsBytes(new SessionApi.Registration("moon-cat",PASS,ONE))))
            .andExpect(status().isOk()).andReturn();
        assertThat(old.isInvalid()).isTrue();
        assertThat(response.getResponse().getContentAsString()).doesNotContain(PASS,ONE,"hash");
        var session=(MockHttpSession)response.getRequest().getSession(false);
        web.perform(get("/api/me").session(session)).andExpect(jsonPath("$.username").value("moon-cat"));
        web.perform(post("/api/logout").session(session).header("X-World-Client","java-mvp")).andExpect(status().isOk());
        assertThat(session.isInvalid()).isTrue();
        assertThat(db.queryForObject("SELECT invite_digest FROM world_member",String.class)).isEqualTo(Members.digest(ONE));
        var fresh=new Members(db,passwords,"","demo","");
        var record=fresh.loadUserByUsername("MOON-CAT");
        assertThat(passwords.matches(PASS,record.getPassword())).isTrue();
        assertThatThrownBy(()->fresh.join("other",PASS,TWO,Instant.now())).isInstanceOf(Problem.class);
        web.perform(post("/api/login").header("X-World-Client","java-mvp").contentType("application/json")
            .content(json.writeValueAsBytes(new SessionApi.Login("moon-cat","incorrect")))).andExpect(status().isUnauthorized());
        web.perform(post("/api/login").header("X-World-Client","java-mvp").contentType("application/json")
            .content(json.writeValueAsBytes(new SessionApi.Login("Moon-Cat",PASS)))).andExpect(status().isOk())
            .andExpect(jsonPath("$.username").value("moon-cat"));
    }

    @Test void pilotRequiresItsOwnRegistrarAndRejectsDemoNamesAndStartupGrants() {
        assertThatThrownBy(()->new Members(db,passwords,"","pilot","")).isInstanceOf(IllegalStateException.class);
        db.update("INSERT INTO world_registrar(slot,username,password_hash) VALUES(1,?,?)","keeper",passwords.encode(PASS));
        assertThatThrownBy(()->new Members(db,passwords,"","demo","")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->new Members(db,passwords,Members.digest(ONE),"pilot","")).isInstanceOf(IllegalStateException.class);
        var app=new Members(db,passwords,"","pilot","");
        var ticket=app.issue(Instant.now());
        for (String name:List.of("Curator","visitor","OPERATOR","Keeper")) {
            assertThatThrownBy(()->app.join(name,PASS,ticket.code(),Instant.now())).isInstanceOf(Problem.class);
        }
        assertThat(app.join("River",PASS,ticket.code(),Instant.now())).isEqualTo("river");
        assertThat(app.pending(Instant.now())).isEmpty();
        var other=app.issue(Instant.now());
        var restarted=new Members(db,passwords,"","pilot","");
        assertThatThrownBy(()->restarted.join("rock",PASS,other.code(),Instant.now())).isInstanceOf(Problem.class);
        assertThat(restarted.loadUserByUsername("RIVER").getAuthorities()).extracting(Object::toString).containsExactly("ROLE_MEMBER");
        assertThat(restarted.loadUserByUsername("KEEPER").getAuthorities()).extracting(Object::toString).containsExactly("ROLE_ADMIN");
    }

    @Test void onlyTwentyActivePilotInvitesAndNoRedemptionAfterRevocationOrExpiry() {
        db.update("INSERT INTO world_registrar(slot,username,password_hash) VALUES(1,?,?)","keeper",passwords.encode(PASS));
        var app=new Members(db,passwords,"","pilot","");
        var now=Instant.now();
        var revoked=app.issue(now);
        app.revoke(revoked.id(),now);
        assertThatThrownBy(()->app.join("rock",PASS,revoked.code(),now)).isInstanceOf(Problem.class);
        var expiring=app.issue(now);
        for(int i=1;i<20;i++) app.issue(now);
        assertThatThrownBy(()->app.issue(now)).isInstanceOf(Problem.class);
        assertThatThrownBy(()->app.join("rock",PASS,expiring.code(),now.plusSeconds(1800))).isInstanceOf(Problem.class);
        assertThat(app.pending(now.plusSeconds(1800))).isEmpty();
        assertThatThrownBy(()->members.issue(now)).isInstanceOf(Problem.class);
    }

    @Test void expiredInvitationsCannotBeUsed() {
        assertThatThrownBy(()->members.join("finch",PASS,ONE,Instant.now().plusSeconds(1801)))
            .isInstanceOf(Problem.class).hasMessageContaining("过期");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM world_member",Integer.class)).isZero();
    }

    @Test void concurrentRedemptionHasOneWinner() throws Exception {
        var gate=new CyclicBarrier(2);
        try (var pool=Executors.newFixedThreadPool(2)) {
            var attempts=new ArrayList<Future<Integer>>();
            for (String name:List.of("peach","pear")) attempts.add(pool.submit(()->{
                gate.await(5,TimeUnit.SECONDS);
                return join(name,PASS,ONE).andReturn().getResponse().getStatus();
            }));
            assertThat(List.of(attempts.get(0).get(10,TimeUnit.SECONDS),attempts.get(1).get(10,TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder(200,422);
        }
        assertThat(db.queryForObject("SELECT COUNT(*) FROM world_member",Integer.class)).isOne();
    }
}
