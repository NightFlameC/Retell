package com.retell.ai.expert;

import com.retell.ai.common.AiException;
import com.retell.ai.common.Citation;
import com.retell.ai.common.LlmUsage;
import com.retell.ai.common.json.AiJson;
import com.retell.ai.common.json.AiJsonSchemaValidator;
import com.retell.ai.gateway.DelimiterStreamExtractor;
import com.retell.ai.gateway.LlmGateway;
import com.retell.ai.gateway.LlmMessage;
import com.retell.ai.gateway.LlmRequest;
import com.retell.ai.gateway.LlmResult;
import com.retell.ai.gateway.LlmStreamHandler;
import com.retell.ai.gateway.ModelClass;
import com.retell.ai.orchestrator.StructuredOutputExecutor;
import com.retell.ai.orchestrator.TeachbackStateMachine;
import com.retell.ai.port.AiPersistencePort;
import com.retell.ai.prompt.PromptLoader;
import com.retell.ai.prompt.PromptTemplate;
import com.retell.ai.rag.CitationValidator;
import com.retell.ai.rag.ContextWindowBuilder;
import com.retell.ai.rag.EvidenceChunk;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * 苏格拉底式回讲教练专家（TeachbackExpert，升级版）：
 * - 接入 ContextWindowBuilder 阻断标签逃逸与 <<<META_JSON>>> 分隔符注入；
 * - 支持基于学生自评（self_rating）自适应调整首问切入深度；
 * - 支持长对话滚动窗口压缩（保留最近 4 条完整对话 + 早期轮次摘要），降低首字延迟与 Token 成本；
 * - 强制落实 L3 讲解当轮不可直接通关（is_final=false）、下一轮必须回 L0 重新验证的教学闭环。
 */
public class TeachbackExpert {

    private static final Set<String> ALLOWED_QUESTION_TYPES = Set.of(
            "EXPLAIN", "HINT", "EXAMPLE", "BOUNDARY", "EVIDENCE", "CORRECT", "TRANSFER"
    );
    private static final Set<String> ALLOWED_HELP_LEVELS = Set.of("L0", "L1", "L2", "L3");
    private static final int RECENT_HISTORY_WINDOW = 6;

    private final LlmGateway llmGateway;
    private final StructuredOutputExecutor structuredExecutor;
    private final PromptLoader promptLoader;
    private final CitationValidator citationValidator;
    private final AiJsonSchemaValidator schemaValidator;
    private final ContextWindowBuilder contextWindowBuilder;

    public TeachbackExpert(
            LlmGateway llmGateway,
            StructuredOutputExecutor structuredExecutor,
            PromptLoader promptLoader,
            CitationValidator citationValidator,
            AiJsonSchemaValidator schemaValidator
    ) {
        this(
                llmGateway,
                structuredExecutor,
                promptLoader,
                citationValidator,
                schemaValidator,
                new ContextWindowBuilder()
        );
    }

    public TeachbackExpert(
            LlmGateway llmGateway,
            StructuredOutputExecutor structuredExecutor,
            PromptLoader promptLoader,
            CitationValidator citationValidator,
            AiJsonSchemaValidator schemaValidator,
            ContextWindowBuilder contextWindowBuilder
    ) {
        this.llmGateway = llmGateway;
        this.structuredExecutor = structuredExecutor;
        this.promptLoader = promptLoader;
        this.citationValidator = citationValidator;
        this.schemaValidator = schemaValidator;
        this.contextWindowBuilder = contextWindowBuilder;
    }

