package com.retell.ai.orchestrator;

import com.retell.ai.port.AiPersistencePort;
import com.retell.ai.port.MasteryPort;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 个性化学习画像与历史错因分析器（落实《回讲_技术实现文档_v1.0.md》1.1 节核心目标：
 * “AI 依据该用户自己的错题、作答、回讲和掌握状态，决定下一题、提示和复习建议；不跨用户、不混用他人数据”）。
 *
 * 核心能力：
 * 1. 聚合当前用户在目标知识点上的历史独立作答（attempts）、高频错因（error_type）与当前掌握状态（mastery）；
 * 2. 当出题请求为 type=AUTO 时，智能决策题型：
 *    - 若已处于 MASTERED 或连续无提示（L0）答对，自动升级为 TRANSFER（迁移变式题）拔高；
 *    - 若存在历史错因（如 PROCEDURE 漏验前提、CONCEPT 概念混淆）或处于 LEARNING/SHAKY，自动定靶 ISOMORPHIC（同构巩固题）；
 * 3. 生成脱敏的个性化薄弱点提示词摘要（只含学科错因，不含任何个人身份隐私），注入回讲小惑与出题专家。
 */
public class LearnerProfileAnalyzer {

    private static final Map<String, String> ERROR_TYPE_PEDAGOGICAL_LABELS = Map.of(
            "PROCEDURE", "推导步骤与定理前提条件检验遗漏",
            "CONCEPT", "核心概念定义或充要条件混淆",
            "PREREQUISITE", "前置基础知识衔接薄弱",
            "READING", "审题或条件提取偏差",
            "CALCULATION", "代数化简或求导运算失误",
            "EXPRESSION", "数学符号或逻辑表述不严谨"
    );

    private final AiPersistencePort persistencePort;
    private final MasteryPort masteryPort;

    public LearnerProfileAnalyzer(AiPersistencePort persistencePort, MasteryPort masteryPort) {
        this.persistencePort = persistencePort;
        this.masteryPort = masteryPort;
    }

    public LearnerInsight analyzeForKnowledgePoint(UUID userId, String knowledgePointId) {
        String masteryState = masteryPort.getCurrentState(userId, knowledgePointId);
        List<AiPersistencePort.StoredAttemptRecord> userAttempts = persistencePort.listAttemptsByUser(userId)
                .stream()
                .filter(a -> knowledgePointId != null && knowledgePointId.equals(a.knowledgePointId()))
                .toList();

        int totalAttempts = userAttempts.size();
        int unassistedCorrectCount = 0;
        int heavyHintCount = 0;
        Map<String, Integer> errorFrequency = new LinkedHashMap<>();

        for (AiPersistencePort.StoredAttemptRecord att : userAttempts) {
            boolean isL0OrL1 = "L0".equalsIgnoreCase(att.helpLevel()) || "L1".equalsIgnoreCase(att.helpLevel());
            if ("CORRECT".equalsIgnoreCase(att.result()) && isL0OrL1) {
                unassistedCorrectCount++;
            }
            if ("L2".equalsIgnoreCase(att.helpLevel()) || "L3".equalsIgnoreCase(att.helpLevel())) {
                heavyHintCount++;
            }
            if (att.errorType() != null && !att.errorType().isBlank()) {
                errorFrequency.merge(att.errorType().trim().toUpperCase(), 1, Integer::sum);
            }
        }

        String dominantErrorType = errorFrequency.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(null);

        String recommendedQuizType = decideOptimalQuestionType(
                masteryState,
                unassistedCorrectCount,
                dominantErrorType,
                heavyHintCount
        );

        String diagnosticDirective = buildDiagnosticDirective(
                masteryState,
                totalAttempts,
                dominantErrorType,
                heavyHintCount
        );

        return new LearnerInsight(
                knowledgePointId,
                masteryState,
                totalAttempts,
                unassistedCorrectCount,
                dominantErrorType,
                recommendedQuizType,
                diagnosticDirective
        );
    }

    private String decideOptimalQuestionType(
            String masteryState,
            int unassistedCorrectCount,
            String dominantErrorType,
            int heavyHintCount
    ) {
        if ("MASTERED".equalsIgnoreCase(masteryState)) {
            return "TRANSFER";
        }
        if (dominantErrorType != null || heavyHintCount > 0
                || "SHAKY".equalsIgnoreCase(masteryState)
                || "LEARNING".equalsIgnoreCase(masteryState)) {
            return "ISOMORPHIC";
        }
        if (unassistedCorrectCount >= 1) {
            return "TRANSFER";
        }
        return "ISOMORPHIC";
    }

    private String buildDiagnosticDirective(
            String masteryState,
            int totalAttempts,
            String dominantErrorType,
            int heavyHintCount
    ) {
        if (totalAttempts == 0 && "UNVERIFIED".equalsIgnoreCase(masteryState)) {
            return "该知识点首次验证（UNVERIFIED），请重点检验学生对基本前提条件与核心公式的真实理解。";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("当前掌握状态=").append(masteryState)
                .append("，历史独立作答=").append(totalAttempts).append("次。");
        if (dominantErrorType != null) {
            String desc = ERROR_TYPE_PEDAGOGICAL_LABELS.getOrDefault(dominantErrorType, dominantErrorType);
            sb.append("曾出现高频错因[").append(dominantErrorType).append("：").append(desc)
                    .append("]，请在提问或命题时针对性设问检验该薄弱环节是否已修复。");
        }
        if (heavyHintCount > 0) {
            sb.append("此前曾依赖 L2/L3 较重提示才完成作答，需确认其能否在无提示（L0）下独立走通关键步骤。");
        }
        return sb.toString();
    }

    public record LearnerInsight(
            String knowledgePointId,
            String masteryState,
            int totalAttempts,
            int unassistedCorrectCount,
            String dominantErrorType,
            String recommendedQuizType,
            String diagnosticDirective
    ) {
    }
}
