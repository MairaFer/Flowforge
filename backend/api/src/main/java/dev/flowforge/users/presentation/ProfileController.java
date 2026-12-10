package dev.flowforge.users.presentation;

import dev.flowforge.users.application.ProfileService;
import dev.flowforge.users.application.ProfileService.Profile;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users/me")
class ProfileController {
    private final ProfileService profiles;

    ProfileController(ProfileService profiles) {
        this.profiles = profiles;
    }

    @GetMapping
    ResponseEntity<Profile> get(@AuthenticationPrincipal Jwt principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(profiles.get(UUID.fromString(principal.getSubject())));
    }

    @PutMapping
    ResponseEntity<Profile> update(@AuthenticationPrincipal Jwt principal, @Valid @RequestBody ProfileUpdate update) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(profiles.rename(UUID.fromString(principal.getSubject()), update.displayName()));
    }

    record ProfileUpdate(@NotBlank @Size(max = 100) String displayName) {}
}
