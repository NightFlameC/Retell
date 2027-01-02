package com.retell.ai.config;

import com.retell.ai.common.CurrentUserProvider;
import com.retell.ai.common.IdempotencyExecutor;
import com.retell.ai.common.SseStreamHelper;
import com.retell.ai.common.UserRateLimiter;
import com.retell.ai.common.json.AiJsonSchemaValidator;
import com.retell.ai.eval.AiDiagnosticsService;
import com.retell.ai.eval.AiEvaluationRunner;
import com.retell.ai.expert.QaExpert;
import com.retell.ai.expert.QuizExpert;
import com.retell.ai.expert.RecapExpert;
import com.retell.ai.expert.ReviewExpert;
import com.retell.ai.expert.TeachbackExpert;
import com.retell.ai.gateway.DeepSeekLlmGateway;
import com.retell.ai.gateway.LlmGateway;
import com.retell.ai.gateway.MockLlmGateway;
import com.retell.ai.gateway.ResilientLlmGateway;
import com.retell.ai.orchestrator.AiOrchestrator;
import com.retell.ai.orchestrator.LearnerProfileAnalyzer;
import com.retell.ai.orchestrator.StructuredOutputExecutor;
import com.retell.ai.orchestrator.TeachbackStateMachine;
import com.retell.ai.port.AiDistributedStatePort;
import com.retell.ai.port.AiPersistencePort;
import com.retell.ai.port.CourseAccessPort;
import com.retell.ai.port.JdbcAiPersistenceAdapter;
import com.retell.ai.port.MasteryPort;
import com.retell.ai.port.SessionInsightPort;
import com.retell.ai.prompt.PromptLoader;
import com.retell.ai.qa.QaService;
import com.retell.ai.quiz.QuizService;
import com.retell.ai.rag.CitationValidator;
import com.retell.ai.rag.ContextWindowBuilder;
import com.retell.ai.rag.CrossModalEvidenceAligner;
import com.retell.ai.rag.DefaultRetrievalService;
import com.retell.ai.rag.QueryEmbeddingPort;
import com.retell.ai.rag.RetrievalService;
import com.retell.ai.teachback.TeachbackService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 工作包 C（com.retell.ai）统一 Spring 装配入口。
 * 对跨模块端口（CourseAccessPort / MasteryPort / SessionInsightPort / CurrentUserProvider / AiPersistencePort）
 * 全部采用 @ConditionalOnMissingBean，队友 B 只需注册对应实现 Bean 即可无缝接管，无需改动 C 包任何源码。
 */
