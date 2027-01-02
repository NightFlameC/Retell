package com.retell.analysis;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface TranscriptSegmentRepository extends JpaRepository<TranscriptSegment, UUID> {
    List<TranscriptSegment> findByJobIdOrderBySeqAsc(UUID jobId);
    long countByJobId(UUID jobId);
    void deleteByJobId(UUID jobId);
}
