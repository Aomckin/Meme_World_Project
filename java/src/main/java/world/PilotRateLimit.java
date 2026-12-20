package world;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

class OriginalPilot implements Condition {
    @Override public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        var env = context.getEnvironment();
        return "pilot".equals(env.getProperty("world.mode")) && env.getProperty("world.recovery", "").isEmpty();
    }
}

/** After both Security filter chains, before controller argument binding and business logic. */
@Component
@Conditional(OriginalPilot.class)
class PilotRateLimit implements WebMvcConfigurer, HandlerInterceptor {
    private static final Set<String> WRITES = Set.of("POST", "PUT", "PATCH", "DELETE");
    private final int loginLimit, registerLimit, writeLimit;
    private final long windowMs;
    private record Bucket(String kind, String subject) {}
    private record Window(long start, int used) {}
    private final LinkedHashMap<Bucket, Window> windows = new LinkedHashMap<>();

    PilotRateLimit(@Value("${world.rate.login-limit:12}") int loginLimit,
                   @Value("${world.rate.register-limit:6}") int registerLimit,
                   @Value("${world.rate.write-limit:120}") int writeLimit,
                   @Value("${world.rate.window-ms:60000}") long windowMs) {
        if (loginLimit <= 0 || registerLimit <= 0 || writeLimit <= 0 || windowMs <= 0)
            throw new IllegalArgumentException("Pilot rate limits and window must be positive");
        this.loginLimit = loginLimit;
        this.registerLimit = registerLimit;
        this.writeLimit = writeLimit;
        this.windowMs = windowMs;
    }

    @Override public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/**");
    }

    @Override public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod) || !WRITES.contains(request.getMethod())) return true;
        String route = request.getMethod() + " " + request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        long wait = switch (route) {
            case "POST /api/login" -> acquire(new Bucket("login", request.getRemoteAddr()), loginLimit);
            case "POST /api/register" -> acquire(new Bucket("register", request.getRemoteAddr()), registerLimit);
            case "POST /api/logout", "DELETE /api/curation/grant", "POST /api/agent/exhibitions/validate" -> 0;
            default -> acquire(new Bucket("write", request.getUserPrincipal().getName()), writeLimit);
        };
        if (wait > 0) {
            long seconds = Math.ceilDiv(wait, 1000);
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(seconds));
            throw new Problem(429, "RATE_LIMITED", "操作过于频繁，请在 " + seconds + " 秒后重试。");
        }
        return true;
    }

    long nowMs() { return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()); }

    private synchronized long acquire(Bucket bucket, int limit) {
        long now = nowMs();
        // Fixed windows expire in insertion order. Don't retain old client addresses indefinitely.
        while (!windows.isEmpty() && now - windows.firstEntry().getValue().start() >= windowMs)
            windows.pollFirstEntry();
        Window window = windows.get(bucket);
        if (window == null) windows.put(bucket, new Window(now, 1));
        else if (window.used() >= limit) return windowMs - (now - window.start());
        else windows.put(bucket, new Window(window.start(), window.used() + 1));
        return 0;
    }
}
