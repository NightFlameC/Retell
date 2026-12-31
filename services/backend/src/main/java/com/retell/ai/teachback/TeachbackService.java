package com.retell.ai.teachback;

import com.retell.ai.common.AiErrorCode;
import com.retell.ai.common.AiException;
import com.retell.ai.common.SseStreamHelper;
import com.retell.ai.config.AiProperties;
import com.retell.ai.expert.TeachbackExpert;
import com.retell.ai.gateway.LlmGateway;
import com.retell.ai.gateway.ModelClass;
import com.retell.ai.orchestrator.AiOrchestrator;
import com.retell.ai.orchestrator.LearnerProfileAnalyzer;
import com.retell.ai.orchestrator.TeachbackState;
import com.retell.ai.orchestrator.TeachbackStateMachine;
import com.retell.ai.port.AiPersistencePort;
import com.retell.ai.port.CourseAccessPort;
import com.retell.ai.port.MasteryPort;
import com.retell.ai.rag.EvidenceChunk;
import com.retell.ai.rag.RetrievalService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 回讲业务编排服务：
 * - 创建回讲并生成 L0 首问
 * - 流式推进回讲轮次（仅在 done 时原子保存学生轮次与小惑轮次，失败绝不保存半截记录）
 * - 幂等结束回讲并持久化结构化总结
 */
public class TeachbackService {

    private static final Set<String> ALLOWED_INPUT_MODES = Set.of("TEXT", "VOICE");

    private final AiOrchestrator orchestrator;
    private final CourseAccessPort courseAccessPort;
    private final RetrievalService retrievalService;
    private final AiPersistencePort persistencePort;
    private final TeachbackStateMachine stateMachine;
    private final LlmGateway llmGateway;
    private final SseStreamHelper sseStreamHelper;
    private final AiProperties properties;
    private final LearnerProfileAnalyzer learnerProfileAnalyzer;

    public TeachbackService(
            AiOrchestrator orchestrator,
            CourseAccessPort courseAccessPort,
            RetrievalService retrievalService,
            AiPersistencePort persistencePort,
            TeachbackStateMachine stateMachine,
            LlmGateway llmGateway,
            SseStreamHelper sseStreamHelper,
            AiProperties properties
    ) {
        this(
                orchestrator,
                courseAccessPort,
                retrievalService,
                persistencePort,
                stateMachine,
                llmGateway,
                sseStreamHelper,
                properties,
                new LearnerProfileAnalyzer(persistencePort, new MasteryPort.InMemoryMasteryAdapter())
        );
    }

    public TeachbackService(
            AiOrchestrator orchestrator,
            CourseAccessPort courseAccessPort,
            RetrievalService retrievalService,
            AiPersistencePort persistencePort,
            TeachbackStateMachine stateMachine,
            LlmGateway llmGateway,
            SseStreamHelper sseStreamHelper,
            AiProperties properties,
            LearnerProfileAnalyzer learnerProfileAnalyzer
    ) {
        this.orchestrator = orchestrator;
        this.courseAccessPort = courseAccessPort;
        this.retrievalService = retrievalService;
        this.persistencePort = persistencePort;
        this.stateMachine = stateMachine;
        this.llmGateway = llmGateway;
        this.sseStreamHelper = sseStreamHelper;
        this.properties = properties;
        this.learnerProfileAnalyzer = learnerProfileAnalyzer;
    }

