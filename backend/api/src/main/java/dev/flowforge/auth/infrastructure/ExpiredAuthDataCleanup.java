package dev.flowforge.auth.infrastructure;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class ExpiredAuthDataCleanup {
    private final JdbcClient database;

    ExpiredAuthDataCleanup(JdbcClient database) {
        this.database = database;
    }

    @Scheduled(initialDelay = 300_000, fixedDelay = 300_000)
    void purgeExpiredData() {
        database.sql("DELETE FROM auth_rate_limits WHERE window_start < now() - interval '30 minutes'").update();
        database.sql("DELETE FROM password_reset_tokens WHERE expires_at <= now()").update();
        database.sql("DELETE FROM refresh_tokens WHERE expires_at <= now()").update();
    }
}
