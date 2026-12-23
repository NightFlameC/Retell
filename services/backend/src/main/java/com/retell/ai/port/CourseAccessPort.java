package com.retell.ai.port;

import com.retell.ai.common.AiErrorCode;
import com.retell.ai.common.AiException;
import com.retell.ai.common.CurrentUserProvider;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 课程/课堂/知识点归属只读访问端口（对接队友 B 的 CourseService / SessionService）。
 * C 模块不直接注入课程/文件的 Repository，严格通过本接口访问并校验用户隔离。
 */
public interface CourseAccessPort {

    String DEMO_COURSE_ID = "11111111-1111-1111-1111-111111111100";
    String DEMO_SESSION_ID = "uuid-session";
    String DEMO_SESSION_UUID = "11111111-1111-1111-1111-111111111101";

    SessionInfo requireSessionAccess(UUID userId, String sessionId);

    KnowledgePointInfo requireKnowledgePoint(UUID userId, String sessionId, String knowledgePointId);

    List<KnowledgePointInfo> listKnowledgePoints(UUID userId, String sessionId);

    record SessionInfo(
            String sessionId,
            String courseId,
            UUID ownerUserId,
            String title
    ) {
    }

    record KnowledgePointInfo(
            String id,
            String sessionId,
            String title,
            String summary
    ) {
    }

    /**
     * 默认内存与演示种子实现（在 B 模块注入正式实现前，开箱支持联调与单元测试）。
     */
    class InMemoryCourseAccessAdapter implements CourseAccessPort {

        private final Map<String, SessionInfo> sessions = new ConcurrentHashMap<>();
        private final Map<String, Map<String, KnowledgePointInfo>> sessionKnowledgePoints = new ConcurrentHashMap<>();

        public InMemoryCourseAccessAdapter(boolean seedDemo) {
            if (seedDemo) {
                seedDemoData(CurrentUserProvider.DEMO_USER_ID);
            }
        }

        public void seedDemoData(UUID demoUserId) {
            registerSession(new SessionInfo(DEMO_SESSION_ID, DEMO_COURSE_ID, demoUserId, "拉格朗日中值定理"));
            registerSession(new SessionInfo(DEMO_SESSION_UUID, DEMO_COURSE_ID, demoUserId, "拉格朗日中值定理"));

            for (String sid : List.of(DEMO_SESSION_ID, DEMO_SESSION_UUID)) {
                registerKnowledgePoint(new KnowledgePointInfo(
                        "kp-1",
                        sid,
                        "拉格朗日中值定理的前提条件",
                        "函数在闭区间 [a,b] 上连续，在开区间 (a,b) 内可导。"
                ));
                registerKnowledgePoint(new KnowledgePointInfo(
                        "kp-2",
                        sid,
                        "拉格朗日中值定理的几何意义与罗尔定理构造证明",
                        "存在开区间内一点 ξ 使切线斜率等于端点割线斜率，通过构造辅助函数转化为罗尔定理证明。"
                ));
            }
        }

        public void registerSession(SessionInfo session) {
            sessions.put(session.sessionId(), session);
        }

        public void registerKnowledgePoint(KnowledgePointInfo kp) {
            sessionKnowledgePoints
                    .computeIfAbsent(kp.sessionId(), k -> new ConcurrentHashMap<>())
                    .put(kp.id(), kp);
        }

        @Override
        public SessionInfo requireSessionAccess(UUID userId, String sessionId) {
            if (sessionId == null || sessionId.isBlank()) {
                throw AiException.validation("session_id", "session_id is required");
            }
            SessionInfo info = sessions.get(sessionId);
            if (info == null) {
                throw new AiException(AiErrorCode.NOT_FOUND, "Session not found: " + sessionId);
            }
            if (info.ownerUserId() != null && !info.ownerUserId().equals(userId)) {
                throw new AiException(AiErrorCode.FORBIDDEN, "Access denied to session: " + sessionId);
            }
            return info;
        }

        @Override
        public KnowledgePointInfo requireKnowledgePoint(UUID userId, String sessionId, String knowledgePointId) {
            requireSessionAccess(userId, sessionId);
            if (knowledgePointId == null || knowledgePointId.isBlank()) {
                throw AiException.validation("knowledge_point_id", "knowledge_point_id is required");
            }
            Map<String, KnowledgePointInfo> kps = sessionKnowledgePoints.getOrDefault(sessionId, Map.of());
            KnowledgePointInfo kp = kps.get(knowledgePointId);
            if (kp == null) {
                throw new AiException(
                        AiErrorCode.NOT_FOUND,
                        "Knowledge point '" + knowledgePointId + "' not found in session '" + sessionId + "'"
                );
            }
            return kp;
        }

        @Override
        public List<KnowledgePointInfo> listKnowledgePoints(UUID userId, String sessionId) {
            requireSessionAccess(userId, sessionId);
            return List.copyOf(sessionKnowledgePoints.getOrDefault(sessionId, Map.of()).values());
        }
    }
}