    public TeachbackDtos.CreateTeachbackResponse createTeachback(
            UUID userId,
            TeachbackDtos.CreateTeachbackRequest req,
            String requestId
    ) {
        if (req == null) {
            throw AiException.validation("body", "Request body is required");
        }
        if (req.sessionId() == null || req.sessionId().isBlank()) {
            throw AiException.validation("session_id", "session_id is required");
        }
        if (req.knowledgePointId() == null || req.knowledgePointId().isBlank()) {
            throw AiException.validation("knowledge_point_id", "knowledge_point_id is required");
        }
        if (req.selfRating() != null && (req.selfRating() < 1 || req.selfRating() > 5)) {
            throw AiException.validation("self_rating", "self_rating must be between 1 and 5");
        }

        CourseAccessPort.SessionInfo session = courseAccessPort.requireSessionAccess(userId, req.sessionId());
        CourseAccessPort.KnowledgePointInfo kp = courseAccessPort.requireKnowledgePoint(
                userId,
                req.sessionId(),
                req.knowledgePointId()
        );

        orchestrator.checkUserQuota(userId);

        List<EvidenceChunk> evidence = retrievalService.search(
                userId,
                session.courseId(),
                req.sessionId(),
                kp.title() + " " + kp.summary(),
                properties.getRagTopK()
        );

        LearnerProfileAnalyzer.LearnerInsight learnerInsight =
                learnerProfileAnalyzer.analyzeForKnowledgePoint(userId, kp.id());
        String enrichedKpTitle = learnerInsight.dominantErrorType() != null
                ? kp.title() + "（历史薄弱点：" + learnerInsight.dominantErrorType() + "）"
                : kp.title();

        TeachbackExpert.TurnResult first = orchestrator.teachback().generateFirstTurn(
                requestId,
                userId,
                session.courseId(),
                req.sessionId(),
                kp.id(),
                enrichedKpTitle,
                req.selfRating(),
                evidence
        );

        Instant now = Instant.now();
        String teachbackId = UUID.randomUUID().toString();
        String firstTurnId = UUID.randomUUID().toString();

        AiPersistencePort.TeachbackSessionRecord sessionRecord = new AiPersistencePort.TeachbackSessionRecord(
                teachbackId,
                userId,
                req.sessionId(),
                kp.id(),
                req.selfRating(),
                "ACTIVE",
                TeachbackState.WAIT_ANSWER.name(),
                null,
                now,
                now
        );
        persistencePort.saveTeachbackSession(sessionRecord);

        AiPersistencePort.TeachbackTurnRecord turnRecord = new AiPersistencePort.TeachbackTurnRecord(
                firstTurnId,
                teachbackId,
                1,
                "ASSISTANT",
                first.content(),
                first.questionType(),
                first.helpLevel(),
                null,
                first.citations(),
                false,
                now
        );
        persistencePort.saveTeachbackTurn(turnRecord);

        return new TeachbackDtos.CreateTeachbackResponse(
                teachbackId,
                "ACTIVE",
                new TeachbackDtos.TeachbackTurnDto(
                        firstTurnId,
                        "ASSISTANT",
                        first.content(),
                        first.questionType(),
                        first.helpLevel(),
                        first.citations(),
                        now.toString()
                )
        );
    }

