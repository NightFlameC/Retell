package com.retell.file;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AssetRepository extends JpaRepository<Asset, UUID> {
    List<Asset> findBySessionIdOrderByCreatedAtAsc(UUID sessionId);
    Optional<Asset> findByIdAndUploaderId(UUID id, UUID uploaderId);

    @Query("select a.objectKey from Asset a where a.sessionId = :sessionId")
    List<String> findObjectKeysBySessionId(@Param("sessionId") UUID sessionId);

    @Query("select a.objectKey from Asset a where a.sessionId in " +
            "(select s.id from LearningSession s where s.courseId = :courseId)")
    List<String> findObjectKeysByCourseId(@Param("courseId") UUID courseId);
}
