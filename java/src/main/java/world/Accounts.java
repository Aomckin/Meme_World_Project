package world;

import java.util.Map;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.bind.annotation.*;

@Configuration
class Accounts {
    @Bean
    PasswordEncoder passwords() { return new BCryptPasswordEncoder(); }

    @Bean
    AuthenticationManager authenticationManager(AuthenticationConfiguration config) throws Exception {
        return config.getAuthenticationManager();
    }

    @Bean
    HttpSessionSecurityContextRepository sessionRepository() {
        var repo = new HttpSessionSecurityContextRepository();
        repo.setDisableUrlRewriting(true);
        return repo;
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http, HttpSessionSecurityContextRepository sessions) throws Exception {
        // Only same-origin JS can set this header. There is no CORS allowlist or form login.
        return http.csrf(csrf -> csrf.ignoringRequestMatchers(r -> "java-mvp".equals(r.getHeader("X-World-Client"))))
            .requestCache(cache -> cache.disable())
            .logout(logout -> logout.disable())
            .securityContext(context -> context.securityContextRepository(sessions))
            .authorizeHttpRequests(auth -> auth
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers(HttpMethod.POST, "/api/login").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/register").anonymous()
                .requestMatchers(HttpMethod.GET, "/api/gallery-mode", "/api/lobby", "/api/lobby/surprise", "/api/holdings", "/api/holdings/*/history",
                         "/media/**", "/api/exhibitions", "/api/exhibitions/*",
                        "/api/museums", "/api/museums/*").permitAll()
                .requestMatchers("/api/curation/**", "/api/collection", "/api/collection/**", "/api/reports", "/api/reports/**", "/api/feedback").hasRole("MEMBER")
                .requestMatchers(HttpMethod.PUT, "/api/museums/me").hasRole("MEMBER")
                .requestMatchers("/api/admin/**").hasRole("ADMIN")
                .requestMatchers("/api/**").authenticated()
                .anyRequest().permitAll())
            .exceptionHandling(errors -> errors
                .authenticationEntryPoint((req, res, ex) -> message(res, 401, "请先登录。"))
                .accessDeniedHandler((req, res, ex) -> message(res, 403, "没有操作权限。")))
            .build();
    }

    private static void message(HttpServletResponse response, int status, String text) throws java.io.IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"message\":\"" + text + "\"}");
    }
}

@RestController
class SessionApi {
    private final AuthenticationManager auth;
    private final HttpSessionSecurityContextRepository sessions;

    private final Members members;

    private final String recovery;

    SessionApi(AuthenticationManager auth, HttpSessionSecurityContextRepository sessions, Members members,
               @org.springframework.beans.factory.annotation.Value("${world.recovery:}") String recovery) {
        this.recovery = recovery;
        this.auth = auth;
        this.sessions = sessions;
        this.members = members;
    }

    record Registration(String username, String password, String invitation) {}
    record Login(String username, String password) {}
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
    record Account(String username, boolean admin, String recovery) {}

    @GetMapping("/api/gallery-mode")
    Map<String,Object> mode() {
        if (members.pilot()) return Map.of("pilot",true);
        return Map.of("pilot",false,"hint","演示账号请勿存放私人资料。curator / gallery-a　·　visitor / gallery-b　·　馆员 operator / gallery-ops");
    }

    @GetMapping("/api/admin/invitations")
    java.util.List<Members.Invitation> pending() { return members.pending(java.time.Instant.now()); }

    @PostMapping("/api/admin/invitations")
    Members.Issued issue() { return members.issue(java.time.Instant.now()); }

    @DeleteMapping("/api/admin/invitations/{id}")
    void revoke(@PathVariable java.util.UUID id) { members.revoke(id,java.time.Instant.now()); }

    @GetMapping("/api/me")
    Account me(Authentication user) {
        return new Account(user.getName(), user.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN")), recovery);
    }

    @PostMapping("/api/register")
    Account register(@RequestBody Registration input, HttpServletRequest request, HttpServletResponse response) {
        String name = members.join(input.username(), input.password(), input.invitation(), java.time.Instant.now());
        return login(new Login(name,input.password()), request,response);
    }

    @PostMapping("/api/login")
    Account login(@RequestBody Login login, HttpServletRequest request, HttpServletResponse response) {
        if (login.username()==null || !Members.fitsPassword(login.password())) throw new Problem(401, "账号或密码不正确。");
        Authentication user;
        try {
            user = auth.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(login.username(), login.password()));
        } catch (AuthenticationException invalid) {
            throw new Problem(401, "账号或密码不正确。");
        }
        var old = request.getSession(false);
        if (old != null) old.invalidate();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(user);
        SecurityContextHolder.setContext(context);
        sessions.saveContext(context, request, response);
        return me(user);
    }

    @PostMapping("/api/logout")
    Map<String, Boolean> logout(HttpServletRequest request) {
        request.getSession().invalidate();
        SecurityContextHolder.clearContext();
        return Map.of("ok", true);
    }
}