    public TurnResult generateFirstTurn(
            String requestId,
            UUID userId,
            String courseId,
            String sessionId,
            String knowledgePointId,
            String knowledgePointTitle,
            Integer selfRating,
            List<EvidenceChunk> evidence
    ) {
        PromptTemplate template = promptLoader.load("teachback", "v1");
        String safeEvidenceJson = contextWindowBuilder.buildSafeEvidenceJson(evidence);
        String ratingHint = (selfRating != null && selfRating >= 4)
                ? "学生自评较高，首问请直接切入核心前提条件或反例边界检验是否存在‘以为懂了’的盲区。"
                : "请发起第一轮温和清晰的 L0 回讲提问，引导学生先用自己的话讲出概念核心。";

        String rendered = template.render(Map.ofEntries(
                Map.entry("mode", "FIRST_TURN"),
                Map.entry("session_id", sessionId),
                Map.entry("knowledge_point_id", knowledgePointId),
                Map.entry("knowledge_point_title", ContextWindowBuilder.sanitizeUntrustedText(knowledgePointTitle)),
                Map.entry("self_rating", selfRating != null ? String.valueOf(selfRating) : "未填"),
                Map.entry("current_state", "ASK"),
                Map.entry("target_help_level", "L0"),
                Map.entry("turn_index", "1"),
                Map.entry("max_turns", "8"),
                Map.entry("history_json", "[]"),
                Map.entry("student_input", ""),
                Map.entry("evidence_json", safeEvidenceJson)
        ));

        LlmRequest request = LlmRequest.builder()
                .expert("teachback")
                .promptVersion(template.version())
                .userId(userId)
                .courseId(courseId)
                .sessionId(sessionId)
                .messages(List.of(
                        LlmMessage.system(rendered),
                        LlmMessage.user(ratingHint + " 只返回 JSON 对象。")
                ))
                .evidence(evidence)
                .responseSchema("ai-teachback.json")
                .jsonMode(true)
                .modelClass(ModelClass.FAST)
                .temperature(0.3)
                .maxTokens(512)
                .requestId(requestId)
                .metadata(Map.of(
                        "mode", "FIRST_TURN",
                        "knowledge_point_id", knowledgePointId,
                        "knowledge_point_title", knowledgePointTitle,
                        "self_rating", selfRating != null ? String.valueOf(selfRating) : "3",
                        "target_help_level", "L0"
                ))
                .build();

        StructuredOutputExecutor.ValidatedLlmOutput out =
                structuredExecutor.executeAndValidate(request, "ai-teachback.json");
        Map<String, Object> data = out.data();
        List<Citation> citations = citationValidator.validateAndFilter(data.get("citations"), evidence);

        return new TurnResult(
                String.valueOf(data.get("content")),
                normalizeQuestionType(data.get("question_type"), "EXPLAIN"),
                "L0",
                citations,
                false,
                out.rawResult().usage()
        );
    }

