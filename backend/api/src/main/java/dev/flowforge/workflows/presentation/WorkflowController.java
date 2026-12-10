package dev.flowforge.workflows.presentation;

import com.fasterxml.jackson.databind.JsonNode;
import dev.flowforge.workflows.application.WorkflowService;
import dev.flowforge.workflows.application.WorkflowService.Execution;
import dev.flowforge.workflows.application.WorkflowService.ExecutionSummary;
import dev.flowforge.workflows.application.WorkflowService.Progress;
import dev.flowforge.workflows.application.WorkflowService.State;
import dev.flowforge.workflows.application.WorkflowService.Timeline;
import dev.flowforge.workflows.application.WorkflowService.Validation;
import dev.flowforge.workflows.application.WorkflowService.Version;
import dev.flowforge.workflows.application.WorkflowService.VersionSummary;
import dev.flowforge.workflows.application.WorkflowService.Workflow;
import dev.flowforge.workflows.application.WorkflowService.WorkflowSummary;
import dev.flowforge.workflows.domain.WorkflowDefinition;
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
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1")
class WorkflowController {
    private final WorkflowService workflows;
    private final ExecutionEventStream streams;

    WorkflowController(WorkflowService workflows, ExecutionEventStream streams) {
        this.workflows = workflows;
        this.streams = streams;
    }

    @GetMapping("/workspaces/{workspaceId}/workflows")
    List<WorkflowSummary> list(@PathVariable UUID workspaceId, @AuthenticationPrincipal Jwt principal,
                                @RequestParam(defaultValue = "0") @Min(0) int page,
                                @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size,
                                @RequestParam(defaultValue = "") @Size(max = 100) String q,
                                @RequestParam(required = false) State state,
                                @RequestParam(defaultValue = "") @Size(max = 32) String tag,
                                @RequestParam(defaultValue = "UPDATED") WorkflowSort sort) {
        return workflows.list(workspaceId, actor(principal), page, size, q, state, tag, sort == WorkflowSort.NAME);
    }

    @PostMapping("/workspaces/{workspaceId}/workflows/import")
    ResponseEntity<Workflow> importDraft(@PathVariable UUID workspaceId, @AuthenticationPrincipal Jwt principal,
                                         @Valid @RequestBody WorkflowFile file) {
        Workflow workflow = workflows.importDraft(workspaceId, actor(principal), file.name(),
            description(file.description()), file.definition(), file.tags());
        return ResponseEntity.created(URI.create("/api/v1/workflows/" + workflow.id())).body(workflow);
    }

