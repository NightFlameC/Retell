package com.retell.ai.quiz;

import com.retell.ai.common.AiErrorCode;
import com.retell.ai.common.AiException;
import com.retell.ai.config.AiProperties;
import com.retell.ai.expert.QuizExpert;
import com.retell.ai.orchestrator.AiOrchestrator;
import com.retell.ai.orchestrator.LearnerProfileAnalyzer;
import com.retell.ai.port.AiPersistencePort;
import com.retell.ai.port.CourseAccessPort;
import com.retell.ai.port.MasteryPort;
import com.retell.ai.rag.EvidenceChunk;
import com.retell.ai.rag.RetrievalService;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 出题与作答评分应用服务：
 * - 出题时将 answer 与 rubric 仅存入服务端 questions 表，绝不泄露给公开响应；
 * - 评分时读取服务端保存的 rubric 客观判分，并回调 MasteryPort 更新掌握状态（遵循 L2/L3 不直达 MASTERED 约束）。
 */
public class QuizService {

    private static final Set<String> ALLOWED_Q_TYPES = Set.of("AUTO", "ISOMORPHIC", "TRANSFER");
    private static final Set<String> ALLOWED_DIFFICULTIES = Set.of("EASY", "MEDIUM", "HARD");
    private static final Set<String> ALLOWED_HELP_LEVELS = Set.of("L0", "L1", "L2", "L3");

    private final AiOrchestrator orchestrator;
    private final CourseAccessPort courseAccessPort;
    private final RetrievalService retrievalService;
    private final AiPersistencePort persistencePort;
    private final MasteryPort masteryPort;
    private final AiProperties properties;
    private final LearnerProfileAnalyzer learnerProfileAnalyzer;

    public QuizService(
            AiOrchestrator orchestrator,
            CourseAccessPort courseAccessPort,
            RetrievalService retrievalService,
            AiPersistencePort persistencePort,
            MasteryPort masteryPort,
            AiProperties properties
    ) {
        this(
                orchestrator,
                courseAccessPort,
                retrievalService,
                persistencePort,
                masteryPort,
                properties,
                new LearnerProfileAnalyzer(persistencePort, masteryPort)
        );
    }

    public QuizService(
            AiOrchestrator orchestrator,
            CourseAccessPort courseAccessPort,
            RetrievalService retrievalService,
            AiPersistencePort persistencePort,
            MasteryPort masteryPort,
            AiProperties properties,
            LearnerProfileAnalyzer learnerProfileAnalyzer
    ) {
        this.orchestrator = orchestrator;
        this.courseAccessPort = courseAccessPort;
        this.retrievalService = retrievalService;
        this.persistencePort = persistencePort;
        this.masteryPort = masteryPort;
        this.properties = properties;
        this.learnerProfileAnalyzer = learnerProfileAnalyzer;
    }

