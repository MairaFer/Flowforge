package dev.flowforge.auth.presentation;

import dev.flowforge.auth.application.AuthRateLimiter;
import dev.flowforge.auth.application.SessionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
class AuthController {
    private static final String COOKIE = "__Secure-flowforge-refresh";
    private static final String SESSION_HEADER = "X-FlowForge-Session=1";
    private final SessionService sessions;
    private final AuthRateLimiter rateLimit;

    AuthController(SessionService sessions, AuthRateLimiter rateLimit) {
        this.sessions = sessions;
        this.rateLimit = rateLimit;
    }

    @PostMapping(path = "/register", consumes = "application/json")
    ResponseEntity<AccessToken> register(@Valid @RequestBody Registration body, HttpServletRequest request) {
        rateLimit.register(request.getRemoteAddr());
        return responses(HttpStatus.CREATED, sessions.register(body.email(), body.password(), body.displayName()));
    }

    @PostMapping(path = "/login", consumes = "application/json")
    ResponseEntity<AccessToken> login(@Valid @RequestBody Login body, HttpServletRequest request) {
        rateLimit.login(body.email(), request.getRemoteAddr());
        return responses(HttpStatus.OK, sessions.login(body.email(), body.password()));
    }

    @PostMapping(path = "/refresh", headers = SESSION_HEADER)
    ResponseEntity<AccessToken> refresh(@CookieValue(name = COOKIE, defaultValue = "") String token) {
        return sessions.refresh(token).map(tokens -> responses(HttpStatus.OK, tokens))
            .orElseGet(() -> ResponseEntity.status(HttpStatus.UNAUTHORIZED).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO)).build());
    }

    @PostMapping(path = "/logout", headers = SESSION_HEADER)
    ResponseEntity<Void> logout(@CookieValue(name = COOKIE, defaultValue = "") String token) {
        sessions.logout(token);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore())
            .header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO)).build();
    }

    @GetMapping("/sessions")
    ResponseEntity<List<SessionService.ActiveSession>> listSessions(@AuthenticationPrincipal Jwt principal) {
        UUID current = UUID.fromString(principal.getClaimAsString("sid"));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(sessions.list(UUID.fromString(principal.getSubject()), current));
    }

    @DeleteMapping("/sessions/{id}")
    ResponseEntity<Void> revokeSession(@AuthenticationPrincipal Jwt principal, @PathVariable UUID id) {
        sessions.revokeForUser(UUID.fromString(principal.getSubject()), id);
        ResponseEntity.HeadersBuilder<?> response = ResponseEntity.noContent().cacheControl(CacheControl.noStore());
        if (id.toString().equals(principal.getClaimAsString("sid"))) {
            response.header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO));
        }
        return response.build();
    }

    @PostMapping(path = "/password", consumes = "application/json")
    ResponseEntity<Void> changePassword(@AuthenticationPrincipal Jwt principal,
                                        @Valid @RequestBody PasswordChange request) {
        sessions.changePassword(UUID.fromString(principal.getSubject()), request.currentPassword(), request.newPassword());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore())
            .header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO)).build();
    }

    private ResponseEntity<AccessToken> responses(HttpStatus status, SessionService.Tokens tokens) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
            .header(HttpHeaders.SET_COOKIE, cookie(tokens.refresh(), tokens.refreshLifetime()))
            .body(new AccessToken(tokens.access()));
    }

    private static String cookie(String token, Duration lifetime) {
        return ResponseCookie.from(COOKIE, token).httpOnly(true).secure(true).sameSite("Strict")
            .path("/api/v1/auth").maxAge(lifetime).build().toString();
    }

    record Registration(@NotBlank @Email @Size(max = 254) String email,
                        @NotBlank @Size(min = 12, max = 72) String password,
                        @NotBlank @Size(max = 100) String displayName) {}
    record Login(@NotBlank @Email @Size(max = 254) String email,
                 @NotBlank @Size(max = 72) String password) {}
    record AccessToken(String accessToken) {}
    record PasswordChange(@NotBlank @Size(max = 72) String currentPassword,
                          @NotBlank @Size(min = 12, max = 72) String newPassword) {}
}
