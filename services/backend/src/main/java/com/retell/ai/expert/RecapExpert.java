package com.retell.ai.expert;

import com.retell.ai.common.Citation;
import com.retell.ai.common.json.AiJson;
import com.retell.ai.gateway.LlmMessage;
import com.retell.ai.gateway.LlmRequest;
import com.retell.ai.gateway.ModelClass;
import com.retell.ai.orchestrator.StructuredOutputExecutor;
import com.retell.ai.port.SessionInsightPort;
import com.retell.ai.prompt.PromptLoader;
import com.retell.ai.prompt.PromptTemplate;
import com.retell.ai.rag.CitationValidator;
import com.retell.ai.rag.EvidenceChunk;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 课堂整理专家（RecapExpert，离线 deepseek-v4-pro；初赛支持 Mock/种子一键返回，并回调 B 的 SessionInsightPort）。
 */
public class RecapExpert {

    private final StructuredOutputExecutor structuredExecutor;
    private final PromptLoader promptLoader;
    private final CitationValidator citationValidator;
    private final SessionInsightPort sessionInsightPort;

    public RecapExpert(
            StructuredOutputExecutor structuredExecutor,
            PromptLoader promptLoader,
            CitationValidator citationValidator,
            SessionInsightPort sessionInsightPort
    ) {
        this.structuredExecutor = structuredExecutor;
        this.promptLoader = promptLoader;
        this.citationValidator = citationValidator;
        this.sessionInsightPort = sessionInsightPort;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> generateAndSaveRecap(
            String requestId,
            UUID userId,
            String courseId,
            String sessionId,
            String sessionTitle,
            List<EvidenceChunk> evidence
    ) {
        PromptTemplate template = promptLoader.load("recap", "v1");
        String rendered = template.render(Map.of(
                "session_id", sessionId,
                "session_title", sessionTitle,
                "evidence_json", AiJson.stringify(evidence)
        ));

        LlmRequest request = LlmRequest.builder()
                .expert("recap")
                .promptVersion(template.version())
                .userId(userId)
                .courseId(courseId)
                .sessionId(sessionId)
                .messages(List.of(
                        LlmMessage.system(rendered),
                        LlmMessage.user("请整理本节课的课堂脉络与冲突/缺口发现项，仅返回 JSON。")
                ))
                .evidence(evidence)
                .responseSchema("ai-recap.json")
                .jsonMode(true)
                .modelClass(ModelClass.DEEPSEEK_PRO)
                .reasoningEffort("high")
                .temperature(0.2)
                .maxTokens(2048)
                .requestId(requestId)
                .metadata(Map.of("session_title", sessionTitle))
                .build();

        StructuredOutputExecutor.ValidatedLlmOutput out =
                structuredExecutor.executeAndValidate(request, "ai-recap.json");
        Map<String, Object> sanitized = sanitizeRecapCitations(out.data(), evidence);
        sessionInsightPort.saveRecap(sessionId, sanitized);
        return sanitized;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> sanitizeRecapCitations(Map<String, Object> raw, List<EvidenceChunk> evidence) {
        Map<String, Object> clean = new LinkedHashMap<>(raw);
        clean.put("key_points", sanitizeItemsWithCitations((List<Map<String, Object>>) raw.get("key_points"), "citations", evidence));
        clean.put("formulas", sanitizeItemsWithCitations((List<Map<String, Object>>) raw.get("formulas"), "citations", evidence));
        clean.put("unresolved", sanitizeItemsWithCitations((List<Map<String, Object>>) raw.get("unresolved"), "citations", evidence));
        clean.put("findings", sanitizeItemsWithCitations((List<Map<String, Object>>) raw.get("findings"), "evidence", evidence));
        return clean;
    }

    private List<Map<String, Object>> sanitizeItemsWithCitations(
            List<Map<String, Object>> items,
            String citationKey,
            List<EvidenceChunk> evidence
    ) {
        if (items == null) {
            return List.of();
        }
        List<Map<String, Object>> res = new ArrayList<>(items.size());
        for (Map<String, Object> item : items) {
            Map<String, Object> copy = new LinkedHashMap<>(item);
            List<Citation> verified = citationValidator.validateAndFilter(item.get(citationKey), evidence);
            copy.put(citationKey, AiJson.parse(AiJson.stringify(verified)));
            res.add(copy);
        }
        return res;
    }
}
