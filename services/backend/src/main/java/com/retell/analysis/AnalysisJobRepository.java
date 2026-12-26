package com.retell.analysis;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AnalysisJobRepository extends JpaRepository<AnalysisJob, UUID> {
    List<AnalysisJob> findBySessionIdOrderByCreatedAtDesc(UUID sessionId);
    Optional<AnalysisJob> findByIdAndRequestedBy(UUID id, UUID requestedBy);
    Optional<AnalysisJob> findByRequestedByAndIdempotencyKey(UUID requestedBy, String idempotencyKey);
    Optional<AnalysisJob> findFirstBySessionIdAndStatusInOrderByCreatedAtDesc(UUID sessionId, Collection<JobStatus> statuses);

    @Modifying
    @Query("update AnalysisJob j set j.status = com.retell.analysis.JobStatus.FAILED, " +
            "j.lastErrorCode = 'LEASE_EXPIRED', j.lastErrorMessage = '处理超时，已超过最大尝试次数', " +
            "j.updatedAt = :now, j.finishedAt = :now, j.leaseExpiresAt = null " +
            "where j.status = com.retell.analysis.JobStatus.RUNNING and j.leaseExpiresAt < :now " +
            "and j.attemptCount >= j.maxAttempts")
    int failExhaustedExpired(@Param("now") Instant now);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from AnalysisJob j where j.id = :id")
    Optional<AnalysisJob> findForUpdate(@Param("id") UUID id);
}
