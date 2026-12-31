package com.retell.ai.orchestrator;

import com.retell.ai.common.AiException;

import java.util.List;
import java.util.Set;

/**
 * 升级版苏格拉底回讲状态机（《回讲_技术实现文档_v1.0.md》6.4 节 & 《回讲_接口规范_v1.0.md》6.3 节）：
 * 1. 状态流转：[*] -> ASK -> WAIT_ANSWER -> EVALUATE -> (HINT | ASK | SUMMARY) -> [*]
 * 2. 帮助级别自适应：
 *    - 默认 L0（先让学生自己讲）；
 *    - 连续卡壳时平滑递进 L0 -> L1 -> L2；
 *    - 显式请求 L3 给出完整讲解时，当轮严禁直接判定通关（canFinishThisTurn=false），
 *      且下一轮 AUTO 强制回落到 L0 要求学生用自己的话重新验证（L3 后必须重验规则）；
 * 3. 苏格拉底追问策略多样性：根据已问过的 question_type 序列自动推进追问维度
 *    （EXPLAIN -> BOUNDARY -> EXAMPLE -> EVIDENCE -> TRANSFER），避免单调重复提问。
 */
public class TeachbackStateMachine {

    private static final Set<String> VALID_REQUESTED_HELP = Set.of("AUTO", "L0", "L1", "L2", "L3");
    private static final List<String> STUCK_KEYWORDS = List.of(
            "不会", "不知道", "不清楚", "忘了", "卡住", "提示", "怎么讲", "没听懂", "讲一下", "想不出", "救命"
    );
    private static final List<String> SOCRATIC_PROGRESSION = List.of(
            "EXPLAIN", "BOUNDARY", "EXAMPLE", "EVIDENCE", "TRANSFER"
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
        return planNextTurn(requestedHelpLevel, lastAssistantHelpLevel, studentContent, completedAssistantTurns, List.of());
    }

    public TurnDecision planNextTurn(
            String requestedHelpLevel,
            String lastAssistantHelpLevel,
            String studentContent,
            int completedAssistantTurns,
            List<String> previousQuestionTypes
    ) {
        String reqHelp = (requestedHelpLevel == null || requestedHelpLevel.isBlank())
                ? "AUTO"
                : requestedHelpLevel.trim().toUpperCase();

        if (!VALID_REQUESTED_HELP.contains(reqHelp)) {
            throw AiException.validation("help_level", "help_level must be one of AUTO, L0, L1, L2, L3");
        }

        boolean reverifyingAfterL3 = "L3".equalsIgnoreCase(lastAssistantHelpLevel);
        String resolvedHelp = !"AUTO".equals(reqHelp)
                ? reqHelp
                : resolveAutoHelpLevel(lastAssistantHelpLevel, studentContent);

        int nextAssistantRound = completedAssistantTurns + 1;
        boolean reachedMaxRounds = nextAssistantRound >= maxAssistantTurns;

        // L3 当轮给出了完整答案，除非已触达最大轮次上限，否则不允许当轮直接标记 is_final=true 跳过学生重验
        boolean allowFinishOnThisTurn = !"L3".equals(resolvedHelp) || reachedMaxRounds;

        TeachbackState evalTarget;
        if (reachedMaxRounds) {
            evalTarget = TeachbackState.SUMMARY;
        } else if ("L1".equals(resolvedHelp) || "L2".equals(resolvedHelp) || "L3".equals(resolvedHelp)) {
            evalTarget = TeachbackState.HINT;
        } else {
            evalTarget = TeachbackState.ASK;
        }

        String recommendedQuestionType = recommendNextQuestionType(
                resolvedHelp,
                reverifyingAfterL3,
                previousQuestionTypes
        );

        return new TurnDecision(
                evalTarget,
                resolvedHelp,
                reachedMaxRounds,
                allowFinishOnThisTurn,
                recommendedQuestionType,
                nextAssistantRound,
                maxAssistantTurns
        );
    }

    public TeachbackState afterTurnPersisted(boolean isFinal) {
        return isFinal ? TeachbackState.SUMMARY : TeachbackState.WAIT_ANSWER;
    }

    private String resolveAutoHelpLevel(String lastHelp, String studentContent) {
        if ("L3".equalsIgnoreCase(lastHelp)) {
            return "L0";
        }
        String normalized = studentContent == null ? "" : studentContent.trim();
        boolean seemsStuck = normalized.length() < 6
                || STUCK_KEYWORDS.stream().anyMatch(normalized::contains);

        if (!seemsStuck) {
            return "L0";
        }
        if ("L1".equalsIgnoreCase(lastHelp) || "L2".equalsIgnoreCase(lastHelp)) {
            return "L2";
        }
        return "L1";
    }

    private String recommendNextQuestionType(
            String resolvedHelp,
            boolean reverifyingAfterL3,
            List<String> previousQuestionTypes
    ) {
        if ("L1".equals(resolvedHelp) || "L2".equals(resolvedHelp)) {
            return "HINT";
        }
        if ("L3".equals(resolvedHelp) || reverifyingAfterL3) {
            return "EXPLAIN";
        }
        if (previousQuestionTypes == null || previousQuestionTypes.isEmpty()) {
            return "BOUNDARY";
        }
        for (String candidate : SOCRATIC_PROGRESSION) {
            if (!previousQuestionTypes.contains(candidate)) {
                return candidate;
            }
        }
        return "TRANSFER";
    }

    public record TurnDecision(
            TeachbackState promptStage,
            String targetHelpLevel,
            boolean forceFinal,
            boolean allowFinishOnThisTurn,
            String recommendedQuestionType,
            int currentTurnNumber,
            int maxTurns
    ) {
    }
}
