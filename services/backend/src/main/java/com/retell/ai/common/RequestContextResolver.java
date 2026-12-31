package com.retell.ai.common;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.MDC;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * 提取或生成与 B 模块兼容的 request_id（优先读取 B 过滤器写入的 attribute / MDC / Header）。
 */
public final class RequestContextResolver {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.BASIC_ISO_DATE;

    private RequestContextResolver() {
    }

    public static String resolveRequestId(HttpServletRequest request) {
        if (request != null) {
            Object attr = request.getAttribute("request_id");
            if (attr == null) {
                attr = request.getAttribute("requestId");
            }
            if (attr != null && !String.valueOf(attr).isBlank()) {
                return String.valueOf(attr);
            }
            String header = request.getHeader("X-Request-Id");
            if (header != null && !header.isBlank()) {
                return header.trim();
            }
        }
        String mdc = MDC.get("request_id");
        if (mdc != null && !mdc.isBlank()) {
            return mdc;
        }
        return newRequestId();
    }

    public static String newRequestId() {
        String shortHex = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        return "req_" + LocalDate.now().format(DATE_FMT) + "_" + shortHex;
    }
}
