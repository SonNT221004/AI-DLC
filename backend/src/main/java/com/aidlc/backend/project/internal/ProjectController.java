package com.aidlc.backend.project.internal;

import com.aidlc.backend.platform.security.CurrentUser;
import com.aidlc.backend.platform.security.Role;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orgs/{orgId}/projects")
class ProjectController {

    private final ProjectService service;

    ProjectController(ProjectService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Project.ProjectView create(@PathVariable UUID orgId, @Valid @RequestBody ProjectSpec spec) {
        var user = CurrentUser.requireOrg(orgId, Role.MEMBER, Role.ADMIN);
        return service.create(orgId, user, spec);
    }

    @GetMapping
    List<Project.ProjectView> list(@PathVariable UUID orgId) {
        CurrentUser.requireOrg(orgId);
        return service.list(orgId);
    }

    @GetMapping("/{projectId}")
    Project.ProjectView get(@PathVariable UUID orgId, @PathVariable UUID projectId) {
        CurrentUser.requireOrg(orgId);
        return service.get(orgId, projectId);
    }

    @PutMapping("/{projectId}")
    Project.ProjectView update(@PathVariable UUID orgId, @PathVariable UUID projectId,
            @Valid @RequestBody ProjectSpec spec) {
        CurrentUser.requireOrg(orgId, Role.MEMBER, Role.ADMIN);
        return service.update(orgId, projectId, spec);
    }

    @DeleteMapping("/{projectId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID orgId, @PathVariable UUID projectId) {
        CurrentUser.requireOrg(orgId, Role.ADMIN);
        service.delete(orgId, projectId);
    }
}
