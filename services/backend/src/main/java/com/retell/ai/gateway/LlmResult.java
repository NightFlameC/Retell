package com.retell.ai.gateway;

import com.retell.ai.common.Citation;
import com.retell.ai.common.LlmUsage;

import java.util.List;
import java.util.Map;

/**
 * 与《回讲_技术实现文档_v1.0.md》7.2 节对齐的模型调用结果。
 */
public record LlmResult(
        String content,
        Map<String, Object> structured,
        List<Citation> citations,
        LlmUsage usage,
        String model,
        long latencyMs,
        String finishReason,
        String requestId,
        boolean mocked
) {
}
