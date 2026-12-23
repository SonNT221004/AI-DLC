package com.aidlc.backend.project.internal;

import com.aidlc.contracts.workflow.ProjectType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "project", schema = "project")
class Project {

    @Id
    private UUID id;

    @Column(name = "org_id", nullable = false)
    private UUID orgId;

    @Column(nullable = false)
    private String name;

    private String description;

    @Column(name = "repo_owner", nullable = false)
    private String repoOwner;

    @Column(name = "repo_name", nullable = false)
    private String repoName;

    @Column(name = "base_branch", nullable = false)
    private String baseBranch;

    @Column(name = "confluence_space", nullable = false)
    private String confluenceSpace;

    @Column(name = "jira_project_key", nullable = false)
    private String jiraProjectKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "declared_type")
    private ProjectType declaredType;

    @Column(name = "has_ui", nullable = false)
    private boolean hasUi;

    @Column(name = "modify_existing_only", nullable = false)
    private boolean modifyExistingOnly;

    @Column(name = "has_public_api", nullable = false)
    private boolean hasPublicApi;

    @Column(name = "created_by", nullable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Project() {
    }

    Project(UUID orgId, UUID createdBy, ProjectSpec spec, Instant now) {
        this.id = UUID.randomUUID();
        this.orgId = orgId;
        this.createdBy = createdBy;
        this.createdAt = now;
        apply(spec, now);
    }

    void apply(ProjectSpec s, Instant now) {
        this.name = s.name().trim();
        this.description = s.description();
        this.repoOwner = s.repository().owner();
        this.repoName = s.repository().name();
        this.baseBranch = s.repository().baseBranch();
        this.confluenceSpace = s.confluenceSpace();
        this.jiraProjectKey = s.jiraProjectKey();
        this.declaredType = s.declaredType();
        this.hasUi = s.hasUi();
        this.modifyExistingOnly = s.modifyExistingOnly();
        this.hasPublicApi = s.hasPublicApi();
        this.updatedAt = now;
    }

    UUID id() {
        return id;
    }

    UUID orgId() {
        return orgId;
    }

    ProjectSpec spec() {
        return new ProjectSpec(name, description,
                new com.aidlc.contracts.workflow.RepositoryRef(repoOwner, repoName, baseBranch),
                confluenceSpace, jiraProjectKey, declaredType, hasUi, modifyExistingOnly, hasPublicApi);
    }

    ProjectView view() {
        return new ProjectView(id, orgId, spec(), createdBy, createdAt, updatedAt);
    }

    record ProjectView(UUID id, UUID orgId, ProjectSpec spec, UUID createdBy, Instant createdAt, Instant updatedAt) {
    }
}
