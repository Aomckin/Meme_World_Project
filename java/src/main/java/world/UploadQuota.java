package world;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.exceptions.JedisException;

/** A fixed window starting with the first public upload attempt, keyed by authenticated account. */
class UploadQuota {
    private static final String ADMIT = """
        local used = tonumber(redis.call('GET', KEYS[1]) or '0')
        if used >= tonumber(ARGV[1]) then
          return math.max(1, redis.call('PTTL', KEYS[1]))
        end
        if redis.call('INCR', KEYS[1]) == 1 then
          redis.call('PEXPIRE', KEYS[1], ARGV[2])
        end
        return 0
        """;
    private final JedisPooled redis;
    private final int limit;
    private final long windowMs;
    private record Window(long start, int used) {}
    // The local demo has only three predefined principals. Never key this by a request parameter.
    private final Map<String, Window> local = new HashMap<>();

    UploadQuota(JedisPooled redis, int limit, long windowMs) {
        if (limit <= 0 || windowMs <= 0) throw new IllegalArgumentException("Upload limit and window must be positive");
        this.redis = redis;
        this.limit = limit;
        this.windowMs = windowMs;
    }

    /** Return zero to admit, otherwise the remaining wait in milliseconds. */
    long acquire(String account) {
        if (redis == null) return localAcquire(account, TimeUnit.NANOSECONDS.toMillis(System.nanoTime()));
        try {
            return (Long) redis.eval(ADMIT, List.of("world:uploads:" + account),
                    List.of(Integer.toString(limit), Long.toString(windowMs)));
        } catch (JedisException unavailable) {
            // If configured for shared enforcement, do not silently issue a fresh quota on every node.
            LoggerFactory.getLogger(UploadQuota.class).warn("Upload quota unavailable: {}", unavailable.getClass().getSimpleName());
            throw new Problem(503, "暂时无法核对上传额度，请稍后重试。");
        }
    }

    synchronized long localAcquire(String account, long now) {
        var window = local.get(account);
        if (window == null || now - window.start >= windowMs) {
            local.put(account, new Window(now, 1));
        } else if (window.used >= limit) {
            return windowMs - (now - window.start);
        } else {
            local.put(account, new Window(window.start, window.used + 1));
        }
        return 0;
    }
}
