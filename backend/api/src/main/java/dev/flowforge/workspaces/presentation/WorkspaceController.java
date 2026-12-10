package dev.flowforge.workspaces.presentation;

import dev.flowforge.workspaces.application.WorkspaceService;
import dev.flowforge.workspaces.application.WorkspaceService.Workspace;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
import java.util.UUID;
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
@RequestMapping("/api/v1/workspaces")
class WorkspaceController {
    private final WorkspaceService workspaces;

    WorkspaceController(WorkspaceService workspaces) {
        this.workspaces = workspaces;
    }

    @PostMapping
    ResponseEntity<Workspace> create(@AuthenticationPrincipal Jwt principal, @Valid @RequestBody Draft draft) {
        Workspace workspace = workspaces.create(actor(principal), draft.name(), draft.description());
        return ResponseEntity.created(URI.create("/api/v1/workspaces/" + workspace.id())).body(workspace);
    }

    @GetMapping
    List<Workspace> list(@AuthenticationPrincipal Jwt principal,
                         @RequestParam(defaultValue = "0") @Min(0) int page,
                         @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return workspaces.list(actor(principal), page, size);
    }

    @GetMapping("/{id}")
    Workspace get(@AuthenticationPrincipal Jwt principal, @PathVariable UUID id) {
        return workspaces.get(actor(principal), id);
    }

    @PutMapping("/{id}")
    Workspace update(@AuthenticationPrincipal Jwt principal, @PathVariable UUID id, @Valid @RequestBody Draft draft) {
        return workspaces.update(actor(principal), id, draft.name(), draft.description());
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt principal, @PathVariable UUID id) {
        workspaces.delete(actor(principal), id);
        return ResponseEntity.noContent().build();
    }

    private UUID actor(Jwt principal) {
        return UUID.fromString(principal.getSubject());
    }

    record Draft(@NotBlank @Size(max = 100) String name, @Size(max = 1000) String description) {
        Draft {
            description = description == null ? "" : description;
        }
    }
}
