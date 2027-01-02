package com.retell.ai.gateway;

import com.retell.ai.common.AiErrorCode;
import com.retell.ai.common.AiException;
import com.retell.ai.common.LlmUsage;
import com.retell.ai.common.json.AiJson;
import com.retell.ai.config.AiProperties;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * DeepSeek 官方 OpenAI 兼容 API 客户端实现（《回讲_技术实现文档_v1.0.md》第 7 节）：
 * - 默认在线模型 deepseek-flash，离线重活模型 deepseek-v4-pro（全部由环境变量/配置驱动，不硬编码已弃用旧名）
 * - 支持 response_format={"type":"json_object"} 与 reasoning_effort
 * - 支持真实 SSE 流式读取，客户端断开（handler.isCancelled()）时立即关闭底层 InputStream 停止扣费
 * - 对 429/500/502/503/504 及网络超时做指数退避 + Jitter 重试；对 400/401/402/422 绝不盲目重试
 */
public class DeepSeekLlmGateway implements LlmGateway {

    private final AiProperties properties;
    private final HttpClient httpClient;

    public DeepSeekLlmGateway(AiProperties properties) {
        this(properties, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build());
    }

    public DeepSeekLlmGateway(AiProperties properties, HttpClient httpClient) {
        this.properties = properties;
        this.httpClient = httpClient;
    }

    @Override
    public String resolveModel(ModelClass modelClass) {
        return modelClass == ModelClass.DEEPSEEK_PRO
                ? properties.getModelPro()
                : properties.getModelFast();
    }

    @Override
    public LlmResult complete(LlmRequest request) {
        ensureApiKeyConfigured();
        String model = resolveModel(request.modelClass());
        String bodyJson = AiJson.stringify(buildPayload(request, model, false));
        Duration timeout = resolveTimeout(request.modelClass());

        return executeWithRetry(() -> {
            long start = System.nanoTime();
            HttpRequest httpReq = buildHttpRequest(bodyJson, timeout);
            HttpResponse<String> resp;
            try {
                resp = httpClient.send(httpReq, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            } catch (HttpTimeoutException e) {
                throw new RetryableCallException(new AiException(AiErrorCode.LLM_TIMEOUT, "DeepSeek API timed out", e));
            } catch (IOException e) {
                throw new RetryableCallException(new AiException(AiErrorCode.LLM_UNAVAILABLE, "DeepSeek network error", e));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AiException(AiErrorCode.LLM_UNAVAILABLE, "DeepSeek call interrupted", e);
            }

            checkHttpStatus(resp.statusCode(), resp.headers().firstValue("Retry-After").orElse(null));

            Map<String, Object> parsed = parseCompletionJson(resp.body());
            String content = extractMessageContent(parsed);
            String finishReason = extractFinishReason(parsed);
            LlmUsage usage = extractUsage(parsed);

            Map<String, Object> structured = null;
            if (request.jsonMode()) {
                try {
                    structured = AiJson.parseObject(content);
                } catch (IllegalArgumentException e) {
                    throw new AiException(AiErrorCode.LLM_INVALID_OUTPUT, "DeepSeek output is not valid JSON", e);
                }
            }
            long latencyMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
            return new LlmResult(
                    content,
                    structured,
                    List.of(),
                    usage,
                    model,
                    latencyMs,
                    finishReason,
                    request.requestId(),
                    false
            );
        });
    }

    @Override
    public void stream(LlmRequest request, LlmStreamHandler handler) {
        ensureApiKeyConfigured();
        String model = resolveModel(request.modelClass());
        String bodyJson = AiJson.stringify(buildPayload(request, model, true));
        Duration timeout = resolveTimeout(request.modelClass());

        // 仅在尚未向客户端推送任何 delta 前允许建连阶段的退避重试
        HttpResponse<InputStream> resp = executeWithRetry(() -> {
            HttpRequest httpReq = buildHttpRequest(bodyJson, timeout);
            HttpResponse<InputStream> r;
            try {
                r = httpClient.send(httpReq, HttpResponse.BodyHandlers.ofInputStream());
            } catch (HttpTimeoutException e) {
                throw new RetryableCallException(new AiException(AiErrorCode.LLM_TIMEOUT, "DeepSeek stream timed out", e));
            } catch (IOException e) {
                throw new RetryableCallException(new AiException(AiErrorCode.LLM_UNAVAILABLE, "DeepSeek stream network error", e));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AiException(AiErrorCode.LLM_UNAVAILABLE, "DeepSeek stream interrupted", e);
            }
            if (r.statusCode() != 200) {
                readAndCloseQuietly(r.body());
                checkHttpStatus(r.statusCode(), r.headers().firstValue("Retry-After").orElse(null));
            }
            return r;
        });

        long start = System.nanoTime();
        StringBuilder fullContent = new StringBuilder();
        LlmUsage finalUsage = LlmUsage.zero();
        String finishReason = "stop";

        try (InputStream in = resp.body();
             BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {

            String line;
            while ((line = reader.readLine()) != null) {
                if (handler.isCancelled()) {
                    // 客户端已断开连接，立即退出 try-with-resources 关闭底层流，终止模型继续生成
                    return;
                }
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith(":")) {
                    continue;
                }
                if (!trimmed.startsWith("data:")) {
                    continue;
                }
                String dataPart = trimmed.substring(5).trim();
                if ("[DONE]".equals(dataPart)) {
                    break;
                }

                Map<String, Object> chunkObj = AiJson.parseObject(dataPart);
                LlmUsage chunkUsage = extractUsage(chunkObj);
                if (chunkUsage.promptTokens() > 0 || chunkUsage.completionTokens() > 0) {
                    finalUsage = chunkUsage;
                }

                String deltaText = extractStreamDeltaContent(chunkObj);
                if (deltaText != null && !deltaText.isEmpty()) {
                    fullContent.append(deltaText);
                    handler.onDelta(deltaText);
                }
                String chunkFinish = extractFinishReason(chunkObj);
                if (chunkFinish != null && !chunkFinish.isBlank()) {
                    finishReason = chunkFinish;
                }
            }

            if (!handler.isCancelled()) {
                long latencyMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
                handler.onComplete(new LlmResult(
                        fullContent.toString(),
                        null,
                        List.of(),
                        finalUsage,
                        model,
                        latencyMs,
                        finishReason,
                        request.requestId(),
                        false
                ));
            }
        } catch (HttpTimeoutException e) {
            handler.onError(new AiException(AiErrorCode.LLM_TIMEOUT, "DeepSeek stream read timed out", e));
        } catch (IOException e) {
            if (!handler.isCancelled()) {
                handler.onError(new AiException(AiErrorCode.LLM_UNAVAILABLE, "DeepSeek stream interrupted", e));
            }
        } catch (IllegalArgumentException e) {
            handler.onError(new AiException(AiErrorCode.LLM_INVALID_OUTPUT, "Malformed SSE chunk from DeepSeek", e));
        }
    }

    private void ensureApiKeyConfigured() {
        String key = properties.getDeepseekApiKey();
        if (key == null || key.isBlank()) {
            throw new AiException(AiErrorCode.LLM_UNAVAILABLE, "DEEPSEEK_API_KEY is not configured");
        }
    }

    private Duration resolveTimeout(ModelClass modelClass) {
        int seconds = modelClass == ModelClass.DEEPSEEK_PRO
                ? properties.getOfflineTimeoutSeconds()
                : properties.getOnlineTimeoutSeconds();
        return Duration.ofSeconds(Math.max(5, seconds));
    }

    private HttpRequest buildHttpRequest(String bodyJson, Duration timeout) {
        String base = properties.getDeepseekBaseUrl();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        URI uri = URI.create(base + "/chat/completions");
        return HttpRequest.newBuilder(uri)
                .timeout(timeout)
                .header("Authorization", "Bearer " + properties.getDeepseekApiKey().trim())
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(bodyJson, StandardCharsets.UTF_8))
                .build();
    }

