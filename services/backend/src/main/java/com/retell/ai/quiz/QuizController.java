package com.retell.ai.quiz;

import com.retell.ai.common.AiApiResponse;
import com.retell.ai.common.CurrentUserProvider;
import com.retell.ai.common.RequestContextResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * 出题与独立作答评分控制器（《回讲_接口规范_v1.0.md》6.5 & 6.6 节）：
 * - POST /api/v1/ai/questions/generate
 * - POST /api/v1/ai/attempts
 */
@RestController
@RequestMapping("${retell.api.prefix:/api/v1}/ai")
public class QuizController {

    private final QuizService quizService;
    private final CurrentUserProvider currentUserProvider;

    public QuizController(QuizService quizService, CurrentUserProvider currentUserProvider) {
        this.quizService = quizService;
        this.currentUserProvider = currentUserProvider;
    }

    @PostMapping("/questions/generate")
    public AiApiResponse<QuizDtos.GenerateQuestionsResponse> generateQuestions(
            @RequestBody(required = false) QuizDtos.GenerateQuestionsRequest body,
            HttpServletRequest request
    ) {
        UUID userId = currentUserProvider.requireCurrentUserId();
        String requestId = RequestContextResolver.resolveRequestId(request);
        QuizDtos.GenerateQuestionsResponse data = quizService.generateQuestions(userId, body, requestId);
        return AiApiResponse.ok(data, requestId);
    }

    @PostMapping("/attempts")
    public AiApiResponse<QuizDtos.SubmitAttemptResponse> submitAttempt(
            @RequestBody(required = false) QuizDtos.SubmitAttemptRequest body,
            HttpServletRequest request
    ) {
        UUID userId = currentUserProvider.requireCurrentUserId();
        String requestId = RequestContextResolver.resolveRequestId(request);
        QuizDtos.SubmitAttemptResponse data = quizService.submitAttempt(userId, body, requestId);
        return AiApiResponse.ok(data, requestId);
    }
}
