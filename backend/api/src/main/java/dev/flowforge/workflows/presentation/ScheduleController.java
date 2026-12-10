package dev.flowforge.workflows.presentation;

import dev.flowforge.workflows.application.ScheduleService;
import dev.flowforge.workflows.application.ScheduleService.Schedule;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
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
@RequestMapping("/api/v1/workspaces/{workspaceId}/schedules")
class ScheduleController {
    private final ScheduleService schedules;

    ScheduleController(ScheduleService schedules) {
        this.schedules = schedules;
    }

    @GetMapping
    List<Schedule> list(@PathVariable UUID workspaceId, @AuthenticationPrincipal Jwt principal,
                        @RequestParam(required = false) UUID workflowId,
                        @RequestParam(defaultValue = "0") @Min(0) int page,
                        @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return schedules.list(workspaceId, actor(principal), workflowId, page, size);
    }

    @GetMapping("/{id}")
    Schedule get(@PathVariable UUID workspaceId, @PathVariable UUID id, @AuthenticationPrincipal Jwt principal) {
        return schedules.get(workspaceId, actor(principal), id);
    }

    @PostMapping
    ResponseEntity<Schedule> create(@PathVariable UUID workspaceId, @AuthenticationPrincipal Jwt principal,
                                    @Valid @RequestBody ScheduleDraft body) {
        Schedule created = schedules.create(workspaceId, actor(principal), body.toDraft());
        return ResponseEntity.created(URI.create("/api/v1/workspaces/" + workspaceId + "/schedules/" + created.id()))
            .body(created);
    }

    @PutMapping("/{id}")
    Schedule update(@PathVariable UUID workspaceId, @PathVariable UUID id, @AuthenticationPrincipal Jwt principal,
                    @Valid @RequestBody ScheduleDraft body) {
        return schedules.update(workspaceId, actor(principal), id, body.toDraft());
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> delete(@PathVariable UUID workspaceId, @PathVariable UUID id,
                                @AuthenticationPrincipal Jwt principal) {
        schedules.delete(workspaceId, actor(principal), id);
        return ResponseEntity.noContent().build();
    }

    private static UUID actor(Jwt principal) {
        return UUID.fromString(principal.getSubject());
    }

    record ScheduleDraft(@NotNull UUID workflowId, @Positive int version,
                         @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,100}") String triggerId,
                         @NotNull ScheduleService.Mode mode, @Min(1) @Max(525600) Integer intervalMinutes,
                         @Size(max = 120) String cron, @NotBlank @Size(max = 100) String timeZone, boolean enabled) {
        ScheduleService.Draft toDraft() {
            return new ScheduleService.Draft(workflowId, version, triggerId, mode, intervalMinutes, cron, timeZone, enabled);
        }
    }
}
