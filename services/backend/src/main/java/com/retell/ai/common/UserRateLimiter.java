package com.retell.ai.common;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AI 接口按用户限流器（每分钟与每日配额双滑动窗口）。
 * 后续若接入 Redis 分布式限流，可替换或扩展此组件。
 */
public class UserRateLimiter {

    private final int maxPerMinute;
    private final int maxPerDay;
    private final ConcurrentHashMap<UUID, UserWindow> windows = new ConcurrentHashMap<>();

    public UserRateLimiter(int maxPerMinute, int maxPerDay) {
        this.maxPerMinute = Math.max(1, maxPerMinute);
        this.maxPerDay = Math.max(1, maxPerDay);
    }

    public void checkAndConsume(UUID userId) {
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
