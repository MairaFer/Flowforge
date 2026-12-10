package dev.flowforge.auth.application;

import dev.flowforge.security.OpaqueTokens;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class SessionService {
    public static final Duration SESSION_LIFETIME = Duration.ofDays(7);
    private static final Duration ACCESS_LIFETIME = Duration.ofMinutes(10);
    private final JdbcClient database;
    private final PasswordEncoder passwords;
    private final JwtEncoder jwt;
    private final String missingAccountHash;

    public SessionService(JdbcClient database, PasswordEncoder passwords, JwtEncoder jwt) {
        this.database = database;
        this.passwords = passwords;
        this.jwt = jwt;
        this.missingAccountHash = passwords.encode(OpaqueTokens.generate());
    }

    @Transactional
    public Tokens register(String email, String password, String displayName) {
        validatePasswordBytes(password);
        UUID userId = UUID.randomUUID();
        int created = database.sql("""
            INSERT INTO users (id, email, password_hash, display_name)
            VALUES (:id, :email, :hash, :name) ON CONFLICT (email) DO NOTHING
            """).param("id", userId).param("email", normalizeEmail(email))
            .param("hash", passwords.encode(password)).param("name", displayName.strip()).update();
        if (created == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email already registered");
        }
        return issue(userId, UUID.randomUUID(), OffsetDateTime.now(ZoneOffset.UTC).plus(SESSION_LIFETIME));
    }

    @Transactional
    public Tokens login(String email, String password) {
        validatePasswordBytes(password);
        Optional<Account> account = database.sql("SELECT id, password_hash FROM users WHERE email = :email FOR UPDATE")
            .param("email", normalizeEmail(email))
            .query((row, index) -> new Account(row.getObject("id", UUID.class), row.getString("password_hash")))
            .optional();
        boolean matches = passwords.matches(password, account.map(Account::passwordHash).orElse(missingAccountHash));
        if (!matches || account.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        }
        return issue(account.orElseThrow().id(), UUID.randomUUID(),
            OffsetDateTime.now(ZoneOffset.UTC).plus(SESSION_LIFETIME));
    }

    @Transactional
    public Optional<Tokens> refresh(String token) {
        String hash = OpaqueTokens.hash(token);
        Optional<Session> session = findAndLockSession(hash);
        if (session.isEmpty()) {
            return Optional.empty();
        }
        Session current = session.orElseThrow();
        if (current.consumed() || !current.expiresAt().isAfter(OffsetDateTime.now(ZoneOffset.UTC))) {
            revoke(current.sessionId());
            return Optional.empty();
        }
        database.sql("UPDATE refresh_tokens SET consumed_at = now() WHERE token_hash = :hash")
            .param("hash", hash).update();
        return Optional.of(issue(current.userId(), current.sessionId(), current.expiresAt()));
    }

    @Transactional
    public void logout(String token) {
        findAndLockSession(OpaqueTokens.hash(token)).ifPresent(session -> revoke(session.sessionId()));
    }

    public List<ActiveSession> list(UUID userId, UUID currentSession) {
        return database.sql("""
            SELECT session_id, expires_at FROM refresh_tokens
            WHERE user_id = :user AND consumed_at IS NULL AND expires_at > now()
            ORDER BY expires_at DESC, session_id
            """).param("user", userId).query((row, index) -> {
                UUID id = row.getObject("session_id", UUID.class);
                return new ActiveSession(id, row.getObject("expires_at", OffsetDateTime.class),
                    id.equals(currentSession));
            }).list();
    }

    public boolean isActive(UUID userId, UUID sessionId) {
        return database.sql("""
            SELECT EXISTS (
                SELECT 1 FROM refresh_tokens WHERE user_id = :user AND session_id = :session
                AND consumed_at IS NULL AND expires_at > now()
            )
            """).param("user", userId).param("session", sessionId).query(Boolean.class).single();
    }

    @Transactional
    public void revokeForUser(UUID userId, UUID sessionId) {
        database.sql("SELECT id FROM users WHERE id = :user FOR UPDATE")
            .param("user", userId).query(UUID.class).single();
        database.sql("DELETE FROM refresh_tokens WHERE user_id = :user AND session_id = :session")
            .param("user", userId).param("session", sessionId).update();
    }

    @Transactional
    public void changePassword(UUID userId, String currentPassword, String newPassword) {
        validatePasswordBytes(currentPassword);
        validatePasswordBytes(newPassword);
        String passwordHash = database.sql("SELECT password_hash FROM users WHERE id = :user FOR UPDATE")
            .param("user", userId).query(String.class).single();
        if (!passwords.matches(currentPassword, passwordHash)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Current password is incorrect");
        }
        replacePassword(userId, passwords.encode(newPassword));
    }

    // The caller holds the user row lock inside its transaction.
    void replacePassword(UUID userId, String encodedPassword) {
        database.sql("UPDATE users SET password_hash = :hash WHERE id = :user")
            .param("hash", encodedPassword).param("user", userId).update();
        database.sql("DELETE FROM refresh_tokens WHERE user_id = :user").param("user", userId).update();
        database.sql("DELETE FROM password_reset_tokens WHERE user_id = :user").param("user", userId).update();
    }

    private Optional<Session> findAndLockSession(String hash) {
        // Serialize rotations and revocations on a stable row, including replay of older tokens.
        Optional<UUID> user = database.sql("""
            SELECT u.id FROM users u JOIN refresh_tokens r ON r.user_id = u.id
            WHERE r.token_hash = :hash FOR UPDATE OF u
            """).param("hash", hash).query(UUID.class).optional();
        if (user.isEmpty()) {
            return Optional.empty();
        }
        return database.sql("""
            SELECT user_id, session_id, expires_at, consumed_at IS NOT NULL AS consumed
            FROM refresh_tokens WHERE token_hash = :hash
            """).param("hash", hash).query((row, index) -> new Session(
                row.getObject("user_id", UUID.class), row.getObject("session_id", UUID.class),
                row.getObject("expires_at", OffsetDateTime.class), row.getBoolean("consumed"))).optional();
    }

    private void revoke(UUID sessionId) {
        database.sql("DELETE FROM refresh_tokens WHERE session_id = :id").param("id", sessionId).update();
    }

    private Tokens issue(UUID userId, UUID sessionId, OffsetDateTime expiresAt) {
        String refresh = OpaqueTokens.generate();
        database.sql("""
            INSERT INTO refresh_tokens (token_hash, user_id, session_id, expires_at)
            VALUES (:hash, :user, :session, :expires)
            """).param("hash", OpaqueTokens.hash(refresh)).param("user", userId).param("session", sessionId)
            .param("expires", expiresAt).update();
        Instant now = Instant.now();
        Instant accessExpiry = now.plus(ACCESS_LIFETIME);
        if (accessExpiry.isAfter(expiresAt.toInstant())) {
            accessExpiry = expiresAt.toInstant();
        }
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer("flowforge").subject(userId.toString())
            .claim("sid", sessionId.toString()).issuedAt(now).expiresAt(accessExpiry).build();
        String access = jwt.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
            .getTokenValue();
        return new Tokens(access, refresh, Duration.between(now, expiresAt.toInstant()));
    }

    static void validatePasswordBytes(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password exceeds 72 UTF-8 bytes");
        }
    }

    private static String normalizeEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    private record Account(UUID id, String passwordHash) {}
    private record Session(UUID userId, UUID sessionId, OffsetDateTime expiresAt, boolean consumed) {}
    public record ActiveSession(UUID id, OffsetDateTime expiresAt, boolean current) {}
    public record Tokens(String access, String refresh, Duration refreshLifetime) {}
}
