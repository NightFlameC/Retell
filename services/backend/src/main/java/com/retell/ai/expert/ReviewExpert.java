package com.retell.ai.expert;

import com.retell.ai.common.json.AiJson;
import com.retell.ai.gateway.LlmMessage;
import com.retell.ai.gateway.LlmRequest;
import com.retell.ai.gateway.ModelClass;
import com.retell.ai.orchestrator.StructuredOutputExecutor;
import com.retell.ai.prompt.PromptLoader;
import com.retell.ai.prompt.PromptTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 学情复习规划专家（ReviewExpert，离线 deepseek-v4-pro；初赛支持 Mock/种子返回学习负债清单）。
 */
public class ReviewExpert {

    private final StructuredOutputExecutor structuredExecutor;
    private final PromptLoader promptLoader;

    public ReviewExpert(StructuredOutputExecutor structuredExecutor, PromptLoader promptLoader) {
        this.structuredExecutor = structuredExecutor;
        this.promptLoader = promptLoader;
    }

    public Map<String, Object> generateReviewPlan(
            String requestId,
            UUID userId,
            String courseId,
            List<Map<String, Object>> masteryRecords,
            List<Map<String, Object>> recentAttempts,
            List<Map<String, Object>> unresolvedFindings
    ) {
        PromptTemplate template = promptLoader.load("review", "v1");
        String rendered = template.render(Map.of(
                "course_id", courseId != null ? courseId : "ALL",
                "mastery_json", AiJson.stringify(masteryRecords),
                "recent_attempts_json", AiJson.stringify(recentAttempts),
                "unresolved_findings_json", AiJson.stringify(unresolvedFindings)
        ));

        LlmRequest request = LlmRequest.builder()
                .expert("review")
                .promptVersion(template.version())
                .userId(userId)
                .courseId(courseId)
                .messages(List.of(
                        LlmMessage.system(rendered),
                        LlmMessage.user("请输出今日学习负债优先级清单 JSON。")
                ))
                .jsonMode(true)
                .modelClass(ModelClass.DEEPSEEK_PRO)
                .temperature(0.2)
                .maxTokens(1024)
                .requestId(requestId)
                .build();

        return structuredExecutor.executeAndValidate(request, null).data();
    }
}
