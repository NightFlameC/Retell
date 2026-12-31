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
import com.retell.ai.rag.ContextWindowBuilder;
import com.retell.ai.rag.CrossModalEvidenceAligner;
import com.retell.ai.rag.EvidenceChunk;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 课堂整理专家（RecapExpert，升级版）：
 * - 集成 CrossModalEvidenceAligner 在调用离线 deepseek-v4-pro 前自动提取跨模态（PPT vs 录音）冲突/缺口锚点；
 * - 集成 ContextWindowBuilder 净化不可信课堂文本中的闭合标签与分隔符；
 * - 对输出的所有引用字段执行严格 CitationValidator 核验并回调 SessionInsightPort。
 */
public class RecapExpert {

    private final StructuredOutputExecutor structuredExecutor;
    private final PromptLoader promptLoader;
    private final CitationValidator citationValidator;
    private final SessionInsightPort sessionInsightPort;
    private final ContextWindowBuilder contextWindowBuilder;
    private final CrossModalEvidenceAligner evidenceAligner;

    public RecapExpert(
            StructuredOutputExecutor structuredExecutor,
            PromptLoader promptLoader,
            CitationValidator citationValidator,
            SessionInsightPort sessionInsightPort
    ) {
        this(
                structuredExecutor,
                promptLoader,
                citationValidator,
                sessionInsightPort,
                new ContextWindowBuilder(800, 6000),
                new CrossModalEvidenceAligner()
        );
    }

    public RecapExpert(
            StructuredOutputExecutor structuredExecutor,
            PromptLoader promptLoader,
            CitationValidator citationValidator,
            SessionInsightPort sessionInsightPort,
            ContextWindowBuilder contextWindowBuilder,
            CrossModalEvidenceAligner evidenceAligner
    ) {
        this.structuredExecutor = structuredExecutor;
        this.promptLoader = promptLoader;
        this.citationValidator = citationValidator;
        this.sessionInsightPort = sessionInsightPort;
        this.contextWindowBuilder = contextWindowBuilder;
        this.evidenceAligner = evidenceAligner;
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
        PromptTemplate template = promptLoader.load("recap");
        List<CrossModalEvidenceAligner.AlignmentCandidate> candidates =
                evidenceAligner.detectCrossModalCandidates(evidence);

        String rendered = template.render(Map.of(
                "session_id", sessionId,
                "session_title", ContextWindowBuilder.sanitizeUntrustedText(sessionTitle),
                "evidence_json", contextWindowBuilder.buildSafeEvidenceJson(evidence)
        ));

        String userInstruction = candidates.isEmpty()
                ? "请整理本节课的课堂脉络与冲突/缺口发现项，仅返回 JSON。"
                : "请整理本节课的课堂脉络与发现项（预对齐跨模态候选线索：" + AiJson.stringify(candidates) + "），仅返回 JSON。";

        LlmRequest request = LlmRequest.builder()
                .expert("recap")
                .promptVersion(template.version())
                .userId(userId)
                .courseId(courseId)
                .sessionId(sessionId)
                .messages(List.of(
                        LlmMessage.system(rendered),
                        LlmMessage.user(userInstruction)
                ))
                .evidence(evidence)
                .responseSchema("ai-recap.json")
                .jsonMode(true)
                .modelClass(ModelClass.DEEPSEEK_PRO)
                .reasoningEffort("high")
                .temperature(0.2)
                .maxTokens(2048)
                .requestId(requestId)
                .metadata(Map.of(
                        "session_title", sessionTitle,
                        "candidate_count", String.valueOf(candidates.size())
                ))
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
