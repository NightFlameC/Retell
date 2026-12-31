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
public class SessionService {
    private final SessionRepository sessions;
    private final CourseService courses;
    private final AssetRepository assets;
    private final StorageService storage;

    public SessionService(SessionRepository sessions, CourseService courses, AssetRepository assets,
                          StorageService storage) {
        this.sessions = sessions;
        this.courses = courses;
        this.assets = assets;
        this.storage = storage;
    }

    @Transactional(readOnly = true)
    public List<SessionView> list(UUID courseId, UUID ownerId) {
        courses.require(courseId, ownerId);
        return sessions.findByCourseIdOrderByCreatedAtDesc(courseId).stream().map(SessionView::from).toList();
    }

    @Transactional(readOnly = true)
    public SessionView get(UUID id, UUID ownerId) {
        return SessionView.from(require(id, ownerId));
    }

    public LearningSession require(UUID id, UUID ownerId) {
        LearningSession session = sessions.findById(id)
                .orElseThrow(() -> ApiException.notFound("SESSION_NOT_FOUND", "课次不存在"));
        courses.require(session.courseId, ownerId);
        return session;
    }

    @Transactional
    public SessionView create(UUID courseId, UUID ownerId, String title, Instant startedAt, String location) {
        courses.require(courseId, ownerId);
        Instant now = Instant.now();
        LearningSession session = new LearningSession();
        session.id = UUID.randomUUID();
        session.courseId = courseId;
        session.title = title.trim();
        session.startedAt = startedAt;
        session.location = clean(location, 200);
        session.createdAt = now;
        session.updatedAt = now;
        return SessionView.from(sessions.save(session));
    }

    @Transactional
    public SessionView update(UUID id, UUID ownerId, String title, Instant startedAt, String location) {
        LearningSession session = require(id, ownerId);
        if (title != null) {
            if (title.isBlank()) throw ApiException.badRequest("INVALID_TITLE", "课次标题不能为空");
            session.title = title.trim();
        }
        if (startedAt != null) session.startedAt = startedAt;
        if (location != null) session.location = clean(location, 200);
        session.updatedAt = Instant.now();
        return SessionView.from(sessions.save(session));
    }

    @Transactional
    public void delete(UUID id, UUID ownerId) {
        LearningSession session = require(id, ownerId);
        List<String> keys = assets.findObjectKeysBySessionId(session.id);
        sessions.delete(session);
        sessions.flush();
        AfterCommit.run(() -> keys.forEach(storage::deleteObjectBestEffort));
    }

    private static String clean(String value, int max) {
        if (value == null || value.isBlank()) return null;
        String trimmed = value.trim();
        if (trimmed.length() > max) throw ApiException.badRequest("TEXT_TOO_LONG", "文本超过长度限制");
        return trimmed;
    }
}
