package world;

import java.net.InetAddress;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.Cookie;
import org.springframework.boot.web.server.Ssl;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import static org.assertj.core.api.Assertions.*;

/** No running server, database, user certificate or machine trust-store changes. */
class PilotAccessTest {
    private final HttpSessionSecurityContextRepository sessions = new HttpSessionSecurityContextRepository();
    private final PilotGate gate = new PilotGate(true, sessions);

    @Test void onlyExplicitPrivateIPv4AndLoopbackRehearsal() {
        for (String ip : List.of("127.0.0.1", "10.1.2.3", "172.16.0.1", "172.31.255.254", "192.168.1.1", "100.64.0.1", "100.127.255.254"))
            assertThat(PilotAccess.privateAddress(ip)).as(ip).isTrue();
        for (String ip : List.of("", "0.0.0.0", "::", "::1", "localhost", "127.0.0.2", "192.168.1.256", "10.0.0.01", "10.1",
                "172.15.1.1", "172.32.1.1", "100.63.1.1", "100.128.1.1", "169.254.1.1", "203.0.113.1"))
            assertThat(PilotAccess.privateAddress(ip)).as(ip).isFalse();
    }

    @Test void httpNeverExposesTheNormalGalleryOutsideLoopback() throws Exception {
        var env = new MockEnvironment().withProperty("server.address", "127.0.0.1");
        var server = new TomcatServletWebServerFactory();
        server.setAddress(InetAddress.getByName("127.0.0.1"));
        var local = new PilotAccess(env);
        local.customize(server);
        var request = new MockHttpServletRequest("GET", "/api/holdings");
        var filter = local.pilotGate(sessions);
        assertThat(send(filter, request).getStatus()).isEqualTo(204);
        request.setRemoteAddr("192.168.1.7");
        assertThat(send(filter, request).getStatus()).isEqualTo(403);
        server.setSsl(new Ssl());
        assertThatIllegalStateException().isThrownBy(() -> local.customize(server));
        env.setProperty("world.access.https", "false");
        env.setProperty("server.address", "192.168.1.1");
        assertThatIllegalStateException().isThrownBy(() -> new PilotAccess(env));
    }

    private static MockEnvironment pilot() {
        return new MockEnvironment().withProperty("server.address", "127.0.0.1").withProperty("world.access.https", "true")
            .withProperty("world.mode", "pilot").withProperty("spring.sql.init.mode", "never")
            .withProperty("spring.datasource.url", "jdbc:mysql://127.0.0.1:13319/world_java_pilot?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true");
    }

    @Test void httpsRequiresAnIsolatedInitializedPilot() {
        new PilotAccess(pilot());
        Map.of("world.mode", "demo", "world.recovery", "copy", "world.redis.port", "6379", "world.upload.shared", "true",
            "world.study.ticket", "ticket", "world.invite.digests", "digest", "server.address", "0.0.0.0",
            "spring.datasource.url", "jdbc:mysql://127.0.0.1:13317/world_java_demo", "spring.sql.init.mode", "always",
            "server.forward-headers-strategy", "framework").forEach((key, value) ->
                assertThatIllegalStateException().as(key).isThrownBy(() -> new PilotAccess(pilot().withProperty(key, value))));
    }

    @Test void httpsChecksTheEffectiveListenerAndCookie() throws Exception {
        var access = new PilotAccess(pilot());
        var server = new TomcatServletWebServerFactory(18014);
        server.setAddress(InetAddress.getByName("127.0.0.1"));
        assertThatIllegalStateException().isThrownBy(() -> access.customize(server)).withMessageContaining("SSL");
        var ssl = new Ssl();
        ssl.setEnabled(true);
        ssl.setKeyStoreType("PKCS12");
        server.setSsl(ssl);
        var cookie = server.getSession().getCookie();
        cookie.setName("WORLD_PILOT_SESSION");
        cookie.setSameSite(Cookie.SameSite.STRICT);
        assertThatIllegalStateException().isThrownBy(() -> access.customize(server)).withMessageContaining("cookie");
        cookie.setSecure(true);
        server.setPort(8012);
        assertThatIllegalStateException().isThrownBy(() -> access.customize(server)).withMessageContaining("18014");
    }

