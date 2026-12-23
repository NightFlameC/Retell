package com.retell.ai.common;

import com.retell.ai.common.json.AiJson;

import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 24 小时请求幂等执行器（落实《回讲_接口规范_v1.0.md》1.3 节：
 * “关键 POST 可带 Idempotency-Key；同一 key 24 小时内返回同一结果”）：
 * - 作用域按 (userId, operation, idempotencyKey) 严格隔离，防止跨用户撞键；
 * - 若同一 Key 携带不同请求体重复提交，返回 409 CONFLICT；
 * - 采用有界容量（默认 10,000 条）与惰性过期清理，防止内存无限增长。
 */
public class IdempotencyExecutor {

    private static final Duration DEFAULT_TTL = Duration.ofHours(24);
    private static final int MAX_ENTRIES = 10_000;

    private final Duration ttl;
    private final Map<String, CachedEntry> cache = new LinkedHashMap<>(256, 0.75f, true);

    public IdempotencyExecutor() {
        this(DEFAULT_TTL);
    }

    public IdempotencyExecutor(Duration ttl) {
        this.ttl = ttl != null ? ttl : DEFAULT_TTL;
    }

    @SuppressWarnings("unchecked")
    public <T> T execute(
            UUID userId,
            String operation,
            String idempotencyKey,
            Object requestBody,
            Supplier<T> action
    ) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return action.get();
        }
        String trimmedKey = idempotencyKey.trim();
        if (trimmedKey.length() > 128) {
            throw AiException.validation("Idempotency-Key", "Idempotency-Key exceeds 128 characters");
        }

        String compositeKey = userId + "::" + operation + "::" + trimmedKey;
        String payloadFingerprint = AiJson.stringify(requestBody);
        Instant now = Instant.now();

        synchronized (cache) {
            evictExpiredAndOverflow(now);
            CachedEntry existing = cache.get(compositeKey);
            if (existing != null) {
                if (!Objects.equals(existing.payloadFingerprint, payloadFingerprint)) {
                    throw new AiException(
                            AiErrorCode.CONFLICT,
                            "Idempotency-Key was already used with a different request payload"
                    );
                }
                return (T) existing.response;
            }
        }

        T result = action.get();

        synchronized (cache) {
            evictExpiredAndOverflow(Instant.now());
            cache.put(compositeKey, new CachedEntry(payloadFingerprint, result, Instant.now().plus(ttl)));
        }
        return result;
    }

    private void evictExpiredAndOverflow(Instant now) {
        Iterator<Map.Entry<String, CachedEntry>> it = cache.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, CachedEntry> entry = it.next();
            if (entry.getValue().expiresAt.isBefore(now)) {
                it.remove();
            }
        }
        Iterator<Map.Entry<String, CachedEntry>> lruIt = cache.entrySet().iterator();
        while (cache.size() >= MAX_ENTRIES && lruIt.hasNext()) {
            lruIt.next();
            lruIt.remove();
        }
    }

    private record CachedEntry(
            String payloadFingerprint,
            Object response,
            Instant expiresAt
    ) {
    }
}
