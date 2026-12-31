package com.retell.ai.orchestrator;

import com.retell.ai.common.UserRateLimiter;
import com.retell.ai.expert.QaExpert;
import com.retell.ai.expert.QuizExpert;
import com.retell.ai.expert.RecapExpert;
import com.retell.ai.expert.ReviewExpert;
import com.retell.ai.expert.TeachbackExpert;

import java.util.UUID;

/**
 * 智能体总编排器（《回讲_技术实现文档_v1.0.md》2.1 & 6.4 节）：
 * 按显式业务入口与离线任务类型路由到对应专家节点，统一执行用户级配额限流，不陷入多 Agent 无限循环。
 */
public class AiOrchestrator {

    private final UserRateLimiter rateLimiter;
    private final QaExpert qaExpert;
    private final TeachbackExpert teachbackExpert;
    private final QuizExpert quizExpert;
    private final RecapExpert recapExpert;
    private final ReviewExpert reviewExpert;

    public AiOrchestrator(
            UserRateLimiter rateLimiter,
            QaExpert qaExpert,
            TeachbackExpert teachbackExpert,
            QuizExpert quizExpert,
            RecapExpert recapExpert,
            ReviewExpert reviewExpert
    ) {
        this.rateLimiter = rateLimiter;
        this.qaExpert = qaExpert;
        this.teachbackExpert = teachbackExpert;
        this.quizExpert = quizExpert;
        this.recapExpert = recapExpert;
        this.reviewExpert = reviewExpert;
    }

    public void checkUserQuota(UUID userId) {
        rateLimiter.checkAndConsume(userId);
    }

    public QaExpert qa() {
        return qaExpert;
    }

    public TeachbackExpert teachback() {
        return teachbackExpert;
    }

    public QuizExpert quiz() {
        return quizExpert;
    }

    public RecapExpert recap() {
        return recapExpert;
    }

    public ReviewExpert review() {
        return reviewExpert;
    }
}
