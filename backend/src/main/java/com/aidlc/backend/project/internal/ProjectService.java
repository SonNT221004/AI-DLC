package com.aidlc.backend.project.internal;

import com.aidlc.backend.platform.security.CurrentUser;
import com.aidlc.backend.platform.web.ApiException;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ProjectService {

    private static final UUID NONE = new UUID(0, 0);

    private final ProjectRepository projects;
    private final JobRepository jobs;
    private final Clock clock;

    ProjectService(ProjectRepository projects, JobRepository jobs, Clock clock) {
        this.projects = projects;
        this.jobs = jobs;
        this.clock = clock;
    }

    @Transactional
    Project.ProjectView create(UUID orgId, CurrentUser user, ProjectSpec spec) {
        if (projects.nameTaken(orgId, spec.name().trim(), NONE)) {
            throw ApiException.conflict("project name already used: " + spec.name());
        }
        return projects.save(new Project(orgId, user.userId(), spec, clock.instant())).view();
    }

    @Transactional(readOnly = true)
    List<Project.ProjectView> list(UUID orgId) {
        return projects.findByOrg(orgId).stream().map(Project::view).toList();
    }

    @Transactional(readOnly = true)
    Project.ProjectView get(UUID orgId, UUID projectId) {
        return require(orgId, projectId).view();
    }

    @Transactional
    Project.ProjectView update(UUID orgId, UUID projectId, ProjectSpec spec) {
        Project p = require(orgId, projectId);
        if (projects.nameTaken(orgId, spec.name().trim(), projectId)) {
            throw ApiException.conflict("project name already used: " + spec.name());
        }
        if (jobs.hasActiveJob(projectId)) {
            // Job đang chạy đã nhận cấu hình lúc start; đổi giữa chừng gây lệch giữa DB và workflow.
            throw ApiException.conflict("project has a running job");
        }
        p.apply(spec, clock.instant());
        return p.view();
    }

    @Transactional
    void delete(UUID orgId, UUID projectId) {
        Project p = require(orgId, projectId);
        if (!jobs.findByProject(projectId).isEmpty()) {
            throw ApiException.conflict("project has jobs; it cannot be deleted");
        }
        projects.delete(p);
    }

    Project require(UUID orgId, UUID projectId) {
        return projects.findInOrg(orgId, projectId).orElseThrow(() -> ApiException.notFound("project not found"));
    }
}
