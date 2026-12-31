package com.retell.ai.common;

import com.retell.ai.common.json.AiJson;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * 严格遵循《回讲_接口规范_v1.0.md》第 7 节的 SSE 推送助手：
 * - 事件类型：meta / delta / done / error + 每 15 秒 ": ping" 保活注释
 * - 每一行 data: 均为单行 JSON
 * - 设置 X-Accel-Buffering: no 防止 Nginx 代理缓冲
 * - 客户端断开时立即触发取消标记，终止上游模型流式扣费
 */
public class SseStreamHelper implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(SseStreamHelper.class);

    private final ExecutorService streamExecutor = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService heartbeatScheduler = Executors.newScheduledThreadPool(1, r -> {
        Thread t = new Thread(r, "retell-ai-sse-heartbeat");
        t.setDaemon(true);
        return t;
    });

    private final int timeoutSeconds;
    private final int heartbeatSeconds;

    public SseStreamHelper(int timeoutSeconds, int heartbeatSeconds) {
        this.timeoutSeconds = Math.max(10, timeoutSeconds);
        this.heartbeatSeconds = Math.max(5, heartbeatSeconds);
    }

    @Override
    public void close() {
        heartbeatScheduler.shutdownNow();
        streamExecutor.shutdownNow();
    }

    public SseEmitter startStream(
            String requestId,
            String messageId,
            String model,
            HttpServletResponse response,
            Consumer<StreamSession> task
    ) {
        if (response != null) {
            response.setHeader("X-Accel-Buffering", "no");
            response.setHeader("Cache-Control", "no-cache");
            response.setCharacterEncoding("UTF-8");
        }

        SseEmitter emitter = new SseEmitter(timeoutSeconds * 1000L);
        AtomicBoolean cancelled = new AtomicBoolean(false);
        StreamSession session = new StreamSession(emitter, requestId, cancelled);

        emitter.onCompletion(() -> cancelled.set(true));
        emitter.onTimeout(() -> {
            cancelled.set(true);
            session.sendError(AiErrorCode.LLM_TIMEOUT, "SSE stream timed out");
            emitter.complete();
        });
        emitter.onError(ex -> cancelled.set(true));

        ScheduledFuture<?> heartbeat = heartbeatScheduler.scheduleAtFixedRate(() -> {
            if (cancelled.get()) {
                return;
            }
            try {
                synchronized (emitter) {
                    emitter.send(SseEmitter.event().comment("ping"));
                }
            } catch (IOException | IllegalStateException e) {
                cancelled.set(true);
            }
        }, heartbeatSeconds, heartbeatSeconds, TimeUnit.SECONDS);

        streamExecutor.submit(() -> {
            try {
                Map<String, Object> meta = new LinkedHashMap<>();
                meta.put("request_id", requestId);
                meta.put("message_id", messageId);
                meta.put("model", model);
                session.sendEvent("meta", meta);

                task.accept(session);
                if (!cancelled.get()) {
                    cancelled.set(true);
                    emitter.complete();
                }
            } catch (AiException ex) {
                if (!cancelled.get()) {
                    session.sendError(ex.getErrorCode(), ex.getMessage());
                    cancelled.set(true);
                    emitter.complete();
                }
            } catch (Exception ex) {
                log.error("SSE streaming task failed [request_id={}]", requestId, ex);
                if (!cancelled.get()) {
                    session.sendError(AiErrorCode.INTERNAL_ERROR, "AI stream failed");
                    cancelled.set(true);
                    emitter.complete();
                }
            } finally {
                cancelled.set(true);
                heartbeat.cancel(false);
            }
        });

        return emitter;
    }

    public static final class StreamSession {
        private final SseEmitter emitter;
        private final String requestId;
        private final AtomicBoolean cancelled;

        StreamSession(SseEmitter emitter, String requestId, AtomicBoolean cancelled) {
            this.emitter = emitter;
            this.requestId = requestId;
            this.cancelled = cancelled;
        }

        public boolean isCancelled() {
            return cancelled.get();
        }

        public String requestId() {
            return requestId;
        }

        public void sendDelta(String text) {
            if (text == null || text.isEmpty() || cancelled.get()) {
                return;
            }
            sendEvent("delta", Map.of("text", text));
        }

        public void sendDone(Object donePayload) {
            if (cancelled.get()) {
                return;
            }
            sendEvent("done", donePayload);
        }

        public void sendError(AiErrorCode code, String message) {
            if (cancelled.get()) {
                return;
            }
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("code", code.name());
            err.put("message", message);
            err.put("request_id", requestId);
            sendEvent("error", err);
        }

        public void sendEvent(String eventName, Object payload) {
            if (cancelled.get()) {
                return;
            }
            String singleLineJson = AiJson.stringify(payload);
            try {
                synchronized (emitter) {
                    emitter.send(
                            SseEmitter.event()
                                    .name(eventName)
                                    .data(singleLineJson, MediaType.TEXT_PLAIN)
                    );
                }
            } catch (IOException | IllegalStateException e) {
                cancelled.set(true);
            }
        }
    }
}