    public void streamTurn(
            TurnStreamInput input,
            Consumer<String> onDelta,
            Consumer<TurnResult> onDone,
            Consumer<AiException> onError,
            BooleanSupplier isCancelled
    ) {
        PromptTemplate template = promptLoader.load("teachback", "v1");
        TeachbackStateMachine.TurnDecision decision = input.decision();
        String safeStudentInput = ContextWindowBuilder.sanitizeUntrustedText(input.studentContent());
        String safeEvidenceJson = contextWindowBuilder.buildSafeEvidenceJson(input.evidence());
        List<AiPersistencePort.TeachbackTurnRecord> windowedHistory = compressHistoryWindow(input.history());

        List<Map<String, String>> historyLite = windowedHistory.stream()
                .map(t -> Map.of(
                        "role", t.role(),
                        "content", ContextWindowBuilder.sanitizeUntrustedText(t.content())
                ))
                .toList();

        String rendered = template.render(Map.ofEntries(
                Map.entry("mode", "TURN"),
                Map.entry("session_id", input.sessionId()),
                Map.entry("knowledge_point_id", input.knowledgePointId()),
                Map.entry("knowledge_point_title", ContextWindowBuilder.sanitizeUntrustedText(input.knowledgePointTitle())),
                Map.entry("self_rating", input.selfRating() != null ? String.valueOf(input.selfRating()) : "未填"),
                Map.entry("current_state", decision.promptStage().name()),
                Map.entry("target_help_level", decision.targetHelpLevel()),
                Map.entry("turn_index", String.valueOf(decision.currentTurnNumber())),
                Map.entry("max_turns", String.valueOf(decision.maxTurns())),
                Map.entry("history_json", AiJson.stringify(historyLite)),
                Map.entry("student_input", safeStudentInput),
                Map.entry("evidence_json", safeEvidenceJson)
        ));

        List<LlmMessage> messages = new ArrayList<>();
        messages.add(LlmMessage.system(rendered));
        for (AiPersistencePort.TeachbackTurnRecord turn : windowedHistory) {
            String cleanTurnText = ContextWindowBuilder.sanitizeUntrustedText(turn.content());
            if ("ASSISTANT".equalsIgnoreCase(turn.role())) {
                messages.add(LlmMessage.assistant(cleanTurnText));
            } else {
                messages.add(LlmMessage.user(cleanTurnText));
            }
        }
        messages.add(LlmMessage.user(safeStudentInput));

        LlmRequest request = LlmRequest.builder()
                .expert("teachback")
                .promptVersion(template.version())
                .userId(input.userId())
                .courseId(input.courseId())
                .sessionId(input.sessionId())
                .messages(messages)
                .evidence(input.evidence())
                .responseSchema("ai-teachback.json")
                .jsonMode(false)
                .modelClass(ModelClass.FAST)
                .temperature(0.35)
                .maxTokens(768)
                .requestId(input.requestId())
                .metadata(Map.of(
                        "mode", "TURN",
                        "knowledge_point_id", input.knowledgePointId(),
                        "knowledge_point_title", input.knowledgePointTitle(),
                        "target_help_level", decision.targetHelpLevel(),
                        "recommended_question_type", decision.recommendedQuestionType(),
                        "turn_number", String.valueOf(decision.currentTurnNumber()),
                        "student_input", safeStudentInput,
                        "force_final", String.valueOf(decision.forceFinal())
                ))
                .build();

        DelimiterStreamExtractor extractor = new DelimiterStreamExtractor(onDelta);

        llmGateway.stream(request, new LlmStreamHandler() {
            @Override
            public void onDelta(String textDelta) {
                extractor.acceptChunk(textDelta);
            }

            @Override
            public void onComplete(LlmResult result) {
                DelimiterStreamExtractor.ExtractedPayload payload = extractor.finish();
                Map<String, Object> meta = payload.metadata();
                String content = payload.content().isBlank()
                        ? "你能再结合课堂条件补充一下刚才这步推理的前提吗？"
                        : payload.content();

                String qType = normalizeQuestionType(meta.get("question_type"), decision.recommendedQuestionType());
                String helpLevel = normalizeHelpLevel(meta.get("help_level"), decision.targetHelpLevel());

                // 强制执行 L3 后必须重新验证：若本轮不允许完结，则即使模型输出 is_final=true 也强制置为 false
                boolean rawIsFinal = Boolean.TRUE.equals(meta.get("is_final"));
                boolean isFinal = decision.forceFinal() || (decision.allowFinishOnThisTurn() && rawIsFinal);

                List<Citation> citations = citationValidator.validateAndFilter(meta.get("citations"), input.evidence());

                Map<String, Object> toValidate = new LinkedHashMap<>();
                toValidate.put("content", content);
                toValidate.put("question_type", qType);
                toValidate.put("help_level", helpLevel);
                toValidate.put("citations", AiJson.parse(AiJson.stringify(citations)));
                toValidate.put("is_final", isFinal);
                schemaValidator.validate("ai-teachback.json", toValidate);

                onDone.accept(new TurnResult(content, qType, helpLevel, citations, isFinal, result.usage()));
            }

            @Override
            public void onError(AiException error) {
                onError.accept(error);
            }

            @Override
            public boolean isCancelled() {
                return isCancelled.getAsBoolean();
            }
        });
    }

