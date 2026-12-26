package com.retell.analysis;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface AnalysisJobAssetRepository extends JpaRepository<AnalysisJobAsset, AnalysisJobAsset.Key> {
    boolean existsByAssetId(UUID assetId);
    List<AnalysisJobAsset> findByJobId(UUID jobId);
}
