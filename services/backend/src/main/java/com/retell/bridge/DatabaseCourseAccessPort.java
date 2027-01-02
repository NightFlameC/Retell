package com.retell.bridge;

import com.retell.ai.common.AiErrorCode;
import com.retell.ai.common.AiException;
import com.retell.ai.port.CourseAccessPort;
import com.retell.analysis.AnalysisJobRepository;
import com.retell.analysis.JobStatus;
import com.retell.analysis.TranscriptSegment;
import com.retell.analysis.TranscriptSegmentRepository;
import com.retell.common.ApiException;
import com.retell.course.LearningSession;
import com.retell.course.SessionService;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * B-owned bridge: AI reads lesson ownership and knowledge points through the real course data.
 * Knowledge points are a transparent MVP projection of the latest successful transcript segments.
 */
public class DatabaseCourseAccessPort implements CourseAccessPort {
    private final SessionService sessions;
    private final AnalysisJobRepository jobs;
    private final TranscriptSegmentRepository segments;

    public DatabaseCourseAccessPort(SessionService sessions, AnalysisJobRepository jobs,
                                    TranscriptSegmentRepository segments) {
        this.sessions = sessions;
        this.jobs = jobs;
        this.segments = segments;
    }

    @Override
    public SessionInfo requireSessionAccess(UUID userId, String sessionId) {
        UUID id = parseSessionId(sessionId);
        LearningSession session;
        try {
            session = sessions.require(id, userId);
        } catch (ApiException ex) {
            // Do not leak whether another user's session exists.
            throw new AiException(AiErrorCode.NOT_FOUND, "Session not found: " + sessionId);
        }
        return new SessionInfo(session.id.toString(), session.courseId.toString(), userId, session.title);
    }

    @Override
    public KnowledgePointInfo requireKnowledgePoint(UUID userId, String sessionId, String knowledgePointId) {
        if (knowledgePointId == null || knowledgePointId.isBlank()) {
            throw AiException.validation("knowledge_point_id", "knowledge_point_id is required");
        }
        return listKnowledgePoints(userId, sessionId).stream()
                .filter(point -> point.id().equals(knowledgePointId))
                .findFirst()
                .orElseThrow(() -> new AiException(AiErrorCode.NOT_FOUND,
                        "Knowledge point '" + knowledgePointId + "' not found in this session"));
    }

    @Override
    public List<KnowledgePointInfo> listKnowledgePoints(UUID userId, String sessionId) {
        SessionInfo session = requireSessionAccess(userId, sessionId);
        List<KnowledgePointInfo> result = new ArrayList<>();
        jobs.findFirstBySessionIdAndStatusInOrderByCreatedAtDesc(UUID.fromString(session.sessionId()),
                        List.of(JobStatus.SUCCEEDED))
                .ifPresent(job -> {
                    for (TranscriptSegment segment : segments.findByJobIdOrderBySeqAsc(job.id)) {
                        String summary = segment.text == null ? "" : segment.text.trim();
                        String title = summary.length() > 42 ? summary.substring(0, 42) + "…" : summary;
                        if (title.isBlank()) title = "课堂片段 " + (segment.seq + 1);
                        result.add(new KnowledgePointInfo("kp-" + (segment.seq + 1), session.sessionId(),
                                title, summary));
                    }
                });
        if (result.isEmpty()) {
            // Keeps the AI exercise flow usable before the first Mock analysis, without pretending
            // that a generated outline is real classroom evidence.
            result.add(new KnowledgePointInfo("kp-1", session.sessionId(), "课堂核心概念（待生成证据）",
                    "该课次尚无已完成的 Mock 分析。请先上传合成素材并完成分析，再使用带来源的 AI 能力。"));
            result.add(new KnowledgePointInfo("kp-2", session.sessionId(), "课堂疑点（待生成证据）",
                    "该课次尚无已完成的 Mock 分析。此处仅用于联调回讲流程，不代表真实课程知识点。"));
        }
        return List.copyOf(result);
    }

    private static UUID parseSessionId(String sessionId) {
        try {
            return UUID.fromString(sessionId);
        } catch (Exception ex) {
            throw new AiException(AiErrorCode.NOT_FOUND, "Session not found: " + sessionId);
        }
    }
}
