package com.retell.ai.qa;

import com.retell.ai.common.AiException;
import com.retell.ai.common.SseStreamHelper;
import com.retell.ai.config.AiProperties;
import com.retell.ai.expert.QaExpert;
import com.retell.ai.gateway.LlmGateway;
import com.retell.ai.gateway.ModelClass;
import com.retell.ai.orchestrator.AiOrchestrator;
import com.retell.ai.port.CourseAccessPort;
import com.retell.ai.rag.EvidenceChunk;
import com.retell.ai.rag.RetrievalService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.UUID;

/**
 * 课程答疑应用服务（先鉴权、校验课堂归属与限流，再开启 SSE 或同步返回）。
 */
public class QaService {

    private final AiOrchestrator orchestrator;
    private final CourseAccessPort courseAccessPort;
    private final RetrievalService retrievalService;
    private final LlmGateway llmGateway;
    private final SseStreamHelper sseStreamHelper;
    private final AiProperties properties;

    public QaService(
            AiOrchestrator orchestrator,
            CourseAccessPort courseAccessPort,
            RetrievalService retrievalService,
            LlmGateway llmGateway,
            SseStreamHelper sseStreamHelper,
            AiProperties properties
    ) {
        this.orchestrator = orchestrator;
        this.courseAccessPort = courseAccessPort;
        this.retrievalService = retrievalService;
        this.llmGateway = llmGateway;
        this.sseStreamHelper = sseStreamHelper;
        this.properties = properties;
    }

    public SseEmitter streamQa(
            UUID userId,
            QaDtos.QaRequest req,
            String requestId,
            HttpServletResponse response
    ) {
        PreparedQa prepared = validateAndPrepare(userId, req, requestId);
        String model = llmGateway.resolveModel(ModelClass.FAST);

        return sseStreamHelper.startStream(
                requestId,
                prepared.input().messageId(),
                model,
                response,
                streamSession -> orchestrator.qa().streamAnswer(
                        prepared.input(),
                        streamSession::sendDelta,
                        out -> streamSession.sendDone(new QaDtos.QaDonePayload(
                                out.messageId(),
                                out.content(),
                                out.citations(),
                                out.unsupported(),
                                out.usage()
                        )),
                        err -> streamSession.sendError(err.getErrorCode(), err.getMessage()),
                        streamSession::isCancelled
                )
        );
    }

    public QaDtos.QaDonePayload answerSync(UUID userId, QaDtos.QaRequest req, String requestId) {
        PreparedQa prepared = validateAndPrepare(userId, req, requestId);
        QaExpert.QaOutput out = orchestrator.qa().answerSync(prepared.input());
        return new QaDtos.QaDonePayload(
                out.messageId(),
                out.content(),
                out.citations(),
                out.unsupported(),
                out.usage()
        );
    }

    private PreparedQa validateAndPrepare(UUID userId, QaDtos.QaRequest req, String requestId) {
        if (req == null) {
            throw AiException.validation("body", "Request body is required");
        }
        if (req.sessionId() == null || req.sessionId().isBlank()) {
            throw AiException.validation("session_id", "session_id is required");
        }
        if (req.question() == null || req.question().isBlank()) {
            throw AiException.validation("question", "question is required");
        }
        if (req.question().length() > 2000) {
            throw AiException.validation("question", "question exceeds 2000 characters");
        }

        CourseAccessPort.SessionInfo session = courseAccessPort.requireSessionAccess(userId, req.sessionId());
        if (req.knowledgePointId() != null && !req.knowledgePointId().isBlank()) {
            courseAccessPort.requireKnowledgePoint(userId, req.sessionId(), req.knowledgePointId());
        }

        orchestrator.checkUserQuota(userId);

        List<EvidenceChunk> evidence = retrievalService.search(
                userId,
                session.courseId(),
                req.sessionId(),
                req.question(),
                properties.getRagTopK()
        );

        String messageId = "msg_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        QaExpert.QaInput input = new QaExpert.QaInput(
                requestId,
                messageId,
                userId,
                session.courseId(),
                req.sessionId(),
                req.knowledgePointId(),
                req.question().trim(),
                evidence
        );
        return new PreparedQa(input);
    }

    private record PreparedQa(QaExpert.QaInput input) {
    }
}
