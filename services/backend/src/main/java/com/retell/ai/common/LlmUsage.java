package com.retell.ai.common;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 模型 Token 消耗统计。
 */
public record LlmUsage(
        @JsonProperty("prompt_tokens") int promptTokens,
        @JsonProperty("completion_tokens") int completionTokens
) {
    public static LlmUsage zero() {
        return new LlmUsage(0, 0);
    }
}
