package com.retell.ai.gateway;

import com.retell.ai.common.AiErrorCode;
import com.retell.ai.common.AiException;
import com.retell.ai.config.AiProperties;
import com.retell.ai.port.AiPersistencePort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 具备双模切换（mock/live）、熔断器（连续失败开启 60s）、失败自动切 Mock 降级及 llm_calls 审计记录的顶层 LlmGateway。
 */
public class ResilientLlmGateway implements LlmGateway {

    private static final Logger log = LoggerFactory.getLogger(ResilientLlmGateway.class);

    private final AiProperties properties;
    private final DeepSeekLlmGateway liveGateway;
    private final MockLlmGateway mockGateway;
    private final AiPersistencePort persistencePort;

    private final AtomicInteger consecutiveFailures = new AtomicInteger(0);
    private final AtomicLong circuitOpenUntilEpochMs = new AtomicLong(0L);

    public ResilientLlmGateway(
            AiProperties properties,
            DeepSeekLlmGateway liveGateway,
            MockLlmGateway mockGateway,
            AiPersistencePort persistencePort
    ) {
        this.properties = properties;
        this.liveGateway = liveGateway;
        this.mockGateway = mockGateway;
        this.persistencePort = persistencePort;
    }

    @Override
    public String resolveModel(ModelClass modelClass) {
        return liveGateway.resolveModel(modelClass);
    }

    @Override
    public LlmResult complete(LlmRequest request) {
        if (!properties.isLiveMode()) {
            LlmResult res = mockGateway.complete(request);
            recordAudit(request, res, "mock", "SUCCEEDED", null, null);
            return res;
        }

        long start = System.nanoTime();
        if (isCircuitOpen()) {
            return handleLiveFailureOnComplete(
                    request,
                    start,
                    new AiException(AiErrorCode.LLM_UNAVAILABLE, "AI circuit breaker is open")
            );
        }

        try {
            LlmResult res = liveGateway.complete(request);
            onLiveSuccess();
            recordAudit(request, res, "live", "SUCCEEDED", null, null);
            return res;
        } catch (AiException ex) {
            onLiveError(ex);
            return handleLiveFailureOnComplete(request, start, ex);
        }
    }

    @Override
    public void stream(LlmRequest request, LlmStreamHandler handler) {
        if (!properties.isLiveMode()) {
            mockGateway.stream(request, new AuditingStreamHandler(request, "mock", null, handler));
            return;
        }

        if (isCircuitOpen()) {
            AiException openEx = new AiException(AiErrorCode.LLM_UNAVAILABLE, "AI circuit breaker is open");
            if (properties.isFallbackToMock()) {
                log.warn("Circuit breaker open [request_id={}], falling back to MockLlmGateway", request.requestId());
                mockGateway.stream(request, new AuditingStreamHandler(request, "fallback_mock", "CIRCUIT_OPEN", handler));
            } else {
                recordFailedAudit(request, "live", 0L, openEx.getErrorCode().name());
                handler.onError(openEx);
            }
            return;
        }

        AtomicBoolean anyDeltaSent = new AtomicBoolean(false);
        long start = System.nanoTime();

        LlmStreamHandler interceptingHandler = new LlmStreamHandler() {
            @Override
            public void onDelta(String textDelta) {
                anyDeltaSent.set(true);
                handler.onDelta(textDelta);
            }

            @Override
            public void onComplete(LlmResult result) {
                onLiveSuccess();
                recordAudit(request, result, "live", "SUCCEEDED", null, null);
                handler.onComplete(result);
            }

            @Override
            public void onError(AiException error) {
                onLiveError(error);
                long latency = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
                if (!anyDeltaSent.get() && properties.isFallbackToMock()) {
                    log.warn("Live stream failed before delta [request_id={}, code={}], falling back to mock",
                            request.requestId(), error.getErrorCode());
                    mockGateway.stream(
                            request,
                            new AuditingStreamHandler(request, "fallback_mock", error.getErrorCode().name(), handler)
                    );
                } else {
                    recordFailedAudit(request, "live", latency, error.getErrorCode().name());
                    handler.onError(error);
                }
            }

            @Override
            public boolean isCancelled() {
                return handler.isCancelled();
            }
        };

        try {
            liveGateway.stream(request, interceptingHandler);
        } catch (AiException ex) {
            interceptingHandler.onError(ex);
        }
    }

