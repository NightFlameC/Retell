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

import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 课程答疑应用服务（带 5 分钟课程级问答缓存，落实《回讲_技术实现文档_v1.0.md》7.6 节成本优化策略）。
 */
public class QaService {

    private static final Duration QA_CACHE_TTL = Duration.ofMinutes(5);
    private static final int QA_CACHE_MAX_SIZE = 500;

    private final AiOrchestrator orchestrator;
    private final CourseAccessPort courseAccessPort;
    private final RetrievalService retrievalService;
    private final LlmGateway llmGateway;
    private final SseStreamHelper sseStreamHelper;
    private final AiProperties properties;
    private final Map<String, CachedQaEntry> responseCache = new LinkedHashMap<>(128, 0.75f, true);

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
        QaExpert.QaOutput cached = lookupCache(prepared.cacheKey());

        if (cached != null) {
            return sseStreamHelper.startStream(
                    requestId,
                    prepared.input().messageId(),
                    model,
                    response,
                    streamSession -> {
                        streamSession.sendDelta(cached.content());
                        streamSession.sendDone(new QaDtos.QaDonePayload(
                                prepared.input().messageId(),
                                cached.content(),
                                cached.citations(),
                                cached.unsupported(),
                                cached.usage()
                        ));
                    }
            );
        }

        return sseStreamHelper.startStream(
                requestId,
                prepared.input().messageId(),
                model,
                response,
                streamSession -> orchestrator.qa().streamAnswer(
                        prepared.input(),
                        streamSession::sendDelta,
                        out -> {
                            putCache(prepared.cacheKey(), out);
                            streamSession.sendDone(new QaDtos.QaDonePayload(
                                    out.messageId(),
                                    out.content(),
                                    out.citations(),
                                    out.unsupported(),
                                    out.usage()
                            ));
                        },
                        err -> streamSession.sendError(err.getErrorCode(), err.getMessage()),
                        streamSession::isCancelled
                )
        );
    }

    public QaDtos.QaDonePayload answerSync(UUID userId, QaDtos.QaRequest req, String requestId) {
        PreparedQa prepared = validateAndPrepare(userId, req, requestId);
        QaExpert.QaOutput cached = lookupCache(prepared.cacheKey());
        if (cached != null) {
            return new QaDtos.QaDonePayload(
                    prepared.input().messageId(),
                    cached.content(),
                    cached.citations(),
                    cached.unsupported(),
                    cached.usage()
            );
        }
        QaExpert.QaOutput out = orchestrator.qa().answerSync(prepared.input());
        putCache(prepared.cacheKey(), out);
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

        String trimmedQuestion = req.question().trim();
        String cacheKey = userId + "::" + req.sessionId() + "::" + trimmedQuestion.toLowerCase(Locale.ROOT);

        List<EvidenceChunk> evidence = retrievalService.search(
                userId,
                session.courseId(),
                req.sessionId(),
                trimmedQuestion,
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
                trimmedQuestion,
                evidence
        );
        return new PreparedQa(input, cacheKey);
    }

    private QaExpert.QaOutput lookupCache(String key) {
        Instant now = Instant.now();
        synchronized (responseCache) {
            CachedQaEntry entry = responseCache.get(key);
            if (entry == null) {
                return null;
            }
            if (entry.expiresAt.isBefore(now)) {
                responseCache.remove(key);
                return null;
            }
            return entry.output;
        }
    }

    private void putCache(String key, QaExpert.QaOutput output) {
        Instant now = Instant.now();
        synchronized (responseCache) {
            Iterator<Map.Entry<String, CachedQaEntry>> it = responseCache.entrySet().iterator();
            while (it.hasNext()) {
                if (it.next().getValue().expiresAt.isBefore(now)) {
                    it.remove();
                }
            }
            Iterator<Map.Entry<String, CachedQaEntry>> lru = responseCache.entrySet().iterator();
            while (responseCache.size() >= QA_CACHE_MAX_SIZE && lru.hasNext()) {
                lru.next();
                lru.remove();
            }
            responseCache.put(key, new CachedQaEntry(output, now.plus(QA_CACHE_TTL)));
        }
    }

    private record PreparedQa(QaExpert.QaInput input, String cacheKey) {
    }

    private record CachedQaEntry(QaExpert.QaOutput output, Instant expiresAt) {
    }
}
