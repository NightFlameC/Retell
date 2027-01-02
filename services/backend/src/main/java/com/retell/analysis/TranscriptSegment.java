package com.retell.analysis;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "transcript_segments")
public class TranscriptSegment {
    @Id
    public UUID id;
    @Column(name = "job_id")
    public UUID jobId;
    @Column(name = "asset_id")
    public UUID assetId;
    public int seq;
    @Column(name = "start_ms")
    public int startMs;
    @Column(name = "end_ms")
    public int endMs;
    public String text;
    public BigDecimal confidence;
    @Column(name = "created_at")
    public Instant createdAt;
}
