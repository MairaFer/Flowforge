package dev.flowforge.auth.presentation;

import dev.flowforge.auth.application.AuthRateLimiter;
import dev.flowforge.auth.application.PasswordRecoveryService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth/password-reset")
class PasswordRecoveryController {
    private final PasswordRecoveryService recovery;
    private final AuthRateLimiter rateLimit;

    PasswordRecoveryController(PasswordRecoveryService recovery, AuthRateLimiter rateLimit) {
        this.recovery = recovery;
        this.rateLimit = rateLimit;
    }

    @PostMapping(path = "/request", consumes = "application/json")
    ResponseEntity<Void> request(@Valid @RequestBody RecoveryRequest body, HttpServletRequest request) {
        rateLimit.requestReset(body.email(), request.getRemoteAddr());
        recovery.request(body.email());
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping(path = "/confirm", consumes = "application/json")
    ResponseEntity<Void> confirm(@Valid @RequestBody Confirmation body, HttpServletRequest request) {
        rateLimit.confirmReset(request.getRemoteAddr());
        recovery.confirm(body.token(), body.newPassword());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    record RecoveryRequest(@NotBlank @Email @Size(max = 254) String email) {}
    record Confirmation(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token,
                        @NotBlank @Size(min = 12, max = 72) String newPassword) {}
}
