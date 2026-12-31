package com.retell.ai.gateway;

import com.retell.ai.rag.EvidenceChunk;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 与《回讲_技术实现文档_v1.0.md》7.2 节对齐的模型调用统一请求。
 */
public record LlmRequest(
        String expert,
        String promptVersion,
        UUID userId,
        String courseId,
        String sessionId,
        List<LlmMessage> messages,
        List<EvidenceChunk> evidence,
        String responseSchema,
        boolean jsonMode,
        ModelClass modelClass,
        String reasoningEffort,
        double temperature,
        int maxTokens,
        String requestId,
        Map<String, String> metadata
) {
    public LlmRequest {
        messages = messages == null ? List.of() : List.copyOf(messages);
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
        modelClass = modelClass == null ? ModelClass.FAST : modelClass;
        metadata = metadata == null ? Collections.emptyMap() : Map.copyOf(metadata);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String expert = "qa";
        private String promptVersion = "v1";
        private UUID userId;
        private String courseId;
        private String sessionId;
        private List<LlmMessage> messages = List.of();
        private List<EvidenceChunk> evidence = List.of();
        private String responseSchema;
        private boolean jsonMode = false;
        private ModelClass modelClass = ModelClass.FAST;
        private String reasoningEffort;
        private double temperature = 0.3;
        private int maxTokens = 1024;
        private String requestId;
        private Map<String, String> metadata = Map.of();

        public Builder expert(String expert) {
            this.expert = expert;
            return this;
        }

        public Builder promptVersion(String promptVersion) {
            this.promptVersion = promptVersion;
            return this;
        }

        public Builder userId(UUID userId) {
            this.userId = userId;
            return this;
        }

        public Builder courseId(String courseId) {
            this.courseId = courseId;
            return this;
        }

        public Builder sessionId(String sessionId) {
            this.sessionId = sessionId;
            return this;
        }

        public Builder messages(List<LlmMessage> messages) {
            this.messages = messages;
            return this;
        }

        public Builder evidence(List<EvidenceChunk> evidence) {
            this.evidence = evidence;
            return this;
        }

        public Builder responseSchema(String responseSchema) {
            this.responseSchema = responseSchema;
            return this;
        }

        public Builder jsonMode(boolean jsonMode) {
            this.jsonMode = jsonMode;
            return this;
        }

        public Builder modelClass(ModelClass modelClass) {
            this.modelClass = modelClass;
            return this;
        }

        public Builder reasoningEffort(String reasoningEffort) {
            this.reasoningEffort = reasoningEffort;
            return this;
        }

        public Builder temperature(double temperature) {
            this.temperature = temperature;
            return this;
        }

        public Builder maxTokens(int maxTokens) {
            this.maxTokens = maxTokens;
            return this;
        }

        public Builder requestId(String requestId) {
            this.requestId = requestId;
            return this;
        }

        public Builder metadata(Map<String, String> metadata) {
            this.metadata = metadata;
            return this;
        }

        public LlmRequest build() {
            return new LlmRequest(
                    expert,
                    promptVersion,
                    userId,
                    courseId,
                    sessionId,
                    messages,
                    evidence,
                    responseSchema,
                    jsonMode,
                    modelClass,
                    reasoningEffort,
                    temperature,
                    maxTokens,
                    requestId,
                    metadata
            );
        }
    }
}