    public QuizDtos.GenerateQuestionsResponse generateQuestions(
            UUID userId,
            QuizDtos.GenerateQuestionsRequest req,
            String requestId
    ) {
        if (req == null) {
            throw AiException.validation("body", "Request body is required");
        }
        if (req.sessionId() == null || req.sessionId().isBlank()) {
            throw AiException.validation("session_id", "session_id is required");
        }
        if (req.knowledgePointId() == null || req.knowledgePointId().isBlank()) {
            throw AiException.validation("knowledge_point_id", "knowledge_point_id is required");
        }

        int count = req.count() != null ? req.count() : 1;
        if (count < 1 || count > 2) {
            throw AiException.validation("count", "count must be 1 or 2");
        }

        String qType = (req.type() == null || req.type().isBlank()) ? "AUTO" : req.type().trim().toUpperCase();
        if (!ALLOWED_Q_TYPES.contains(qType)) {
            throw AiException.validation("type", "type must be AUTO, ISOMORPHIC, or TRANSFER");
        }

        String difficulty = (req.difficulty() == null || req.difficulty().isBlank())
                ? "MEDIUM"
                : req.difficulty().trim().toUpperCase();
        if (!ALLOWED_DIFFICULTIES.contains(difficulty)) {
            throw AiException.validation("difficulty", "difficulty must be EASY, MEDIUM, or HARD");
        }

        CourseAccessPort.SessionInfo session = courseAccessPort.requireSessionAccess(userId, req.sessionId());
        CourseAccessPort.KnowledgePointInfo kp = courseAccessPort.requireKnowledgePoint(
                userId,
                req.sessionId(),
                req.knowledgePointId()
        );

        orchestrator.checkUserQuota(userId);

        LearnerProfileAnalyzer.LearnerInsight learnerInsight =
                learnerProfileAnalyzer.analyzeForKnowledgePoint(userId, kp.id());
        String effectiveQType = "AUTO".equals(qType)
                ? learnerInsight.recommendedQuizType()
                : qType;

        List<EvidenceChunk> evidence = retrievalService.search(
                userId,
                session.courseId(),
                req.sessionId(),
                kp.title() + " " + kp.summary(),
                properties.getRagTopK()
        );

        List<QuizExpert.QuestionDraft> drafts = orchestrator.quiz().generateQuestions(
                requestId,
                userId,
                session.courseId(),
                req.sessionId(),
                kp.id(),
                kp.title() + " [" + learnerInsight.diagnosticDirective() + "]",
                count,
                effectiveQType,
                difficulty,
                evidence
        );

        Instant now = Instant.now();
        List<QuizDtos.PublicQuestionDto> publicQuestions = new ArrayList<>(drafts.size());

        for (QuizExpert.QuestionDraft draft : drafts) {
            String qId = UUID.randomUUID().toString();
            AiPersistencePort.StoredQuestionRecord stored = new AiPersistencePort.StoredQuestionRecord(
                    qId,
                    userId,
                    req.sessionId(),
                    kp.id(),
                    draft.type(),
                    draft.stem(),
                    draft.options(),
                    draft.difficulty(),
                    draft.answer(),
                    draft.rubric(),
                    draft.citations(),
                    now
            );
            persistencePort.saveQuestion(stored);

            publicQuestions.add(new QuizDtos.PublicQuestionDto(
                    qId,
                    draft.type(),
                    draft.stem(),
                    draft.options(),
                    draft.difficulty(),
                    kp.id(),
                    draft.citations()
            ));
        }

        return new QuizDtos.GenerateQuestionsResponse(publicQuestions);
    }

    public QuizDtos.SubmitAttemptResponse submitAttempt(
            UUID userId,
            QuizDtos.SubmitAttemptRequest req,
            String requestId
    ) {
        if (req == null) {
            throw AiException.validation("body", "Request body is required");
        }
        if (req.questionId() == null || req.questionId().isBlank()) {
            throw AiException.validation("question_id", "question_id is required");
        }
        if (req.answer() == null || req.answer().isBlank()) {
            throw AiException.validation("answer", "answer is required");
        }

        String helpLevel = (req.helpLevel() == null || req.helpLevel().isBlank())
                ? "L0"
                : req.helpLevel().trim().toUpperCase();
        if (!ALLOWED_HELP_LEVELS.contains(helpLevel)) {
            throw AiException.validation("help_level", "help_level must be one of L0, L1, L2, L3");
        }

        AiPersistencePort.StoredQuestionRecord question = persistencePort.findQuestion(req.questionId())
                .orElseThrow(() -> new AiException(AiErrorCode.NOT_FOUND, "Question not found: " + req.questionId()));
        if (!userId.equals(question.userId())) {
            throw new AiException(AiErrorCode.FORBIDDEN, "Access denied to question: " + req.questionId());
        }

        CourseAccessPort.SessionInfo session = courseAccessPort.requireSessionAccess(userId, question.sessionId());
        orchestrator.checkUserQuota(userId);

        List<EvidenceChunk> evidence = retrievalService.search(
                userId,
                session.courseId(),
                question.sessionId(),
                question.stem(),
                properties.getRagTopK()
        );

        QuizExpert.GradeDraft grade = orchestrator.quiz().gradeAttempt(
                requestId,
                userId,
                session.courseId(),
                question,
                req.answer().trim(),
                helpLevel,
                evidence
        );

        String attemptId = UUID.randomUUID().toString();
        persistencePort.saveAttempt(new AiPersistencePort.StoredAttemptRecord(
                attemptId,
                userId,
                question.id(),
                question.knowledgePointId(),
                req.answer().trim(),
                helpLevel,
                grade.result(),
                grade.score(),
                grade.feedback(),
                grade.errorType(),
                grade.citations(),
                Instant.now()
        ));

        MasteryPort.MasterySnapshot mastery = masteryPort.applyAttempt(
                userId,
                question.knowledgePointId(),
                grade.result(),
                grade.score(),
                helpLevel
        );

        return new QuizDtos.SubmitAttemptResponse(
                attemptId,
                question.id(),
                grade.result(),
                grade.score(),
                grade.feedback(),
                grade.errorType(),
                grade.citations(),
                mastery
        );
    }
}
