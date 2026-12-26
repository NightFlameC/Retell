package com.retell.course;

import java.time.Instant;
import java.util.UUID;

public record SessionView(UUID id, UUID courseId, String title, Instant startedAt, String location,
                          Instant createdAt, Instant updatedAt) {
    public static SessionView from(LearningSession value) {
        return new SessionView(value.id, value.courseId, value.title, value.startedAt, value.location,
                value.createdAt, value.updatedAt);
    }
}
