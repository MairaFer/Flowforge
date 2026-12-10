package dev.flowforge.users.application;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ProfileService {
    private static final RowMapper<Profile> PROFILE = (row, index) -> new Profile(
        row.getObject("id", UUID.class), row.getString("email"), row.getString("display_name"),
        row.getObject("created_at", OffsetDateTime.class));
    private final JdbcClient database;

    public ProfileService(JdbcClient database) {
        this.database = database;
    }

    public Profile get(UUID userId) {
        return database.sql("SELECT id, email, display_name, created_at FROM users WHERE id = :user")
            .param("user", userId).query(PROFILE).optional().orElseThrow(ProfileService::missingProfile);
    }

    public Profile rename(UUID userId, String displayName) {
        return database.sql("""
            UPDATE users SET display_name = :name WHERE id = :user
            RETURNING id, email, display_name, created_at
            """).param("user", userId).param("name", displayName.strip())
            .query(PROFILE).optional().orElseThrow(ProfileService::missingProfile);
    }

    private static ResponseStatusException missingProfile() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Profile unavailable");
    }

    public record Profile(UUID id, String email, String displayName, OffsetDateTime createdAt) {}
}
