package com.aidlc.backend.userorg.internal;

import com.aidlc.backend.platform.security.CurrentUser;
import com.aidlc.backend.platform.security.Role;
import com.aidlc.backend.userorg.api.MemberView;
import com.aidlc.backend.userorg.api.OrgQuotaView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orgs/{orgId}")
class OrgController {

    record AddMemberRequest(@NotBlank @Email String email, String displayName, String password, @NotNull Role role) {
    }

    record ChangeRoleRequest(@NotNull Role role) {
    }

    record QuotaRequest(@Min(0) int maxActiveJobs, @Min(0) int maxJobsPerMonth, @Min(0) Integer gpuMinutesPerMonth) {
    }

    private final UserOrgService service;

    OrgController(UserOrgService service) {
        this.service = service;
    }

    @GetMapping
    UserOrgService.OrgSummary org(@PathVariable UUID orgId) {
        CurrentUser.requireOrg(orgId);
        return service.org(orgId);
    }

    @GetMapping("/members")
    List<MemberView> members(@PathVariable UUID orgId) {
        CurrentUser.requireOrg(orgId);
        return service.members(orgId, Set.of());
    }

    @PostMapping("/members")
    @ResponseStatus(HttpStatus.CREATED)
    MemberView addMember(@PathVariable UUID orgId, @Valid @RequestBody AddMemberRequest req) {
        CurrentUser.requireOrg(orgId, Role.ADMIN);
        return service.addMember(orgId, req.email(), req.displayName(), req.password(), req.role());
    }

    @PatchMapping("/members/{userId}")
    MemberView changeRole(@PathVariable UUID orgId, @PathVariable UUID userId,
            @Valid @RequestBody ChangeRoleRequest req) {
        CurrentUser.requireOrg(orgId, Role.ADMIN);
        return service.changeRole(orgId, userId, req.role());
    }

    @DeleteMapping("/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeMember(@PathVariable UUID orgId, @PathVariable UUID userId) {
        CurrentUser.requireOrg(orgId, Role.ADMIN);
        service.removeMember(orgId, userId);
    }

    @GetMapping("/quota")
    OrgQuotaView quota(@PathVariable UUID orgId) {
        CurrentUser.requireOrg(orgId);
        return service.quota(orgId);
    }

    @PutMapping("/quota")
    OrgQuotaView updateQuota(@PathVariable UUID orgId, @Valid @RequestBody QuotaRequest req) {
        CurrentUser.requireOrg(orgId, Role.ADMIN);
        return service.updateQuota(orgId, req.maxActiveJobs(), req.maxJobsPerMonth(), req.gpuMinutesPerMonth());
    }
}
