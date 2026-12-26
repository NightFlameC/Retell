package com.retell.finding;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "findings")
public class Finding {
    @Id
    public UUID id;
    @Column(name = "session_id")
    public UUID sessionId;
    @Column(name = "job_id")
    public UUID jobId;
    public int seq;
    @Enumerated(EnumType.STRING)
    public FindingType type;
    public String title;
    public String detail;
    @Column(name = "source_refs")
    public String sourceRefs;
    public BigDecimal confidence;
    @Enumerated(EnumType.STRING)
    public FindingStatus status;
    public String provenance;
    @Column(name = "created_at")
    public Instant createdAt;
    @Column(name = "updated_at")
    public Instant updatedAt;
}
