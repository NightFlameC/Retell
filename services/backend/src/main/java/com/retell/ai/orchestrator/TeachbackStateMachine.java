package com.retell.ai.orchestrator;

import com.retell.ai.common.AiException;

import java.util.List;
import java.util.Set;

/**
 * 回讲状态机与帮助级别（L0~L3）决策器（《回讲_技术实现文档_v1.0.md》6.4 节 & 《回讲_接口规范_v1.0.md》6.3 节）：
 * - 默认 L0（先让学生自己讲）；
 * - 学生显式传入 L0/L1/L2/L3 时严格采用；传入 AUTO 时按上一轮状态与卡壳特征自动升降级；
 * - L3 完整讲解之后下一轮 AUTO 必须回落到 L0 重新验证，防止跳过理解闭环；
 * - 超过最大轮次（默认 8 轮）强制标记 is_final=true 收敛至 SUMMARY，绝不无限循环。
 */
public class TeachbackStateMachine {

    private static final Set<String> VALID_REQUESTED_HELP = Set.of("AUTO", "L0", "L1", "L2", "L3");
    private static final List<String> STUCK_KEYWORDS = List.of(
            "不会", "不知道", "不清楚", "忘了", "卡住", "提示", "怎么讲", "没听懂", "讲一下"
    );

    private final int maxAssistantTurns;

    public TeachbackStateMachine(int maxAssistantTurns) {
        this.maxAssistantTurns = Math.max(2, maxAssistantTurns);
    }

    public TurnDecision planNextTurn(
            String requestedHelpLevel,
            String lastAssistantHelpLevel,
            String studentContent,
            int completedAssistantTurns
    ) {
        String reqHelp = (requestedHelpLevel == null || requestedHelpLevel.isBlank())
                ? "AUTO"
                : requestedHelpLevel.trim().toUpperCase();

        if (!VALID_REQUESTED_HELP.contains(reqHelp)) {
            throw AiException.validation("help_level", "help_level must be one of AUTO, L0, L1, L2, L3");
        }

        String resolvedHelp;
        if (!"AUTO".equals(reqHelp)) {
            resolvedHelp = reqHelp;
        } else {
            resolvedHelp = resolveAutoHelpLevel(lastAssistantHelpLevel, studentContent);
        }

        int nextAssistantRound = completedAssistantTurns + 1;
        boolean reachedMaxRounds = nextAssistantRound >= maxAssistantTurns;

        TeachbackState evalTarget;
        if (reachedMaxRounds) {
            evalTarget = TeachbackState.SUMMARY;
        } else if ("L1".equals(resolvedHelp) || "L2".equals(resolvedHelp) || "L3".equals(resolvedHelp)) {
            evalTarget = TeachbackState.HINT;
        } else {
            evalTarget = TeachbackState.ASK;
        }

        return new TurnDecision(evalTarget, resolvedHelp, reachedMaxRounds, nextAssistantRound, maxAssistantTurns);
    }

    public TeachbackState afterTurnPersisted(boolean isFinal) {
        return isFinal ? TeachbackState.SUMMARY : TeachbackState.WAIT_ANSWER;
    }

    private String resolveAutoHelpLevel(String lastHelp, String studentContent) {
        // L3 完整讲解之后，下一轮必须回到 L0 让学生自己复述重新验证
        if ("L3".equalsIgnoreCase(lastHelp)) {
            return "L0";
        }
        String normalized = studentContent == null ? "" : studentContent.trim();
        boolean seemsStuck = normalized.length() < 6
                || STUCK_KEYWORDS.stream().anyMatch(normalized::contains);

        if (!seemsStuck) {
            return "L0";
        }
        if ("L1".equalsIgnoreCase(lastHelp)) {
            return "L2";
        }
        if ("L2".equalsIgnoreCase(lastHelp)) {
            return "L2";
        }
        return "L1";
    }

    public record TurnDecision(
            TeachbackState promptStage,
            String targetHelpLevel,
            boolean forceFinal,
            int currentTurnNumber,
            int maxTurns
    ) {
    }
}
