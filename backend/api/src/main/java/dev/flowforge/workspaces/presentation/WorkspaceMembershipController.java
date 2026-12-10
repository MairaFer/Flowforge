package dev.flowforge.workspaces.presentation;

import dev.flowforge.workspaces.application.WorkspaceInvitationService;
import dev.flowforge.workspaces.application.WorkspaceInvitationService.Invitation;
import dev.flowforge.workspaces.application.WorkspaceInvitationService.IssuedInvitation;
import dev.flowforge.workspaces.application.WorkspaceMemberService;
import dev.flowforge.workspaces.application.WorkspaceMemberService.Member;
import dev.flowforge.workspaces.domain.WorkspaceRole;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}")
class WorkspaceMembershipController {
    private final WorkspaceMemberService members;
    private final WorkspaceInvitationService invitations;

    WorkspaceMembershipController(WorkspaceMemberService members, WorkspaceInvitationService invitations) {
        this.members = members;
        this.invitations = invitations;
    }

    @GetMapping("/members")
    List<Member> listMembers(@PathVariable UUID workspaceId, @AuthenticationPrincipal Jwt principal,
                             @RequestParam(defaultValue = "0") @Min(0) int page,
                             @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return members.list(workspaceId, actor(principal), page, size);
    }

    @PutMapping("/members/{memberId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changeRole(@PathVariable UUID workspaceId, @PathVariable UUID memberId,
                    @AuthenticationPrincipal Jwt principal, @Valid @RequestBody RoleChange request) {
        members.update(workspaceId, actor(principal), memberId, request.role());
    }

    @DeleteMapping("/members/{memberId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeMember(@PathVariable UUID workspaceId, @PathVariable UUID memberId,
                      @AuthenticationPrincipal Jwt principal) {
        members.remove(workspaceId, actor(principal), memberId);
    }

    @GetMapping("/invitations")
    ResponseEntity<List<Invitation>> listInvitations(@PathVariable UUID workspaceId,
                                                     @AuthenticationPrincipal Jwt principal,
                                                     @RequestParam(defaultValue = "0") @Min(0) int page,
                                                     @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(invitations.list(workspaceId, actor(principal), page, size));
    }

    @PostMapping("/invitations")
    ResponseEntity<IssuedInvitation> createInvitation(@PathVariable UUID workspaceId,
                                                      @AuthenticationPrincipal Jwt principal,
                                                      @Valid @RequestBody InvitationRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
            .body(invitations.create(workspaceId, actor(principal), request.email(), request.role()));
    }

    @DeleteMapping("/invitations/{invitationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revokeInvitation(@PathVariable UUID workspaceId, @PathVariable UUID invitationId,
                          @AuthenticationPrincipal Jwt principal) {
        invitations.revoke(workspaceId, actor(principal), invitationId);
    }

    @PostMapping("/invitations/accept")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void acceptInvitation(@PathVariable UUID workspaceId, @AuthenticationPrincipal Jwt principal,
                          @Valid @RequestBody Acceptance request) {
        invitations.accept(workspaceId, actor(principal), request.token());
    }

    private static UUID actor(Jwt principal) {
        return UUID.fromString(principal.getSubject());
    }

    record RoleChange(@NotNull WorkspaceRole role) {}
    record InvitationRequest(@NotBlank @Email @Size(max = 254) String email, @NotNull WorkspaceRole role) {}
    record Acceptance(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token) {}
}