    public SseEmitter streamTurn(
            UUID userId,
            String teachbackId,
            TeachbackDtos.SubmitTurnRequest req,
            String requestId,
            HttpServletResponse response
    ) {
        if (req == null || req.content() == null || req.content().isBlank()) {
            throw AiException.validation("content", "content is required");
        }
        if (req.content().length() > 4000) {
            throw AiException.validation("content", "content exceeds 4000 characters");
        }
        String inputMode = (req.inputMode() == null || req.inputMode().isBlank())
                ? "TEXT"
                : req.inputMode().trim().toUpperCase();
        if (!ALLOWED_INPUT_MODES.contains(inputMode)) {
            throw AiException.validation("input_mode", "input_mode must be TEXT or VOICE");
        }

        AiPersistencePort.TeachbackSessionRecord tbSession = requireOwnedTeachbackSession(userId, teachbackId);
        if (!"ACTIVE".equalsIgnoreCase(tbSession.status())) {
            throw new AiException(AiErrorCode.CONFLICT, "Teachback session is already completed");
        }

        CourseAccessPort.SessionInfo courseSession =
                courseAccessPort.requireSessionAccess(userId, tbSession.sessionId());
        CourseAccessPort.KnowledgePointInfo kp = courseAccessPort.requireKnowledgePoint(
                userId,
                tbSession.sessionId(),
                tbSession.knowledgePointId()
        );

        List<AiPersistencePort.TeachbackTurnRecord> history = persistencePort.listTeachbackTurns(teachbackId);
        int assistantTurnsSoFar = (int) history.stream()
                .filter(t -> "ASSISTANT".equalsIgnoreCase(t.role()))
                .count();
        String lastAssistantHelp = history.stream()
                .filter(t -> "ASSISTANT".equalsIgnoreCase(t.role()))
                .reduce((first, second) -> second)
                .map(AiPersistencePort.TeachbackTurnRecord::helpLevel)
                .orElse("L0");

        List<String> previousQuestionTypes = history.stream()
                .filter(t -> "ASSISTANT".equalsIgnoreCase(t.role()) && t.questionType() != null)
                .map(AiPersistencePort.TeachbackTurnRecord::questionType)
                .toList();

        TeachbackStateMachine.TurnDecision decision = stateMachine.planNextTurn(
                req.helpLevel(),
                lastAssistantHelp,
                req.content(),
                assistantTurnsSoFar,
                previousQuestionTypes
        );

        orchestrator.checkUserQuota(userId);

        List<EvidenceChunk> evidence = retrievalService.search(
                userId,
                courseSession.courseId(),
                tbSession.sessionId(),
                kp.title() + " " + req.content(),
                properties.getRagTopK()
        );

        TeachbackExpert.TurnStreamInput streamInput = new TeachbackExpert.TurnStreamInput(
                requestId,
                userId,
                courseSession.courseId(),
                tbSession.sessionId(),
                kp.id(),
                kp.title(),
                tbSession.selfRating(),
                req.content().trim(),
                decision,
                history,
                evidence
        );

        String messageId = "msg_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String model = llmGateway.resolveModel(ModelClass.FAST);

        return sseStreamHelper.startStream(
                requestId,
                messageId,
                model,
                response,
                streamSession -> orchestrator.teachback().streamTurn(
                        streamInput,
                        streamSession::sendDelta,
                        turnResult -> {
                            // 严格遵循接口规范 7.2：仅在完整生成成功后才持久化轮次，流失败绝不写入半截 turn
                            Instant now = Instant.now();
                            int baseIdx = history.size();
                            String userTurnId = UUID.randomUUID().toString();
                            String assistantTurnId = UUID.randomUUID().toString();

                            persistencePort.saveTeachbackTurn(new AiPersistencePort.TeachbackTurnRecord(
                                    userTurnId,
                                    teachbackId,
                                    baseIdx + 1,
                                    "USER",
                                    req.content().trim(),
                                    null,
                                    decision.targetHelpLevel(),
                                    inputMode,
                                    List.of(),
                                    false,
                                    now
                            ));
                            persistencePort.saveTeachbackTurn(new AiPersistencePort.TeachbackTurnRecord(
                                    assistantTurnId,
                                    teachbackId,
                                    baseIdx + 2,
                                    "ASSISTANT",
                                    turnResult.content(),
                                    turnResult.questionType(),
                                    turnResult.helpLevel(),
                                    null,
                                    turnResult.citations(),
                                    turnResult.isFinal(),
                                    now
                            ));

                            TeachbackState nextStage = stateMachine.afterTurnPersisted(turnResult.isFinal());
                            persistencePort.saveTeachbackSession(
                                    tbSession.withStateAndStatus(nextStage.name(), tbSession.status(), null)
                            );

                            streamSession.sendDone(new TeachbackDtos.TurnDonePayload(
                                    userTurnId,
                                    assistantTurnId,
                                    turnResult.content(),
                                    turnResult.citations(),
                                    turnResult.questionType(),
                                    turnResult.helpLevel(),
                                    turnResult.isFinal(),
                                    turnResult.usage()
                            ));
                        },
                        err -> streamSession.sendError(err.getErrorCode(), err.getMessage()),
                        streamSession::isCancelled
                )
        );
    }