    public SummaryResult generateSummary(
            String requestId,
            UUID userId,
            String courseId,
            String sessionId,
            String knowledgePointId,
            String knowledgePointTitle,
            Integer selfRating,
            List<AiPersistencePort.TeachbackTurnRecord> history,
            List<EvidenceChunk> evidence
    ) {
        PromptTemplate template = promptLoader.load("teachback", "v1");
        List<Map<String, String>> historyLite = history.stream()
                .map(t -> Map.of(
                        "role", t.role(),
                        "content", ContextWindowBuilder.sanitizeUntrustedText(t.content())
                ))
                .toList();

        String rendered = template.render(Map.ofEntries(
                Map.entry("mode", "SUMMARY"),
                Map.entry("session_id", sessionId),
                Map.entry("knowledge_point_id", knowledgePointId),
                Map.entry("knowledge_point_title", ContextWindowBuilder.sanitizeUntrustedText(knowledgePointTitle)),
                Map.entry("self_rating", selfRating != null ? String.valueOf(selfRating) : "未填"),
                Map.entry("current_state", "SUMMARY"),
                Map.entry("target_help_level", "L0"),
                Map.entry("turn_index", String.valueOf(history.size())),
                Map.entry("max_turns", "8"),
                Map.entry("history_json", AiJson.stringify(historyLite)),
                Map.entry("student_input", ""),
                Map.entry("evidence_json", contextWindowBuilder.buildSafeEvidenceJson(evidence))
        ));

        LlmRequest request = LlmRequest.builder()
                .expert("teachback")
                .promptVersion(template.version())
                .userId(userId)
                .courseId(courseId)
                .sessionId(sessionId)
                .messages(List.of(
                        LlmMessage.system(rendered),
                        LlmMessage.user("请根据以上完整回讲记录输出结构化总结 JSON。")
                ))
                .evidence(evidence)
                .responseSchema("ai-teachback.json")
                .jsonMode(true)
                .modelClass(ModelClass.FAST)
                .temperature(0.2)
                .maxTokens(768)
                .requestId(requestId)
                .metadata(Map.of(
                        "mode", "SUMMARY",
                        "knowledge_point_id", knowledgePointId,
                        "knowledge_point_title", knowledgePointTitle
                ))
                .build();

        StructuredOutputExecutor.ValidatedLlmOutput out =
                structuredExecutor.executeAndValidate(request, "ai-teachback.json");
        Map<String, Object> data = out.data();

        String summary = String.valueOf(data.get("summary"));
        List<String> strengths = toStringList(data.get("strengths"));
        List<String> gaps = toStringList(data.get("gaps"));
        List<NextActionItem> actions = new ArrayList<>();
        if (data.get("next_actions") instanceof List<?> rawActions) {
            for (Object item : rawActions) {
                if (item instanceof Map<?, ?> rawMap) {
                    actions.add(new NextActionItem(
                            String.valueOf(rawMap.get("type")),
                            String.valueOf(rawMap.get("knowledge_point_id")),
                            String.valueOf(rawMap.get("text"))
                    ));
                }
            }
        }
        return new SummaryResult(summary, strengths, gaps, actions);
    }

    private static List<AiPersistencePort.TeachbackTurnRecord> compressHistoryWindow(
            List<AiPersistencePort.TeachbackTurnRecord> history
    ) {
        if (history == null || history.size() <= RECENT_HISTORY_WINDOW) {
            return history == null ? List.of() : history;
        }
        int cut = history.size() - RECENT_HISTORY_WINDOW;
        StringBuilder digest = new StringBuilder("[前序对话摘要] ");
        for (int i = 0; i < cut; i++) {
            AiPersistencePort.TeachbackTurnRecord old = history.get(i);
            String snippet = old.content().length() > 45 ? old.content().substring(0, 45) + "…" : old.content();
            digest.append(old.role()).append(':').append(snippet).append(" | ");
        }
        List<AiPersistencePort.TeachbackTurnRecord> result = new ArrayList<>(RECENT_HISTORY_WINDOW + 1);
        AiPersistencePort.TeachbackTurnRecord first = history.get(0);
        result.add(new AiPersistencePort.TeachbackTurnRecord(
                first.id(),
                first.teachbackId(),
                0,
                "ASSISTANT",
                digest.toString(),
                first.questionType(),
                first.helpLevel(),
                null,
                List.of(),
                false,
                first.createdAt()
        ));
        result.addAll(history.subList(cut, history.size()));
        return result;
    }

    private static String normalizeQuestionType(Object val, String fallback) {
        if (val == null) {
            return fallback;
        }
        String s = String.valueOf(val).trim().toUpperCase();
        return ALLOWED_QUESTION_TYPES.contains(s) ? s : fallback;
    }

    private static String normalizeHelpLevel(Object val, String fallback) {
        if (val == null) {
            return fallback;
        }
        String s = String.valueOf(val).trim().toUpperCase();
        return ALLOWED_HELP_LEVELS.contains(s) ? s : fallback;
    }

    private static List<String> toStringList(Object raw) {
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        return list.stream().map(String::valueOf).toList();
    }

    public record TurnStreamInput(
            String requestId,
            UUID userId,
            String courseId,
            String sessionId,
            String knowledgePointId,
            String knowledgePointTitle,
            Integer selfRating,
            String studentContent,
            TeachbackStateMachine.TurnDecision decision,
            List<AiPersistencePort.TeachbackTurnRecord> history,
            List<EvidenceChunk> evidence
    ) {
    }

    public record TurnResult(
            String content,
            String questionType,
            String helpLevel,
            List<Citation> citations,
            boolean isFinal,
            LlmUsage usage
    ) {
    }

    public record NextActionItem(
            String type,
            String knowledgePointId,
            String text
    ) {
    }

    public record SummaryResult(
            String summary,
            List<String> strengths,
            List<String> gaps,
            List<NextActionItem> nextActions
    ) {
    }
}
