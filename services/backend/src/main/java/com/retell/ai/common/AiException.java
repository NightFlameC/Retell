package com.retell.ai.common;

import java.util.Collections;
import java.util.Map;

/**
 * AI 模块统一业务/网关异常。
 */
public class AiException extends RuntimeException {

    private final AiErrorCode errorCode;
    private final Map<String, Object> details;

    public AiException(AiErrorCode errorCode, String message) {
        this(errorCode, message, Collections.emptyMap(), null);
    }

    public AiException(AiErrorCode errorCode, String message, Map<String, Object> details) {
        this(errorCode, message, details, null);
    }

    public AiException(AiErrorCode errorCode, String message, Throwable cause) {
        this(errorCode, message, Collections.emptyMap(), cause);
    }

    public AiException(AiErrorCode errorCode, String message, Map<String, Object> details, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
        this.details = details == null ? Collections.emptyMap() : Map.copyOf(details);
    }

    public static AiException validation(String field, String message) {
        return new AiException(AiErrorCode.VALIDATION_ERROR, message, Map.of("field", field));
    }

    public AiErrorCode getErrorCode() {
        return errorCode;
    }

    public Map<String, Object> getDetails() {
        return details;
    }
}
