package com.retell.ai.common;

import com.retell.ai.port.AiDistributedStatePort;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AI 接口按用户限流器：
 * - 默认采用本地高精度双滑动窗口（每分钟 + 每日配额）；
 * - 当注入分布式状态存储（如 ReflectiveRedisStateAdapter）时，自动启用 Redis 原子计数限流，并在 Redis 故障时平滑降级。
 */
public class UserRateLimiter {

    private final int maxPerMinute;
    private final int maxPerDay;
    private final AiDistributedStatePort distributedStatePort;
    private final ConcurrentHashMap<UUID, UserWindow> windows = new ConcurrentHashMap<>();

    public UserRateLimiter(int maxPerMinute, int maxPerDay) {
        this(maxPerMinute, maxPerDay, null);
    }

    public UserRateLimiter(int maxPerMinute, int maxPerDay, AiDistributedStatePort distributedStatePort) {
        this.maxPerMinute = Math.max(1, maxPerMinute);
        this.maxPerDay = Math.max(1, maxPerDay);
        this.distributedStatePort = distributedStatePort;
    }

    public void checkAndConsume(UUID userId) {
        if (distributedStatePort != null) {
            long epochMin = Instant.now().getEpochSecond() / 60L;
            long epochDay = Instant.now().getEpochSecond() / 86_400L;
            long minCount = distributedStatePort.increment(
                    "retell:ai:rl:min:" + userId + ":" + epochMin, Duration.ofSeconds(70));
            if (minCount > maxPerMinute) {
                throw new AiException(AiErrorCode.RATE_LIMITED, "Too many AI requests per minute, please slow down");
            }
            long dayCount = distributedStatePort.increment(
                    "retell:ai:rl:day:" + userId + ":" + epochDay, Duration.ofHours(25));
            if (dayCount > maxPerDay) {
                throw new AiException(AiErrorCode.RATE_LIMITED, "Daily AI request quota exceeded");
            }
            return;
        }

        Instant now = Instant.now();
        UserWindow window = windows.computeIfAbsent(userId, k -> new UserWindow());
        synchronized (window) {
            Instant oneMinuteAgo = now.minus(Duration.ofMinutes(1));
            Instant oneDayAgo = now.minus(Duration.ofHours(24));

            while (!window.minuteEvents.isEmpty() && window.minuteEvents.peekFirst().isBefore(oneMinuteAgo)) {
                window.minuteEvents.pollFirst();
            }
            while (!window.dayEvents.isEmpty() && window.dayEvents.peekFirst().isBefore(oneDayAgo)) {
                window.dayEvents.pollFirst();
            }

            if (window.minuteEvents.size() >= maxPerMinute) {
                throw new AiException(
                        AiErrorCode.RATE_LIMITED,
                        "Too many AI requests per minute, please slow down"
                );
            }
            if (window.dayEvents.size() >= maxPerDay) {
                throw new AiException(
                        AiErrorCode.RATE_LIMITED,
                        "Daily AI request quota exceeded"
                );
            }

            window.minuteEvents.addLast(now);
            window.dayEvents.addLast(now);
        }
    }

    private static final class UserWindow {
        final Deque<Instant> minuteEvents = new ArrayDeque<>();
        final Deque<Instant> dayEvents = new ArrayDeque<>();
    }
}
