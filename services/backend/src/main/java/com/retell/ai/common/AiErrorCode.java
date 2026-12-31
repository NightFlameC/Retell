package com.retell.ai.common;

/**
 * 与《回讲_接口规范_v1.0.md》1.4 节严格对齐的错误码及对应 HTTP 状态码。
 */
public enum AiErrorCode {
    VALIDATION_ERROR(400),
    AUTH_INVALID_CREDENTIALS(401),
    AUTH_TOKEN_EXPIRED(401),
    AUTH_REFRESH_INVALID(401),
    FORBIDDEN(403),
    NOT_FOUND(404),
    CONFLICT(409),
    RATE_LIMITED(429),
    LLM_RATE_LIMITED(429),
    LLM_INVALID_OUTPUT(502),
    LLM_UNAVAILABLE(503),
    LLM_TIMEOUT(504),
    INTERNAL_ERROR(500);

    private final int httpStatus;

    AiErrorCode(int httpStatus) {
        this.httpStatus = httpStatus;
    }

    public int getHttpStatus() {
        return httpStatus;
    }
}
