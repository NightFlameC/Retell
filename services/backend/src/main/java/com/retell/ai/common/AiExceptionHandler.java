package com.retell.ai.common;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

import java.util.Map;

/**
 * 仅作用于 com.retell.ai 包的异常转换器，确保 /api/v1/ai/** 严格输出接口规范 1.3 的错误信封，
 * 同时不侵入队友 B 的业务包全局异常处理。
 */
@RestControllerAdvice(basePackages = "com.retell.ai")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(AiExceptionHandler.class);

    @ExceptionHandler(AiException.class)
    public ResponseEntity<AiApiResponse.ErrorEnvelope> handleAiException(
            AiException ex,
            HttpServletRequest request
    ) {
        String requestId = RequestContextResolver.resolveRequestId(request);
        AiErrorCode code = ex.getErrorCode();
        AiApiResponse.ErrorEnvelope body = AiApiResponse.ErrorEnvelope.of(
                code,
                ex.getMessage(),
                ex.getDetails(),
                requestId
        );
        return ResponseEntity.status(HttpStatusCode.valueOf(code.getHttpStatus())).body(body);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<AiApiResponse.ErrorEnvelope> handleValidation(
            MethodArgumentNotValidException ex,
            HttpServletRequest request
    ) {
        String requestId = RequestContextResolver.resolveRequestId(request);
        String field = ex.getBindingResult().getFieldError() != null
                ? ex.getBindingResult().getFieldError().getField()
                : "body";
        String msg = ex.getBindingResult().getFieldError() != null
                ? ex.getBindingResult().getFieldError().getDefaultMessage()
                : "Invalid request parameters";
        return ResponseEntity.badRequest().body(
                AiApiResponse.ErrorEnvelope.of(AiErrorCode.VALIDATION_ERROR, msg, Map.of("field", field), requestId)
        );
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<AiApiResponse.ErrorEnvelope> handleUnreadable(
            HttpMessageNotReadableException ex,
            HttpServletRequest request
    ) {
        String requestId = RequestContextResolver.resolveRequestId(request);
        return ResponseEntity.badRequest().body(
                AiApiResponse.ErrorEnvelope.of(
                        AiErrorCode.VALIDATION_ERROR,
                        "Malformed JSON request body",
                        null,
                        requestId
                )
        );
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<AiApiResponse.ErrorEnvelope> handleUnexpected(
            Exception ex,
            HttpServletRequest request
    ) {
        String requestId = RequestContextResolver.resolveRequestId(request);
        log.error("Unexpected AI controller error [request_id={}]", requestId, ex);
        return ResponseEntity.internalServerError().body(
                AiApiResponse.ErrorEnvelope.of(
                        AiErrorCode.INTERNAL_ERROR,
                        "Internal server error",
                        null,
                        requestId
                )
        );
    }
}
