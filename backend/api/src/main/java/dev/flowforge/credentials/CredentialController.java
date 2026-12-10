package dev.flowforge.credentials;

import dev.flowforge.credentials.CredentialService.Metadata;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/credentials")
class CredentialController {
    private final CredentialService credentials;

    CredentialController(CredentialService credentials) {
        this.credentials = credentials;
    }

    @GetMapping
    ResponseEntity<List<Metadata>> list(@PathVariable UUID workspaceId, @AuthenticationPrincipal Jwt principal,
                                        @RequestParam(defaultValue = "0") @Min(0) int page,
                                        @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(credentials.list(workspaceId, actor(principal), page, size));
    }

    @PostMapping
    ResponseEntity<Metadata> create(@PathVariable UUID workspaceId, @AuthenticationPrincipal Jwt principal,
                                     @Valid @RequestBody Create body) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
            .body(credentials.create(workspaceId, actor(principal), body.name(), body.kind(), body.value()));
    }

    @PutMapping("/{id}")
    ResponseEntity<Metadata> update(@PathVariable UUID workspaceId, @PathVariable UUID id,
                                     @AuthenticationPrincipal Jwt principal, @Valid @RequestBody Update body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(credentials.update(workspaceId, actor(principal), id, body.name(), body.value()));
    }

    @PostMapping("/{id}/rekey")
    ResponseEntity<Metadata> rekey(@PathVariable UUID workspaceId, @PathVariable UUID id,
                                    @AuthenticationPrincipal Jwt principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(credentials.rekey(workspaceId, actor(principal), id));
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(@PathVariable UUID workspaceId, @PathVariable UUID id,
                                @AuthenticationPrincipal Jwt principal) {
        credentials.delete(workspaceId, actor(principal), id);
        return ResponseEntity.noContent().build();
    }

    private static UUID actor(Jwt principal) {
        return UUID.fromString(principal.getSubject());
    }

    record Create(@NotBlank @Size(max = 100) String name, @NotNull CredentialKind kind,
                  Map<String, String> value) {}

    record Update(@NotBlank @Size(max = 100) String name, Map<String, String> value) {}
}