    @Test void pkcs12NeedsOnePrivateKeyAndCurrentMatchingIpSan(@TempDir Path dir) throws Exception {
        var file = dir.resolve("pilot test.p12");
        String uri = file.toUri().toASCIIString();
        String password = UUID.randomUUID().toString();
        certificate(file, password, "pilot", "-1d", "3");
        var ssl = PilotAccess.ssl("127.0.0.1", uri, password);
        assertThat(ssl.getKeyStore()).isEqualTo(uri);
        assertThat(ssl.getKeyAlias()).isEqualTo("pilot");
        assertThatIllegalStateException().isThrownBy(() -> PilotAccess.ssl("10.0.0.1", uri, password)).withMessageContaining("SAN");
        assertThatIllegalStateException().isThrownBy(() -> PilotAccess.ssl("127.0.0.1", uri, "other"));
        certificate(file, password, "second", "-1d", "3");
        assertThatIllegalStateException().isThrownBy(() -> PilotAccess.ssl("127.0.0.1", uri, password)).withMessageContaining("one private key");
        var expired = dir.resolve("expired.p12");
        certificate(expired, password, "expired", "-3d", "1");
        assertThatIllegalStateException().isThrownBy(() -> PilotAccess.ssl("127.0.0.1", expired.toUri().toString(), password))
            .withCauseInstanceOf(java.security.cert.CertificateExpiredException.class);
    }

    private static void certificate(Path target, String password, String alias, String start, String days) throws Exception {
        String tool = System.getProperty("os.name").startsWith("Windows") ? "keytool.exe" : "keytool";
        var command = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", tool).toString(), "-genkeypair",
            "-storetype", "PKCS12", "-keystore", target.toString(), "-storepass:env", "PILOT_TEST_PASSWORD", "-alias", alias,
            "-keyalg", "EC", "-groupname", "secp256r1", "-dname", "CN=Test", "-ext", "SAN=IP:127.0.0.1", "-startdate", start, "-validity", days);
        command.environment().put("PILOT_TEST_PASSWORD", password);
        assertThat(command.inheritIO().start().waitFor()).isZero();
    }

    @Test void noProxyHeadersOrInsecureRequests() throws Exception {
        var request = request("GET", "/api/gallery-mode", false);
        request.setRemoteAddr("203.0.113.1");
        request.addHeader("X-Forwarded-For", "10.0.0.1");
        assertThat(send(gate, request).getStatus()).isEqualTo(403);
        request.setRemoteAddr("10.0.0.1");
        request.setSecure(false);
        request.addHeader("X-Forwarded-Proto", "https");
        assertThat(send(gate, request).getStatus()).isEqualTo(403);
    }

    @Test void entriesKeepTheirLocationAndRequireLoginForGalleryData() throws Exception {
        for (String page : List.of("/", "/index.html", "/walk.html")) {
            var request = request("GET", page, false);
            request.setQueryString("exhibition=123");
            var response = send(gate, request);
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
            assertThat(response.getContentAsString()).contains("id=\"login-form\"", "data-join", "X-World-Client", "location.reload()")
                .doesNotContain("exhibition=123", "gallery-a");
            assertThat(request.getSession(false)).isNull();
            assertThat(send(gate, request("GET", page, true)).getStatus()).isEqualTo(204);
        }
        for (String path : List.of("/api/holdings", "/media/1/thumbnail", "/media/1/original", "/media/1/download", "/api/museums",
                "/api/exhibitions/1", "/study/status", "/api/me", "/world.js")) {
            assertThat(send(gate, request("GET", path, false)).getStatus()).as(path).isEqualTo(401);
            assertThat(send(gate, request("GET", path, true)).getStatus()).as(path).isEqualTo(204);
        }
        assertThat(send(gate, request("GET", "/api/gallery-mode", false)).getStatus()).isEqualTo(204);
        for (String path : List.of("/api/login", "/api/register")) {
            assertThat(send(gate, request("POST", path, false)).getStatus()).isEqualTo(204);
            assertThat(send(gate, request("GET", path, false)).getStatus()).isEqualTo(401);
        }
    }

    @Test void delegationAndStudyStayClosedEvenAfterLogin() throws Exception {
        for (String path : List.of("/api/agent/collection", "/api/curation/grant", "/study/pieces", "/study/1/original"))
            assertThat(send(gate, request("GET", path, true)).getStatus()).as(path).isEqualTo(403);
        assertThat(send(gate, request("POST", "/study/unlock", true)).getStatus()).isEqualTo(403);
    }

    private MockHttpServletRequest request(String method, String path, boolean loggedIn) {
        var request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr("100.64.1.2");
        request.setSecure(true);
        if (loggedIn) {
            var user = UsernamePasswordAuthenticationToken.authenticated("river", null, List.of());
            sessions.saveContext(new SecurityContextImpl(user), request, new MockHttpServletResponse());
        }
        return request;
    }

    // 204 indicates that the normal Spring Security chain receives the request, not an authorization decision.
    private MockHttpServletResponse send(PilotGate filter, MockHttpServletRequest request) throws Exception {
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> response.setStatus(204));
        return response;
    }
}
