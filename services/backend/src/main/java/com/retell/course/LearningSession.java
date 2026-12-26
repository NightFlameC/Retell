package com.retell.course;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "sessions")
public class LearningSession {
    @Id
    public UUID id;
    @Column(name = "course_id", nullable = false)
    public UUID courseId;
    @Column(nullable = false)
    public String title;
    @Column(name = "started_at")
    public Instant startedAt;
    public String location;
    @Column(name = "created_at", nullable = false)
    public Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    public Instant updatedAt;
}
