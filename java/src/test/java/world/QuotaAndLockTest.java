package world;

import java.util.ArrayList;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import static org.assertj.core.api.Assertions.*;
import static java.util.concurrent.TimeUnit.*;

class QuotaAndLockTest {
    @Test void localWindowDoesNotSlideAndAccountsAreIndependent() {
        var quota = new UploadQuota(null, 2, 1000);
        assertThat(quota.localAcquire("curator", 100)).isZero();
        assertThat(quota.localAcquire("curator", 300)).isZero();
        assertThat(quota.localAcquire("curator", 400)).isEqualTo(700);
        assertThat(quota.localAcquire("visitor", 400)).isZero();
        assertThat(quota.localAcquire("curator", 1099)).isOne();
        assertThat(quota.localAcquire("curator", 1100)).isZero();
    }

    @Test void twoClientsShareAnAtomicBudgetAndDenyWhenRedisStops() throws Exception {
        int port = PreviewCacheTest.port();
        var server = PreviewCacheTest.server(port);
        try (var first = World.redis(port); var second = World.redis(port)) {
            server.start();
            var a = new UploadQuota(first, 6, 60000);
            var b = new UploadQuota(second, 6, 60000);
            try (var pool = Executors.newFixedThreadPool(24)) {
                var gate = new CyclicBarrier(24);
                var calls = new ArrayList<Future<Long>>();
                for (int i = 0; i < 24; i++) {
                    var quota = i % 2 == 0 ? a : b;
                    calls.add(pool.submit(() -> {
                        gate.await(10, SECONDS);
                        return quota.acquire("curator");
                    }));
                }
                int accepted = 0;
                for (var call : calls) {
                    long delay = call.get(10, SECONDS);
                    if (delay == 0) accepted++;
                    else assertThat(delay).isBetween(1L, 60000L);
                }
                assertThat(accepted).isEqualTo(6);
                assertThat(first.get("world:uploads:curator")).isEqualTo("6");
                assertThat(first.pttl("world:uploads:curator")).isBetween(1L, 60000L);
                assertThat(b.acquire("visitor")).isZero();
                // Expire just the fixture window, without pausing the test for one minute.
                first.pexpire("world:uploads:curator", 0);
                assertThat(a.acquire("curator")).isZero();
                assertThat(second.get("world:uploads:curator")).isEqualTo("1");
            } finally { server.stop(); }
            assertThatThrownBy(() -> a.acquire("curator")).isInstanceOfSatisfying(Problem.class, p -> assertThat(p.status).isEqualTo(503));
        }
    }

    private RedissonClient client(int port) {
        var config = new Config().setThreads(2).setNettyThreads(2);
        config.useSingleServer().setAddress("redis://127.0.0.1:" + port).setConnectionMinimumIdleSize(1)
            .setConnectionPoolSize(4).setSubscriptionConnectionMinimumIdleSize(1);
        return Redisson.create(config);
    }

    @Test void expiredOwnerCannotReleaseTheNewOwnersLock() throws Exception {
        int port = PreviewCacheTest.port();
        var server = PreviewCacheTest.server(port);
        server.start();
        try {
            var a = client(port);
            try {
                var b = client(port);
                try {
                    var old = a.getLock("lab:thumbnail:one");
                    var next = b.getLock("lab:thumbnail:one");
                    assertThat(old.tryLock(0, 1500, MILLISECONDS)).isTrue();
                    assertThat(next.tryLock()).isFalse();
                    assertThat(next.tryLock(5, 10, SECONDS)).isTrue();
                    try {
                        assertThatThrownBy(old::unlock).isInstanceOf(IllegalMonitorStateException.class);
                        assertThat(next.isHeldByCurrentThread()).isTrue();
                    } finally { next.unlock(); }
                } finally { b.shutdown(0, 2, SECONDS); }
            } finally { a.shutdown(0, 2, SECONDS); }
        } finally { server.stop(); }
    }
}
