package world;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.stereotype.Service;

/** Local demo identities keep their old owners. Invited handles are immutable, lowercase and always MEMBER. */
@Service
class Members implements UserDetailsService {
    private final InMemoryUserDetailsManager demo;
    private final JdbcTemplate db;
    private final PasswordEncoder passwords;
    private final Set<String> invitations;
    private final Instant deadline = Instant.now().plusSeconds(1800);

    Members(JdbcTemplate db, PasswordEncoder passwords, @Value("${world.invite.digests:}") String digests) {
        this.db = db;
        this.passwords = passwords;
        invitations = digests.isEmpty() ? Set.of() : Set.of(digests.split(","));
        var user = User.builder().passwordEncoder(passwords::encode);
        demo = new InMemoryUserDetailsManager(
            user.username("curator").password("gallery-a").roles("MEMBER").build(),
            user.username("visitor").password("gallery-b").roles("MEMBER").build(),
            user.username("operator").password("gallery-ops").roles("ADMIN").build());
    }

    private static String handle(String input) {
        String value = input == null ? "" : input.strip();
        if (!value.matches("[A-Za-z][A-Za-z0-9_-]{2,23}")) return null;
        return value.toLowerCase(Locale.ROOT);
    }

    static boolean fitsPassword(String value) {
        return value != null && !value.isBlank() && value.length() <= 72 && value.indexOf('\0') < 0
            && StandardCharsets.UTF_8.newEncoder().canEncode(value) && value.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    @Override public UserDetails loadUserByUsername(String input) {
        String name = handle(input);
        if (name == null) throw new UsernameNotFoundException("Unknown member");
        if (demo.userExists(name)) return demo.loadUserByUsername(name);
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

    String join(String input, String password, String invitation, Instant now) {
        String code = invitation == null ? "" : invitation.strip();
        if (!code.matches("[0-9A-Fa-f]{32}") || !now.isBefore(deadline)) throw invalidInvite();
        String digest = digest(code.toLowerCase(Locale.ROOT));
        if (!invitations.contains(digest)) throw invalidInvite();
        String name = handle(input);
        if (name == null) throw new Problem(422, "账号需 3–24 位，以英文字母开头，只含字母、数字、短横线或下划线。");
        if (!fitsPassword(password) || password.codePointCount(0,password.length()) < 12)
            throw new Problem(422, "密码至少 12 个字符，不超过 72 个 UTF-8 字节，不能全为空白。");
        if (demo.userExists(name)) throw new Problem(409, "账号已被使用，请换一个。");
        // The two unique indexes arbitrate concurrent submissions. A rejected name never consumes its code.
        try {
            db.update("INSERT INTO world_member(username,password_hash,invite_digest) VALUES(?,?,?)",
                name, passwords.encode(password), digest);
        } catch (DuplicateKeyException conflict) {
            if (!db.queryForList("SELECT 1 FROM world_member WHERE invite_digest=?",Integer.class,digest).isEmpty())
                throw invalidInvite();
            throw new Problem(409, "账号已被使用，请换一个。");
        }
        return name;
    }
}
