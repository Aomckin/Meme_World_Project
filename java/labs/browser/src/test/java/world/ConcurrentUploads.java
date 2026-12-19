package world;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

/** Only the JDK HTTP client runs on worker threads; Playwright stays on the test thread. */
final class ConcurrentUploads {
    private static final int COUNT = 20;

    static long submit(String curatorCookie, String visitorCookie, byte[] forest) throws Exception {
        var gate = new CyclicBarrier(COUNT);
        List<Future<HttpResponse<String>>> results = new ArrayList<>();
        try (var client = HttpClient.newBuilder().proxy(ProxySelector.of(null))
                     .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(5)).build();
             var pool = Executors.newFixedThreadPool(COUNT)) {
            for (int i = 0; i < COUNT; i++) {
                var request = upload(i % 2 == 0 ? curatorCookie : visitorCookie, forest);
                results.add(pool.submit(() -> {
                    gate.await(12, TimeUnit.SECONDS);
                    return client.send(request, HttpResponse.BodyHandlers.ofString(UTF_8));
                }));
            }
            long id = 0;
            int created = 0;
            for (var future : results) {
                var response = future.get();
                assertEquals(200, response.statusCode(), response::body);
                JsonObject receipt = JsonParser.parseString(response.body()).getAsJsonObject();
                long current = receipt.get("artifactId").getAsLong();
                assertTrue(current > 0);
                if (id == 0) id = current;
                assertEquals(id, current, "同图并发产生多个作品号");
                assertTrue(receipt.getAsJsonPrimitive("matched").isBoolean());
                if (!receipt.get("matched").getAsBoolean()) created++;
            }
            assertEquals(1, created, "20 次并发贡献应为 1 次新建，19 次复用");
            return id;
        }
    }

    private static HttpRequest upload(String cookie, byte[] image) {
        String boundary = UUID.randomUUID().toString();
        String prefix = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"requestId\"\r\n\r\n" + UUID.randomUUID()
                + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"title\"\r\n\r\n松林落日"
                + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"destination\"\r\n\r\npublic"
                + "\r\n--" + boundary + "\r\nContent-Disposition: form-data; name=\"image\"; filename=\"forest.png\""
                + "\r\nContent-Type: image/png\r\n\r\n";
        return HttpRequest.newBuilder(URI.create(BrowserAcceptanceTest.ORIGIN + "/api/contributions"))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .header("X-World-Client", "java-mvp").header("Cookie", cookie)
                .POST(BodyPublishers.concat(BodyPublishers.ofString(prefix, UTF_8), BodyPublishers.ofByteArray(image),
                        BodyPublishers.ofString("\r\n--" + boundary + "--\r\n"))).build();
    }
}