    @GetMapping("/workflows/{id}/export")
    ResponseEntity<WorkflowFile> exportDraft(@PathVariable UUID id, @AuthenticationPrincipal Jwt principal) {
        Workflow workflow = workflows.get(id, actor(principal));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new WorkflowFile(1, workflow.name(),
            workflow.description(), workflow.tags(), workflow.draft()));
    }

    @PutMapping("/workflows/{id}/tags")
    Workflow tags(@PathVariable UUID id, @AuthenticationPrincipal Jwt principal, @Valid @RequestBody Tags body) {
        return workflows.setTags(id, actor(principal), body.tags());
    }

    @PostMapping("/workspaces/{workspaceId}/workflows")
    ResponseEntity<Workflow> create(@PathVariable UUID workspaceId, @AuthenticationPrincipal Jwt principal,
                                    @Valid @RequestBody Metadata draft) {
        Workflow workflow = workflows.create(workspaceId, actor(principal), draft.name(), description(draft.description()));
        return ResponseEntity.created(URI.create("/api/v1/workflows/" + workflow.id())).body(workflow);
    }

    @GetMapping("/workflows/{id}")
    Workflow get(@PathVariable UUID id, @AuthenticationPrincipal Jwt principal) {
        return workflows.get(id, actor(principal));
    }

    @PostMapping("/workflows/{id}/duplicate")
    ResponseEntity<Workflow> duplicate(@PathVariable UUID id, @AuthenticationPrincipal Jwt principal,
                                        @Valid @RequestBody Duplicate draft) {
        Workflow workflow = workflows.duplicate(id, actor(principal), draft.name());
        return ResponseEntity.created(URI.create("/api/v1/workflows/" + workflow.id())).body(workflow);
    }

    @PutMapping("/workflows/{id}/state")
    Workflow state(@PathVariable UUID id, @AuthenticationPrincipal Jwt principal, @Valid @RequestBody StateChange body) {
        return workflows.setState(id, actor(principal), body.state());
    }

    @PutMapping("/workflows/{id}/draft")
    Workflow save(@PathVariable UUID id, @AuthenticationPrincipal Jwt principal, @Valid @RequestBody Draft draft) {
        return workflows.save(id, actor(principal), draft.expectedRevision(), draft.name(), description(draft.description()),
            draft.definition());
    }

    @PostMapping("/workflows/{id}/validate")
    Validation validate(@PathVariable UUID id, @AuthenticationPrincipal Jwt principal,
                        @Valid @RequestBody(required = false) WorkflowDefinition definition) {
        return workflows.validate(id, actor(principal), definition);
    }

    @PostMapping("/workflows/{id}/publish")
    Version publish(@PathVariable UUID id, @AuthenticationPrincipal Jwt principal, @Valid @RequestBody Revision revision) {
        return workflows.publish(id, actor(principal), revision.expectedRevision());
    }

    @GetMapping("/workflows/{id}/versions")
    List<VersionSummary> versions(@PathVariable UUID id, @AuthenticationPrincipal Jwt principal,
                                  @RequestParam(defaultValue = "0") @Min(0) int page,
                                  @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return workflows.versions(id, actor(principal), page, size);
    }

    @GetMapping("/workflows/{id}/versions/{version}")
    Version version(@PathVariable UUID id, @PathVariable @Positive int version, @AuthenticationPrincipal Jwt principal) {
        return workflows.version(id, actor(principal), version);
    }

    @PostMapping("/workflows/{id}/versions/{version}/restore")
    Workflow restore(@PathVariable UUID id, @PathVariable @Positive int version, @AuthenticationPrincipal Jwt principal,
                     @Valid @RequestBody Revision revision) {
        return workflows.restore(id, actor(principal), version, revision.expectedRevision());
    }

    @PostMapping("/workflows/{id}/execute")
    ResponseEntity<Execution> execute(@PathVariable UUID id, @AuthenticationPrincipal Jwt principal,
                                      @Valid @RequestBody ManualExecution request) {
        Execution execution = workflows.execute(id, actor(principal), request.version(), request.triggerId(),
            request.payload());
        URI location = URI.create("/api/v1/workflows/" + id + "/executions/" + execution.id());
        return ResponseEntity.created(location).cacheControl(CacheControl.noStore()).body(execution);
    }

    @GetMapping("/workflows/{id}/executions")
    List<ExecutionSummary> executions(@PathVariable UUID id, @AuthenticationPrincipal Jwt principal,
                                       @RequestParam(defaultValue = "0") @Min(0) int page,
                                       @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return workflows.executions(id, actor(principal), page, size);
    }

    @PostMapping("/workflows/{id}/execute/async")
    ResponseEntity<Execution> enqueue(@PathVariable UUID id, @AuthenticationPrincipal Jwt principal,
                                      @Valid @RequestBody ManualExecution request) {
        Execution execution = workflows.enqueue(id, actor(principal), request.version(), request.triggerId(),
            request.payload());
        return acceptedExecution(id, execution);
    }

    @PostMapping("/workflows/{id}/executions/{executionId}/retry")
    ResponseEntity<Execution> replay(@PathVariable UUID id, @PathVariable UUID executionId,
                                     @AuthenticationPrincipal Jwt principal) {
        return acceptedExecution(id, workflows.replay(id, actor(principal), executionId));
    }

    private static ResponseEntity<Execution> acceptedExecution(UUID id, Execution execution) {
        URI location = URI.create("/api/v1/workflows/" + id + "/executions/" + execution.id());
        return ResponseEntity.accepted().location(location).cacheControl(CacheControl.noStore()).body(execution);
    }

    @GetMapping("/workflows/{id}/executions/{executionId}")
    ResponseEntity<Execution> execution(@PathVariable UUID id, @PathVariable UUID executionId,
                                        @AuthenticationPrincipal Jwt principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(workflows.execution(id, actor(principal), executionId));
    }

    @GetMapping("/workflows/{id}/executions/{executionId}/progress")
    ResponseEntity<Progress> progress(@PathVariable UUID id, @PathVariable UUID executionId,
                                      @AuthenticationPrincipal Jwt principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(workflows.executionProgress(id, actor(principal), executionId));
    }

    @GetMapping("/workflows/{id}/executions/{executionId}/timeline")
    ResponseEntity<Timeline> timeline(@PathVariable UUID id, @PathVariable UUID executionId,
                                      @AuthenticationPrincipal Jwt principal,
                                      @RequestParam(required = false) @Positive Long before,
                                      @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(workflows.timeline(id, actor(principal), executionId, before, size));
    }

    @PostMapping("/workflows/{id}/executions/{executionId}/cancel")
    ResponseEntity<Progress> cancel(@PathVariable UUID id, @PathVariable UUID executionId,
                                    @AuthenticationPrincipal Jwt principal) {
        UUID user = actor(principal);
        workflows.cancel(id, user, executionId);
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
            .body(workflows.executionProgress(id, user, executionId));
    }

    @GetMapping(path = "/workflows/{id}/executions/{executionId}/events",
                produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    ResponseEntity<SseEmitter> events(@PathVariable UUID id, @PathVariable UUID executionId,
                                      @AuthenticationPrincipal Jwt principal) {
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM)
            .cacheControl(CacheControl.noStore()).header("X-Accel-Buffering", "no")
            .body(streams.open(id, executionId, principal));
    }

    private static UUID actor(Jwt principal) {
        return UUID.fromString(principal.getSubject());
    }

    private static String description(String value) {
        return value == null ? "" : value;
    }

    record Metadata(@NotBlank @Size(max = 100) String name, @Size(max = 1000) String description) {}

    record Draft(@Positive long expectedRevision, @NotBlank @Size(max = 100) String name,
                 @Size(max = 1000) String description, @NotNull @Valid WorkflowDefinition definition) {}

    record Revision(@Positive long expectedRevision) {}
    enum WorkflowSort { UPDATED, NAME }
    record Tags(@NotNull @Size(max = 10) List<@NotBlank @Size(max = 32) String> tags) {}
    record WorkflowFile(@NotNull @Min(1) @Max(1) Integer formatVersion,
                        @NotBlank @Size(max = 100) String name, @Size(max = 1000) String description,
                        @NotNull @Size(max = 10) List<@NotBlank @Size(max = 32) String> tags,
                        @NotNull @Valid WorkflowDefinition definition) {}
    record Duplicate(@NotBlank @Size(max = 100) String name) {}
    record StateChange(@NotNull State state) {}

    record ManualExecution(@Positive int version, @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,100}") String triggerId,
                           JsonNode payload) {}
}
