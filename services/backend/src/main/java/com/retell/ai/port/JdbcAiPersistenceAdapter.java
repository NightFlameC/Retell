package com.retell.ai.port;

import com.retell.ai.common.Citation;
import com.retell.ai.common.json.AiJson;
import com.retell.ai.rag.EvidenceChunk;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 基于 JdbcTemplate 的 PostgreSQL 持久化适配器（当 retell.ai.storage=jdbc 时启用）。
 * 严格只读写 C 负责的 5 张表（teachback_sessions、teachback_turns、questions、attempts、llm_calls）
 * 并只读查询 knowledge_chunks（带 session 与 user 归属过滤）。
 */
public class JdbcAiPersistenceAdapter implements AiPersistencePort {

    private final JdbcTemplate jdbc;

    public JdbcAiPersistenceAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<EvidenceChunk> findChunksBySession(UUID userId, String sessionId) {
        String sql = """
                SELECT kc.id, kc.content, kc.asset_id, kc.segment_id, kc.page, kc.start_ms, kc.end_ms
                FROM knowledge_chunks kc
                JOIN sessions s ON s.id = kc.session_id
                JOIN courses c ON c.id = s.course_id
                WHERE kc.session_id::text = ? AND c.user_id = ?
                ORDER BY COALESCE(kc.start_ms, 0), COALESCE(kc.page, 0)
                """;
        return jdbc.query(sql, (rs, rowNum) -> new EvidenceChunk(
                rs.getString("id"),
                rs.getString("content"),
                rs.getString("asset_id"),
                rs.getString("segment_id"),
                rs.getObject("page") != null ? rs.getInt("page") : null,
                rs.getObject("start_ms") != null ? rs.getLong("start_ms") : null,
                rs.getObject("end_ms") != null ? rs.getLong("end_ms") : null,
                1.0
        ), sessionId, userId);
    }

    @Override
    public List<EvidenceChunk> searchChunksByVector(
            UUID userId,
            String sessionId,
            List<Double> queryVector,
            int topK
    ) {
        if (queryVector == null || queryVector.isEmpty()) {
            return List.of();
        }
        StringBuilder vecLiteral = new StringBuilder("[");
        for (int i = 0; i < queryVector.size(); i++) {
            if (i > 0) {
                vecLiteral.append(',');
            }
            vecLiteral.append(queryVector.get(i));
        }
        vecLiteral.append(']');

        String sql = """
                SELECT kc.id, kc.content, kc.asset_id, kc.segment_id, kc.page, kc.start_ms, kc.end_ms,
                       (1.0 - (kc.embedding <=> ?::vector)) AS sim_score
                FROM knowledge_chunks kc
                JOIN sessions s ON s.id = kc.session_id
                JOIN courses c ON c.id = s.course_id
                WHERE kc.session_id::text = ? AND c.user_id = ? AND kc.embedding IS NOT NULL
                ORDER BY kc.embedding <=> ?::vector ASC
                LIMIT ?
                """;
        String vec = vecLiteral.toString();
        return jdbc.query(sql, (rs, rowNum) -> new EvidenceChunk(
                rs.getString("id"),
                rs.getString("content"),
                rs.getString("asset_id"),
                rs.getString("segment_id"),
                rs.getObject("page") != null ? rs.getInt("page") : null,
                rs.getObject("start_ms") != null ? rs.getLong("start_ms") : null,
                rs.getObject("end_ms") != null ? rs.getLong("end_ms") : null,
                rs.getDouble("sim_score")
        ), vec, sessionId, userId, vec, Math.max(1, topK));
    }

    @Override
    public void saveTeachbackSession(TeachbackSessionRecord s) {
        String summaryJson = s.summaryPayload() != null ? AiJson.stringify(s.summaryPayload()) : null;
        String sql = """
                INSERT INTO teachback_sessions
                  (id, user_id, session_id, knowledge_point_id, self_rating, status, state_machine_stage, summary_payload, created_at, updated_at)
                VALUES (?::uuid, ?, ?::uuid, ?, ?, ?, ?, ?::jsonb, ?, ?)
                ON CONFLICT (id) DO UPDATE SET
                  status = EXCLUDED.status,
                  state_machine_stage = EXCLUDED.state_machine_stage,
                  summary_payload = EXCLUDED.summary_payload,
                  updated_at = EXCLUDED.updated_at
                """;
        jdbc.update(
                sql,
                s.id(),
                s.userId(),
                s.sessionId(),
                s.knowledgePointId(),
                s.selfRating(),
                s.status(),
                s.stateMachineStage(),
                summaryJson,
                Timestamp.from(s.createdAt()),
                Timestamp.from(s.updatedAt())
        );
    }

