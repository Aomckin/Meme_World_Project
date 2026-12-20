package world;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import java.time.Duration;
import org.apache.commons.pool2.impl.GenericObjectPoolConfig;
import redis.clients.jedis.Connection;
import org.springframework.context.annotation.Bean;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisPooled;

@SpringBootApplication
@EnableScheduling
public class World {
    @Bean
    @ConditionalOnExpression("${world.redis.port:0} > 0")
    static JedisPooled redis(@Value("${world.redis.port}") int port) {
        var pool = new GenericObjectPoolConfig<Connection>();
        pool.setMaxWait(Duration.ofMillis(300));
        return new JedisPooled(new HostAndPort("127.0.0.1", port),
            DefaultJedisClientConfig.builder().connectionTimeoutMillis(150).socketTimeoutMillis(250).build(), pool);
    }

    @Bean
    UploadQuota uploadQuota(@org.springframework.lang.Nullable JedisPooled redis,
                            @Value("${world.upload.shared:false}") boolean shared,
                            @Value("${world.upload.limit:30}") int limit,
                            @Value("${world.upload.window-ms:60000}") long windowMs) {
        if (shared && redis == null) throw new IllegalArgumentException("Shared upload quota needs WORLD_REDIS_PORT");
        return new UploadQuota(shared ? redis : null, limit, windowMs);
    }

    public static void main(String[] args) {
        if (args.length > 0 && (args[0].equals("archive") || args[0].equals("init-registrar"))) {
            // Offline maintenance never starts HTTP or background workers.
            WorldArchive.run(args);
            return;
        }
        SpringApplication.run(World.class, args);
    }
}
