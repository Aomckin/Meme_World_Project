package world;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.exceptions.JedisException;

/** Optional cache for immutable preview bytes, never for access decisions. */
@Component
class Thumbnails implements AutoCloseable {
    private final PrivateStore store;
    private final JedisPooled redis;

    Thumbnails(PrivateStore store, @Value("${world.redis.port:0}") int port) {
        this.store = store;
        this.redis = port == 0 ? null : new JedisPooled(new HostAndPort("127.0.0.1", port),
            DefaultJedisClientConfig.builder().connectionTimeoutMillis(150).socketTimeoutMillis(250).build());
    }

    byte[] read(String outputKey) throws IOException {
        if (redis == null) return store.read(outputKey);
        byte[] key = ("world:preview:" + outputKey).getBytes(StandardCharsets.US_ASCII);
        byte[] bytes = null;
        try {
            bytes = redis.get(key);
            if (bytes == null) {
                bytes = store.read(outputKey);
                if (bytes.length <= 256 * 1024) redis.setex(key, 120L, bytes);
            }
        } catch (JedisException unavailable) {
            LoggerFactory.getLogger(Thumbnails.class).warn("Preview cache unavailable: {}", unavailable.getClass().getSimpleName());
            if (bytes == null) return store.read(outputKey);
        }
        return bytes;
    }

    @Override public void close() { if (redis != null) redis.close(); }
}