    @Override
    public Optional<TeachbackSessionRecord> findTeachbackSession(String teachbackId) {
        String sql = """
                SELECT id::text, user_id, session_id::text, knowledge_point_id, self_rating,
                       status, state_machine_stage, summary_payload::text, created_at, updated_at
                FROM teachback_sessions
                WHERE id::text = ?
                """;
        List<TeachbackSessionRecord> rows = jdbc.query(sql, (rs, i) -> {
            String summaryText = rs.getString("summary_payload");
            Map<String, Object> summary = (summaryText != null && !summaryText.isBlank())
                    ? AiJson.parseObject(summaryText)
                    : null;
            return new TeachbackSessionRecord(
                    rs.getString("id"),
                    UUID.fromString(rs.getString("user_id")),
                    rs.getString("session_id"),
                    rs.getString("knowledge_point_id"),
                    rs.getObject("self_rating") != null ? rs.getInt("self_rating") : null,
                    rs.getString("status"),
                    rs.getString("state_machine_stage"),
                    summary,
                    rs.getTimestamp("created_at").toInstant(),
                    rs.getTimestamp("updated_at").toInstant()
            );
        }, teachbackId);
        return rows.stream().findFirst();
    }

    @Override
    public void saveTeachbackTurn(TeachbackTurnRecord t) {
        String sql = """
                INSERT INTO teachback_turns
                  (id, teachback_id, turn_index, role, content, question_type, help_level, input_mode, citations, is_final, created_at)
                VALUES (?::uuid, ?::uuid, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?)
                """;
        jdbc.update(
                sql,
                t.id(),
                t.teachbackId(),
                t.turnIndex(),
                t.role(),
                t.content(),
                t.questionType(),
                t.helpLevel(),
                t.inputMode(),
                AiJson.stringify(t.citations()),
                t.isFinal(),
                Timestamp.from(t.createdAt())
        );
    }

    @Override
    public List<TeachbackTurnRecord> listTeachbackTurns(String teachbackId) {
        String sql = """
                SELECT id::text, teachback_id::text, turn_index, role, content, question_type,
                       help_level, input_mode, citations::text, is_final, created_at
                FROM teachback_turns
                WHERE teachback_id::text = ?
                ORDER BY turn_index ASC
                """;
        return jdbc.query(sql, (rs, i) -> new TeachbackTurnRecord(
                rs.getString("id"),
                rs.getString("teachback_id"),
                rs.getInt("turn_index"),
                rs.getString("role"),
                rs.getString("content"),
                rs.getString("question_type"),
                rs.getString("help_level"),
                rs.getString("input_mode"),
                parseCitationsJson(rs.getString("citations")),
                rs.getBoolean("is_final"),
                rs.getTimestamp("created_at").toInstant()
        ), teachbackId);
    }

    @Override
    public void saveQuestion(StoredQuestionRecord q) {
        String sql = """
                INSERT INTO questions
                  (id, user_id, session_id, knowledge_point_id, type, stem, options, difficulty, answer, rubric, citations, created_at)
                VALUES (?::uuid, ?, ?::uuid, ?, ?, ?, ?::jsonb, ?, ?, ?::jsonb, ?::jsonb, ?)
                """;
        jdbc.update(
                sql,
                q.id(),
                q.userId(),
                q.sessionId(),
                q.knowledgePointId(),
                q.type(),
                q.stem(),
                AiJson.stringify(q.options()),
                q.difficulty(),
                q.answer(),
                AiJson.stringify(q.rubric()),
                AiJson.stringify(q.citations()),
                Timestamp.from(q.createdAt())
        );
    }