    private Map<String, Object> buildPayload(LlmRequest request, String model, boolean stream) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);

        List<Map<String, String>> msgs = new ArrayList<>(request.messages().size());
        for (LlmMessage m : request.messages()) {
            msgs.add(Map.of("role", m.role(), "content", m.content()));
        }
        payload.put("messages", msgs);
        payload.put("temperature", request.temperature());
        payload.put("max_tokens", request.maxTokens());
        payload.put("stream", stream);

        if (stream) {
            payload.put("stream_options", Map.of("include_usage", true));
        }
        if (request.jsonMode()) {
            payload.put("response_format", Map.of("type", "json_object"));
        }
        if (request.reasoningEffort() != null && !request.reasoningEffort().isBlank()) {
            payload.put("reasoning_effort", request.reasoningEffort());
        }
        return payload;
    }

    private void checkHttpStatus(int status, String retryAfterHeader) {
        if (status >= 200 && status < 300) {
            return;
        }
        Long retryAfterMs = parseRetryAfterMs(retryAfterHeader);
        if (status == 429) {
            throw new RetryableCallException(
                    new AiException(AiErrorCode.LLM_RATE_LIMITED, "DeepSeek rate limited (HTTP 429)"),
                    retryAfterMs
            );
        }
        if (status == 504) {
            throw new RetryableCallException(
                    new AiException(AiErrorCode.LLM_TIMEOUT, "DeepSeek gateway timeout (HTTP 504)"),
                    retryAfterMs
            );
        }
        if (status >= 500) {
            throw new RetryableCallException(
                    new AiException(AiErrorCode.LLM_UNAVAILABLE, "DeepSeek server unavailable (HTTP " + status + ")"),
                    retryAfterMs
            );
        }
        if (status == 400 || status == 422) {
            throw new AiException(AiErrorCode.VALIDATION_ERROR, "DeepSeek rejected request parameters (HTTP " + status + ")");
        }
        // 401 / 402 (余额不足) / 403：不重试，不泄露内部 Key
        throw new AiException(AiErrorCode.LLM_UNAVAILABLE, "DeepSeek service unavailable (HTTP " + status + ")");
    }

    private static Long parseRetryAfterMs(String headerVal) {
        if (headerVal == null || headerVal.isBlank()) {
            return null;
        }
        try {
            long seconds = Long.parseLong(headerVal.trim());
            return Math.max(0L, Math.min(5_000L, seconds * 1000L));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private <T> T executeWithRetry(CallSupplier<T> supplier) {
        int maxAttempts = Math.max(1, properties.getMaxRetries());
        long baseBackoff = Math.max(10L, properties.getRetryInitialBackoffMs());
        AiException lastError = null;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                return supplier.get();
            } catch (RetryableCallException retryable) {
                lastError = retryable.cause;
                if (attempt >= maxAttempts) {
                    throw lastError;
                }
                long exp = baseBackoff * (1L << (attempt - 1));
                long jitter = ThreadLocalRandom.current().nextLong(0, Math.max(1L, baseBackoff / 2));
                long computedWait = Math.min(5_000L, exp + jitter);
                long sleepMs = retryable.suggestedDelayMs != null
                        ? Math.max(computedWait, retryable.suggestedDelayMs)
                        : computedWait;
                try {
                    Thread.sleep(sleepMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw lastError;
                }
            }
        }
        throw lastError != null ? lastError : new AiException(AiErrorCode.LLM_UNAVAILABLE, "DeepSeek call failed");
    }

    private Map<String, Object> parseCompletionJson(String raw) {
        try {
            return AiJson.parseObject(raw);
        } catch (IllegalArgumentException e) {
            throw new AiException(AiErrorCode.LLM_INVALID_OUTPUT, "Invalid response JSON from DeepSeek", e);
        }
    }

    @SuppressWarnings("unchecked")
    private String extractMessageContent(Map<String, Object> root) {
        Object choicesObj = root.get("choices");
        if (choicesObj instanceof List<?> choices && !choices.isEmpty()) {
            Object first = choices.get(0);
            if (first instanceof Map<?, ?> choiceMap) {
                Object msgObj = choiceMap.get("message");
                if (msgObj instanceof Map<?, ?> msgMap) {
                    Object content = ((Map<String, Object>) msgMap).get("content");
                    return content != null ? String.valueOf(content) : "";
                }
            }
        }
        throw new AiException(AiErrorCode.LLM_INVALID_OUTPUT, "Missing choices[0].message.content in DeepSeek response");
    }

    @SuppressWarnings("unchecked")
    private String extractStreamDeltaContent(Map<String, Object> chunk) {
        Object choicesObj = chunk.get("choices");
        if (choicesObj instanceof List<?> choices && !choices.isEmpty()) {
            Object first = choices.get(0);
            if (first instanceof Map<?, ?> choiceMap) {
                Object deltaObj = choiceMap.get("delta");
                if (deltaObj instanceof Map<?, ?> deltaMap) {
                    // 仅提取面向用户的 content，不把 reasoning_content 思考草稿混入回讲/问答正文
                    Object content = ((Map<String, Object>) deltaMap).get("content");
                    return content != null ? String.valueOf(content) : null;
                }
            }
        }
        return null;
    }

    private String extractFinishReason(Map<String, Object> root) {
        Object choicesObj = root.get("choices");
        if (choicesObj instanceof List<?> choices && !choices.isEmpty()) {
            Object first = choices.get(0);
            if (first instanceof Map<?, ?> choiceMap) {
                Object reason = choiceMap.get("finish_reason");
                return reason != null ? String.valueOf(reason) : null;
            }
        }
        return null;
    }

    private LlmUsage extractUsage(Map<String, Object> root) {
        Object usageObj = root.get("usage");
        if (usageObj instanceof Map<?, ?> usageMap) {
            int prompt = usageMap.get("prompt_tokens") instanceof Number n ? n.intValue() : 0;
            int completion = usageMap.get("completion_tokens") instanceof Number n ? n.intValue() : 0;
            return new LlmUsage(prompt, completion);
        }
        return LlmUsage.zero();
    }

    private static String readAndCloseQuietly(InputStream in) {
        if (in == null) {
            return "";
        }
        try (in) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    @FunctionalInterface
    private interface CallSupplier<T> {
        T get();
    }

    private static final class RetryableCallException extends RuntimeException {
        final AiException cause;
        final Long suggestedDelayMs;

        RetryableCallException(AiException cause) {
            this(cause, null);
        }

        RetryableCallException(AiException cause, Long suggestedDelayMs) {
            super(cause);
            this.cause = cause;
            this.suggestedDelayMs = suggestedDelayMs;
        }
    }
}
