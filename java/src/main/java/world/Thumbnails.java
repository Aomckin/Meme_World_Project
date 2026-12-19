package world;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import org.slf4j.LoggerFactory;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.exceptions.JedisException;

/** Only called after a live visibility check. Keys name immutable rendition attempts. */
@Component
class Thumbnails {
    private final PrivateStore store;
    private final JedisPooled redis;
    private final ConcurrentMap<String, FutureTask<byte[]>> inFlight = new ConcurrentHashMap<>();

    Thumbnails(PrivateStore store, @Nullable JedisPooled redis) {
        this.store = store;
        this.redis = redis;
    }

    byte[] read(String outputKey) throws IOException {
        // Join the same in-process read even when Redis is down. No I/O under a map lock.
        var mine = new FutureTask<>(() -> load(outputKey));
        var existing = inFlight.putIfAbsent(outputKey, mine);
        try {
            if (existing == null) mine.run();
            return (existing == null ? mine : existing).get();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Preview wait interrupted", interrupted);
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof IOException io) throw io;
            if (failed.getCause() instanceof RuntimeException runtime) throw runtime;
            if (failed.getCause() instanceof Error error) throw error;
            throw new IOException(failed.getCause());
        } finally {
            if (existing == null) inFlight.remove(outputKey, mine);
        }
    }

    private byte[] load(String outputKey) throws IOException {
        if (redis == null) return store.read(outputKey);
        byte[] key = ("world:preview:" + outputKey).getBytes(StandardCharsets.US_ASCII);
        byte[] bytes = null;
        try {
            bytes = redis.get(key);
            if (bytes == null) {
                bytes = store.read(outputKey);
                if (bytes.length <= 256 * 1024) redis.setex(key, ThreadLocalRandom.current().nextLong(105, 136), bytes);
            }
        } catch (JedisException unavailable) {
            LoggerFactory.getLogger(Thumbnails.class).warn("Preview cache unavailable: {}", unavailable.getClass().getSimpleName());
            if (bytes == null) return store.read(outputKey);
        }
        return bytes;
    }
}
