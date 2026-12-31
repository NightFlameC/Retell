package com.retell.ai.teachback;

import com.retell.ai.common.AiApiResponse;
import com.retell.ai.common.CurrentUserProvider;
import com.retell.ai.common.IdempotencyExecutor;
import com.retell.ai.common.RequestContextResolver;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

/**
 * 回讲接口控制器（《回讲_接口规范_v1.0.md》1.3 & 6.2 ~ 6.4 节）：
 * - POST /api/v1/ai/teachback（支持 Idempotency-Key 24h 幂等）
 * - POST /api/v1/ai/teachback/{teachback_id}/turns（SSE）
 * - POST /api/v1/ai/teachback/{teachback_id}/finish（天然幂等）
 */
@RestController
@RequestMapping("${retell.api.prefix:/api/v1}/ai/teachback")
public class TeachbackController {

    private final TeachbackService teachbackService;
    private final CurrentUserProvider currentUserProvider;
    private final IdempotencyExecutor idempotencyExecutor;

    public TeachbackController(
            TeachbackService teachbackService,
            CurrentUserProvider currentUserProvider,
            IdempotencyExecutor idempotencyExecutor
    ) {
        this.teachbackService = teachbackService;
        this.currentUserProvider = currentUserProvider;
        this.idempotencyExecutor = idempotencyExecutor;
    }

    @PostMapping
    public AiApiResponse<TeachbackDtos.CreateTeachbackResponse> createTeachback(
            @RequestBody(required = false) TeachbackDtos.CreateTeachbackRequest body,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest request
    ) {
        UUID userId = currentUserProvider.requireCurrentUserId();
        String requestId = RequestContextResolver.resolveRequestId(request);
        TeachbackDtos.CreateTeachbackResponse data = idempotencyExecutor.execute(
                userId,
                "POST:/ai/teachback",
                idempotencyKey,
                body,
                () -> teachbackService.createTeachback(userId, body, requestId)
        );
        return AiApiResponse.ok(data, requestId);
    }

    @PostMapping("/{teachbackId}/turns")
    public ResponseEntity<SseEmitter> submitTurn(
            @PathVariable("teachbackId") String teachbackId,
            @RequestBody(required = false) TeachbackDtos.SubmitTurnRequest body,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        UUID userId = currentUserProvider.requireCurrentUserId();
        String requestId = RequestContextResolver.resolveRequestId(request);
        SseEmitter emitter = teachbackService.streamTurn(userId, teachbackId, body, requestId, response);
        return ResponseEntity.ok()
                .header("Content-Type", "text/event-stream; charset=utf-8")
                .body(emitter);
    }

    @PostMapping("/{teachbackId}/finish")
    public AiApiResponse<TeachbackDtos.FinishTeachbackResponse> finishTeachback(
            @PathVariable("teachbackId") String teachbackId,
            @RequestBody(required = false) Object ignoredEmptyBody,
            HttpServletRequest request
    ) {
        UUID userId = currentUserProvider.requireCurrentUserId();
        String requestId = RequestContextResolver.resolveRequestId(request);
        TeachbackDtos.FinishTeachbackResponse data = teachbackService.finishTeachback(userId, teachbackId, requestId);
        return AiApiResponse.ok(data, requestId);
    }
}
