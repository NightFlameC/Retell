package com.retell.course;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SessionRepository extends JpaRepository<LearningSession, UUID> {
    List<LearningSession> findByCourseIdOrderByCreatedAtDesc(UUID courseId);
    Optional<LearningSession> findByIdAndCourseId(UUID id, UUID courseId);
}
