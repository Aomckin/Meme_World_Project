package world;

import java.nio.file.*;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import static org.assertj.core.api.Assertions.*;

class PilotOperationsTest {
    @TempDir Path dir;
    private long now;
    private final PilotRateLimit limiter = new PilotRateLimit(1,1,1,1500) {
        @Override long nowMs() { return now; }
    };
    private final MockHttpServletResponse response=new MockHttpServletResponse();

    private boolean post(String route,String address,String user) throws Exception {
        var request=new MockHttpServletRequest("POST",route);
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE,route);
        request.setRemoteAddr(address);
        if (user!=null) request.setUserPrincipal(()->user);
        return limiter.preHandle(request,response,new HandlerMethod(this,getClass().getMethod("toString")));
    }

    @Test void rateLimitsSeparateLoginRegistrationAndAccountsAndExpire() throws Exception {
        assertThat(post("/api/login","127.0.0.1",null)).isTrue();
        assertThatThrownBy(()->post("/api/login","127.0.0.1",null)).isInstanceOfSatisfying(Problem.class,p->assertThat(p.status).isEqualTo(429));
        assertThat(response.getHeader("Retry-After")).isEqualTo("2");
        assertThat(post("/api/register","127.0.0.1",null)).isTrue();
        assertThat(post("/api/login","10.0.0.1",null)).isTrue();
        assertThat(post("/api/contributions","127.0.0.1","river")).isTrue();
        assertThatThrownBy(()->post("/api/reports","10.0.0.1","river")).isInstanceOf(Problem.class);
        assertThat(post("/api/logout","127.0.0.1","river")).isTrue();
        assertThat(post("/api/reports","127.0.0.1","highland")).isTrue();
        now=1500;
        assertThat(post("/api/login","127.0.0.1",null)).isTrue();
        assertThat(post("/api/reports","127.0.0.1","river")).isTrue();
    }

    @Test void capacityCountsAllFilesAndProtectsFreeSpace() throws Exception {
        var capacity=new MediaCapacity(10,5) {
            @Override long usableBytes(Path path) { return 15; }
        };
        var store=new PrivateStore(dir.toString(),capacity);
        store.put("first",new byte[6]);
        store.put("second",new byte[4]);
        assertThatThrownBy(()->store.put("full",new byte[1])).isInstanceOfSatisfying(MediaCapacity.Refusal.class,
            e->assertThat(e.problem.code).isEqualTo("MEDIA_CAPACITY"));
        store.delete("second");
        store.put("third",new byte[4]);
        assertThatThrownBy(()->store.put("reserve",new byte[11])).isInstanceOfSatisfying(MediaCapacity.Refusal.class,
            e->assertThat(e.problem.code).isEqualTo("DISK_RESERVE"));
        Files.createDirectory(dir.resolve("unexpected"));
        assertThatThrownBy(()->capacity.check(dir,0)).isInstanceOfSatisfying(MediaCapacity.Refusal.class,
            e->assertThat(e.problem.status).isEqualTo(503));
    }

    @Test void dailyScheduleCatchesUpOnceWithoutReplayingMissedDays() {
        var plan=new PilotBackup(dir,null,"03:00","",100);
        var now=LocalDateTime.of(2026,10,20,3,0);
        assertThat(plan.due(now.minusMinutes(1),null)).isFalse();
        assertThat(plan.due(now,null)).isTrue();
        assertThat(plan.due(now.plusHours(8),now.toLocalDate())).isFalse();
        assertThat(plan.due(now.plusDays(3),now.toLocalDate())).isTrue();
        assertThat(new PilotBackup(dir,null,"","",100).due(now,null)).isFalse();
        assertThatThrownBy(()->new PilotBackup(dir,null,"03:00",dir.toString(),100)).isInstanceOf(IllegalArgumentException.class);
    }
}
