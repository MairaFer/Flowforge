package dev.flowforge.credentials;

import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public enum CredentialKind {
    API_KEY(Set.of("headerName", "key")),
    BEARER(Set.of("token")),
    BASIC(Set.of("username", "password")),
    SMTP(Set.of("host", "port", "username", "password")),
    POSTGRES(Set.of("host", "port", "database", "username", "password")),
    WEBHOOK_SECRET(Set.of("secret"));

    private final Set<String> fields;

    CredentialKind(Set<String> fields) {
        this.fields = fields;
    }

    void validate(Map<String, String> value) {
        if (value == null || !value.keySet().equals(fields)
            || value.values().stream().anyMatch(field -> field == null || field.isBlank() || field.length() > 2048)) {
            throw invalid();
        }
        if (this == API_KEY && !value.get("headerName").matches("[A-Za-z0-9!#$%&'*+.^_`|~-]{1,100}")) {
            throw invalid();
        }
        if (this == SMTP || this == POSTGRES) {
            String port = value.get("port");
            if (!port.matches("[1-9][0-9]{0,4}") || Integer.parseInt(port) > 65535) {
                throw invalid();
            }
        }
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid fields for credential type");
    }
}
