package com.retell.ai.port;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 课堂脉络持久化回调端口（对接队友 B 的 SessionInsightService.saveRecap(...)）。
 */
public interface SessionInsightPort {

    void saveRecap(String sessionId, Map<String, Object> recapContent);

    class NoOpSessionInsightAdapter implements SessionInsightPort {
        private final Map<String, Map<String, Object>> savedRecaps = new ConcurrentHashMap<>();

        @Override
        public void saveRecap(String sessionId, Map<String, Object> recapContent) {
            savedRecaps.put(sessionId, Map.copyOf(recapContent));
        }

        public Map<String, Object> getSavedRecap(String sessionId) {
            return savedRecaps.get(sessionId);
        }
    }
}
