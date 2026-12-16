package com.st.deckpilot.auth;

import com.st.deckpilot.ai.AiException;
import com.st.deckpilot.ai.RateLimiter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Email + password accounts and bearer-token sessions. */
@Service
public class AuthService {

    public record Session(String token, CurrentUser user) {
    }

    public record UserRow(long id, String email, OffsetDateTime createdAt, OffsetDateTime lastLoginAt,
                          OffsetDateTime lastSeenAt, boolean disabled, int aiMessages, boolean hasWork,
                          boolean admin) {
    }

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]{2,}$");
    private static final SecureRandom RANDOM = new SecureRandom();
    /** A real hash to compare against when the email is unknown, so both cases take the same time. */
    private static final String DUMMY_HASH = new BCryptPasswordEncoder(10).encode("dummy-password-for-timing");

    private final JdbcClient db;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(10);
    private final Set<String> adminEmails;
    private final int sessionDays;
    private final RateLimiter attempts = new RateLimiter(10, 200, "login attempts", Clock.systemUTC());

    public AuthService(JdbcClient db,
                       @Value("${deckpilot.auth.admin-emails:}") String adminEmails,
                       @Value("${deckpilot.auth.session-days:30}") int sessionDays) {
        this.db = db;
        this.adminEmails = Arrays.stream(adminEmails.split(","))
                .map(AuthService::normalize).filter(s -> !s.isEmpty()).collect(Collectors.toUnmodifiableSet());
        this.sessionDays = sessionDays;
    }

    public boolean isAdmin(String email) {
        return adminEmails.contains(normalize(email));
    }

    // ---------------------------------------------------------------- sign up / log in

    @Transactional
    public Session signup(String rawEmail, String password, String clientKey) {
        limit(clientKey);
        String email = normalize(rawEmail);
        if (email.length() > 254 || !EMAIL.matcher(email).matches()) {
            throw new AuthException(400, "bad_email", "Enter a valid email address");
        }
        checkPassword(password);
        OffsetDateTime now = now();
        try {
            db.sql("INSERT INTO users (email, password_hash, created_at, last_login_at, last_seen_at) "
                            + "VALUES (:email, :hash, :now, :now, :now)")
                    .param("email", email).param("hash", encoder.encode(password)).param("now", now)
                    .update();
        } catch (DuplicateKeyException e) {
            throw new AuthException(409, "email_taken", "An account with this email already exists. Log in instead.");
        }
        return newSession(findId(email), email);
    }

    @Transactional
    public Session login(String rawEmail, String password, String clientKey) {
        limit(clientKey);
        String email = normalize(rawEmail);
        Optional<Map<String, Object>> row = db.sql("SELECT id, password_hash, disabled FROM users WHERE email = :email")
                .param("email", email).query().listOfRows().stream().findFirst();
        String hash = row.map(r -> (String) r.get("password_hash")).orElse(DUMMY_HASH);
        boolean ok = encoder.matches(password == null ? "" : password, hash);
        if (row.isEmpty() || !ok) {
            throw new AuthException(401, "bad_credentials", "Email or password is wrong");
        }
        if (Boolean.TRUE.equals(row.get().get("disabled"))) {
            throw new AuthException(403, "account_disabled", "This account has been disabled");
        }
        long id = ((Number) row.get().get("id")).longValue();
        db.sql("UPDATE users SET last_login_at = :now, last_seen_at = :now WHERE id = :id")
                .param("now", now()).param("id", id).update();
        return newSession(id, email);
    }

    /**
     * Makes sure the admin account exists and has the password from ADMIN_PASSWORD (at every start, so changing the
     * password means editing .env and restarting). Does nothing when no admin email or password is configured.
     * Returns a short message for the log, never the password.
     */
    @Transactional
    public String seedAdmin(String password) {
        String email = adminEmails.stream().sorted().findFirst().orElse(null);
        if (email == null || password == null || password.isBlank()) {
            return null;
        }
        checkPassword(password);
        String hash = encoder.encode(password);
        Integer n = db.sql("SELECT COUNT(*) FROM users WHERE email = :e").param("e", email).query(Integer.class).single();
        if (n == 0) {
            OffsetDateTime now = now();
            db.sql("INSERT INTO users (email, password_hash, created_at) VALUES (:e, :h, :now)")
                    .param("e", email).param("h", hash).param("now", now).update();
            return "Admin account created for " + email;
        }
        db.sql("UPDATE users SET password_hash = :h, disabled = FALSE WHERE email = :e")
                .param("h", hash).param("e", email).update();
        return "Admin account ready for " + email;
    }

    public void logout(String token) {
        if (token != null) {
            db.sql("DELETE FROM sessions WHERE token_hash = :h").param("h", sha256(token)).update();
        }
    }

    /** The user for a bearer token, or empty when the token is unknown, expired or the account is disabled. */
    public Optional<CurrentUser> resolve(String token) {
        if (token == null || token.isBlank() || token.length() > 100) {
            return Optional.empty();
        }
        OffsetDateTime now = now();
        Optional<Map<String, Object>> row = db.sql("""
                        SELECT u.id, u.email, u.disabled FROM sessions s JOIN users u ON u.id = s.user_id
                        WHERE s.token_hash = :h AND s.expires_at > :now""")
                .param("h", sha256(token)).param("now", now).query().listOfRows().stream().findFirst();
        if (row.isEmpty() || Boolean.TRUE.equals(row.get().get("disabled"))) {
            return Optional.empty();
        }
        long id = ((Number) row.get().get("id")).longValue();
        String email = (String) row.get().get("email");
        // Cheap "last active" tracking: at most one write per user every 5 minutes.
        db.sql("UPDATE users SET last_seen_at = :now WHERE id = :id AND (last_seen_at IS NULL OR last_seen_at < :cut)")
                .param("now", now).param("id", id).param("cut", now.minusMinutes(5)).update();
        return Optional.of(new CurrentUser(id, email, isAdmin(email)));
    }

    public void countAiMessage(long userId) {
        db.sql("UPDATE users SET ai_messages = ai_messages + 1 WHERE id = :id").param("id", userId).update();
    }

    // ---------------------------------------------------------------- admin

    public List<UserRow> users() {
        return db.sql("""
                        SELECT u.id, u.email, u.created_at, u.last_login_at, u.last_seen_at, u.disabled, u.ai_messages,
                               (w.user_id IS NOT NULL) AS has_work
                        FROM users u LEFT JOIN workspaces w ON w.user_id = u.id
                        ORDER BY u.created_at DESC""")
                .query((rs, i) -> new UserRow(rs.getLong("id"), rs.getString("email"),
                        rs.getObject("created_at", OffsetDateTime.class),
                        rs.getObject("last_login_at", OffsetDateTime.class),
                        rs.getObject("last_seen_at", OffsetDateTime.class),
                        rs.getBoolean("disabled"), rs.getInt("ai_messages"), rs.getBoolean("has_work"),
                        isAdmin(rs.getString("email"))))
                .list();
    }

    /** Disabling also logs the user out everywhere. Admin accounts cannot be disabled. */
    @Transactional
    public void setDisabled(long userId, boolean disabled) {
        String email = db.sql("SELECT email FROM users WHERE id = :id").param("id", userId)
                .query(String.class).optional()
                .orElseThrow(() -> new AuthException(404, "not_found", "User not found"));
        if (disabled && isAdmin(email)) {
            throw new AuthException(400, "bad_request", "Admin accounts cannot be disabled");
        }
        db.sql("UPDATE users SET disabled = :d WHERE id = :id").param("d", disabled).param("id", userId).update();
        if (disabled) {
            db.sql("DELETE FROM sessions WHERE user_id = :id").param("id", userId).update();
        }
    }

    // ---------------------------------------------------------------- helpers

    private Session newSession(long userId, String email) {
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        OffsetDateTime now = now();
        db.sql("DELETE FROM sessions WHERE expires_at < :now").param("now", now).update();
        db.sql("INSERT INTO sessions (token_hash, user_id, created_at, expires_at) VALUES (:h, :u, :now, :exp)")
                .param("h", sha256(token)).param("u", userId).param("now", now)
                .param("exp", now.plusDays(isAdmin(email) ? 365 : sessionDays)).update();
        return new Session(token, new CurrentUser(userId, email, isAdmin(email)));
    }

    private long findId(String email) {
        return db.sql("SELECT id FROM users WHERE email = :email").param("email", email).query(Long.class).single();
    }

    private void limit(String clientKey) {
        try {
            attempts.acquire("auth:" + clientKey);
        } catch (AiException e) {
            throw new AuthException(429, "rate_limited", e.getMessage());
        }
    }

    private static void checkPassword(String password) {
        if (password == null || password.length() < 8) {
            throw new AuthException(400, "weak_password", "Password must be at least 8 characters");
        }
        // BCrypt only uses the first 72 bytes; refuse longer so two different passwords cannot collide.
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new AuthException(400, "weak_password", "Password can be at most 72 characters");
        }
    }

    static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private static OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
