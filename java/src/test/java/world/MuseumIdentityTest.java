package world;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import javax.imageio.ImageIO;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"world.worker.enabled=false", "world.redis.port=0", "world.upload.shared=false",
    "spring.datasource.url=jdbc:mysql://127.0.0.1:13317/world_java_test?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"})
@AutoConfigureMockMvc(print=MockMvcPrint.NONE)
class MuseumIdentityTest {
    @TempDir static Path root;
    @DynamicPropertySource static void storage(DynamicPropertyRegistry registry) {
        registry.add("world.media", () -> root.toString());
    }
    @Autowired JdbcTemplate db;
    @Autowired MockMvc web;
    @Autowired ObjectMapper json;
    @Autowired Intake intake;
    @Autowired Exhibitions shows;
    private static final String HOME="/api/museums/curator", DESK=HOME+"/desk", LOBBY="/api/lobby", DRAW=LOBBY+"/surprise";
    private MockHttpSession member;

    @BeforeEach void setup() throws Exception {
        GalleryTest.resetTestSchema(db);
        member=login("curator","gallery-a");
    }
    @AfterEach void clean() { GalleryTest.resetTestSchema(db); }

    private MockHttpSession login(String name, String password) throws Exception {
        var result=web.perform(post("/api/login").header("X-World-Client","java-mvp").contentType("application/json")
            .content(json.writeValueAsBytes(new SessionApi.Login(name,password)))).andExpect(status().isOk()).andReturn();
        return (MockHttpSession)result.getRequest().getSession(false);
    }

