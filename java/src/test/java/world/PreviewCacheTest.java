package world;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.UUID;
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

    @Test void readsFromLoopbackRedisThenFallsBackToDisk() throws Exception {
        int port = port();
        var server = server(port);
        var files = new CountingFiles(root);
        String key = UUID.randomUUID() + "-1.png";
        byte[] bytes = new byte[]{11,22,33};
        files.put(key, bytes);
        try (var cache = new Thumbnails(files, port)) {
            server.start();
            try {
                assertThat(cache.read(key)).isEqualTo(bytes);
                assertThat(cache.read(key)).isEqualTo(bytes);
                assertThat(files.reads).isOne();
            } finally { server.stop(); }
            assertThat(cache.read(key)).isEqualTo(bytes);
            assertThat(files.reads).isEqualTo(2);
        }
    }
}
