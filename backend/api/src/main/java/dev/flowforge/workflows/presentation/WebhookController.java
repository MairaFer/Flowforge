package dev.flowforge.workflows.presentation;

import dev.flowforge.workflows.application.WebhookService;
import dev.flowforge.workflows.application.WebhookService.Call;
import dev.flowforge.workflows.application.WebhookService.Endpoint;
import dev.flowforge.workflows.application.WebhookService.Issued;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.util.List;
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
@RequestMapping("/api/v1/workspaces/{workspaceId}/webhooks")
class WebhookController {
    private final WebhookService webhooks;

    WebhookController(WebhookService webhooks) {
        this.webhooks = webhooks;
    }

    @GetMapping
    List<Endpoint> list(@PathVariable UUID workspaceId, @AuthenticationPrincipal Jwt principal,
                        @RequestParam(required = false) UUID workflowId,
                        @RequestParam(defaultValue = "0") @Min(0) int page,
                        @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return webhooks.list(workspaceId, actor(principal), workflowId, page, size);
    }

    @PostMapping
    ResponseEntity<Issued> create(@PathVariable UUID workspaceId, @AuthenticationPrincipal Jwt principal,
                                  @Valid @RequestBody Definition body) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
            .body(webhooks.create(workspaceId, actor(principal), body.toDraft()));
    }

    @PutMapping("/{id}")
    Endpoint update(@PathVariable UUID workspaceId, @PathVariable UUID id, @AuthenticationPrincipal Jwt principal,
                    @Valid @RequestBody Definition body) {
        return webhooks.update(workspaceId, actor(principal), id, body.toDraft());
    }

    @PostMapping("/{id}/rotate")
    ResponseEntity<Issued> rotate(@PathVariable UUID workspaceId, @PathVariable UUID id,
                                  @AuthenticationPrincipal Jwt principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(webhooks.rotate(workspaceId, actor(principal), id));
    }

    @GetMapping("/{id}/calls")
    List<Call> calls(@PathVariable UUID workspaceId, @PathVariable UUID id, @AuthenticationPrincipal Jwt principal,
                     @RequestParam(defaultValue = "0") @Min(0) int page,
                     @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return webhooks.calls(workspaceId, actor(principal), id, page, size);
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(@PathVariable UUID workspaceId, @PathVariable UUID id,
                                @AuthenticationPrincipal Jwt principal) {
        webhooks.delete(workspaceId, actor(principal), id);
        return ResponseEntity.noContent().build();
    }

    private static UUID actor(Jwt principal) {
        return UUID.fromString(principal.getSubject());
    }

    record Definition(@NotNull UUID workflowId, @Positive int version,
                      @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,100}") String triggerId,
                      @NotNull WebhookService.Method method, int responseStatus, boolean signingRequired,
                      boolean enabled) {
        WebhookService.Draft toDraft() {
            return new WebhookService.Draft(workflowId, version, triggerId, method, responseStatus, signingRequired, enabled);
        }
    }
}
