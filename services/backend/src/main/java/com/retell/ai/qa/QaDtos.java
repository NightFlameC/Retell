package com.retell.ai.qa;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.retell.ai.common.Citation;
import com.retell.ai.common.LlmUsage;

import java.util.List;

/**
 * 《回讲_接口规范_v1.0.md》6.1 节课程答疑请求与响应 DTO。
 */
public final class QaDtos {

    private QaDtos() {
    }

    public record QaRequest(
            @JsonProperty("session_id") String sessionId,
            @JsonProperty("question") String question,
            @JsonProperty("knowledge_point_id") String knowledgePointId
    ) {
    }

    public record QaDonePayload(
            @JsonProperty("message_id") String messageId,
            @JsonProperty("content") String content,
            @JsonProperty("citations") List<Citation> citations,
            @JsonProperty("unsupported") boolean unsupported,
            @JsonProperty("usage") LlmUsage usage
    ) {
    }
}
