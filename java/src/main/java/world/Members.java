package world;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.stereotype.Service;

@Service
@DependsOnDatabaseInitialization
class Members implements UserDetailsService {
    static final Set<String> RESERVED = Set.of("curator","visitor","operator");
    record Invitation(UUID id, Instant expiresAt) {}
    record Issued(UUID id, Instant expiresAt, String code) {}
    private final InMemoryUserDetailsManager staff = new InMemoryUserDetailsManager();
    private final JdbcTemplate db;
    private final PasswordEncoder passwords;
    private final Map<String,Invitation> invitations = new LinkedHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final String registrar;

    Members(JdbcTemplate db, PasswordEncoder passwords, @Value("${world.invite.digests:}") String digests,
            @Value("${world.mode:demo}") String mode, @Value("${world.recovery:}") String recovery) {
        this.db = db;
        this.passwords = passwords;
        var admins = db.query("SELECT username,password_hash FROM world_registrar",(r,i) ->
            User.withUsername(r.getString(1)).password(r.getString(2)).roles("ADMIN").build());
        registrar = admins.isEmpty() ? null : admins.getFirst().getUsername();
        // Recovery takes its identity policy from the restored data, never from the opening terminal.
        if (recovery.isEmpty() && !mode.equals(pilot() ? "pilot" : "demo"))
            throw new IllegalStateException("Wrong gallery mode or missing registrar. Initialize the pilot before opening.");
        if (pilot()) {
            if (!digests.isEmpty()) throw new IllegalStateException("Pilot invitations are issued by the registrar only");
            staff.createUser(admins.getFirst());
        } else {
            var user = User.builder().passwordEncoder(passwords::encode);
            staff.createUser(user.username("curator").password("gallery-a").roles("MEMBER").build());
            staff.createUser(user.username("visitor").password("gallery-b").roles("MEMBER").build());
            staff.createUser(user.username("operator").password("gallery-ops").roles("ADMIN").build());
            Instant deadline = Instant.now().plusSeconds(1800);
            if (!digests.isEmpty()) for (String digest : digests.split(","))
                invitations.put(digest,new Invitation(UUID.randomUUID(),deadline));
        }
    }

    boolean pilot() { return registrar != null; }

    static String handle(String input) {
        String value = input == null ? "" : input.strip();
        if (!value.matches("[A-Za-z][A-Za-z0-9_-]{2,23}")) return null;
        return value.toLowerCase(Locale.ROOT);
    }

    static boolean fitsPassword(String value) {
        return value != null && !value.isBlank() && value.length() <= 72 && value.indexOf('\0') < 0
            && StandardCharsets.UTF_8.newEncoder().canEncode(value) && value.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    static boolean validNewPassword(String value) {
        return fitsPassword(value) && value.codePointCount(0,value.length()) >= 12;
    }

    @Override public UserDetails loadUserByUsername(String input) {
        String name = handle(input);
        if (name == null || (pilot() && RESERVED.contains(name))) throw new UsernameNotFoundException("Unknown member");
        if (staff.userExists(name)) return staff.loadUserByUsername(name);
        var rows = db.queryForList("SELECT password_hash FROM world_member WHERE username=?",String.class,name);
        if (rows.isEmpty()) throw new UsernameNotFoundException("Unknown member");
        return User.withUsername(name).password(rows.getFirst()).roles("MEMBER").build();
    }

    static String digest(String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static Problem invalidInvite() { return new Problem(422, "邀请码无效、已使用或已过期，请向开馆人索取新码。"); }

    synchronized List<Invitation> pending(Instant now) {
        if (!pilot()) throw new Problem(404,"演示馆请从启动窗口签发邀请。");
        invitations.values().removeIf(ticket -> !now.isBefore(ticket.expiresAt()));
        return List.copyOf(invitations.values());
    }

    synchronized Issued issue(Instant now) {
        if (pending(now).size() >= 20) throw new Problem(409,"已有 20 张待用邀请，请先撤销或等待过期。");
        byte[] bytes = new byte[16];
        random.nextBytes(bytes);
        String code = HexFormat.of().formatHex(bytes);
        var ticket = new Invitation(UUID.randomUUID(),now.plusSeconds(1800));
        invitations.put(digest(code),ticket);
        return new Issued(ticket.id(),ticket.expiresAt(),code);
    }

    synchronized void revoke(UUID id, Instant now) {
        pending(now);
        if (!invitations.values().removeIf(ticket -> ticket.id().equals(id)))
            throw new Problem(409,"邀请已使用、已过期或已撤销，请刷新。");
    }

    String join(String input, String password, String invitation, Instant now) {
        String code = invitation == null ? "" : invitation.strip();
        if (!code.matches("[0-9A-Fa-f]{32}")) throw invalidInvite();
        String digest = digest(code.toLowerCase(Locale.ROOT));
        Invitation ticket;
        synchronized (this) {
            ticket = invitations.get(digest);
            if (ticket==null || !now.isBefore(ticket.expiresAt())) throw invalidInvite();
        }
        String name = handle(input);
        if (name == null) throw new Problem(422, "账号需 3–24 位，以英文字母开头，只含字母、数字、短横线或下划线。");
        if (!validNewPassword(password)) throw new Problem(422, "密码至少 12 个字符，不超过 72 个 UTF-8 字节，不能全为空白。");
        if (RESERVED.contains(name) || name.equals(registrar)) throw new Problem(409, "账号已被使用，请换一个。");
        String hash = passwords.encode(password);
        // Keep revocation and the final claim in one order, without blocking other users during BCrypt.
        synchronized (this) {
            if (invitations.get(digest)!=ticket || !Instant.now().isBefore(ticket.expiresAt())) throw invalidInvite();
            try {
                db.update("INSERT INTO world_member(username,password_hash,invite_digest) VALUES(?,?,?)",name,hash,digest);
            } catch (DuplicateKeyException conflict) {
                if (!db.queryForList("SELECT 1 FROM world_member WHERE invite_digest=?",Integer.class,digest).isEmpty())
                    throw invalidInvite();
                throw new Problem(409, "账号已被使用，请换一个。");
            }
            if (pilot()) invitations.remove(digest); // Demo startup grants use world_member's unique digest as before.
        }
        return name;
    }
}
