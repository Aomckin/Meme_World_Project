package world;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import redis.embedded.RedisServer;
import static org.assertj.core.api.Assertions.*;

class PreviewCacheTest {
    @TempDir Path root;
    static final class CountingFiles extends PrivateStore {
        int reads;
        CountingFiles(Path root) throws IOException { super(root.toString()); }
        @Override byte[] read(String key) throws IOException { reads++; return super.read(key); }
    }

    static int port() throws IOException {
        try (var available = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            return available.getLocalPort();
        }
    }

    static RedisServer server(int port) throws IOException {
        return RedisServer.newRedisServer().bind("127.0.0.1").port(port)
            .setting("save \"\"").setting("appendonly no").build();
    }

    @Test void concurrentMissesReadOneFileAndFailedReadsAreNotRetained() throws Exception {
        var reads = new AtomicInteger();
        var loaded = new CompletableFuture<Void>();
        var release = new CompletableFuture<Void>();
        var files = new PrivateStore(root.toString()) {
            @Override byte[] read(String key) throws IOException {
                reads.incrementAndGet();
                loaded.complete(null);
                release.orTimeout(5, TimeUnit.SECONDS).join();
                return super.read(key);
            }
        };
        String key = UUID.randomUUID() + "-1.png";
        files.put(key, new byte[]{4, 2});
        var cache = new Thumbnails(files, null);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var leader = pool.submit(() -> cache.read(key));
            loaded.get(5, TimeUnit.SECONDS);
            var thread = new CompletableFuture<Thread>();
            var partner = pool.submit(() -> {
                thread.complete(Thread.currentThread());
                return cache.read(key);
            });
            try {
                Thread waiter = thread.get(5, TimeUnit.SECONDS);
                org.awaitility.Awaitility.await().atMost(3, TimeUnit.SECONDS)
                    .until(() -> waiter.getState() == Thread.State.WAITING);
            } finally { release.complete(null); }
            assertThat(leader.get()).isSameAs(partner.get());
            assertThat(reads.get()).isOne();
        }
        String missing = UUID.randomUUID() + "-1.png";
        assertThatIOException().isThrownBy(() -> cache.read(missing));
        files.put(missing, new byte[]{7});
        assertThat(cache.read(missing)).containsExactly(7);
    }

    @Test void readsFromLoopbackRedisThenFallsBackToDisk() throws Exception {
        int port = port();
        var server = server(port);
        var files = new CountingFiles(root);
        String key = UUID.randomUUID() + "-1.png";
        byte[] bytes = new byte[]{11,22,33};
        files.put(key, bytes);
        try (var redis = World.redis(port)) {
            var cache = new Thumbnails(files, redis);
            server.start();
            try {
                assertThat(cache.read(key)).isEqualTo(bytes);
                assertThat(cache.read(key)).isEqualTo(bytes);
                assertThat(files.reads).isOne();
                assertThat(redis.ttl("world:preview:" + key)).isBetween(104L, 135L);
                String large = UUID.randomUUID() + "-1.png";
                files.put(large, new byte[256 * 1024 + 1]);
                assertThat(cache.read(large)).hasSize(256 * 1024 + 1);
                assertThat(redis.exists("world:preview:" + large)).isFalse();
            } finally { server.stop(); }
            assertThat(cache.read(key)).isEqualTo(bytes);
            assertThat(files.reads).isEqualTo(3);
        }
    }
}
