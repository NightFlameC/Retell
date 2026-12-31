package com.retell.ai.quiz;

import com.retell.ai.common.AiApiResponse;
import com.retell.ai.common.CurrentUserProvider;
import com.retell.ai.common.IdempotencyExecutor;
import com.retell.ai.common.RequestContextResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * 出题与独立作答评分控制器（《回讲_接口规范_v1.0.md》1.3 & 6.5 & 6.6 节）：
 * - POST /api/v1/ai/questions/generate（支持 Idempotency-Key 24h 幂等）
 * - POST /api/v1/ai/attempts（支持 Idempotency-Key 24h 幂等）
 */
@RestController
@RequestMapping("${retell.api.prefix:/api/v1}/ai")
public class QuizController {

    private final QuizService quizService;
    private final CurrentUserProvider currentUserProvider;
    private final IdempotencyExecutor idempotencyExecutor;

    public QuizController(
            QuizService quizService,
            CurrentUserProvider currentUserProvider,
            IdempotencyExecutor idempotencyExecutor
    ) {
        this.quizService = quizService;
        this.currentUserProvider = currentUserProvider;
        this.idempotencyExecutor = idempotencyExecutor;
    }

    @PostMapping("/questions/generate")
    public AiApiResponse<QuizDtos.GenerateQuestionsResponse> generateQuestions(
            @RequestBody(required = false) QuizDtos.GenerateQuestionsRequest body,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest request
    ) {
        UUID userId = currentUserProvider.requireCurrentUserId();
        String requestId = RequestContextResolver.resolveRequestId(request);
        QuizDtos.GenerateQuestionsResponse data = idempotencyExecutor.execute(
                userId,
                "POST:/ai/questions/generate",
                idempotencyKey,
                body,
                () -> quizService.generateQuestions(userId, body, requestId)
        );
        return AiApiResponse.ok(data, requestId);
    }

    @PostMapping("/attempts")
    public AiApiResponse<QuizDtos.SubmitAttemptResponse> submitAttempt(
            @RequestBody(required = false) QuizDtos.SubmitAttemptRequest body,
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest request
    ) {
        UUID userId = currentUserProvider.requireCurrentUserId();
        String requestId = RequestContextResolver.resolveRequestId(request);
        QuizDtos.SubmitAttemptResponse data = idempotencyExecutor.execute(
                userId,
                "POST:/ai/attempts",
                idempotencyKey,
                body,
                () -> quizService.submitAttempt(userId, body, requestId)
        );
        return AiApiResponse.ok(data, requestId);
    }
}
