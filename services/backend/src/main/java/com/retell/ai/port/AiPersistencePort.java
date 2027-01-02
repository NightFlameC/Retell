package com.retell.ai.port;

import com.retell.ai.common.Citation;
import com.retell.ai.rag.EvidenceChunk;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 工作包 C 自有数据表（teachback_sessions、teachback_turns、questions、attempts、llm_calls）
 * 及只读检索表（knowledge_chunks）的数据持久化端口。
 *
 * 默认提供预置高等数学演示证据的内存实现（方便与 B/A/D 并行开发与单测）；
 * 当配置 retell.ai.storage=jdbc 时自动切换至 JdbcAiPersistenceAdapter。
 */
public interface AiPersistencePort {

    // ---- knowledge_chunks（只读检索） ----
    List<EvidenceChunk> findChunksBySession(UUID userId, String sessionId);

    default List<EvidenceChunk> searchChunksByVector(
            UUID userId,
            String sessionId,
            List<Double> queryVector,
            int topK
    ) {
        return List.of();
    }

    // ---- teachback_sessions & teachback_turns ----
    void saveTeachbackSession(TeachbackSessionRecord session);

    Optional<TeachbackSessionRecord> findTeachbackSession(String teachbackId);

    void saveTeachbackTurn(TeachbackTurnRecord turn);

    List<TeachbackTurnRecord> listTeachbackTurns(String teachbackId);

    // ---- questions & attempts ----
    void saveQuestion(StoredQuestionRecord question);

    Optional<StoredQuestionRecord> findQuestion(String questionId);

    void saveAttempt(StoredAttemptRecord attempt);

    List<StoredAttemptRecord> listAttemptsByUser(UUID userId);

    // ---- llm_calls（脱敏元数据审计，严禁写入 prompt 原文或 API Key） ----
    void recordLlmCall(LlmCallRecord record);

    List<LlmCallRecord> listRecentLlmCalls(int limit);

    record TeachbackSessionRecord(
            String id,
            UUID userId,
            String sessionId,
            String knowledgePointId,
            Integer selfRating,
            String status,
            String stateMachineStage,
            Map<String, Object> summaryPayload,
            Instant createdAt,
            Instant updatedAt
    ) {
        public TeachbackSessionRecord withStateAndStatus(
                String newStage,
                String newStatus,
                Map<String, Object> newSummary
        ) {
            return new TeachbackSessionRecord(
                    id,
                    userId,
                    sessionId,
                    knowledgePointId,
                    selfRating,
                    newStatus,
                    newStage,
                    newSummary != null ? Map.copyOf(newSummary) : summaryPayload,
                    createdAt,
                    Instant.now()
            );
        }
    }

    record TeachbackTurnRecord(
            String id,
            String teachbackId,
            int turnIndex,
            String role,
            String content,
            String questionType,
            String helpLevel,
            String inputMode,
            List<Citation> citations,
            boolean isFinal,
            Instant createdAt
    ) {
    }

    record RubricCriterion(
            String criterion,
            double weight
    ) {
    }

    record StoredQuestionRecord(
            String id,
            UUID userId,
            String sessionId,
            String knowledgePointId,
            String type,
            String stem,
            List<String> options,
            String difficulty,
            String answer,
            List<RubricCriterion> rubric,
            List<Citation> citations,
            Instant createdAt
    ) {
    }

    record StoredAttemptRecord(
            String id,
            UUID userId,
            String questionId,
            String knowledgePointId,
            String answer,
            String helpLevel,
            String result,
            Double score,
            String feedback,
            String errorType,
            List<Citation> citations,
            Instant createdAt
    ) {
    }

    record LlmCallRecord(
            String id,
            String requestId,
            UUID userId,
            String expert,
            String promptVersion,
            String model,
            String mode,
            int promptTokens,
            int completionTokens,
            long latencyMs,
            String status,
            String errorCode,
            String fallbackReason,
            Instant createdAt
    ) {
    }

    /**
     * 内存实现，预置《回讲_接口规范_v1.0.md》中“拉格朗日中值定理”课堂的演示检索块。
     */
    class InMemoryAiPersistenceAdapter implements AiPersistencePort {

        private final Map<String, List<EvidenceChunk>> sessionChunks = new ConcurrentHashMap<>();
        private final Map<String, TeachbackSessionRecord> teachbackSessions = new ConcurrentHashMap<>();
        private final Map<String, List<TeachbackTurnRecord>> teachbackTurns = new ConcurrentHashMap<>();
        private final Map<String, StoredQuestionRecord> questions = new ConcurrentHashMap<>();
        private final List<StoredAttemptRecord> attempts = new CopyOnWriteArrayList<>();
        private final List<LlmCallRecord> llmCalls = new CopyOnWriteArrayList<>();

