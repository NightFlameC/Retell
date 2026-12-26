package com.retell.analysis;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "analysis_jobs")
public class AnalysisJob {
    @Id
    public UUID id;
    @Column(name = "session_id")
    public UUID sessionId;
    @Column(name = "requested_by")
    public UUID requestedBy;
    @Enumerated(EnumType.STRING)
    public JobMode mode;
    @Enumerated(EnumType.STRING)
    public JobStatus status;
    public int progress;
    @Column(name = "lease_owner")
    public String leaseOwner;
    @Column(name = "lease_token")
    public UUID leaseToken;
    @Column(name = "lease_expires_at")
    public Instant leaseExpiresAt;
    @Column(name = "attempt_count")
    public int attemptCount;
    @Column(name = "max_attempts")
    public int maxAttempts;
    @Column(name = "idempotency_key")
    public String idempotencyKey;
    @Column(name = "last_error_code")
    public String lastErrorCode;
    @Column(name = "last_error_message")
    public String lastErrorMessage;
    @Column(name = "created_at")
    public Instant createdAt;
    @Column(name = "updated_at")
    public Instant updatedAt;
    @Column(name = "finished_at")
    public Instant finishedAt;
}
