package com.retell.analysis;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "analysis_job_assets")
@IdClass(AnalysisJobAsset.Key.class)
public class AnalysisJobAsset {
    @Id
    @Column(name = "job_id")
    public UUID jobId;
    @Id
    @Column(name = "asset_id")
    public UUID assetId;

    public static class Key implements Serializable {
        public UUID jobId;
        public UUID assetId;
        public Key() {}
        public Key(UUID jobId, UUID assetId) { this.jobId = jobId; this.assetId = assetId; }
        @Override public boolean equals(Object other) {
            return other instanceof Key key && Objects.equals(jobId, key.jobId) && Objects.equals(assetId, key.assetId);
        }
        @Override public int hashCode() { return Objects.hash(jobId, assetId); }
    }
}
