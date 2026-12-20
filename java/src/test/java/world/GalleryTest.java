package world;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"world.worker.enabled=false", "world.redis.port=0", "world.upload.shared=false",
    "spring.datasource.url=jdbc:mysql://127.0.0.1:13317/world_java_test?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true"})
@AutoConfigureMockMvc
class GalleryTest {
    @TempDir static Path root;
    @DynamicPropertySource static void storage(DynamicPropertyRegistry registry) {
        registry.add("world.media", () -> root.toString());
    }
    @Autowired JdbcTemplate db;
    @Autowired Intake intake;
    @Autowired MediaJobs jobs;
    @Autowired PrivateStore store;
    @Autowired Catalog catalog;
    @Autowired TransactionTemplate tx;
    @Autowired MockMvc web;
    static byte[] image;

    @BeforeAll static void fixture() throws IOException {
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1280, 600, BufferedImage.TYPE_INT_RGB), "jpeg", out);
        image = out.toByteArray();
    }

    @BeforeEach @AfterEach void resetLabOnly() { resetTestSchema(db); }

    static void resetTestSchema(JdbcTemplate db) {
        assertThat(db.queryForObject("SELECT CONCAT(DATABASE(),':',@@port,':',CURRENT_USER())", String.class))
            .isEqualTo("world_java_test:13317:world@127.0.0.1");
        for (String table : List.of("museum_identity", "collection_reflection", "exhibition_opening", "artifact_accession",
                "pilot_feedback", "museum_style", "moderation_action", "artifact_report", "curation_request", "curation_hint", "exhibition_revision", "museum", "exhibit", "exhibition",
                "media_job", "upload_attempt", "folder_entry", "collection_folder", "collection_tag", "collection_time",
                "collection_entry", "artifact", "asset", "world_member", "world_registrar")) {
            db.update("DELETE FROM world_java_test." + table);
        }
    }

    private int count(String table) { return db.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class); }
    private String key() { return db.queryForObject("SELECT object_key FROM asset", String.class); }
    private void drain() {
        for (int i=0; i<100; i++) if (!jobs.runOne()) return;
        fail("Queue failed to drain");
    }

    @Test void readCommittedSeesLastCommitWhileClaimSkipsTheLockedJob() throws Exception {
        jobs.enqueue("THUMB", UUID.randomUUID().toString());
        // Two real connections. B stays in one transaction as A claims, then commits.
        try (var a = db.getDataSource().getConnection(); var b = db.getDataSource().getConnection();
             var writer = a.createStatement(); var observer = b.createStatement()) {
            a.setAutoCommit(false);
            b.setAutoCommit(false);
            assertThat(b.getTransactionIsolation()).isEqualTo(java.sql.Connection.TRANSACTION_READ_COMMITTED);
            String read = "SELECT state FROM media_job";
            String claim = read + " FOR UPDATE SKIP LOCKED";
            try {
                assertThat(writer.executeUpdate("UPDATE media_job SET state='RUNNING', attempt_no=1")).isOne();
                try (var row = observer.executeQuery(read)) {
                    assertThat(row.next()).isTrue();
                    assertThat(row.getString(1)).isEqualTo("PENDING");
                }
                try (var locked = observer.executeQuery(claim)) { assertThat(locked.next()).isFalse(); }
                a.commit();
                for (String query : List.of(read, claim)) {
                    try (var row = observer.executeQuery(query)) {
                        assertThat(row.next()).isTrue();
                        assertThat(row.getString(1)).isEqualTo("RUNNING");
                    }
                }
            } finally {
                a.rollback();
                b.rollback();
            }
        }
    }

    @Test void simultaneousContributorsHaveOneWinnerAndIndependentNotes() throws Exception {
        var gate = new CyclicBarrier(20);
        try (var pool = Executors.newFixedThreadPool(20)) {
            var requests = new java.util.ArrayList<Future<Intake.Receipt>>();
            for (int n=0; n<20; n++) {
                String user = n%2 == 0 ? "curator" : "visitor";
                requests.add(pool.submit(() -> {
                    gate.await(10, TimeUnit.SECONDS);
                    return intake.contribute(user, UUID.randomUUID(), user, image);
                }));
            }
            var results = new java.util.ArrayList<Intake.Receipt>();
            for (var f : requests) results.add(f.get(30, TimeUnit.SECONDS));
            assertThat(results).filteredOn(r -> !r.matched()).hasSize(1);
            assertThat(results).extracting(Intake.Receipt::artifactId).containsOnly(results.getFirst().artifactId());
        }
        assertThat(count("asset")).isOne();
        assertThat(count("artifact")).isOne();
        assertThat(count("collection_entry")).isEqualTo(2);
        assertThat(count("media_job WHERE kind='THUMB'")).isOne();
        assertThat(count("media_job WHERE kind='DELETE'")).isEqualTo(19);
        long id = catalog.holdings().getFirst().id();
        catalog.edit("visitor", id, "仅 B 可见");
        intake.contribute("visitor", UUID.randomUUID(), "不覆盖署名", image);
        assertThat(catalog.collection("visitor").getFirst().note()).isEqualTo("仅 B 可见");
        assertThat(catalog.collection("curator").getFirst().note()).isEmpty();
        drain();
        for (String k : db.queryForList("SELECT object_key FROM upload_attempt WHERE state='MATCHED'", String.class)) {
            assertThat(root.resolve(k)).doesNotExist();
        }
        assertThat(store.read(key())).isEqualTo(image);
        var thumb = store.read(catalog.media(id).thumbnail());
        var decoded = ImageIO.read(new java.io.ByteArrayInputStream(thumb));
        assertThat(decoded.getWidth()).isEqualTo(640);
        assertThat(decoded.getHeight()).isEqualTo(300);
    }

    @Test void lostResponseReplaysWithoutRecreatingRemovedCollection() throws Exception {
        UUID request = UUID.randomUUID();
        var receipt = intake.contribute("curator", request, "首发", image);
        catalog.remove("curator", receipt.artifactId());
        assertThat(intake.contribute("curator", request, "首发", image)).isEqualTo(receipt);
        assertThat(count("collection_entry")).isZero();
        assertThatThrownBy(() -> intake.contribute("curator", request, "改标题", image)).isInstanceOf(Problem.class);
        assertThat(intake.contribute("visitor", request, "另一账号", image).matched()).isTrue();
        assertThat(count("upload_attempt")).isEqualTo(2);
        assertThat(catalog.holdings().getFirst().title()).isEqualTo("首发");
    }

    @Test void transactionRollsBackAfterFileWriteAndRecoveryDoesNotDeleteWinner() throws Exception {
        var failedJobs = new MediaJobs(db, tx, store) {
            @Override void enqueue(String kind, String source) { throw new IllegalStateException("injected before commit"); }
        };
        var interrupted = new Intake(db, tx, catalog, store, failedJobs);
        assertThatThrownBy(() -> interrupted.contribute("curator", UUID.randomUUID(), "中断", image))
            .hasMessage("injected before commit");
        assertThat(count("asset")).isZero();
        assertThat(count("artifact")).isZero();
        String stale = db.queryForObject("SELECT object_key FROM upload_attempt WHERE state='WRITING'", String.class);
        assertThat(store.read(stale)).isEqualTo(image);
        intake.contribute("visitor", UUID.randomUUID(), "成功", image);
        db.update("UPDATE upload_attempt SET expires_at=NOW()-INTERVAL 1 SECOND");
        jobs.reap();
        jobs.reap();
        drain();
        assertThat(root.resolve(stale)).doesNotExist();
        assertThat(count("upload_attempt WHERE state='ABANDONED'")).isOne();
        assertThat(store.read(key())).isEqualTo(image);
        jobs.enqueue("DELETE", key());
        drain();
        assertThat(jobs.status().getFirst().error()).isEqualTo("REFERENCED");
        assertThat(store.read(key())).isEqualTo(image);
    }

    @Test void staleThumbnailWorkerCannotPublishAfterReplacement() throws Exception {
        long id = intake.contribute("curator", UUID.randomUUID(), "图", image).artifactId();
        var paused = jobs.claim();
        assertThat(jobs.claim()).isNull();
        db.update("UPDATE media_job SET due_at=NOW()-INTERVAL 1 SECOND");
        var replacement = jobs.claim();
        jobs.execute(replacement);
        drain();
        jobs.execute(paused);
        drain();
        assertThat(catalog.media(id).thumbnail()).isEqualTo(replacement.output());
        assertThat(root.resolve(paused.output())).doesNotExist();
        assertThat(root.resolve(replacement.output())).exists();
    }

    @Test void reaperWinsRaceWithDelayedStoreAndReopensCleanup() throws Exception {
        var slow = new PrivateStore(root.toString()) {
            @Override void put(String key, byte[] bytes) throws IOException {
                db.update("UPDATE upload_attempt SET expires_at=NOW()-INTERVAL 1 SECOND");
                jobs.reap();
                drain();
                super.put(key, bytes);
            }
        };
        var late = new Intake(db, tx, catalog, slow, jobs);
        assertThatThrownBy(() -> late.contribute("curator", UUID.randomUUID(), "慢请求", image)).isInstanceOf(Problem.class);
        drain();
        assertThat(count("artifact")).isZero();
        String abandoned = db.queryForObject("SELECT object_key FROM upload_attempt", String.class);
        assertThat(root.resolve(abandoned)).doesNotExist();
    }

    private int child(String mode, String key) throws Exception {
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
            "-cp", System.getProperty("java.class.path"), RecoveryProbe.class.getName(), mode, key, root.toString())
            .redirectErrorStream(true).redirectOutput(Path.of("target", "recovery-" + mode + ".log").toFile()).start();
        try {
            assertThat(process.waitFor(45, TimeUnit.SECONDS)).isTrue();
            return process.exitValue();
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    @Test void freshJvmRecoversAfterForcedExitDuringCleanup() throws Exception {
        String key = UUID.randomUUID().toString();
        assertThat(child("interrupt", key)).isEqualTo(81);
        assertThat(root.resolve(key)).exists();
        assertThat(jobs.status().getFirst().state()).isEqualTo("RETRY_WAIT");
        db.update("UPDATE media_job SET due_at=NOW()-INTERVAL 1 SECOND");
        assertThat(child("recover", key)).isZero();
        assertThat(root.resolve(key)).doesNotExist();
        var result = jobs.status().getFirst();
        assertThat(result.state()).isEqualTo("SUCCEEDED");
        assertThat(result.attempts()).isEqualTo(2);
        assertThat(result.failures()).isEqualTo(1);
    }

    @Test void exhaustedCleanupMustBeExplicitlyReplayed() throws Exception {
        var blocked = new PrivateStore(root.toString()) {
            @Override void delete(String key) throws IOException { throw new IOException("injected storage outage"); }
        };
        var failed = new MediaJobs(db, tx, blocked);
        String orphan = UUID.randomUUID().toString();
        store.put(orphan, image);
        jobs.enqueue("DELETE", orphan);
        for (int i=0; i<3; i++) {
            assertThat(failed.runOne()).isTrue();
            db.update("UPDATE media_job SET due_at=NOW()-INTERVAL 1 SECOND");
        }
        assertThat(jobs.runOne()).isFalse();
        var status = jobs.status().getFirst();
        assertThat(status.state()).isEqualTo("MANUAL");
        assertThat(status.failures()).isEqualTo(3);
        assertThat(root.resolve(orphan)).exists();
        jobs.retry(status.id());
        drain();
        assertThat(root.resolve(orphan)).doesNotExist();
        assertThat(jobs.status().getFirst().state()).isEqualTo("SUCCEEDED");
    }

    private MockHttpSession login(String username, String password) throws Exception {
        return (MockHttpSession)web.perform(post("/api/login").header("X-World-Client", "java-mvp")
                .contentType("application/json").content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
            .andExpect(status().isOk()).andReturn().getRequest().getSession();
    }

    private String draft(long id) {
        return """
            {"title":"夜间列车","intro":"请在这里等一会儿。","items":[{"artifactId":%d,"caption":"月升","frame":"ivory"}]}
            """.formatted(id);
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder visibility(
            String path, String action, MockHttpSession user, int version) {
        return post(path+"/"+action).session(user).header("X-World-Client","java-mvp")
            .contentType("application/json").content("{\"expectedVersion\":"+version+"}");
    }

    private String createShow(MockHttpSession owner, long id) throws Exception {
        var result = web.perform(post("/api/exhibitions").session(owner).header("X-World-Client", "java-mvp")
                .contentType("application/json").content(draft(id))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        return "/api/exhibitions/" + new com.fasterxml.jackson.databind.ObjectMapper().readTree(result).get("id").asLong();
    }

    @Test void museumOnlyListsPublicExhibitionsAndOpeningTheDoorIsIndependent() throws Exception {
        var owner = login("curator", "gallery-a");
        var other = login("visitor", "gallery-b");
        var admin = login("operator", "gallery-ops");
        long art = intake.contribute("curator", UUID.randomUUID(), "原图", image).artifactId();
        catalog.edit("curator", art, "NOT_FOR_DISPLAY");
        String show = createShow(owner, art);
        String path = "/api/museums/curator";
        String settings = "{\"name\":\"月台\",\"intro\":\"末班车\",\"published\":true}";
        web.perform(get(path)).andExpect(status().isNotFound());
        web.perform(get(path).session(owner)).andExpect(jsonPath("$.published").value(false))
            .andExpect(jsonPath("$.theme").value("linen")).andExpect(jsonPath("$.shows").isEmpty());
        String themed=settings.replace("true}", "true,\"theme\":\"pine\"}");
        web.perform(put("/api/museums/me").session(owner).header("X-World-Client","java-mvp")
            .contentType("application/json").content(themed.replace("pine","unknown"))).andExpect(status().isUnprocessableEntity());
        web.perform(get(path).session(other)).andExpect(status().isNotFound());
        web.perform(put("/api/museums/me").session(owner).header("X-World-Client","java-mvp")
            .contentType("application/json").content(themed)).andExpect(status().isOk());
        web.perform(get("/api/museums/operator").session(admin)).andExpect(status().isNotFound());
        web.perform(put("/api/museums/me").session(admin).header("X-World-Client","java-mvp")
            .contentType("application/json").content(settings)).andExpect(status().isForbidden());
        web.perform(put("/api/museums/me").session(owner).header("X-World-Client","java-mvp")
            .contentType("application/json").content(settings.replace("true", "\"true\""))).andExpect(status().isUnprocessableEntity());
        web.perform(put("/api/museums/me").session(owner).header("X-World-Client","java-mvp")
            .contentType("application/json").content(settings)).andExpect(status().isOk());
        // A client saving an older profile without a theme must not reset the resident's chosen theme.
        web.perform(get(path).session(other)).andExpect(jsonPath("$.theme").value("pine")).andExpect(jsonPath("$.shows").isEmpty());
        web.perform(get("/api/museums")).andExpect(jsonPath("$[0].theme").value("pine"))
            .andExpect(jsonPath("$[0].count").value(0)).andExpect(jsonPath("$[0].coverId").isEmpty());
        web.perform(visibility(show,"publish",owner,1)).andExpect(status().isOk());
        web.perform(get(path)).andExpect(jsonPath("$.shows[0].coverId").value(art))
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("NOT_FOR_DISPLAY"))));
        web.perform(get(show)).andExpect(jsonPath("$.items[0].width").value(1280)).andExpect(jsonPath("$.items[0].height").value(600));
        db.update("UPDATE artifact SET active=FALSE WHERE id=?", art);
        web.perform(get(path)).andExpect(jsonPath("$.shows[0].count").value(0));
        web.perform(get("/api/museums")).andExpect(jsonPath("$[0].coverId").isEmpty());
        web.perform(put("/api/museums/me").session(owner).header("X-World-Client","java-mvp")
            .contentType("application/json").content(settings.replace("true", "false"))).andExpect(status().isOk());
        web.perform(get(path).session(other)).andExpect(status().isNotFound());
        web.perform(get(show)).andExpect(status().isOk());
    }

    @Test void privateStudyDisabledByDefaultEvenForOperators() throws Exception {
        var admin = login("operator", "gallery-ops");
        for (String path : List.of("/study/pieces", "/study/1/original", "/study/1/thumbnail")) {
            web.perform(get(path).session(admin)).andExpect(status().isNotFound());
        }
        web.perform(get("/study/status").session(admin)).andExpect(jsonPath("$.available").value(false));
        web.perform(post("/study/unlock").session(admin).contentType("application/json").content("{}"))
            .andExpect(status().isForbidden());
    }

    @Test void privateWallRequiresOwnerAndExplicitPublication() throws Exception {
        var owner = login("curator", "gallery-a");
        var other = login("visitor", "gallery-b");
        long art = intake.contribute("curator", UUID.randomUUID(), "原图", image).artifactId();
        catalog.edit("curator", art, "NOT_FOR_DISPLAY");
        String path = createShow(owner, art);
        web.perform(get("/api/exhibitions")).andExpect(content().json("[]"));
        web.perform(get("/api/exhibitions").session(other)).andExpect(content().json("[]"));
        web.perform(get(path)).andExpect(status().isNotFound());
        web.perform(get(path).session(other)).andExpect(status().isNotFound());
        web.perform(get(path).session(owner)).andExpect(jsonPath("$.published").value(false))
            .andExpect(jsonPath("$.items[0].caption").value("月升"));
        for (String command : List.of("publish", "withdraw")) {
            web.perform(post(path+"/"+command).session(other).header("X-World-Client","java-mvp")).andExpect(status().isNotFound());
        }
        web.perform(put(path).session(other).header("X-World-Client","java-mvp").contentType("application/json").content(draft(art)))
            .andExpect(status().isNotFound());
        web.perform(post(path+"/publish").header("X-World-Client","java-mvp")).andExpect(status().isUnauthorized());
        web.perform(visibility(path,"publish",owner,1)).andExpect(status().isOk());
        web.perform(get(path)).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].artifactId").value(art))
            .andExpect(jsonPath("$.items[0].note").doesNotExist())
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("NOT_FOR_DISPLAY"))));
        web.perform(put(path).session(owner).header("X-World-Client","java-mvp").contentType("application/json").content(draft(art)))
            .andExpect(status().isConflict());
        web.perform(post("/api/collection/"+art).session(other).header("X-World-Client","java-mvp")).andExpect(status().isOk());
        web.perform(visibility(path,"withdraw",owner,2)).andExpect(status().isOk());
        web.perform(get(path).session(other)).andExpect(status().isNotFound());
        assertThat(catalog.collection("visitor").getFirst().note()).isEmpty();
        assertThat(catalog.collection("curator").getFirst().note()).isEqualTo("NOT_FOR_DISPLAY");
    }

    @Test void publishingRechecksAllPiecesAndSuspensionHidesThePlaqueAndCover() throws Exception {
        var owner = login("curator", "gallery-a");
        long art = intake.contribute("curator", UUID.randomUUID(), "上弦月", image).artifactId();
        String path = createShow(owner, art);
        db.update("UPDATE artifact SET active=FALSE WHERE id=?", art);
        web.perform(visibility(path,"publish",owner,1)).andExpect(status().isConflict());
        web.perform(get(path)).andExpect(status().isNotFound());
        db.update("UPDATE artifact SET active=TRUE WHERE id=?", art);
        web.perform(visibility(path,"publish",owner,1)).andExpect(status().isOk());
        db.update("UPDATE artifact SET active=FALSE WHERE id=?", art);
        web.perform(get(path)).andExpect(jsonPath("$.items").isEmpty());
        web.perform(get("/api/exhibitions")).andExpect(jsonPath("$[0].count").value(0)).andExpect(jsonPath("$[0].coverId").isEmpty());
        db.update("UPDATE artifact SET active=TRUE WHERE id=?", art);
        web.perform(get(path)).andExpect(jsonPath("$.items[0].frame").value("ivory"));
        catalog.collect("visitor", art);
        String other = createShow(login("visitor", "gallery-b"), art);
        catalog.remove("curator", art);
        catalog.collect("curator", art);
        web.perform(get(path)).andExpect(jsonPath("$.items").isEmpty());
        web.perform(get(other).session(login("visitor", "gallery-b"))).andExpect(jsonPath("$.items[0].artifactId").value(art));
        assertThat(count("exhibit")).isOne();
        assertThat(count("artifact")).isOne();
    }

    @Test void draftReplacementIsAtomicAndOrderingIsIndependentOfArtifactId() throws Exception {
        var owner = login("curator", "gallery-a");
        long first = intake.contribute("curator", UUID.randomUUID(), "甲", image).artifactId();
        var secondImage = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(12, 8, BufferedImage.TYPE_INT_RGB), "png", secondImage);
        long second = intake.contribute("visitor", UUID.randomUUID(), "乙", secondImage.toByteArray()).artifactId();
        String path = createShow(owner, first);
        String ordered = """
            {"expectedVersion":1,"title":"月台","intro":"二号线","items":[{"artifactId":%d,"caption":"夜","frame":"black"},
            {"artifactId":%d,"caption":"昼","frame":"walnut"}]}
            """.formatted(second, first);
        web.perform(put(path).session(owner).header("X-World-Client","java-mvp").contentType("application/json").content(ordered))
            .andExpect(status().isConflict());
        web.perform(get(path).session(owner)).andExpect(jsonPath("$.title").value("夜间列车"))
            .andExpect(jsonPath("$.items[0].caption").value("月升"));
        catalog.collect("curator", second);
        for (String invalid : List.of(ordered.replace("black", "blue"), ordered.replace(":"+second+",", ":"+first+","),
                "{\"expectedVersion\":1,\"title\":\"空展\",\"intro\":\"\",\"items\":[]}")) {
            web.perform(put(path).session(owner).header("X-World-Client","java-mvp").contentType("application/json").content(invalid))
                .andExpect(status().isUnprocessableEntity());
        }
        web.perform(put(path).session(owner).header("X-World-Client","java-mvp").contentType("application/json").content(ordered))
            .andExpect(status().isOk());
        web.perform(get(path).session(owner)).andExpect(jsonPath("$.items[0].artifactId").value(second))
            .andExpect(jsonPath("$.items[1].artifactId").value(first)).andExpect(jsonPath("$.items[1].caption").value("昼"));
        web.perform(get("/api/exhibitions").session(owner)).andExpect(jsonPath("$[0].coverId").value(second));
        db.update("UPDATE artifact SET active=FALSE WHERE id=?", second);
        web.perform(get("/api/exhibitions").session(owner)).andExpect(jsonPath("$[0].coverId").value(first));
        web.perform(visibility(path,"publish",owner,2)).andExpect(status().isConflict());
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder reportPost(
            MockHttpSession session,String path,String body) {
        return post(path).session(session).header("X-World-Client","java-mvp").contentType("application/json").content(body);
    }

    @Test void reportsArePrivateAndOnlyAnExplicitDecisionChangesVisibility() throws Exception {
        var owner=login("curator","gallery-a");
        var visitor=login("visitor","gallery-b");
        var staff=login("operator","gallery-ops");
        long id=intake.contribute("curator",UUID.randomUUID(),"Window",image).artifactId();
        drain();
        catalog.edit("curator",id,"PRIVATE_NOTE");
        String show=createShow(owner,id);
        web.perform(visibility(show,"publish",owner,1)).andExpect(status().isOk());
        String body="{\"artifactId\":"+id+",\"category\":\"PRIVACY\",\"detail\":\"private concern\"}";
        web.perform(get("/api/reports")).andExpect(status().isUnauthorized());
        web.perform(reportPost(staff,"/api/reports",body)).andExpect(status().isForbidden());
        web.perform(get("/api/admin/reports").session(owner)).andExpect(status().isForbidden());
        web.perform(get("/api/admin/actions").session(visitor)).andExpect(status().isForbidden());
        web.perform(reportPost(visitor,"/api/reports",body.replace("PRIVACY","INVALID"))).andExpect(status().is(422));
        web.perform(reportPost(visitor,"/api/reports",body.replace("private concern","x".repeat(501)))).andExpect(status().is(422));
        web.perform(reportPost(visitor,"/api/reports",body)).andExpect(status().isOk());
        web.perform(reportPost(visitor,"/api/reports",body)).andExpect(status().isConflict());
        web.perform(get("/api/reports?reporter=visitor").session(owner)).andExpect(content().json("[]"));
        web.perform(get("/api/admin/reports").session(staff)).andExpect(jsonPath("$[0].detail").value("private concern"))
            .andExpect(jsonPath("$[0].reporter").doesNotExist()).andExpect(jsonPath("$[0].note").doesNotExist());
        String path="/api/admin/reports/"+db.queryForObject("SELECT id FROM artifact_report",Long.class)+"/decision";
        String decision="{\"outcome\":\"SUSPENDED\",\"reason\":\"checked\"}";
        web.perform(reportPost(owner,path,decision)).andExpect(status().isForbidden());
        web.perform(reportPost(staff,path,decision.replace("checked","  "))).andExpect(status().is(422));
        web.perform(reportPost(staff,path,decision.replace("SUSPENDED","RESTORED"))).andExpect(status().is(422));
        web.perform(get(show)).andExpect(jsonPath("$.items.length()").value(1));
        assertThat(count("moderation_action")).isZero();
        web.perform(reportPost(staff,path,decision)).andExpect(status().isOk());
        web.perform(reportPost(staff,path,decision)).andExpect(status().isConflict());
        web.perform(reportPost(owner,"/api/reports",body)).andExpect(status().isNotFound());
        web.perform(get("/api/reports").session(visitor)).andExpect(jsonPath("$[0].reason").value("checked"))
            .andExpect(jsonPath("$[0].title").doesNotExist());
        web.perform(get(show)).andExpect(jsonPath("$.items.length()").value(0));
        web.perform(get("/api/holdings")).andExpect(content().json("[]"));
        for (var variant : List.of("original","thumbnail","download"))
            web.perform(get("/media/"+id+"/"+variant)).andExpect(status().isNotFound());
        web.perform(post("/api/admin/holdings/"+id+"/restore").session(staff).header("X-World-Client","java-mvp")).andExpect(status().isOk());
        web.perform(get("/api/admin/actions").session(staff)).andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[0].outcome").value("RESTORED")).andExpect(jsonPath("$[1].reviewer").value("operator"));
        web.perform(get("/api/reports").session(visitor)).andExpect(jsonPath("$[0].outcome").value("SUSPENDED"));
        web.perform(get(show)).andExpect(jsonPath("$.items.length()").value(1));
        assertThat(catalog.collection("curator").getFirst().note()).isEqualTo("PRIVATE_NOTE");
    }

    @Test void parallelReportsAndReviewsHaveOneWinnerAndOtherMembersKeepTheirOwnCases() throws Exception {
        var a=login("curator","gallery-a");
        var b=login("visitor","gallery-b");
        var staff=login("operator","gallery-ops");
        long id=intake.contribute("curator",UUID.randomUUID(),"Window",image).artifactId();
        String body="{\"artifactId\":"+id+",\"category\":\"OTHER\"}";
        try (var pool=Executors.newFixedThreadPool(2)) {
            Callable<Integer> file=()->web.perform(reportPost(b,"/api/reports",body)).andReturn().getResponse().getStatus();
            var first=pool.submit(file);var second=pool.submit(file);
            assertThat(List.of(first.get(10,TimeUnit.SECONDS),second.get(10,TimeUnit.SECONDS))).containsExactlyInAnyOrder(200,409);
            String path="/api/admin/reports/"+db.queryForObject("SELECT id FROM artifact_report",Long.class)+"/decision";
            web.perform(reportPost(a,"/api/reports",body)).andExpect(status().isOk());
            String other="/api/admin/reports/"+db.queryForObject("SELECT MAX(id) FROM artifact_report",Long.class)+"/decision";
            String review="{\"outcome\":\"SUSPENDED\",\"reason\":\"first\"}";
            Callable<Integer> decide=()->web.perform(reportPost(staff,path,review)).andReturn().getResponse().getStatus();
            var one=pool.submit(decide);var two=pool.submit(decide);
            assertThat(List.of(one.get(10,TimeUnit.SECONDS),two.get(10,TimeUnit.SECONDS))).containsExactlyInAnyOrder(200,409);
            assertThat(count("moderation_action")).isOne();
            web.perform(reportPost(staff,other,review)).andExpect(status().isConflict());
            web.perform(reportPost(staff,other,review.replace("SUSPENDED","ALREADY_SUSPENDED").replace("first","second")))
                .andExpect(status().isOk());
            web.perform(get("/api/reports").session(a)).andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].reason").value("second"));
            web.perform(get("/api/reports").session(b)).andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].reason").value("first"));
        }
    }

    @Test void warmRedisPreviewStillRequiresLiveVisibility() throws Exception {
        long id = intake.contribute("curator", UUID.randomUUID(), "缩略图", image).artifactId();
        drain();
        int port = PreviewCacheTest.port();
        var server = PreviewCacheTest.server(port);
        server.start();
        try (var redis = World.redis(port)) {
            var api = new GalleryApi(catalog, intake, store, jobs, new Thumbnails(store, redis), new UploadQuota(null, 30, 60000));
            byte[] bytes = api.media(id, "thumbnail").getBody();
            // Remove the test thumbnail so that only Redis can supply it.
            store.delete(catalog.media(id).thumbnail());
            assertThat(api.media(id, "thumbnail").getBody()).isEqualTo(bytes);
            var admin = login("operator","gallery-ops");
            web.perform(post("/api/admin/holdings/"+id+"/suspend").session(admin).header("X-World-Client","java-mvp"))
                .andExpect(status().isOk());
            assertThatThrownBy(() -> api.media(id, "thumbnail")).isInstanceOf(Problem.class)
                .extracting(e -> ((Problem)e).status).isEqualTo(404);
            web.perform(post("/api/admin/holdings/"+id+"/restore").session(admin).header("X-World-Client","java-mvp"))
                .andExpect(status().isOk());
            assertThat(api.media(id, "thumbnail").getBody()).isEqualTo(bytes);
        } finally { server.stop(); }
    }

    @Test void publicVisibilityIsCheckedAgainAfterSuspension() throws Exception {
        var user = login("curator", "gallery-a");
        var admin = login("operator", "gallery-ops");
        UUID key = UUID.randomUUID();
        long id = intake.contribute("curator", key, "原图", image).artifactId();
        drain();
        web.perform(get("/api/collection")).andExpect(status().isUnauthorized());
        web.perform(get("/api/admin/jobs").session(user)).andExpect(status().isForbidden());
        web.perform(delete("/api/collection/" + id).session(user)).andExpect(status().isForbidden());
        web.perform(get("/media/" + id + "/download")).andExpect(status().isOk()).andExpect(content().bytes(image));
        web.perform(post("/api/admin/holdings/"+id+"/suspend").session(admin).header("X-World-Client","java-mvp"))
            .andExpect(status().isOk());
        for (var variant : List.of("original","thumbnail","download")) {
            web.perform(get("/media/"+id+"/"+variant).session(admin)).andExpect(status().isNotFound());
        }
        web.perform(get("/api/collection").session(user)).andExpect(content().json("[]"));
        assertThat(catalog.holdings()).isEmpty();
        assertThatThrownBy(() -> intake.contribute("curator", key, "原图", image)).isInstanceOf(Problem.class);
        assertThatThrownBy(() -> intake.contribute("visitor", UUID.randomUUID(), "重传", image)).isInstanceOf(Problem.class);
        drain();
        assertThat(count("collection_entry")).isOne();
        assertThat(count("asset")).isOne();
        assertThat(store.read(key())).isEqualTo(image);
    }

    private void archive(Path media, Path target) throws Exception {
        try (var connection = db.getDataSource().getConnection()) {
            WorldArchive.backup(connection,media,target);
        }
    }

    @Test void capacityRefusalLeavesNoAttemptAndSameRequestCanBeRetried(@TempDir Path dir) throws Exception {
        var small = new PrivateStore(dir.toString(),new MediaCapacity(image.length-1,1));
        var limited = new Intake(db,tx,catalog,small,jobs);
        var request=UUID.randomUUID();
        assertThatThrownBy(()->limited.contribute("visitor",request,"空间不足",image)).isInstanceOfSatisfying(Problem.class,
            p -> { assertThat(p.status).isEqualTo(507); assertThat(p.code).isEqualTo("MEDIA_CAPACITY"); });
        assertThat(count("upload_attempt")).isZero();
        assertThat(count("asset")).isZero();
        assertThat(dir).isEmptyDirectory();
        assertThat(intake.contribute("visitor",request,"空间不足",image).matched()).isFalse();
    }

    @Test void mirrorChecksContentsAndNeverOverwritesAPreviousCopy(@TempDir Path dir) throws Exception {
        var dest=Files.createDirectory(dir.resolve("mirror"));
        var source=dir.resolve("copy.mwworld");
        archive(root,source);
        PilotBackup.verifiedCopy(source,dest);
        assertThat(Files.mismatch(source,dest.resolve(source.getFileName()))).isEqualTo(-1);
        assertThatThrownBy(()->PilotBackup.verifiedCopy(source,dest)).isInstanceOf(java.nio.file.FileAlreadyExistsException.class);
        var bad=Files.write(dir.resolve("bad.mwworld"),new byte[90]);
        assertThatThrownBy(()->PilotBackup.verifiedCopy(bad,dest)).isInstanceOf(IOException.class);
        try (var copies=Files.list(dest)) { assertThat(copies.toList()).containsExactly(dest.resolve("copy.mwworld")); }
    }

    @Test void archiveRefusesMissingMismatchedAndIncompleteMedia(@TempDir Path dir) throws Exception {
        long id = intake.contribute("visitor",UUID.randomUUID(),"备份",image).artifactId();
        drain();
        Path target = dir.resolve("pair.mwworld");
        var empty = Files.createDirectory(dir.resolve("empty"));
        assertThatThrownBy(() -> archive(empty,target)).isInstanceOf(IOException.class).hasMessageContaining("Missing");
        var wrong = Files.createDirectory(dir.resolve("wrong"));
        Files.write(wrong.resolve(key()),Pictures.thumbnail(image));
        assertThatThrownBy(() -> archive(wrong,target)).isInstanceOf(IOException.class).hasMessageContaining("does not match");
        var incomplete = Files.createDirectory(dir.resolve("incomplete"));
        Files.write(incomplete.resolve(key()),image);
        assertThat(catalog.media(id).thumbnail()).isNotNull();
        assertThatThrownBy(() -> archive(incomplete,target)).isInstanceOf(IOException.class).hasMessageContaining("Missing");
        assertThat(target).doesNotExist();
        try (var files = Files.list(dir)) { assertThat(files.filter(Files::isRegularFile)).isEmpty(); }
    }

    @Test void archiveRejectsDifferentSchemaEvenWithValidChecksum(@TempDir Path dir) throws Exception {
        var body = new ByteArrayOutputStream();
        try (var out = new java.io.DataOutputStream(body)) {
            out.writeUTF("Meme World / server / 1");
            out.writeUTF("0".repeat(64));
            out.write(java.security.MessageDigest.getInstance("SHA-256").digest(body.toByteArray()));
        }
        Path archive = Files.write(dir.resolve("different-schema.mwworld"), body.toByteArray());
        assertThatThrownBy(() -> WorldArchive.check(archive)).isInstanceOf(IOException.class).hasMessageContaining("schema version");
    }

    @Test void archiveRejectsUnfinishedWorkAndNeverReplacesFiles(@TempDir Path dir) throws Exception {
        intake.contribute("visitor",UUID.randomUUID(),"快照",image);
        Path target = dir.resolve("pair.mwworld");
        var lease = jobs.claim();
        assertThatThrownBy(() -> archive(root,target)).isInstanceOf(IOException.class).hasMessageContaining("Unfinished");
        jobs.execute(lease);
        db.update("UPDATE upload_attempt SET state='WRITING'");
        assertThatThrownBy(() -> archive(root,target)).isInstanceOf(IOException.class).hasMessageContaining("Unfinished");
        assertThat(target).doesNotExist();
        db.update("UPDATE upload_attempt SET state='PUBLISHED'");
        archive(root,target);
        byte[] original = Files.readAllBytes(target);
        assertThatThrownBy(() -> archive(root,target)).isInstanceOf(IOException.class);
        assertThat(Files.readAllBytes(target)).isEqualTo(original);
        var truncated = Files.write(dir.resolve("cut.mwworld"),java.util.Arrays.copyOf(original,original.length-1));
        assertThatThrownBy(() -> WorldArchive.check(truncated)).isInstanceOf(IOException.class);
        try (var connection = db.getDataSource().getConnection()) {
            assertThatThrownBy(() -> WorldArchive.restore(connection,dir.resolve("unused"),target))
                .isInstanceOf(IOException.class).hasMessageContaining("unused database");
        }
        assertThat(dir.resolve("unused")).doesNotExist();
        assertThat(count("artifact")).isOne();
    }

    @Test void explicitConsentAndRealImageRequired() throws Exception {
        var user = login("visitor", "gallery-b");
        for (String destination : List.of("private", "public")) {
            var bytes = destination.equals("public") ? new byte[]{0,1,2} : image;
            web.perform(multipart("/api/contributions").file(new MockMultipartFile("image", "fake.jpg", "image/jpeg", bytes))
                    .param("title","拒绝").param("destination",destination).param("requestId",UUID.randomUUID().toString())
                    .session(user).header("X-World-Client","java-mvp"))
                .andExpect(status().isUnprocessableEntity());
        }
        assertThat(count("upload_attempt")).isZero();
    }
}