    public boolean isCircuitOpen() {
        long until = circuitOpenUntilEpochMs.get();
        return until > 0 && System.currentTimeMillis() < until;
    }

    private LlmResult handleLiveFailureOnComplete(LlmRequest request, long startNanos, AiException ex) {
        long latency = Math.max(1L, (System.nanoTime() - startNanos) / 1_000_000L);
        if (properties.isFallbackToMock()) {
            log.warn("Live DeepSeek call failed [request_id={}, code={}], degrading to MockLlmGateway",
                    request.requestId(), ex.getErrorCode());
            LlmResult fallbackRes = mockGateway.complete(request);
            recordAudit(request, fallbackRes, "fallback_mock", "DEGRADED", ex.getErrorCode().name(), ex.getMessage());
            return fallbackRes;
        }
        recordFailedAudit(request, "live", latency, ex.getErrorCode().name());
        throw ex;
    }

    private void onLiveSuccess() {
        consecutiveFailures.set(0);
        circuitOpenUntilEpochMs.set(0L);
    }

    private void onLiveError(AiException ex) {
        if (ex.getErrorCode() == AiErrorCode.VALIDATION_ERROR) {
            return;
        }
        int fails = consecutiveFailures.incrementAndGet();
        if (fails >= Math.max(1, properties.getCircuitBreakerFailureThreshold())) {
            long openMs = Math.max(5, properties.getCircuitBreakerOpenSeconds()) * 1000L;
            circuitOpenUntilEpochMs.set(System.currentTimeMillis() + openMs);
            log.error("AI circuit breaker OPENED for {} seconds after {} consecutive failures",
                    properties.getCircuitBreakerOpenSeconds(), fails);
        }
    }

    private void recordAudit(
            LlmRequest req,
            LlmResult res,
            String mode,
            String status,
            String errorCode,
            String fallbackReason
    ) {
        persistencePort.recordLlmCall(new AiPersistencePort.LlmCallRecord(
                UUID.randomUUID().toString(),
                req.requestId(),
                req.userId(),
                req.expert(),
                req.promptVersion(),
                res.model(),
                mode,
                res.usage().promptTokens(),
                res.usage().completionTokens(),
                res.latencyMs(),
                status,
                errorCode,
                fallbackReason,
                Instant.now()
        ));
    }

    private void recordFailedAudit(LlmRequest req, String mode, long latencyMs, String errorCode) {
        persistencePort.recordLlmCall(new AiPersistencePort.LlmCallRecord(
                UUID.randomUUID().toString(),
                req.requestId(),
                req.userId(),
                req.expert(),
                req.promptVersion(),
                resolveModel(req.modelClass()),
                mode,
                0,
                0,
                latencyMs,
                "FAILED",
                errorCode,
                null,
                Instant.now()
        ));
    }

    private final class AuditingStreamHandler implements LlmStreamHandler {
        private final LlmRequest request;
        private final String mode;
        private final String fallbackReason;
        private final LlmStreamHandler delegate;

        AuditingStreamHandler(
                LlmRequest request,
                String mode,
                String fallbackReason,
                LlmStreamHandler delegate
        ) {
            this.request = request;
            this.mode = mode;
            this.fallbackReason = fallbackReason;
            this.delegate = delegate;
        }

        @Override
        public void onDelta(String textDelta) {
            delegate.onDelta(textDelta);
        }

        @Override
        public void onComplete(LlmResult result) {
            String status = fallbackReason != null ? "DEGRADED" : "SUCCEEDED";
            recordAudit(request, result, mode, status, fallbackReason, fallbackReason);
            delegate.onComplete(result);
        }

        @Override
        public void onError(AiException error) {
            recordFailedAudit(request, mode, 0L, error.getErrorCode().name());
            delegate.onError(error);
        }

        @Override
        public boolean isCancelled() {
            return delegate.isCancelled();
        }
    }
}