        public InMemoryAiPersistenceAdapter(boolean seedDemo) {
            if (seedDemo) {
                seedDemoChunks();
            }
        }

        public void seedDemoChunks() {
            List<EvidenceChunk> demoChunks = List.of(
                    new EvidenceChunk(
                            "uuid-chunk-1",
                            "拉格朗日中值定理条件：设函数 f(x) 满足（1）在闭区间 [a,b] 上连续；（2）在开区间 (a,b) 内可导，则在 (a,b) 内至少存在一点 ξ，使得 f'(ξ) = (f(b) - f(a)) / (b - a)。注意闭区间端点连续不可省略，可导必连续但连续不一定可导。",
                            "uuid-slide",
                            null,
                            5,
                            null,
                            null,
                            1.0
                    ),
                    new EvidenceChunk(
                            "uuid-chunk-2",
                            "老师口述提醒：大家看 PPT 第 8 页例题推导第二行，这里 PPT 上少了一个负号！构造辅助函数 φ(x) = f(x) - f(a) - [(f(b)-f(a))/(b-a)](x-a) 时，后面这一项前面必须是减号（负号），才能满足 φ(a)=φ(b)=0 从而套用罗尔定理。",
                            "uuid-audio",
                            "uuid-seg-2",
                            8,
                            1380000L,
                            1405000L,
                            1.0
                    ),
                    new EvidenceChunk(
                            "uuid-chunk-3",
                            "几何意义与反例：函数图像在端点 A(a,f(a)) 与 B(b,f(b)) 连成割线，开区间内至少有一处切线与割线平行。反例：若 f(0) 处跳跃间断（闭区间不连续），即使 (0,1) 内处处可导，也可能找不到平行切线；若含尖点 |x| 在 (-1,1) 不可导，定理同样失效。",
                            "uuid-slide",
                            "uuid-seg-1",
                            6,
                            12000L,
                            18500L,
                            1.0
                    )
            );
            sessionChunks.put(CourseAccessPort.DEMO_SESSION_ID, new CopyOnWriteArrayList<>(demoChunks));
            sessionChunks.put(CourseAccessPort.DEMO_SESSION_UUID, new CopyOnWriteArrayList<>(demoChunks));
        }

        public void putChunks(String sessionId, List<EvidenceChunk> chunks) {
            sessionChunks.put(sessionId, new CopyOnWriteArrayList<>(chunks));
        }

        @Override
        public List<EvidenceChunk> findChunksBySession(UUID userId, String sessionId) {
            return List.copyOf(sessionChunks.getOrDefault(sessionId, List.of()));
        }

        @Override
        public void saveTeachbackSession(TeachbackSessionRecord session) {
            teachbackSessions.put(session.id(), session);
        }

        @Override
        public Optional<TeachbackSessionRecord> findTeachbackSession(String teachbackId) {
            return Optional.ofNullable(teachbackSessions.get(teachbackId));
        }

        @Override
        public void saveTeachbackTurn(TeachbackTurnRecord turn) {
            teachbackTurns.computeIfAbsent(turn.teachbackId(), k -> new CopyOnWriteArrayList<>()).add(turn);
        }

        @Override
        public List<TeachbackTurnRecord> listTeachbackTurns(String teachbackId) {
            List<TeachbackTurnRecord> list = new ArrayList<>(teachbackTurns.getOrDefault(teachbackId, List.of()));
            list.sort(Comparator.comparingInt(TeachbackTurnRecord::turnIndex));
            return list;
        }

        @Override
        public void saveQuestion(StoredQuestionRecord question) {
            questions.put(question.id(), question);
        }

        @Override
        public Optional<StoredQuestionRecord> findQuestion(String questionId) {
            return Optional.ofNullable(questions.get(questionId));
        }

        @Override
        public void saveAttempt(StoredAttemptRecord attempt) {
            attempts.add(attempt);
        }

        @Override
        public List<StoredAttemptRecord> listAttemptsByUser(UUID userId) {
            return attempts.stream().filter(a -> userId.equals(a.userId())).toList();
        }

        @Override
        public void recordLlmCall(LlmCallRecord record) {
            llmCalls.add(record);
        }

        @Override
        public List<LlmCallRecord> listRecentLlmCalls(int limit) {
            int size = llmCalls.size();
            int from = Math.max(0, size - Math.max(1, limit));
            return List.copyOf(llmCalls.subList(from, size));
        }
    }
}
