package com.retell.ai.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Map;

/**
 * 与《回讲_接口规范_v1.0.md》1.3 节一致的成功与错误响应信封。
 * 当队友 B 完成 com.retell.common 统一信封后，JSON 结构保持 100% 兼容。
 */
public record AiApiResponse<T>(
        @JsonProperty("data") T data,
        @JsonProperty("request_id") String requestId
) {
    public static <T> AiApiResponse<T> ok(T data, String requestId) {
        return new AiApiResponse<>(data, requestId);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ErrorBody(
            @JsonProperty("code") String code,
            @JsonProperty("message") String message,
            @JsonProperty("details") Map<String, Object> details
    ) {
    }

    public record ErrorEnvelope(
            @JsonProperty("error") ErrorBody error,
            @JsonProperty("request_id") String requestId
    ) {
        public static ErrorEnvelope of(AiErrorCode code, String message, Map<String, Object> details, String requestId) {
            Map<String, Object> normalizedDetails = (details == null || details.isEmpty()) ? null : details;
            return new ErrorEnvelope(new ErrorBody(code.name(), message, normalizedDetails), requestId);
        }
    }
}
