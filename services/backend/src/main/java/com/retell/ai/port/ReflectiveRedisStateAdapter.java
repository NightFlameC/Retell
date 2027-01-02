package com.retell.ai.port;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.Optional;

/**
 * 基于反射对接 Spring Data Redis（StringRedisTemplate）的分布式缓存与限流适配器：
 * 1. 不在编译期强绑定 spring-boot-starter-data-redis（保证即使 B 暂未引入 Redis 依赖也能 100% 编译通过）；
 * 2. 当 Redis 出现网络抖动或未启动时，自动无缝回退到进程内 InMemoryDistributedStateAdapter，绝不阻塞 AI 核心链路。
 */
public class ReflectiveRedisStateAdapter implements AiDistributedStatePort {

    private static final Logger log = LoggerFactory.getLogger(ReflectiveRedisStateAdapter.class);

    private final Object stringRedisTemplate;
    private final InMemoryDistributedStateAdapter localFallback = new InMemoryDistributedStateAdapter();

    public ReflectiveRedisStateAdapter(Object stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    @Override
    public Optional<String> get(String key) {
        if (stringRedisTemplate == null) {
            return localFallback.get(key);
        }
        try {
            Object valueOps = opsForValue();
            Method getMethod = valueOps.getClass().getMethod("get", Object.class);
            Object res = getMethod.invoke(valueOps, key);
            return res != null ? Optional.of(String.valueOf(res)) : Optional.empty();
        } catch (Exception e) {
            log.warn("Redis GET degraded to local fallback [key={}]", key);
            return localFallback.get(key);
        }
    }

    @Override
    public void set(String key, String value, Duration ttl) {
        if (stringRedisTemplate == null) {
            localFallback.set(key, value, ttl);
            return;
        }
        try {
            Object valueOps = opsForValue();
            Method setMethod = valueOps.getClass().getMethod("set", Object.class, Object.class, Duration.class);
            setMethod.invoke(valueOps, key, value, ttl);
        } catch (Exception e) {
            log.warn("Redis SETEX degraded to local fallback [key={}]", key);
            localFallback.set(key, value, ttl);
        }
    }

    @Override
    public boolean setIfAbsent(String key, String value, Duration ttl) {
        if (stringRedisTemplate == null) {
            return localFallback.setIfAbsent(key, value, ttl);
        }
        try {
            Object valueOps = opsForValue();
            Method setIfAbsentMethod = valueOps.getClass()
                    .getMethod("setIfAbsent", Object.class, Object.class, Duration.class);
            Object res = setIfAbsentMethod.invoke(valueOps, key, value, ttl);
            return Boolean.TRUE.equals(res);
        } catch (Exception e) {
            log.warn("Redis SETNX degraded to local fallback [key={}]", key);
            return localFallback.setIfAbsent(key, value, ttl);
        }
    }

    @Override
    public long increment(String key, Duration windowTtl) {
        if (stringRedisTemplate == null) {
            return localFallback.increment(key, windowTtl);
        }
        try {
            Object valueOps = opsForValue();
            Method incrMethod = valueOps.getClass().getMethod("increment", Object.class);
            Object countObj = incrMethod.invoke(valueOps, key);
            long count = countObj instanceof Number n ? n.longValue() : 1L;
            if (count == 1L) {
                Method expireMethod = stringRedisTemplate.getClass()
                        .getMethod("expire", Object.class, Duration.class);
                expireMethod.invoke(stringRedisTemplate, key, windowTtl);
            }
            return count;
        } catch (Exception e) {
            log.warn("Redis INCR degraded to local fallback [key={}]", key);
            return localFallback.increment(key, windowTtl);
        }
    }

    private Object opsForValue() throws ReflectiveOperationException {
        Method m = stringRedisTemplate.getClass().getMethod("opsForValue");
        m.setAccessible(true);
        return m.invoke(stringRedisTemplate);
    }
}