@Configuration
@EnableConfigurationProperties(AiProperties.class)
public class AiModuleConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public CurrentUserProvider currentUserProvider(AiProperties properties) {
        return new CurrentUserProvider.DefaultCurrentUserProvider(properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public CourseAccessPort courseAccessPort(AiProperties properties) {
        return new CourseAccessPort.InMemoryCourseAccessAdapter(properties.isSeedDemo());
    }

    @Bean
    @ConditionalOnMissingBean
    public MasteryPort masteryPort() {
        return new MasteryPort.InMemoryMasteryAdapter();
    }

    @Bean
    @ConditionalOnMissingBean
    public SessionInsightPort sessionInsightPort() {
        return new SessionInsightPort.NoOpSessionInsightAdapter();
    }

    @Bean
    @ConditionalOnProperty(name = "retell.ai.storage", havingValue = "jdbc")
    public AiPersistencePort jdbcAiPersistencePort(JdbcTemplate jdbcTemplate) {
        return new JdbcAiPersistenceAdapter(jdbcTemplate);
    }

    @Bean
    @ConditionalOnMissingBean
    public AiPersistencePort inMemoryAiPersistencePort(AiProperties properties) {
        return new AiPersistencePort.InMemoryAiPersistenceAdapter(properties.isSeedDemo());
    }

    @Bean
    public PromptLoader promptLoader(AiProperties properties) {
        return new PromptLoader(properties.getPromptVersion());
    }

    @Bean
    public AiJsonSchemaValidator aiJsonSchemaValidator(AiProperties properties) {
        return new AiJsonSchemaValidator(properties.getSchemasDir());
    }

    @Bean
    public CitationValidator citationValidator() {
        return new CitationValidator();
    }

    @Bean
    public ContextWindowBuilder contextWindowBuilder() {
        return new ContextWindowBuilder();
    }

    @Bean
    public CrossModalEvidenceAligner crossModalEvidenceAligner() {
        return new CrossModalEvidenceAligner();
    }

    @Bean
    @ConditionalOnMissingBean
    public AiDistributedStatePort aiDistributedStatePort() {
        return new AiDistributedStatePort.InMemoryDistributedStateAdapter();
    }

    @Bean
    public LearnerProfileAnalyzer learnerProfileAnalyzer(
            AiPersistencePort persistencePort,
            MasteryPort masteryPort
    ) {
        return new LearnerProfileAnalyzer(persistencePort, masteryPort);
    }

    @Bean
    @ConditionalOnMissingBean
    public IdempotencyExecutor idempotencyExecutor() {
        return new IdempotencyExecutor();
    }

    @Bean
    @ConditionalOnMissingBean
    public QueryEmbeddingPort queryEmbeddingPort() {
        return new QueryEmbeddingPort.DisabledQueryEmbeddingAdapter();
    }

    @Bean
    @ConditionalOnMissingBean
    public RetrievalService retrievalService(
            CourseAccessPort courseAccessPort,
            AiPersistencePort persistencePort,
            QueryEmbeddingPort queryEmbeddingPort
    ) {
        return new DefaultRetrievalService(courseAccessPort, persistencePort, queryEmbeddingPort);
    }

    @Bean
    public MockLlmGateway mockLlmGateway(AiProperties properties) {
        return new MockLlmGateway(properties);
    }

    @Bean
    public DeepSeekLlmGateway deepSeekLlmGateway(AiProperties properties) {
        return new DeepSeekLlmGateway(properties);
    }

    @Bean
    @Primary
    @ConditionalOnMissingBean(name = "llmGateway")
    public LlmGateway llmGateway(
            AiProperties properties,
            DeepSeekLlmGateway deepSeekLlmGateway,
            MockLlmGateway mockLlmGateway,
            AiPersistencePort persistencePort
    ) {
        return new ResilientLlmGateway(properties, deepSeekLlmGateway, mockLlmGateway, persistencePort);
    }

    @Bean
    public StructuredOutputExecutor structuredOutputExecutor(
            LlmGateway llmGateway,
            AiJsonSchemaValidator schemaValidator
    ) {
        return new StructuredOutputExecutor(llmGateway, schemaValidator);
    }

    @Bean
    public UserRateLimiter aiUserRateLimiter(AiProperties properties) {
        return new UserRateLimiter(properties.getRateLimitPerMinute(), properties.getRateLimitPerDay());
    }

    @Bean
    public SseStreamHelper sseStreamHelper(AiProperties properties) {
        return new SseStreamHelper(properties.getOnlineTimeoutSeconds(), properties.getSseHeartbeatSeconds());
    }

    @Bean
    public TeachbackStateMachine teachbackStateMachine(AiProperties properties) {
        return new TeachbackStateMachine(properties.getTeachbackMaxTurns());
    }

    @Bean
    public QaExpert qaExpert(
            LlmGateway llmGateway,
            PromptLoader promptLoader,
            CitationValidator citationValidator,
            AiJsonSchemaValidator schemaValidator
    ) {
        return new QaExpert(llmGateway, promptLoader, citationValidator, schemaValidator);
    }

    @Bean
    public TeachbackExpert teachbackExpert(
            LlmGateway llmGateway,
            StructuredOutputExecutor structuredOutputExecutor,
            PromptLoader promptLoader,
            CitationValidator citationValidator,
            AiJsonSchemaValidator schemaValidator
    ) {
        return new TeachbackExpert(
                llmGateway,
                structuredOutputExecutor,
                promptLoader,
                citationValidator,
                schemaValidator
        );
    }

    @Bean
    public QuizExpert quizExpert(
            StructuredOutputExecutor structuredOutputExecutor,
            PromptLoader promptLoader,
            CitationValidator citationValidator
    ) {
        return new QuizExpert(structuredOutputExecutor, promptLoader, citationValidator);
    }

    @Bean
    public RecapExpert recapExpert(
            StructuredOutputExecutor structuredOutputExecutor,
            PromptLoader promptLoader,
            CitationValidator citationValidator,
            SessionInsightPort sessionInsightPort
    ) {
        return new RecapExpert(structuredOutputExecutor, promptLoader, citationValidator, sessionInsightPort);
    }

    @Bean
    public ReviewExpert reviewExpert(
            StructuredOutputExecutor structuredOutputExecutor,
            PromptLoader promptLoader
    ) {
        return new ReviewExpert(structuredOutputExecutor, promptLoader);
    }

    @Bean
    public AiOrchestrator aiOrchestrator(
            UserRateLimiter rateLimiter,
            QaExpert qaExpert,
            TeachbackExpert teachbackExpert,
            QuizExpert quizExpert,
            RecapExpert recapExpert,
            ReviewExpert reviewExpert
    ) {
        return new AiOrchestrator(
                rateLimiter,
                qaExpert,
                teachbackExpert,
                quizExpert,
                recapExpert,
                reviewExpert
        );
    }

    @Bean
    public QaService qaService(
            AiOrchestrator orchestrator,
            CourseAccessPort courseAccessPort,
            RetrievalService retrievalService,
            LlmGateway llmGateway,
            SseStreamHelper sseStreamHelper,
            AiProperties properties
    ) {
        return new QaService(
                orchestrator,
                courseAccessPort,
                retrievalService,
                llmGateway,
                sseStreamHelper,
                properties
        );
    }

    @Bean
    public TeachbackService teachbackService(
            AiOrchestrator orchestrator,
            CourseAccessPort courseAccessPort,
            RetrievalService retrievalService,
            AiPersistencePort persistencePort,
            TeachbackStateMachine stateMachine,
            LlmGateway llmGateway,
            SseStreamHelper sseStreamHelper,
            AiProperties properties
    ) {
        return new TeachbackService(
                orchestrator,
                courseAccessPort,
                retrievalService,
                persistencePort,
                stateMachine,
                llmGateway,
                sseStreamHelper,
                properties
        );
    }

    @Bean
    public QuizService quizService(
            AiOrchestrator orchestrator,
            CourseAccessPort courseAccessPort,
            RetrievalService retrievalService,
            AiPersistencePort persistencePort,
            MasteryPort masteryPort,
            AiProperties properties
    ) {
        return new QuizService(
                orchestrator,
                courseAccessPort,
                retrievalService,
                persistencePort,
                masteryPort,
                properties
        );
    }

    @Bean
    public AiEvaluationRunner aiEvaluationRunner(
            QaService qaService,
            TeachbackService teachbackService,
            QuizService quizService,
            AiPersistencePort persistencePort,
            CitationValidator citationValidator
    ) {
        return new AiEvaluationRunner(
                qaService,
                teachbackService,
                quizService,
                persistencePort,
                citationValidator
        );
    }

    @Bean
    public AiDiagnosticsService aiDiagnosticsService(
            AiPersistencePort persistencePort,
            AiProperties properties,
            LlmGateway llmGateway
    ) {
        return new AiDiagnosticsService(persistencePort, properties, llmGateway);
    }
}
