package com.retell.ai.expert;

import com.retell.ai.common.Citation;
import com.retell.ai.common.json.AiJson;
import com.retell.ai.gateway.LlmMessage;
import com.retell.ai.gateway.LlmRequest;
import com.retell.ai.gateway.ModelClass;
import com.retell.ai.orchestrator.StructuredOutputExecutor;
import com.retell.ai.port.AiPersistencePort;
import com.retell.ai.prompt.PromptLoader;
import com.retell.ai.prompt.PromptTemplate;
import com.retell.ai.rag.CitationValidator;
import com.retell.ai.rag.EvidenceChunk;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 命题与诊断评分专家（QuizExpert，初赛 P0 真实上线，在线 deepseek-flash + JSON Schema 强校验）。
 */
public class QuizExpert {

    private static final Set<String> ALLOWED_ERROR_TYPES = Set.of(
            "PROCEDURE", "CONCEPT", "PREREQUISITE", "READING", "CALCULATION", "EXPRESSION"
    );

    private final StructuredOutputExecutor structuredExecutor;
    private final PromptLoader promptLoader;
    private final CitationValidator citationValidator;

    public QuizExpert(
            StructuredOutputExecutor structuredExecutor,
            PromptLoader promptLoader,
            CitationValidator citationValidator
    ) {
        this.structuredExecutor = structuredExecutor;
        this.promptLoader = promptLoader;
        this.citationValidator = citationValidator;
    }

    @SuppressWarnings("unchecked")
    public List<QuestionDraft> generateQuestions(
            String requestId,
            UUID userId,
            String courseId,
            String sessionId,
            String knowledgePointId,
            String knowledgePointTitle,
            int count,
            String requestedType,
            String difficulty,
            List<EvidenceChunk> evidence
    ) {
        PromptTemplate template = promptLoader.load("quiz", "v1");
        String rendered = template.render(Map.ofEntries(
                Map.entry("mode", "GENERATE"),
                Map.entry("session_id", sessionId),
                Map.entry("knowledge_point_id", knowledgePointId),
                Map.entry("knowledge_point_title", knowledgePointTitle),
                Map.entry("count", String.valueOf(count)),
                Map.entry("question_type", requestedType),
                Map.entry("difficulty", difficulty),
                Map.entry("question_json", "{}"),
                Map.entry("student_answer", ""),
                Map.entry("help_level", "L0"),
                Map.entry("evidence_json", AiJson.stringify(evidence))
        ));

        LlmRequest request = LlmRequest.builder()
                .expert("quiz")
                .promptVersion(template.version())
                .userId(userId)
                .courseId(courseId)
                .sessionId(sessionId)
                .messages(List.of(
                        LlmMessage.system(rendered),
                        LlmMessage.user("请按 GENERATE 模式生成 " + count + " 道结构化题目 JSON。")
                ))
                .evidence(evidence)
                .responseSchema("ai-question.json")
                .jsonMode(true)
                .modelClass(ModelClass.FAST)
                .temperature(0.3)
                .maxTokens(1536)
                .requestId(requestId)
                .metadata(Map.of(
                        "mode", "GENERATE",
                        "knowledge_point_id", knowledgePointId,
                        "count", String.valueOf(count),
                        "question_type", requestedType,
                        "difficulty", difficulty
                ))
                .build();

        StructuredOutputExecutor.ValidatedLlmOutput out =
                structuredExecutor.executeAndValidate(request, "ai-question.json");
        List<Object> rawQuestions = (List<Object>) out.data().get("questions");

        List<QuestionDraft> drafts = new ArrayList<>();
        for (Object item : rawQuestions) {
            Map<String, Object> qm = (Map<String, Object>) item;
            List<String> options = new ArrayList<>();
            if (qm.get("options") instanceof List<?> opts) {
                for (Object o : opts) {
                    options.add(String.valueOf(o));
                }
            }
            List<AiPersistencePort.RubricCriterion> rubric = new ArrayList<>();
            if (qm.get("rubric") instanceof List<?> rubList) {
                for (Object r : rubList) {
                    Map<String, Object> rm = (Map<String, Object>) r;
                    rubric.add(new AiPersistencePort.RubricCriterion(
                            String.valueOf(rm.get("criterion")),
                            ((Number) rm.get("weight")).doubleValue()
                    ));
                }
            }
            List<Citation> citations = citationValidator.validateAndFilter(qm.get("citations"), evidence);
            drafts.add(new QuestionDraft(
                    String.valueOf(qm.get("type")),
                    String.valueOf(qm.get("stem")),
                    options,
                    String.valueOf(qm.get("difficulty")),
                    knowledgePointId,
                    String.valueOf(qm.get("answer")),
                    rubric,
                    citations
            ));
        }
        return drafts;
    }

