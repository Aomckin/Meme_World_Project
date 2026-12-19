package world;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.*;

/** Full loopback HTTP path. No shared Redis, media or user content. Run sequentially with GalleryTest. */
class BackendLabTest {
    @TempDir Path root;
    private URI base;

    @Test void sharedQuotaAtHttpBoundaryAndQueryPlan() throws Exception {
        int port = PreviewCacheTest.port();
        var redis = PreviewCacheTest.server(port);
        redis.start();
        try (var context = SpringApplication.run(World.class,
                "--server.address=127.0.0.1", "--server.port=0", "--world.worker.enabled=false", "--world.media=" + root,
                "--world.redis.port=" + port, "--world.upload.shared=true", "--world.upload.limit=6", "--world.upload.window-ms=60000",
                "--spring.main.banner-mode=off", "--logging.level.root=WARN",
                "--spring.datasource.url=jdbc:mysql://127.0.0.1:13317/world_java_test?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true");
             var a = client(); var b = client()) {
            var db = context.getBean(JdbcTemplate.class);
            base = URI.create("http://127.0.0.1:" + context.getEnvironment().getRequiredProperty("local.server.port"));
            GalleryTest.resetTestSchema(db);
            try {
                login(a, "curator", "gallery-a");
                login(b, "visitor", "gallery-b");
                var out = new ByteArrayOutputStream();
                ImageIO.write(new BufferedImage(160, 90, BufferedImage.TYPE_INT_RGB), "png", out);
                var image = out.toByteArray();
                var gate = new CyclicBarrier(24);
                try (var pool = Executors.newFixedThreadPool(24)) {
                    var calls = new ArrayList<Future<HttpResponse<String>>>();
                    for (int i = 0; i < 24; i++) {
                        var request = contribution(image);
                        calls.add(pool.submit(() -> {
                            gate.await(10, TimeUnit.SECONDS);
                            return a.send(request, HttpResponse.BodyHandlers.ofString());
                        }));
                    }
                    int success = 0;
                    for (var call : calls) {
                        var response = call.get(20, TimeUnit.SECONDS);
                        if (response.statusCode() == 200) { success++; continue; }
                        assertThat(response.statusCode()).as(response.body()).isEqualTo(429);
                        assertThat(response.headers().firstValueAsLong("Retry-After").orElseThrow()).isBetween(1L, 60L);
                    }
                    assertThat(success).isEqualTo(6);
                }
                assertThat(db.queryForObject("SELECT COUNT(*) FROM upload_attempt", Integer.class)).isEqualTo(6);
                assertThat(a.send(contribution(image), HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(429);
                assertThat(b.send(contribution(image), HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
                assertThat(db.queryForObject("SELECT COUNT(*) FROM upload_attempt", Integer.class)).isEqualTo(7);
                assertThat(db.queryForObject("SELECT COUNT(*) FROM collection_entry", Integer.class)).isEqualTo(2);
                long id = db.queryForObject("SELECT id FROM artifact", Long.class);
                var jobs = context.getBean(MediaJobs.class);
                for (int i = 0; i < 7; i++) assertThat(jobs.runOne()).isTrue();
                var request = HttpRequest.newBuilder(base.resolve("/media/" + id + "/thumbnail"))
                        .timeout(Duration.ofSeconds(5)).GET().build();
                var sample = a.send(request, HttpResponse.BodyHandlers.ofByteArray());
                assertThat(sample.statusCode()).isEqualTo(200);
                assertThat(context.getBean(redis.clients.jedis.JedisPooled.class).exists("world:preview:" +
                        context.getBean(Catalog.class).media(id).thumbnail())).isTrue();
                System.out.println("PASS HTTP quota: 24 attempts, 6 admitted, 18 HTTP 429, 1 asset, 2 independent accounts");
                if (Boolean.getBoolean("world.measure")) measure(a, request, sample.body());
                explain(db);
            } finally { GalleryTest.resetTestSchema(db); }
        } finally { redis.stop(); }
    }

    private HttpClient client() {
        return HttpClient.newBuilder().cookieHandler(new CookieManager()).version(HttpClient.Version.HTTP_1_1)
            .proxy(HttpClient.Builder.NO_PROXY).connectTimeout(Duration.ofSeconds(5)).build();
    }

    private void login(HttpClient client, String user, String password) throws Exception {
        var request = HttpRequest.newBuilder(base.resolve("/api/login")).header("X-World-Client", "java-mvp")
            .header("Content-Type", "application/json").timeout(Duration.ofSeconds(5))
            .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"" + user + "\",\"password\":\"" + password + "\"}")).build();
        assertThat(client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
    }

    private HttpRequest contribution(byte[] image) {
        String field = "--worldlab\r\nContent-Disposition: form-data; name=\"";
        String prefix = field + "title\"\r\n\r\nfixture\r\n" + field + "requestId\"\r\n\r\n" + UUID.randomUUID() + "\r\n"
                + field + "destination\"\r\n\r\npublic\r\n" + field + "image\"; filename=\"test.png\"\r\nContent-Type: image/png\r\n\r\n";
        return HttpRequest.newBuilder(base.resolve("/api/contributions")).header("X-World-Client", "java-mvp")
            .header("Content-Type", "multipart/form-data; boundary=worldlab").timeout(Duration.ofSeconds(15))
            .POST(HttpRequest.BodyPublishers.ofByteArrays(List.of(prefix.getBytes(StandardCharsets.US_ASCII), image,
                    "\r\n--worldlab--\r\n".getBytes(StandardCharsets.US_ASCII)))).build();
    }

    private void explain(JdbcTemplate db) throws Exception {
        // Same predicate as the expired-upload reaper. Populate many published rows and a small active tail.
        db.update("""
            INSERT INTO upload_attempt(username,request_id,object_key,sha256,title,state,expires_at)
            WITH RECURSIVE n(i) AS (SELECT 0 UNION ALL SELECT i+1 FROM n WHERE i<511)
            SELECT CONCAT('lab-',i), UUID(), UUID(), REPEAT('a',64), 'fixture',
                IF(i<8,'WRITING','PUBLISHED'), CURRENT_TIMESTAMP(6)-INTERVAL 1 MINUTE FROM n
            """);
        String predicate = " WHERE state='WRITING' AND expires_at<=CURRENT_TIMESTAMP(6) ORDER BY expires_at LIMIT 32";
        String select = "SELECT object_key FROM upload_attempt";
        assertThat(db.queryForList(select + predicate)).hasSize(8);
        var plan = db.queryForMap("EXPLAIN " + select + predicate);
        assertThat(plan.get("key")).isEqualTo("attempt_expiry");
        String indexed = db.queryForObject("EXPLAIN ANALYZE " + select + predicate, String.class);
        String scan = db.queryForObject("EXPLAIN ANALYZE " + select + " IGNORE INDEX (attempt_expiry)" + predicate, String.class);
        Files.writeString(Path.of("target/expiry-plans.txt"), indexed + "\n" + scan);
        System.out.printf("PASS SQL: %s, key=%s, rows=%s; full plans in target/expiry-plans.txt%n",
                plan.get("type"), plan.get("key"), plan.get("rows"));
    }

    private void measure(HttpClient client, HttpRequest request, byte[] expected) throws Exception {
        var csv = new StringBuilder("round,request,elapsed_us\n");
        try (var pool = Executors.newFixedThreadPool(8)) {
            for (int round = 0; round <= 3; round++) {
                int count = round == 0 ? 40 : 200;
                var calls = new ArrayList<Future<Long>>();
                long start = System.nanoTime();
                for (int i = 0; i < count; i++) calls.add(pool.submit(() -> {
                    long begin = System.nanoTime();
                    var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
                    long elapsed = System.nanoTime() - begin;
                    assertThat(response.statusCode()).isEqualTo(200);
                    assertThat(response.body()).isEqualTo(expected);
                    return elapsed / 1000;
                }));
                var times = new ArrayList<Long>();
                for (var call : calls) times.add(call.get(20, TimeUnit.SECONDS));
                long wall = System.nanoTime() - start;
                if (round == 0) continue;
                for (int i = 0; i < count; i++) csv.append(round).append(',').append(i).append(',').append(times.get(i)).append('\n');
                Collections.sort(times);
                System.out.printf(Locale.ROOT, "LAB hot-preview round=%d bytes=%d workers=8 n=%d errors=0 p50=%dus p95=%dus req/s=%.1f%n",
                        round, expected.length, count, times.get(99), times.get(189), count * 1e9 / wall);
            }
        }
        Files.writeString(Path.of("target/preview-samples.csv"), csv);
    }
}
