package com.retell.ai.port;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 掌握度更新端口（对接队友 B 的 MasteryService.applyAttempt(...)）。
 * 严格落实《回讲_接口规范_v1.0.md》6.6 节规则：使用 L2/L3 提示作答时不能直接升级为 MASTERED。
 */
public interface MasteryPort {

    MasterySnapshot applyAttempt(
            UUID userId,
            String knowledgePointId,
            String result,
            Double score,
            String helpLevel
    );

    String getCurrentState(UUID userId, String knowledgePointId);

    record MasterySnapshot(
            @JsonProperty("knowledge_point_id") String knowledgePointId,
            @JsonProperty("state") String state
    ) {
    }

    class InMemoryMasteryAdapter implements MasteryPort {

        private final Map<String, String> stateStore = new ConcurrentHashMap<>();

        @Override
        public MasterySnapshot applyAttempt(
                UUID userId,
                String knowledgePointId,
                String result,
                Double score,
                String helpLevel
        ) {
            String key = userId + "::" + knowledgePointId;
            String previous = stateStore.getOrDefault(key, "UNVERIFIED");
            String normalizedHelp = helpLevel == null ? "L0" : helpLevel.trim().toUpperCase();
            boolean heavyHintUsed = "L2".equals(normalizedHelp) || "L3".equals(normalizedHelp);

            String nextState = switch (result) {
                case "CORRECT" -> heavyHintUsed ? "SHAKY" : "MASTERED";
                case "PARTIAL" -> "SHAKY";
                case "INCORRECT" -> "LEARNING";
                default -> previous; // UNCERTAIN 时保持原状态，不强行变更
            };

            stateStore.put(key, nextState);
            return new MasterySnapshot(knowledgePointId, nextState);
        }

        @Override
        public String getCurrentState(UUID userId, String knowledgePointId) {
            return stateStore.getOrDefault(userId + "::" + knowledgePointId, "UNVERIFIED");
        }
    }
}