    private long art(String owner, int n) throws Exception {
        var out=new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(32+n,20,BufferedImage.TYPE_INT_RGB),"png",out);
        return intake.contribute(owner,UUID.randomUUID(),"合成图"+n,out.toByteArray()).artifactId();
    }

    private long show(String owner, long id, String title, boolean publish) {
        var piece=new Exhibitions.Placement(id,"铭牌","ivory");
        long key=shows.create(()->owner,new Exhibitions.Draft(title,"",List.of(piece),null)).id();
        if (publish) shows.publish(()->owner,key,new Exhibitions.Expected(1L));
        return key;
    }

    private ObjectNode profile() {
        return json.createObjectNode().put("name","月台馆").put("intro","").put("published",true);
    }

    private ResultActions save(ObjectNode profile) throws Exception {
        return web.perform(put("/api/museums/me").session(member).header("X-World-Client","java-mvp")
            .contentType("application/json").content(json.writeValueAsBytes(profile)));
    }

    @Test void legacySavesPreserveIdentityAndSelectionsTrackLivePublicReferences() throws Exception {
        long cover=art("curator",1), fallback=art("curator",2);
        long featured=show("curator",cover,"月台",true);
        show("curator",fallback,"晚风",true);
        var chosen=profile().put("theme","pine").put("emblem","orbit").put("motto","  看星星  ")
            .put("coverId",cover).put("featuredId",featured);
        save(chosen).andExpect(status().isOk());
        save(profile().put("name","新馆名")).andExpect(status().isOk());
        web.perform(get(HOME)).andExpect(jsonPath("$.name").value("新馆名")).andExpect(jsonPath("$.theme").value("pine"))
            .andExpect(jsonPath("$.emblem").value("orbit")).andExpect(jsonPath("$.motto").value("看星星"))
            .andExpect(jsonPath("$.coverId").value(cover)).andExpect(jsonPath("$.featuredId").value(featured));
        web.perform(get(DESK).session(member)).andExpect(jsonPath("$.covers[1].id").value(cover))
            .andExpect(jsonPath("$.covers[1].selected").value(true));
        web.perform(get(LOBBY)).andExpect(jsonPath("$.museums[0].coverId").value(cover));
        save(profile().putNull("coverId").putNull("featuredId")).andExpect(status().isOk());
        web.perform(get(HOME)).andExpect(jsonPath("$.coverId").value(fallback)).andExpect(jsonPath("$.featuredId").isEmpty());
        save(chosen).andExpect(status().isOk());
        db.update("UPDATE artifact SET active=FALSE WHERE id=?",cover);
        web.perform(get(HOME)).andExpect(jsonPath("$.coverId").value(fallback));
        web.perform(get(DESK).session(member)).andExpect(jsonPath("$.covers.length()").value(1));
        save(chosen).andExpect(status().is(422));
        db.update("UPDATE artifact SET active=TRUE WHERE id=?",cover);
        shows.withdraw(()->"curator",featured,new Exhibitions.Expected(2L));
        web.perform(get(HOME)).andExpect(jsonPath("$.coverId").value(fallback)).andExpect(jsonPath("$.featuredId").isEmpty());
        web.perform(get("/api/museums")).andExpect(jsonPath("$[0].coverId").value(fallback));
    }

    @Test void aLaterWorkAsCoverKeepsTheOpenMuseumInBothDirectories() throws Exception {
        long moon=art("curator",1), forest=art("curator",2);
        long key=shows.create(()->"curator",new Exhibitions.Draft("月台","",List.of(
            new Exhibitions.Placement(moon,"","black"),new Exhibitions.Placement(forest,"","ivory")),null)).id();
        shows.publish(()->"curator",key,new Exhibitions.Expected(1L));
        save(profile().put("emblem","sprout").put("theme","linen").put("coverId",forest).put("featuredId",key))
            .andExpect(status().isOk());
        web.perform(get(HOME)).andExpect(jsonPath("$.published").value(true));
        web.perform(get("/api/museums")).andExpect(jsonPath("$[0].coverId").value(forest));
        web.perform(get(LOBBY).session(member)).andExpect(jsonPath("$.museums[0].coverId").value(forest));
    }

    @Test void foreignOrUnpublishedChoicesAndInvalidIdentityNeverOpenTheMuseum() throws Exception {
        long mine=art("curator",1), other=art("visitor",2);
        long draft=show("curator",mine,"未公开",false), foreign=show("visitor",other,"他人展览",true);
        for (var bad:List.of(profile().put("coverId",mine),profile().put("coverId",other),
                profile().put("featuredId",draft),profile().put("featuredId",foreign),profile().put("coverId","1"),
                profile().put("emblem","unknown"),profile().put("motto","🌱".repeat(101))))
            save(bad).andExpect(status().is(422));
        web.perform(get(HOME)).andExpect(status().isNotFound());
        save(profile().put("motto","🌱".repeat(100))).andExpect(status().isOk());
    }

    @Test void deskIsOwnerOnlyAndRecentUsesCollectionTimeNotPublicAccessionOrder() throws Exception {
        long first=art("curator",1);
        for (int i=2;i<=5;i++) art("curator",i);
        long hidden=art("curator",6), foreign=art("visitor",7);
        db.update("UPDATE artifact SET active=FALSE WHERE id=?",hidden);
        db.update("UPDATE collection_time SET collected_at='2000-01-01' WHERE username='curator' AND artifact_id<>?",first);
        show("curator",first,"旧草稿",false);
        long recent=show("curator",first,"私人草稿",false);
        show("visitor",foreign,"别人的草稿",false);
        web.perform(get(DESK)).andExpect(status().isUnauthorized());
        web.perform(get(DESK).session(login("visitor","gallery-b"))).andExpect(status().isForbidden());
        web.perform(get(DESK).session(login("operator","gallery-ops"))).andExpect(status().isForbidden());
        web.perform(get(DESK).session(member)).andExpect(jsonPath("$.recent.length()").value(4))
            .andExpect(jsonPath("$.recent[0].id").value(first)).andExpect(jsonPath("$.recent[1].title").value("合成图5"))
            .andExpect(jsonPath("$.draft.id").value(recent)).andExpect(jsonPath("$.covers").isEmpty());
        save(profile()).andExpect(status().isOk());
        web.perform(get(HOME).session(member)).andExpect(jsonPath("$.shows").isEmpty())
            .andExpect(jsonPath("$.draft").doesNotExist()).andExpect(jsonPath("$.recent").doesNotExist());
    }

    @Test void lobbyRanksReopeningsAheadOfNewerIdsAndNeverIncludesPrivateDrafts() throws Exception {
        long art=art("curator",1);
        long old=show("curator",art,"旧展",true);
        for (int i=1;i<=3;i++) show("curator",art,"新展"+i,true);
        show("curator",art,"私人草稿",false);
        db.update("UPDATE exhibition_opening SET opened_at='2000-01-01'");
        web.perform(get(LOBBY).session(member)).andExpect(jsonPath("$.shows.length()").value(3))
            .andExpect(jsonPath("$.shows[0].title").value("新展3")).andExpect(jsonPath("$.museums").isEmpty());
        shows.withdraw(()->"curator",old,new Exhibitions.Expected(2L));
        shows.publish(()->"curator",old,new Exhibitions.Expected(3L));
        web.perform(get(LOBBY)).andExpect(jsonPath("$.shows[0].id").value(old))
            .andExpect(jsonPath("$.shows[1].title").value("新展3"));
    }

    @Test void surpriseHasOnlyPublicDestinationsAndSkipsEmptyWalls() throws Exception {
        long art=art("curator",1);
        long show=show("curator",art,"候车室",false);
        save(profile().put("published",false)).andExpect(status().isOk());
        web.perform(get(DRAW).session(member)).andExpect(status().isNotFound());
        web.perform(get(LOBBY).session(member)).andExpect(jsonPath("$.shows").isEmpty())
            .andExpect(jsonPath("$.recent[0].id").value(art)).andExpect(jsonPath("$.museums").isEmpty());
        shows.publish(()->"curator",show,new Exhibitions.Expected(1L));
        web.perform(get(DRAW)).andExpect(jsonPath("$.exhibition").value(show)).andExpect(jsonPath("$.museum").isEmpty());
        db.update("UPDATE artifact SET active=FALSE WHERE id=?",art);
        web.perform(get(DRAW)).andExpect(status().isNotFound());
        web.perform(get(LOBBY).session(member)).andExpect(jsonPath("$.shows").isEmpty())
            .andExpect(jsonPath("$.recent").isEmpty()).andExpect(jsonPath("$.museums").isEmpty());
        save(profile()).andExpect(status().isOk());
        web.perform(get(DRAW)).andExpect(jsonPath("$.museum").value("curator")).andExpect(jsonPath("$.exhibition").isEmpty());
    }
}
