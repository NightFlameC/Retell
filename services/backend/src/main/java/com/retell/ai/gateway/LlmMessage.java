package com.retell.ai.gateway;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * OpenAI / DeepSeek Chat Completions 兼容消息结构。
 */
public record LlmMessage(
        @JsonProperty("role") String role,
        @JsonProperty("content") String content
) {
    public static LlmMessage system(String content) {
        return new LlmMessage("system", content);
    }

    public static LlmMessage user(String content) {
        return new LlmMessage("user", content);
    }

    public static LlmMessage assistant(String content) {
        return new LlmMessage("assistant", content);
    }
}
