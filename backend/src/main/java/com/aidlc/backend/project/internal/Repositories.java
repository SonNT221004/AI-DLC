package com.aidlc.backend.project.internal;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface ProjectRepository extends JpaRepository<Project, UUID> {

    @Query("select p from Project p where p.orgId = :orgId order by p.createdAt")
    List<Project> findByOrg(UUID orgId);

    @Query("select p from Project p where p.id = :id and p.orgId = :orgId")
    Optional<Project> findInOrg(UUID orgId, UUID id);

    @Query("select count(p) > 0 from Project p where p.orgId = :orgId and lower(p.name) = lower(:name) and p.id <> :exceptId")
    boolean nameTaken(UUID orgId, String name, UUID exceptId);
}

interface JobRepository extends JpaRepository<Job, UUID> {

    /** Khóa dòng job trong transaction hiện tại (đồng bộ trạng thái workflow tuần tự theo job). */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from Job j where j.id = :id")
    Optional<Job> lockById(UUID id);

    @Query("select j from Job j where j.id = :id and j.orgId = :orgId")
    Optional<Job> findInOrg(UUID orgId, UUID id);

    @Query("select j from Job j where j.projectId = :projectId order by j.cycle desc")
    List<Job> findByProject(UUID projectId);

    @Query("select coalesce(max(j.cycle), 0) from Job j where j.projectId = :projectId")
    int maxCycle(UUID projectId);

    @Query("select count(j) > 0 from Job j where j.projectId = :projectId and j.endedAt is null")
    boolean hasActiveJob(UUID projectId);

    @Query("select count(j) from Job j where j.orgId = :orgId and j.endedAt is null")
    long countActive(UUID orgId);

    @Query("select count(j) from Job j where j.orgId = :orgId and j.startedAt >= :since")
    long countStartedSince(UUID orgId, Instant since);

    @Query("select j from Job j where j.endedAt is null order by j.startedAt")
    List<Job> findActive();
}

interface JobHistoryRepository extends JpaRepository<JobHistoryEntry, UUID> {

    @Query("select h from JobHistoryEntry h where h.jobId = :jobId order by h.seq")
    List<JobHistoryEntry> findByJob(UUID jobId);

    @Query("select count(h) > 0 from JobHistoryEntry h where h.dedupeKey = :key")
    boolean existsByDedupeKey(String key);
}

interface DocumentVersionRepository extends JpaRepository<DocumentVersion, UUID> {

    @Query("select d from DocumentVersion d where d.jobId = :jobId order by d.path, d.version")
    List<DocumentVersion> findByJob(UUID jobId);

    @Query("select count(d) > 0 from DocumentVersion d where d.jobId = :jobId and d.path = :path and d.version = :version")
    boolean exists(UUID jobId, String path, int version);

    /** Các phiên bản của một file, mới nhất trước. */
    @Query("select d from DocumentVersion d where d.jobId = :jobId and d.path = :path order by d.version desc")
    List<DocumentVersion> findVersions(UUID jobId, String path);
}
