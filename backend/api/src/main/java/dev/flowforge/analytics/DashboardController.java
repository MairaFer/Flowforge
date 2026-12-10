package dev.flowforge.analytics;

import dev.flowforge.analytics.DashboardService.Dashboard;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class DashboardController {
    private final DashboardService dashboards;

    DashboardController(DashboardService dashboards) {
        this.dashboards = dashboards;
    }

    @GetMapping("/api/v1/workspaces/{workspaceId}/analytics")
    ResponseEntity<Dashboard> load(@PathVariable UUID workspaceId, @AuthenticationPrincipal Jwt principal,
                                   @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
                                   @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
                                   @RequestParam(defaultValue = "UTC") @NotBlank @Size(max = 100) String timeZone) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(dashboards.load(workspaceId, UUID.fromString(principal.getSubject()), from, to, timeZone));
    }
}
