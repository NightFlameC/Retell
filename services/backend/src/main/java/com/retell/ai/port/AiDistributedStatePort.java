package com.retell.ai.port;

import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 缓存与限流状态存储端口（《回讲_技术实现文档_v1.0.md》2.3 D-05 & 7.6 节：
 * “Redis 只做缓存与限流，不作为消息队列/唯一数据源”）。
 * 默认提供内存有界实现；当存在 StringRedisTemplate Bean 时可无缝切换至 ReflectiveRedisStateAdapter。
 */
public interface AiDistributedStatePort {

    Optional<String> get(String key);

    void set(String key, String value, Duration ttl);

    boolean setIfAbsent(String key, String value, Duration ttl);

    long increment(String key, Duration windowTtl);

    class InMemoryDistributedStateAdapter implements AiDistributedStatePort {

        private static final int MAX_KEYS = 20_000;
        private final Map<String, ValueEntry> store = new LinkedHashMap<>(256, 0.75f, true);

        @Override
        public synchronized Optional<String> get(String key) {
            Instant now = Instant.now();
            ValueEntry entry = store.get(key);
            if (entry == null) {
                return Optional.empty();
            }
            if (entry.expiresAt.isBefore(now)) {
                store.remove(key);
                return Optional.empty();
            }
            return Optional.of(entry.value);
        }

        @Override
        public synchronized void set(String key, String value, Duration ttl) {
            Instant now = Instant.now();
            evictIfNeeded(now);
            store.put(key, new ValueEntry(value, now.plus(ttl)));
        }

        @Override
        public synchronized boolean setIfAbsent(String key, String value, Duration ttl) {
            Instant now = Instant.now();
            evictIfNeeded(now);
            ValueEntry existing = store.get(key);
            if (existing != null && existing.expiresAt.isAfter(now)) {
                return false;
            }
            store.put(key, new ValueEntry(value, now.plus(ttl)));
            return true;
        }

        @Override
        public synchronized long increment(String key, Duration windowTtl) {
            Instant now = Instant.now();
            evictIfNeeded(now);
            ValueEntry existing = store.get(key);
            long nextVal = 1L;
            Instant exp = now.plus(windowTtl);
            if (existing != null && existing.expiresAt.isAfter(now)) {
                nextVal = Long.parseLong(existing.value) + 1L;
                exp = existing.expiresAt;
            }
            store.put(key, new ValueEntry(String.valueOf(nextVal), exp));
            return nextVal;
        }

        private void evictIfNeeded(Instant now) {
            if (store.size() < MAX_KEYS) {
                return;
            }
            Iterator<Map.Entry<String, ValueEntry>> it = store.entrySet().iterator();
            while (it.hasNext()) {
                if (it.next().getValue().expiresAt.isBefore(now)) {
                    it.remove();
                }
            }
            Iterator<Map.Entry<String, ValueEntry>> lru = store.entrySet().iterator();
            while (store.size() >= MAX_KEYS && lru.hasNext()) {
                lru.next();
                lru.remove();
            }
        }

        private record ValueEntry(String value, Instant expiresAt) {
        }
    }
}
