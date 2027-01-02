package com.retell.ai.qa;

import com.retell.ai.common.AiApiResponse;
import com.retell.ai.common.CurrentUserProvider;
import com.retell.ai.common.RequestContextResolver;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

/**
 * 课程答疑控制器（POST /api/v1/ai/qa）：
 * 默认返回 text/event-stream SSE 流；支持 ?stream=false 降级返回同一结构的普通 JSON 信封（接口规范 7.2 节）。
 */
@RestController
@RequestMapping("${retell.api.prefix:/api/v1}/ai")
public class QaController {

    private final QaService qaService;
    private final CurrentUserProvider currentUserProvider;

    public QaController(QaService qaService, CurrentUserProvider currentUserProvider) {
        this.qaService = qaService;
        this.currentUserProvider = currentUserProvider;
    }

    @PostMapping("/qa")
    public Object askCourseQuestion(
            @RequestBody(required = false) QaDtos.QaRequest body,
            @RequestParam(name = "stream", defaultValue = "true") boolean stream,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        UUID userId = currentUserProvider.requireCurrentUserId();
        String requestId = RequestContextResolver.resolveRequestId(request);

        if (!stream) {
            QaDtos.QaDonePayload data = qaService.answerSync(userId, body, requestId);
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(AiApiResponse.ok(data, requestId));
        }

        SseEmitter emitter = qaService.streamQa(userId, body, requestId, response);
        return ResponseEntity.ok()
                .header("Content-Type", "text/event-stream; charset=utf-8")
                .body(emitter);
    }
}