    @SuppressWarnings("unchecked")
    public TeachbackDtos.FinishTeachbackResponse finishTeachback(
            UUID userId,
            String teachbackId,
            String requestId
    ) {
        AiPersistencePort.TeachbackSessionRecord tbSession = requireOwnedTeachbackSession(userId, teachbackId);

        // 接口规范 6.4：结束操作幂等，已 COMPLETED 再次调用返回同一 summary
        if ("COMPLETED".equalsIgnoreCase(tbSession.status()) && tbSession.summaryPayload() != null) {
            return mapSavedSummary(tbSession.summaryPayload());
        }

        CourseAccessPort.SessionInfo courseSession =
                courseAccessPort.requireSessionAccess(userId, tbSession.sessionId());
        CourseAccessPort.KnowledgePointInfo kp = courseAccessPort.requireKnowledgePoint(
                userId,
                tbSession.sessionId(),
                tbSession.knowledgePointId()
        );

        orchestrator.checkUserQuota(userId);

        List<AiPersistencePort.TeachbackTurnRecord> history = persistencePort.listTeachbackTurns(teachbackId);
        List<EvidenceChunk> evidence = retrievalService.search(
                userId,
                courseSession.courseId(),
                tbSession.sessionId(),
                kp.title() + " " + kp.summary(),
                properties.getRagTopK()
        );

        TeachbackExpert.SummaryResult summary = orchestrator.teachback().generateSummary(
                requestId,
                userId,
                courseSession.courseId(),
                tbSession.sessionId(),
                kp.id(),
                kp.title(),
                tbSession.selfRating(),
                history,
                evidence
        );

        List<TeachbackDtos.NextActionDto> actionDtos = summary.nextActions().stream()
                .map(a -> new TeachbackDtos.NextActionDto(a.type(), a.knowledgePointId(), a.text()))
                .toList();

        Map<String, Object> savedPayload = new LinkedHashMap<>();
        savedPayload.put("summary", summary.summary());
        savedPayload.put("strengths", summary.strengths());
        savedPayload.put("gaps", summary.gaps());
        List<Map<String, String>> rawActions = summary.nextActions().stream()
                .map(a -> Map.of("type", a.type(), "knowledge_point_id", a.knowledgePointId(), "text", a.text()))
                .toList();
        savedPayload.put("next_actions", rawActions);

        persistencePort.saveTeachbackSession(
                tbSession.withStateAndStatus(TeachbackState.SUMMARY.name(), "COMPLETED", savedPayload)
        );

        return new TeachbackDtos.FinishTeachbackResponse(
                summary.summary(),
                summary.strengths(),
                summary.gaps(),
                actionDtos,
                "COMPLETED"
        );
    }

    private AiPersistencePort.TeachbackSessionRecord requireOwnedTeachbackSession(UUID userId, String teachbackId) {
        if (teachbackId == null || teachbackId.isBlank()) {
            throw AiException.validation("teachback_id", "teachback_id is required");
        }
        AiPersistencePort.TeachbackSessionRecord record = persistencePort.findTeachbackSession(teachbackId)
                .orElseThrow(() -> new AiException(AiErrorCode.NOT_FOUND, "Teachback session not found: " + teachbackId));
        if (!userId.equals(record.userId())) {
            throw new AiException(AiErrorCode.FORBIDDEN, "Access denied to teachback session");
        }
        return record;
    }

    @SuppressWarnings("unchecked")
    private TeachbackDtos.FinishTeachbackResponse mapSavedSummary(Map<String, Object> payload) {
        String summary = String.valueOf(payload.getOrDefault("summary", ""));
        List<String> strengths = ((List<Object>) payload.getOrDefault("strengths", List.of()))
                .stream().map(String::valueOf).toList();
        List<String> gaps = ((List<Object>) payload.getOrDefault("gaps", List.of()))
                .stream().map(String::valueOf).toList();
        List<TeachbackDtos.NextActionDto> actions = new ArrayList<>();
        if (payload.get("next_actions") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    actions.add(new TeachbackDtos.NextActionDto(
                            String.valueOf(m.get("type")),
                            String.valueOf(m.get("knowledge_point_id")),
                            String.valueOf(m.get("text"))
                    ));
                }
            }
        }
        return new TeachbackDtos.FinishTeachbackResponse(summary, strengths, gaps, actions, "COMPLETED");
    }
}
