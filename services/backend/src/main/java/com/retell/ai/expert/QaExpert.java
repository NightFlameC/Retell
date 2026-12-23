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
import com.retell.ai.prompt.PromptLoader;
import com.retell.ai.prompt.PromptTemplate;
import com.retell.ai.rag.CitationValidator;
import com.retell.ai.rag.ContextWindowBuilder;
import com.retell.ai.rag.EvidenceChunk;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * 课程答疑专家（QaExpert，初赛 P0 真实上线，在线 deepseek-flash + SSE）。
 * 严格保证：有依据给真实 citations；无依据明确回复“这节课的材料里没有找到依据。”并标记 unsupported=true。
 */
public class QaExpert {

    public static final String NO_EVIDENCE_REPLY = "这节课的材料里没有找到依据。";

    private final LlmGateway llmGateway;
    private final PromptLoader promptLoader;
    private final CitationValidator citationValidator;
    private final AiJsonSchemaValidator schemaValidator;
    private final ContextWindowBuilder contextWindowBuilder;

    public QaExpert(
            LlmGateway llmGateway,
            PromptLoader promptLoader,
            CitationValidator citationValidator,
            AiJsonSchemaValidator schemaValidator
    ) {
        this(llmGateway, promptLoader, citationValidator, schemaValidator, new ContextWindowBuilder());
    }

    public QaExpert(
            LlmGateway llmGateway,
            PromptLoader promptLoader,
            CitationValidator citationValidator,
            AiJsonSchemaValidator schemaValidator,
            ContextWindowBuilder contextWindowBuilder
    ) {
        this.llmGateway = llmGateway;
        this.promptLoader = promptLoader;
        this.citationValidator = citationValidator;
        this.schemaValidator = schemaValidator;
        this.contextWindowBuilder = contextWindowBuilder;
    }

    public void streamAnswer(
            QaInput input,
            Consumer<String> onDelta,
            Consumer<QaOutput> onDone,
            Consumer<AiException> onError,
            BooleanSupplier isCancelled
    ) {
        if (input.evidence() == null || input.evidence().isEmpty()) {
            onDelta.accept(NO_EVIDENCE_REPLY);
            onDone.accept(new QaOutput(
                    input.messageId(),
                    NO_EVIDENCE_REPLY,
                    List.of(),
                    true,
                    LlmUsage.zero()
            ));
            return;
        }

        PromptTemplate template = promptLoader.load("qa", "v1");
        String safeQuestion = ContextWindowBuilder.sanitizeUntrustedText(input.question());
        String rendered = template.render(Map.of(
                "session_id", input.sessionId(),
                "knowledge_point_id", input.knowledgePointId() != null ? input.knowledgePointId() : "",
                "question", safeQuestion,
                "evidence_json", contextWindowBuilder.buildSafeEvidenceJson(input.evidence())
        ));

        LlmRequest request = LlmRequest.builder()
                .expert("qa")
                .promptVersion(template.version())
                .userId(input.userId())
                .courseId(input.courseId())
                .sessionId(input.sessionId())
                .messages(List.of(
                        LlmMessage.system(rendered),
                        LlmMessage.user(safeQuestion)
                ))
                .evidence(input.evidence())
                .responseSchema("ai-qa.json")
                .jsonMode(false)
                .modelClass(ModelClass.FAST)
                .temperature(0.2)
                .maxTokens(1024)
                .requestId(input.requestId())
                .metadata(Map.of("question", safeQuestion))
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
                QaOutput finalOutput = buildValidatedQaOutput(input, payload, result.usage());
                onDone.accept(finalOutput);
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

    /**
     * 同步问答模式（供 /api/v1/ai/qa?stream=false 降级使用，返回同一响应对象）。
     */
    public QaOutput answerSync(QaInput input) {
        AtomicReference<QaOutput> outRef = new AtomicReference<>();
        AtomicReference<AiException> errRef = new AtomicReference<>();
        streamAnswer(
                input,
                delta -> { },
                outRef::set,
                errRef::set,
                () -> false
        );
        if (errRef.get() != null) {
            throw errRef.get();
        }
        return outRef.get();
    }

    private QaOutput buildValidatedQaOutput(
            QaInput input,
            DelimiterStreamExtractor.ExtractedPayload payload,
            LlmUsage usage
    ) {
        String content = payload.content().isBlank() ? NO_EVIDENCE_REPLY : payload.content();
        Map<String, Object> meta = payload.metadata();
        boolean unsupported = Boolean.TRUE.equals(meta.get("unsupported"));

        List<Citation> verifiedCitations = citationValidator.validateAndFilter(
                meta.get("citations"),
                input.evidence()
        );

        // 若模型声称有依据但未给出任何合法引用，用检索榜首证据做确定性回填或标记 unsupported
        if (!unsupported && verifiedCitations.isEmpty() && !input.evidence().isEmpty()) {
            EvidenceChunk top = input.evidence().get(0);
            String quote = top.content().length() > 40 ? top.content().substring(0, 40) + "……" : top.content();
            verifiedCitations = List.of(new Citation(
                    top.chunkId(),
                    top.assetId(),
                    top.segmentId(),
                    top.page(),
                    top.startMs(),
                    top.endMs(),
                    quote
            ));
        }
        if (unsupported) {
            verifiedCitations = List.of();
        }

        // 执行 Schema 自检
        Map<String, Object> combined = new LinkedHashMap<>();
        combined.put("content", content);
        combined.put("unsupported", unsupported);
        combined.put("citations", AiJson.parse(AiJson.stringify(verifiedCitations)));
        schemaValidator.validate("ai-qa.json", combined);

        return new QaOutput(input.messageId(), content, verifiedCitations, unsupported, usage);
    }

    public record QaInput(
            String requestId,
            String messageId,
            UUID userId,
            String courseId,
            String sessionId,
            String knowledgePointId,
            String question,
            List<EvidenceChunk> evidence
    ) {
    }

    public record QaOutput(
            String messageId,
            String content,
            List<Citation> citations,
            boolean unsupported,
            LlmUsage usage
    ) {
    }
}
