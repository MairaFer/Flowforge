package dev.flowforge.audit;

import dev.flowforge.audit.WorkspaceAudit.Page;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AuditController {
    private final WorkspaceAudit audit;

    AuditController(WorkspaceAudit audit) {
        this.audit = audit;
    }

    @GetMapping("/api/v1/workspaces/{workspaceId}/audit")
    ResponseEntity<Page> list(@PathVariable UUID workspaceId, @AuthenticationPrincipal Jwt principal,
                              @RequestParam(required = false) @Positive Long before,
                              @RequestParam(required = false)
                              @Pattern(regexp = "workspace|member|invitation|workflow|execution|schedule|webhook|credential")
                              String category,
                              @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(audit.list(workspaceId, UUID.fromString(principal.getSubject()), before, category, size));
    }
}
