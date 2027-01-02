package com.retell.course;

import java.time.Instant;
import java.util.UUID;

public record CourseView(UUID id, String name, String description, Instant createdAt, Instant updatedAt) {
    public static CourseView from(Course value) {
        return new CourseView(value.id, value.name, value.description, value.createdAt, value.updatedAt);
    }
}
