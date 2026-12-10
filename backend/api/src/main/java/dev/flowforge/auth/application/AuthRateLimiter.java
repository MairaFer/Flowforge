package dev.flowforge.auth.application;

import dev.flowforge.security.OpaqueTokens;
import java.util.Locale;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AuthRateLimiter {
    private final JdbcClient database;

    AuthRateLimiter(JdbcClient database) {
        this.database = database;
    }

    public void register(String address) {
        requireBudget("REGISTER", "ADDRESS", address, 60);
    }

    public void login(String email, String address) {
        requireBudget("LOGIN", "ADDRESS", address, 60);
        requireBudget("LOGIN", "ACCOUNT", email.strip().toLowerCase(Locale.ROOT), 10);
    }

    public void requestReset(String email, String address) {
        requireBudget("RESET_REQUEST", "ADDRESS", address, 30);
        requireBudget("RESET_REQUEST", "ACCOUNT", email.strip().toLowerCase(Locale.ROOT), 3);
    }

    public void confirmReset(String address) {
        requireBudget("RESET_CONFIRM", "ADDRESS", address, 20);
    }

    private void requireBudget(String operation, String scope, String subject, int maximum) {
        boolean allowed = database.sql("""
            INSERT INTO auth_rate_limits (operation, scope, subject_hash, window_start, attempts)
            VALUES (:operation, :scope, :subject,
                date_bin(interval '15 minutes', statement_timestamp(), timestamptz '2000-01-01 00:00:00+00'), 1)
            ON CONFLICT (operation, scope, subject_hash, window_start) DO UPDATE
            SET attempts = auth_rate_limits.attempts + 1
            WHERE auth_rate_limits.attempts < :maximum
            RETURNING attempts
            """).param("operation", operation).param("scope", scope)
            .param("subject", OpaqueTokens.hash(subject)).param("maximum", maximum)
            .query(Integer.class).optional().isPresent();
        if (!allowed) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many attempts") {
                @Override
                public HttpHeaders getHeaders() {
                    HttpHeaders headers = new HttpHeaders();
                    headers.set(HttpHeaders.RETRY_AFTER, "900");
                    return headers;
                }
            };
        }
    }
}