    public GradeDraft gradeAttempt(
            String requestId,
            UUID userId,
            String courseId,
            AiPersistencePort.StoredQuestionRecord question,
            String studentAnswer,
            String helpLevel,
            List<EvidenceChunk> evidence
    ) {
        PromptTemplate template = promptLoader.load("quiz", "v1");
        Map<String, Object> questionContext = new LinkedHashMap<>();
        questionContext.put("stem", question.stem());
        questionContext.put("options", question.options());
        questionContext.put("difficulty", question.difficulty());
        questionContext.put("reference_answer", question.answer());
        questionContext.put("rubric", question.rubric());

        String rendered = template.render(Map.ofEntries(
                Map.entry("mode", "GRADE"),
                Map.entry("session_id", question.sessionId()),
                Map.entry("knowledge_point_id", question.knowledgePointId()),
                Map.entry("knowledge_point_title", question.knowledgePointId()),
                Map.entry("count", "1"),
                Map.entry("question_type", question.type()),
                Map.entry("difficulty", question.difficulty()),
                Map.entry("question_json", AiJson.stringify(questionContext)),
                Map.entry("student_answer", studentAnswer),
                Map.entry("help_level", helpLevel),
                Map.entry("evidence_json", AiJson.stringify(evidence))
        ));

        LlmRequest request = LlmRequest.builder()
                .expert("quiz")
                .promptVersion(template.version())
                .userId(userId)
                .courseId(courseId)
                .sessionId(question.sessionId())
                .messages(List.of(
                        LlmMessage.system(rendered),
                        LlmMessage.user("请按 GRADE 模式对学生的独立作答进行评分与错因诊断，仅输出 JSON。")
                ))
                .evidence(evidence)
                .responseSchema("ai-attempt.json")
                .jsonMode(true)
                .modelClass(ModelClass.FAST)
                .temperature(0.1)
                .maxTokens(768)
                .requestId(requestId)
                .metadata(Map.of(
                        "mode", "GRADE",
                        "knowledge_point_id", question.knowledgePointId(),
                        "student_answer", studentAnswer,
                        "help_level", helpLevel
                ))
                .build();

        StructuredOutputExecutor.ValidatedLlmOutput out =
                structuredExecutor.executeAndValidate(request, "ai-attempt.json");
        Map<String, Object> data = out.data();

        String result = String.valueOf(data.get("result"));
        Double score;
        if ("UNCERTAIN".equals(result)) {
            // 接口规范 6.6：result=UNCERTAIN 时不强行给分数
            score = null;
        } else {
            score = data.get("score") instanceof Number n ? n.doubleValue() : null;
        }

        String feedback = String.valueOf(data.get("feedback"));
        String errorType = normalizeErrorType(result, data.get("error_type"));
        List<Citation> citations = citationValidator.validateAndFilter(data.get("citations"), evidence);

        return new GradeDraft(result, score, feedback, errorType, citations);
    }

    private static String normalizeErrorType(String result, Object rawErrorType) {
        if ("CORRECT".equals(result) || rawErrorType == null) {
            return null;
        }
        String s = String.valueOf(rawErrorType).trim().toUpperCase();
        if (s.isEmpty() || "NULL".equals(s)) {
            return null;
        }
        return ALLOWED_ERROR_TYPES.contains(s) ? s : "CONCEPT";
    }

    public record QuestionDraft(
            String type,
            String stem,
            List<String> options,
            String difficulty,
            String knowledgePointId,
            String answer,
            List<AiPersistencePort.RubricCriterion> rubric,
            List<Citation> citations
    ) {
    }

    public record GradeDraft(
            String result,
            Double score,
            String feedback,
            String errorType,
            List<Citation> citations
    ) {
    }
}
