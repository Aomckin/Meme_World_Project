package world;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Collections;
import java.util.regex.Pattern;
import org.apache.catalina.valves.RemoteIpValve;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.Cookie;
import org.springframework.boot.web.server.Ssl;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.boot.web.servlet.server.Session;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import static org.springframework.util.Assert.state;

/** Check the actual listener before Tomcat opens it, including launches outside pilot.ps1. */
@Configuration(proxyBeanMethods = false)
class PilotAccess implements WebServerFactoryCustomizer<TomcatServletWebServerFactory> {
    private static final String JDBC = "jdbc:mysql://127.0.0.1:13319/world_java_pilot?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true";
    private static final Pattern IPV4 = Pattern.compile("(?:0|[1-9][0-9]{0,2})(?:\\.(?:0|[1-9][0-9]{0,2})){3}");
    private final boolean https;
    private final String address;
    private final ConfigurableEnvironment env;

    PilotAccess(ConfigurableEnvironment env) {
        this.env = env;
        address = env.getRequiredProperty("server.address");
        String mode = env.getProperty("world.access.https", "false");
        state("true".equalsIgnoreCase(mode) || "false".equalsIgnoreCase(mode), "Use true or false for world.access.https");
        https = Boolean.parseBoolean(mode);
        state("none".equalsIgnoreCase(env.getProperty("server.forward-headers-strategy", "none")), "Direct connections only");
        if (!https) {
            state("127.0.0.1".equals(address), "HTTP is restricted to 127.0.0.1");
            return;
        }
        state(privateAddress(address), "Choose a single private IPv4 or 127.0.0.1 for rehearsal");
        state("pilot".equals(env.getProperty("world.mode")) && env.getProperty("world.recovery", "").isEmpty()
            && env.getProperty("world.study.ticket", "").isEmpty() && env.getProperty("world.invite.digests", "").isEmpty(),
            "HTTPS requires the independent pilot without study or startup invitations");
        state(JDBC.equals(env.getProperty("spring.datasource.url")) && "never".equals(env.getProperty("spring.sql.init.mode"))
            && "0".equals(env.getProperty("world.redis.port", "0")) && !env.getProperty("world.upload.shared", Boolean.class, false),
            "HTTPS requires the initialized pilot database, no SQL initialization and no Redis");
        state("/".equals(env.getProperty("spring.mvc.servlet.path", "/")), "HTTPS requires the root dispatcher");
    }

    static boolean privateAddress(String ip) {
        if ("127.0.0.1".equals(ip)) return true;
        if (!IPV4.matcher(ip).matches()) return false;
        int[] parts = Arrays.stream(ip.split("\\.")).mapToInt(Integer::parseInt).toArray();
        for (int part : parts) if (part > 255) return false;
        int a = parts[0], b = parts[1];
        return a == 10 || a == 172 && b >= 16 && b <= 31 || a == 192 && b == 168 || a == 100 && b >= 64 && b <= 127;
    }

    @Bean
    PilotGate pilotGate(HttpSessionSecurityContextRepository sessions) {
        return new PilotGate(https, sessions);
    }

    @Override public void customize(TomcatServletWebServerFactory server) {
        state(server.getAddress() != null && address.equals(server.getAddress().getHostAddress()), "Unexpected server address");
        state(server.getEngineValves().stream().noneMatch(RemoteIpValve.class::isInstance), "Direct connections only");
        state(Ssl.isEnabled(server.getSsl()) == https, "SSL must match world.access.https");
        if (!https) return;
        state(server.getPort() == 18014 && server.getContextPath().isEmpty(), "HTTPS requires port 18014 and root context");
        var session = server.getSession();
        var cookie = session.getCookie();
        state("WORLD_PILOT_SESSION".equals(cookie.getName()) && Boolean.TRUE.equals(cookie.getSecure())
            && cookie.getSameSite() == Cookie.SameSite.STRICT, "HTTPS requires the secure, SameSite=Strict pilot cookie");
        cookie.setHttpOnly(true);
        session.setTrackingModes(java.util.Set.of(Session.SessionTrackingMode.COOKIE));
        state("PKCS12".equalsIgnoreCase(server.getSsl().getKeyStoreType()), "HTTPS requires PKCS12");
        // Read the two child-process variables literally, not via relaxed binding or placeholder expansion.
        var vars = env.getSystemEnvironment();
        server.setSsl(ssl(address, (String) vars.get("SERVER_SSL_KEY_STORE"), (String) vars.get("SERVER_SSL_KEY_STORE_PASSWORD")));
    }

    static Ssl ssl(String address, String location, String password) {
        state(location != null && password != null && !password.isBlank(), "Missing pilot certificate or password");
        URI uri = URI.create(location);
        state("file".equalsIgnoreCase(uri.getScheme()) && !uri.isOpaque() && uri.getAuthority() == null
            && Path.of(uri).isAbsolute(), "Use an absolute local file URI for the pilot certificate");
        char[] secret = password.toCharArray();
        try (var input = Files.newInputStream(Path.of(uri))) {
            var store = KeyStore.getInstance("PKCS12");
            store.load(input, secret);
            String alias = null;
            for (String name : Collections.list(store.aliases())) {
                if (!store.isKeyEntry(name)) continue;
                state(alias == null && store.getKey(name, secret) instanceof PrivateKey, "PKCS12 must contain one private key");
                alias = name;
            }
            state(alias != null, "Missing pilot private key");
            var certificate = (X509Certificate) store.getCertificate(alias);
            certificate.checkValidity();
            var names = certificate.getSubjectAlternativeNames();
            state(names != null && names.stream().anyMatch(n -> Integer.valueOf(7).equals(n.get(0)) && address.equals(n.get(1))),
                "The pilot certificate must include the listening IPv4 in its IP SAN");
            var ssl = new Ssl();
            ssl.setEnabled(true);
            ssl.setKeyStoreType("PKCS12");
            ssl.setKeyStore(location);
            ssl.setKeyStorePassword(password);
            ssl.setKeyPassword(password);
            ssl.setKeyAlias(alias);
            return ssl;
        } catch (IOException | GeneralSecurityException e) {
            throw new IllegalStateException("Check the pilot certificate, validity dates and key password", e);
        } finally {
            Arrays.fill(secret, '\0');
        }
    }
}
