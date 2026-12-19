package world;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpMethod;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
class AgentSecurity {
    // No browser login, saved SecurityContext, CSRF cookie or general MEMBER authorities on this chain.
    @Bean @Order(1)
    SecurityFilterChain delegated(HttpSecurity http, CurationAccess access) throws Exception {
        return http.securityMatcher("/api/agent/**")
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .csrf(c -> c.disable()).requestCache(c -> c.disable()).logout(l -> l.disable())
            .addFilterBefore(new OncePerRequestFilter() {
                @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                        FilterChain chain) throws IOException, ServletException {
                    var grant = access.resolve(request.getHeader("Authorization"), Instant.now());
                    if (grant==null) {
                        reject(response, 401, "GRANT_REQUIRED", "请在主题展览中重新授权朝汐。");
                        return;
                    }
                    var read = new SimpleGrantedAuthority("CURATION_READ");
                    var identity = UsernamePasswordAuthenticationToken.authenticated(grant.owner(), null,
                        grant.writable() ? List.of(read, new SimpleGrantedAuthority("CURATION_WRITE")) : List.of(read));
                    var context = SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(identity);
                    SecurityContextHolder.setContext(context);
                    chain.doFilter(request, response);
                }
            }, AnonymousAuthenticationFilter.class)
            .exceptionHandling(e -> e.accessDeniedHandler((req,res,ignored) ->
                reject(res,403,"DRAFT_WRITE_DENIED","当前授权不允许此操作。")))
            .authorizeHttpRequests(a -> a
                .requestMatchers(HttpMethod.GET, "/api/agent/collection", "/api/agent/collection/*",
                    "/api/agent/exhibitions", "/api/agent/exhibitions/*").hasAuthority("CURATION_READ")
                .requestMatchers(HttpMethod.POST,"/api/agent/exhibitions/validate").hasAuthority("CURATION_READ")
                .requestMatchers(HttpMethod.POST,"/api/agent/exhibitions").hasAuthority("CURATION_WRITE")
                .requestMatchers(HttpMethod.PATCH,"/api/agent/exhibitions/*").hasAuthority("CURATION_WRITE")
                .anyRequest().denyAll()).build();
    }

    private static void reject(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}");
    }
}
