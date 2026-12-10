package dev.flowforge.auth.application;

import dev.flowforge.security.OpaqueTokens;
import java.util.Locale;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PasswordRecoveryService {
    private final JdbcClient database;
    private final PasswordEncoder passwords;
    private final ApplicationEventPublisher events;
    private final SessionService sessions;

    PasswordRecoveryService(JdbcClient database, PasswordEncoder passwords, ApplicationEventPublisher events,
                            SessionService sessions) {
        this.database = database;
        this.passwords = passwords;
        this.events = events;
        this.sessions = sessions;
    }

    @Transactional
    public void request(String email) {
        String recipient = email.strip().toLowerCase(Locale.ROOT);
        String token = OpaqueTokens.generate();
        int inserted = database.sql("""
            WITH account AS (SELECT id FROM users WHERE email = :email FOR UPDATE)
            INSERT INTO password_reset_tokens (user_id, token_hash, expires_at)
            SELECT id, :hash, statement_timestamp() + interval '30 minutes' FROM account
            ON CONFLICT (user_id) DO UPDATE
            SET token_hash = EXCLUDED.token_hash, expires_at = EXCLUDED.expires_at
            """).param("email", recipient).param("hash", OpaqueTokens.hash(token)).update();
        if (inserted > 0) {
            events.publishEvent(new Requested(recipient, token));
        }
    }

    @Transactional
    public void confirm(String token, String newPassword) {
        SessionService.validatePasswordBytes(newPassword);
        String hash = OpaqueTokens.hash(token);
        UUID userId = database.sql("""
            SELECT u.id FROM users u JOIN password_reset_tokens r ON r.user_id = u.id
            WHERE r.token_hash = :hash AND r.expires_at > statement_timestamp() FOR UPDATE OF u
            """).param("hash", hash).query(UUID.class).optional().orElseThrow(PasswordRecoveryService::invalidToken);
        int consumed = database.sql("""
            DELETE FROM password_reset_tokens
            WHERE user_id = :user AND token_hash = :hash AND expires_at > statement_timestamp()
            """).param("user", userId).param("hash", hash).update();
        if (consumed == 0) {
            throw invalidToken();
        }
        sessions.replacePassword(userId, passwords.encode(newPassword));
    }

    private static ResponseStatusException invalidToken() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid or expired recovery code");
    }

    public record Requested(String recipient, String token) {}
}
