package com.aidlc.backend.userorg.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "org_quota", schema = "user_org")
class OrgQuota {

    static final int DEFAULT_MAX_ACTIVE_JOBS = 3;
    static final int DEFAULT_MAX_JOBS_PER_MONTH = 50;

    @Id
    @Column(name = "org_id")
    private UUID orgId;

    @Column(name = "max_active_jobs", nullable = false)
    private int maxActiveJobs;

    @Column(name = "max_jobs_per_month", nullable = false)
    private int maxJobsPerMonth;

    @Column(name = "gpu_minutes_per_month")
    private Integer gpuMinutesPerMonth;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected OrgQuota() {
    }

    OrgQuota(UUID orgId, int maxActiveJobs, int maxJobsPerMonth, Integer gpuMinutesPerMonth, Instant updatedAt) {
        this.orgId = orgId;
        update(maxActiveJobs, maxJobsPerMonth, gpuMinutesPerMonth, updatedAt);
    }

    static OrgQuota defaults(UUID orgId, Instant now) {
        return new OrgQuota(orgId, DEFAULT_MAX_ACTIVE_JOBS, DEFAULT_MAX_JOBS_PER_MONTH, null, now);
    }

    void update(int maxActive, int maxPerMonth, Integer gpuMinutes, Instant now) {
        if (maxActive < 0 || maxPerMonth < 0 || (gpuMinutes != null && gpuMinutes < 0)) {
            throw new IllegalArgumentException("quota values must be >= 0");
        }
        this.maxActiveJobs = maxActive;
        this.maxJobsPerMonth = maxPerMonth;
        this.gpuMinutesPerMonth = gpuMinutes;
        this.updatedAt = now;
    }

    UUID orgId() {
        return orgId;
    }

    int maxActiveJobs() {
        return maxActiveJobs;
    }

    int maxJobsPerMonth() {
        return maxJobsPerMonth;
    }

    Integer gpuMinutesPerMonth() {
        return gpuMinutesPerMonth;
    }
}