    @Override
    @SuppressWarnings("unchecked")
    public Optional<StoredQuestionRecord> findQuestion(String questionId) {
        String sql = """
                SELECT id::text, user_id, session_id::text, knowledge_point_id, type, stem,
                       options::text, difficulty, answer, rubric::text, citations::text, created_at
                FROM questions
                WHERE id::text = ?
                """;
        List<StoredQuestionRecord> rows = jdbc.query(sql, (rs, i) -> {
            List<String> opts = new ArrayList<>();
            Object rawOpts = AiJson.parse(rs.getString("options"));
            if (rawOpts instanceof List<?> list) {
                for (Object item : list) {
                    opts.add(String.valueOf(item));
                }
            }
            List<RubricCriterion> rubric = new ArrayList<>();
            Object rawRubric = AiJson.parse(rs.getString("rubric"));
            if (rawRubric instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof Map<?, ?> m) {
                        Map<String, Object> rm = (Map<String, Object>) m;
                        rubric.add(new RubricCriterion(
                                String.valueOf(rm.get("criterion")),
                                ((Number) rm.get("weight")).doubleValue()
                        ));
                    }
                }
            }
            return new StoredQuestionRecord(
                    rs.getString("id"),
                    UUID.fromString(rs.getString("user_id")),
                    rs.getString("session_id"),
                    rs.getString("knowledge_point_id"),
                    rs.getString("type"),
                    rs.getString("stem"),
                    opts,
                    rs.getString("difficulty"),
                    rs.getString("answer"),
                    rubric,
                    parseCitationsJson(rs.getString("citations")),
                    rs.getTimestamp("created_at").toInstant()
            );
        }, questionId);
        return rows.stream().findFirst();
    }

    @Override
    public void saveAttempt(StoredAttemptRecord a) {
        String sql = """
                INSERT INTO attempts
                  (id, user_id, question_id, knowledge_point_id, answer, help_level, result, score, feedback, error_type, citations, created_at)
                VALUES (?::uuid, ?, ?::uuid, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)
                """;
        jdbc.update(
                sql,
                a.id(),
                a.userId(),
                a.questionId(),
                a.knowledgePointId(),
                a.answer(),
                a.helpLevel(),
                a.result(),
                a.score(),
                a.feedback(),
                a.errorType(),
                AiJson.stringify(a.citations()),
                Timestamp.from(a.createdAt())
        );
    }

    @Override
    public List<StoredAttemptRecord> listAttemptsByUser(UUID userId) {
        String sql = """
                SELECT id::text, user_id, question_id::text, knowledge_point_id, answer, help_level,
                       result, score, feedback, error_type, citations::text, created_at
                FROM attempts
                WHERE user_id = ?
                ORDER BY created_at DESC
                """;
        return jdbc.query(sql, (rs, i) -> new StoredAttemptRecord(
                rs.getString("id"),
                UUID.fromString(rs.getString("user_id")),
                rs.getString("question_id"),
                rs.getString("knowledge_point_id"),
                rs.getString("answer"),
                rs.getString("help_level"),
                rs.getString("result"),
                rs.getObject("score") != null ? rs.getDouble("score") : null,
                rs.getString("feedback"),
                rs.getString("error_type"),
                parseCitationsJson(rs.getString("citations")),
                rs.getTimestamp("created_at").toInstant()
        ), userId);
    }

    @Override
    public void recordLlmCall(LlmCallRecord r) {
        String sql = """
                INSERT INTO llm_calls
                  (id, request_id, user_id, expert, prompt_version, model, mode, prompt_tokens, completion_tokens, latency_ms, status, error_code, fallback_reason, created_at)
                VALUES (?::uuid, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        jdbc.update(
                sql,
                r.id(),
                r.requestId(),
                r.userId(),
                r.expert(),
                r.promptVersion(),
                r.model(),
                r.mode(),
                r.promptTokens(),
                r.completionTokens(),
                r.latencyMs(),
                r.status(),
                r.errorCode(),
                r.fallbackReason(),
                Timestamp.from(r.createdAt())
        );
    }

    @Override
    public List<LlmCallRecord> listRecentLlmCalls(int limit) {
        String sql = """
                SELECT id::text, request_id, user_id, expert, prompt_version, model, mode,
                       prompt_tokens, completion_tokens, latency_ms, status, error_code, fallback_reason, created_at
                FROM llm_calls
                ORDER BY created_at DESC
                LIMIT ?
                """;
        return jdbc.query(sql, (rs, i) -> new LlmCallRecord(
                rs.getString("id"),
                rs.getString("request_id"),
                rs.getString("user_id") != null ? UUID.fromString(rs.getString("user_id")) : null,
                rs.getString("expert"),
                rs.getString("prompt_version"),
                rs.getString("model"),
                rs.getString("mode"),
                rs.getInt("prompt_tokens"),
                rs.getInt("completion_tokens"),
                rs.getLong("latency_ms"),
                rs.getString("status"),
                rs.getString("error_code"),
                rs.getString("fallback_reason"),
                rs.getTimestamp("created_at").toInstant()
        ), Math.max(1, limit));
    }

    @SuppressWarnings("unchecked")
    private List<Citation> parseCitationsJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        Object raw = AiJson.parse(json);
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        List<Citation> result = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                Map<String, Object> m = (Map<String, Object>) map;
                result.add(new Citation(
                        m.get("chunk_id") != null ? String.valueOf(m.get("chunk_id")) : null,
                        String.valueOf(m.get("asset_id")),
                        m.get("segment_id") != null ? String.valueOf(m.get("segment_id")) : null,
                        m.get("page") instanceof Number n ? n.intValue() : null,
                        m.get("start_ms") instanceof Number n ? n.longValue() : null,
                        m.get("end_ms") instanceof Number n ? n.longValue() : null,
                        String.valueOf(m.get("quote"))
                ));
            }
        }
        return result;
    }
}
