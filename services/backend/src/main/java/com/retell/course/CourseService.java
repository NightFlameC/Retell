package com.retell.course;

import com.retell.common.ApiException;
import com.retell.common.AfterCommit;
import com.retell.file.AssetRepository;
import com.retell.file.StorageService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class CourseService {
    private final CourseRepository courses;
    private final AssetRepository assets;
    private final StorageService storage;

    public CourseService(CourseRepository courses, AssetRepository assets, StorageService storage) {
        this.courses = courses;
        this.assets = assets;
        this.storage = storage;
    }

    @Transactional(readOnly = true)
    public List<CourseView> list(UUID ownerId) {
        return courses.findByOwnerIdOrderByCreatedAtDesc(ownerId).stream().map(CourseView::from).toList();
    }

    @Transactional(readOnly = true)
    public CourseView get(UUID id, UUID ownerId) {
        return CourseView.from(require(id, ownerId));
    }

    public Course require(UUID id, UUID ownerId) {
        return courses.findByIdAndOwnerId(id, ownerId)
                .orElseThrow(() -> ApiException.notFound("COURSE_NOT_FOUND", "课程不存在"));
    }

    @Transactional
    public CourseView create(UUID ownerId, String name, String description) {
        Instant now = Instant.now();
        Course course = new Course();
        course.id = UUID.randomUUID();
        course.ownerId = ownerId;
        course.name = name.trim();
        course.description = normalizeText(description, 1000);
        course.createdAt = now;
        course.updatedAt = now;
        return CourseView.from(courses.save(course));
    }

    @Transactional
    public CourseView update(UUID id, UUID ownerId, String name, String description) {
        Course course = require(id, ownerId);
        if (name != null) {
            if (name.isBlank()) throw ApiException.badRequest("INVALID_NAME", "课程名称不能为空");
            course.name = name.trim();
        }
        if (description != null) course.description = normalizeText(description, 1000);
        course.updatedAt = Instant.now();
        return CourseView.from(courses.save(course));
    }

    @Transactional
    public void delete(UUID id, UUID ownerId) {
        Course course = require(id, ownerId);
        List<String> keys = assets.findObjectKeysByCourseId(course.id);
        courses.delete(course);
        courses.flush();
        AfterCommit.run(() -> keys.forEach(storage::deleteObjectBestEffort));
    }

    private static String normalizeText(String value, int max) {
        if (value == null || value.isBlank()) return null;
        String trimmed = value.trim();
        if (trimmed.length() > max) throw ApiException.badRequest("TEXT_TOO_LONG", "文本超过长度限制");
        return trimmed;
    }
}
