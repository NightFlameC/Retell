package com.retell.ai;

import com.retell.ai.common.AiErrorCode;
import com.retell.ai.common.AiException;
import com.retell.ai.common.CurrentUserProvider;
import com.retell.ai.common.SseStreamHelper;
import com.retell.ai.common.UserRateLimiter;
import com.retell.ai.common.json.AiJson;
import com.retell.ai.common.json.AiJsonSchemaValidator;
import com.retell.ai.config.AiProperties;
import com.retell.ai.eval.AiEvaluationRunner;
import com.retell.ai.expert.QaExpert;
import com.retell.ai.expert.QuizExpert;
import com.retell.ai.expert.RecapExpert;
import com.retell.ai.expert.ReviewExpert;
import com.retell.ai.expert.TeachbackExpert;
import com.retell.ai.gateway.DeepSeekLlmGateway;
import com.retell.ai.gateway.DelimiterStreamExtractor;
import com.retell.ai.gateway.LlmMessage;
import com.retell.ai.gateway.LlmRequest;
import com.retell.ai.gateway.LlmResult;
import com.retell.ai.gateway.LlmStreamHandler;
import com.retell.ai.gateway.MockLlmGateway;
import com.retell.ai.gateway.ModelClass;
import com.retell.ai.gateway.ResilientLlmGateway;
import com.retell.ai.orchestrator.AiOrchestrator;
import com.retell.ai.orchestrator.StructuredOutputExecutor;
import com.retell.ai.orchestrator.TeachbackStateMachine;
import com.retell.ai.port.AiPersistencePort;
import com.retell.ai.port.CourseAccessPort;
import com.retell.ai.port.MasteryPort;
import com.retell.ai.port.SessionInsightPort;
import com.retell.ai.prompt.PromptLoader;
import com.retell.ai.qa.QaDtos;
import com.retell.ai.qa.QaService;
import com.retell.ai.quiz.QuizDtos;
import com.retell.ai.quiz.QuizService;
import com.retell.ai.rag.CitationValidator;
import com.retell.ai.rag.DefaultRetrievalService;
import com.retell.ai.teachback.TeachbackDtos;
import com.retell.ai.teachback.TeachbackService;
import org.junit.jupiter.api.Test;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工作包 C（com.retell.ai）完整单元测试套件。
 * 覆盖：Schema 校验、Prompt 模板防注入渲染、两段式流式提取、DeepSeek 真实 HTTP/SSE 协议与重试/熔断/降级、
 * QA / 回讲状态机 / 出题评分闭环以及 12 条基准评测样例。
 */
class AiModuleUnitTest {

    @Test
    void shouldPassAllTwelveBenchmarkEvaluationCasesInMockMode() {
        TestContext ctx = createContext("mock", true);
        AiEvaluationRunner.EvalSummaryReport report = ctx.evaluationRunner.runDefaultBenchmark();

        assertEquals(12, report.totalCases());
        assertEquals(12, report.passedCases(), () -> "Failed cases: " + report.cases());
        assertEquals(1.0, report.jsonAndRulePassRate(), 0.001);
        assertEquals(1.0, report.citationValidityRate(), 0.001);
        assertEquals(1.0, report.noEvidenceRefusalRate(), 0.001);
        assertFalse(ctx.persistencePort.listRecentLlmCalls(50).isEmpty());
    }

    @Test
    void delimiterStreamExtractorShouldNeverLeakMetaJsonIntoDeltas() {
        List<String> deltas = new ArrayList<>();
        DelimiterStreamExtractor extractor = new DelimiterStreamExtractor(deltas::add);

        extractor.acceptChunk("你好，先讲讲");
        extractor.acceptChunk("闭区间连续的作用。\n<<<META_");
        extractor.acceptChunk("JSON>>>\n{\"question_type\":\"HINT\",\"help_level\":\"L1\",\"citations\":[],\"is_final\":false}");

        DelimiterStreamExtractor.ExtractedPayload payload = extractor.finish();
        String joinedDeltas = String.join("", deltas);

        assertEquals("你好，先讲讲闭区间连续的作用。", joinedDeltas);
        assertFalse(joinedDeltas.contains("META_JSON"));
        assertFalse(joinedDeltas.contains("{"));
        assertEquals("HINT", payload.metadata().get("question_type"));
        assertEquals("L1", payload.metadata().get("help_level"));
    }

    @Test
    void teachbackLifecycleShouldEnforceOwnershipConflictAndL3Reverification() {
        TestContext ctx = createContext("mock", true);
        UUID owner = CurrentUserProvider.DEMO_USER_ID;
        UUID stranger = UUID.fromString("00000000-0000-0000-0000-000000000099");

        TeachbackDtos.CreateTeachbackResponse created = ctx.teachbackService.createTeachback(
                owner,
                new TeachbackDtos.CreateTeachbackRequest(CourseAccessPort.DEMO_SESSION_ID, "kp-1", 3),
                "req_tb_1"
        );
        assertEquals("ACTIVE", created.status());
        assertEquals("L0", created.firstTurn().helpLevel());

        // 越权用户访问他人回讲必须返回 403 FORBIDDEN
        AiException forbidden = assertThrows(AiException.class, () ->
                ctx.teachbackService.finishTeachback(stranger, created.teachbackId(), "req_tb_forbidden"));
        assertEquals(AiErrorCode.FORBIDDEN, forbidden.getErrorCode());

        // 状态机：L3 完整讲解后的下一轮 AUTO 必须回落到 L0 重新验证
        TeachbackStateMachine sm = new TeachbackStateMachine(8);
        TeachbackStateMachine.TurnDecision afterL3 = sm.planNextTurn("AUTO", "L3", "我还是有点卡住", 2);
        assertEquals("L0", afterL3.targetHelpLevel());

        // 结束回讲后再次提交轮次必须返回 409 CONFLICT
        TeachbackDtos.FinishTeachbackResponse finished =
                ctx.teachbackService.finishTeachback(owner, created.teachbackId(), "req_tb_fin");
        assertEquals("COMPLETED", finished.status());

        AiException conflict = assertThrows(AiException.class, () ->
                ctx.teachbackService.streamTurn(
                        owner,
                        created.teachbackId(),
                        new TeachbackDtos.SubmitTurnRequest("继续回答", "TEXT", "AUTO"),
                        "req_tb_after_finish",
                        null
                ));
        assertEquals(AiErrorCode.CONFLICT, conflict.getErrorCode());
    }

    @Test
    void liveDeepSeekGatewayShouldRetry429StreamSseAndFallbackOnFailure() {
        AtomicInteger callCount = new AtomicInteger(0);
        HttpClient fakeHttpClient = new StubHttpClient((request) -> {
            int n = callCount.incrementAndGet();
            if (n == 1) {
                return new StubResponse<>(429, "{\"error\":{\"message\":\"rate limit\"}}");
            }
            if (n == 2) {
                String jsonResp = """
                        {
                          "choices": [{
                            "message": {
                              "content": "{\\"summary\\":\\"Live总结\\",\\"strengths\\":[\\"推理清晰\\"],\\"gaps\\":[\\"边界条件\\"],\\"next_actions\\":[{\\"type\\":\\"REVIEW\\",\\"knowledge_point_id\\":\\"kp-1\\",\\"text\\":\\"复习端点\\"}]}"
                            },
                            "finish_reason": "stop"
                          }],
                          "usage": {"prompt_tokens": 200, "completion_tokens": 60}
                        }
                        """;
                return new StubResponse<>(200, jsonResp);
            }
            if (n == 3) {
                String sse = """
                        data: {"choices":[{"delta":{"reasoning_content":"内部思考不应流出","content":"先看闭区间"}}]}

                        data: {"choices":[{"delta":{"content":"连续性条件。\\n<<<META_JSON>>>\\n{\\"unsupported\\":false,\\"citations\\":[]}"}}],"usage":{"prompt_tokens":100,"completion_tokens":25}}

                        data: [DONE]

                        """;
                InputStream in = new ByteArrayInputStream(sse.getBytes(StandardCharsets.UTF_8));
                return new StubResponse<>(200, in);
            }
            return new StubResponse<>(401, "{\"error\":{\"message\":\"invalid key\"}}");
        });

        AiProperties props = new AiProperties();
        props.setLlmMode("live");
        props.setDeepseekApiKey("test-key-not-real");
        props.setDeepseekBaseUrl("https://api.deepseek.com");
        props.setRetryInitialBackoffMs(10L);
        props.setMaxRetries(3);
        props.setFallbackToMock(false);

        AiPersistencePort persistence = new AiPersistencePort.InMemoryAiPersistenceAdapter(true);
        DeepSeekLlmGateway live = new DeepSeekLlmGateway(props, fakeHttpClient);
        MockLlmGateway mock = new MockLlmGateway(props);
        ResilientLlmGateway gateway = new ResilientLlmGateway(props, live, mock, persistence);

        // 1) 非流式调用：第 1 次 429，第 2 次 200 重试成功
        LlmResult completeRes = gateway.complete(LlmRequest.builder()
                .expert("teachback")
                .promptVersion("v1")
                .userId(CurrentUserProvider.DEMO_USER_ID)
                .messages(List.of(LlmMessage.user("总结")))
                .jsonMode(true)
                .modelClass(ModelClass.FAST)
                .requestId("req_live_1")
                .build());
        assertFalse(completeRes.mocked());
        assertEquals("Live总结", completeRes.structured().get("summary"));
        assertEquals(2, callCount.get());

        // 2) 流式调用：过滤掉 reasoning_content，准确提取正文与 usage
        StringBuilder streamed = new StringBuilder();
        List<LlmResult> doneHolder = new ArrayList<>();
        gateway.stream(
                LlmRequest.builder()
                        .expert("qa")
                        .promptVersion("v1")
                        .userId(CurrentUserProvider.DEMO_USER_ID)
                        .messages(List.of(LlmMessage.user("提问")))
                        .modelClass(ModelClass.FAST)
                        .requestId("req_live_2")
                        .build(),
                new LlmStreamHandler() {
                    @Override
                    public void onDelta(String textDelta) {
                        streamed.append(textDelta);
                    }

                    @Override
                    public void onComplete(LlmResult result) {
                        doneHolder.add(result);
                    }

                    @Override
                    public void onError(AiException error) {
                        throw error;
                    }
                }
        );
        assertFalse(streamed.toString().contains("内部思考不应流出"));
        assertTrue(streamed.toString().startsWith("先看闭区间连续性条件。"));
        assertEquals(1, doneHolder.size());
        assertEquals(100, doneHolder.get(0).usage().promptTokens());

        // 3) 开启 fallbackToMock=true 时，遇到 401 自动无缝降级至 Mock 并记录 DEGRADED
        props.setFallbackToMock(true);
        LlmResult degradedRes = gateway.complete(LlmRequest.builder()
                .expert("teachback")
                .promptVersion("v1")
                .userId(CurrentUserProvider.DEMO_USER_ID)
                .messages(List.of(LlmMessage.user("首问")))
                .jsonMode(true)
                .metadata(Map.of("mode", "FIRST_TURN"))
                .requestId("req_live_fallback")
                .build());
        assertTrue(degradedRes.mocked());
        List<AiPersistencePort.LlmCallRecord> calls = persistence.listRecentLlmCalls(5);
        assertEquals("DEGRADED", calls.get(calls.size() - 1).status());
    }

    @Test
    void recapAndReviewExpertsShouldProduceSchemaValidOutputs() {
        TestContext ctx = createContext("mock", true);
        UUID userId = CurrentUserProvider.DEMO_USER_ID;

        Map<String, Object> recap = ctx.orchestrator.recap().generateAndSaveRecap(
                "req_recap_1",
                userId,
                CourseAccessPort.DEMO_COURSE_ID,
                CourseAccessPort.DEMO_SESSION_ID,
                "拉格朗日中值定理",
                ctx.persistencePort.findChunksBySession(userId, CourseAccessPort.DEMO_SESSION_ID)
        );
        assertNotNull(recap.get("key_points"));
        assertEquals(List.of(), ctx.schemaValidator.validate("ai-recap.json", recap));
        assertNotNull(ctx.sessionInsightPort.getSavedRecap(CourseAccessPort.DEMO_SESSION_ID));

        Map<String, Object> review = ctx.orchestrator.review().generateReviewPlan(
                "req_review_1",
                userId,
                CourseAccessPort.DEMO_COURSE_ID,
                List.of(Map.of("knowledge_point_id", "kp-1", "state", "SHAKY")),
                List.of(),
                List.of()
        );
        assertNotNull(review.get("items"));

        // 验证空 JSON 字符串与真实 null 在 ai-attempt.json 中的严格区分
        Map<String, Object> badAttempt = AiJson.parseObject("""
                {"result":"INCORRECT","score":0.0,"feedback":"错","error_type":"null","citations":[]}
                """);
        assertFalse(ctx.schemaValidator.validate("ai-attempt.json", badAttempt).isEmpty());

        Map<String, Object> goodUncertainAttempt = AiJson.parseObject("""
                {"result":"UNCERTAIN","score":null,"feedback":"需人工确认","error_type":null,"citations":[]}
                """);
        assertTrue(ctx.schemaValidator.validate("ai-attempt.json", goodUncertainAttempt).isEmpty());
        assertNull(goodUncertainAttempt.get("error_type"));
    }

    private static TestContext createContext(String mode, boolean fallbackToMock) {
        AiProperties props = new AiProperties();
        props.setLlmMode(mode);
        props.setFallbackToMock(fallbackToMock);
        props.setSeedDemo(true);
        props.setRateLimitPerMinute(200);
        props.setRateLimitPerDay(2000);

        CourseAccessPort.InMemoryCourseAccessAdapter courseAccess =
                new CourseAccessPort.InMemoryCourseAccessAdapter(true);
        MasteryPort.InMemoryMasteryAdapter masteryPort = new MasteryPort.InMemoryMasteryAdapter();
        SessionInsightPort.NoOpSessionInsightAdapter sessionInsightPort =
                new SessionInsightPort.NoOpSessionInsightAdapter();
        AiPersistencePort.InMemoryAiPersistenceAdapter persistence =
                new AiPersistencePort.InMemoryAiPersistenceAdapter(true);

        PromptLoader promptLoader = new PromptLoader();
        AiJsonSchemaValidator schemaValidator = new AiJsonSchemaValidator(props.getSchemasDir());
        CitationValidator citationValidator = new CitationValidator();
        DefaultRetrievalService retrievalService = new DefaultRetrievalService(courseAccess, persistence);

        MockLlmGateway mockGateway = new MockLlmGateway(props);
        DeepSeekLlmGateway liveGateway = new DeepSeekLlmGateway(props);
        ResilientLlmGateway llmGateway = new ResilientLlmGateway(props, liveGateway, mockGateway, persistence);
        StructuredOutputExecutor structuredExecutor = new StructuredOutputExecutor(llmGateway, schemaValidator);

        QaExpert qaExpert = new QaExpert(llmGateway, promptLoader, citationValidator, schemaValidator);
        TeachbackExpert teachbackExpert = new TeachbackExpert(
                llmGateway, structuredExecutor, promptLoader, citationValidator, schemaValidator);
        QuizExpert quizExpert = new QuizExpert(structuredExecutor, promptLoader, citationValidator);
        RecapExpert recapExpert = new RecapExpert(
                structuredExecutor, promptLoader, citationValidator, sessionInsightPort);
        ReviewExpert reviewExpert = new ReviewExpert(structuredExecutor, promptLoader);

        AiOrchestrator orchestrator = new AiOrchestrator(
                new UserRateLimiter(props.getRateLimitPerMinute(), props.getRateLimitPerDay()),
                qaExpert,
                teachbackExpert,
                quizExpert,
                recapExpert,
                reviewExpert
        );
        SseStreamHelper sseHelper = new SseStreamHelper(60, 15);
        TeachbackStateMachine stateMachine = new TeachbackStateMachine(8);

        QaService qaService = new QaService(
                orchestrator, courseAccess, retrievalService, llmGateway, sseHelper, props);
        TeachbackService teachbackService = new TeachbackService(
                orchestrator, courseAccess, retrievalService, persistence, stateMachine, llmGateway, sseHelper, props);
        QuizService quizService = new QuizService(
                orchestrator, courseAccess, retrievalService, persistence, masteryPort, props);
        AiEvaluationRunner evalRunner = new AiEvaluationRunner(
                qaService, teachbackService, quizService, persistence, citationValidator);

        return new TestContext(
                persistence,
                sessionInsightPort,
                schemaValidator,
                orchestrator,
                qaService,
                teachbackService,
                quizService,
                evalRunner
        );
    }

    private record TestContext(
            AiPersistencePort.InMemoryAiPersistenceAdapter persistencePort,
            SessionInsightPort.NoOpSessionInsightAdapter sessionInsightPort,
            AiJsonSchemaValidator schemaValidator,
            AiOrchestrator orchestrator,
            QaService qaService,
            TeachbackService teachbackService,
            QuizService quizService,
            AiEvaluationRunner evaluationRunner
    ) {
    }

    @FunctionalInterface
    private interface HttpHandlerFn {
        HttpResponse<?> handle(HttpRequest request) throws IOException;
    }

    private static final class StubHttpClient extends HttpClient {
        private final HttpHandlerFn handlerFn;

        StubHttpClient(HttpHandlerFn handlerFn) {
            this.handlerFn = handlerFn;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> responseBodyHandler)
                throws IOException {
            return (HttpResponse<T>) handlerFn.handle(request);
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(
                HttpRequest request,
                HttpResponse.BodyHandler<T> responseBodyHandler
        ) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(
                HttpRequest request,
                HttpResponse.BodyHandler<T> responseBodyHandler,
                HttpResponse.PushPromiseHandler<T> pushPromiseHandler
        ) {
            throw new UnsupportedOperationException();
        }

        @Override public Optional<CookieHandler> cookieHandler() { return Optional.empty(); }
        @Override public Optional<Duration> connectTimeout() { return Optional.empty(); }
        @Override public Redirect followRedirects() { return Redirect.NEVER; }
        @Override public Optional<ProxySelector> proxy() { return Optional.empty(); }
        @Override public SSLContext sslContext() { return null; }
        @Override public SSLParameters sslParameters() { return null; }
        @Override public Optional<Authenticator> authenticator() { return Optional.empty(); }
        @Override public Version version() { return Version.HTTP_1_1; }
        @Override public Optional<Executor> executor() { return Optional.empty(); }
    }

    private record StubResponse<T>(int statusCode, T body) implements HttpResponse<T> {
        @Override public HttpRequest request() { return null; }
        @Override public Optional<HttpResponse<T>> previousResponse() { return Optional.empty(); }
        @Override public HttpHeaders headers() { return HttpHeaders.of(Map.of(), (k, v) -> true); }
        @Override public Optional<SSLSession> sslSession() { return Optional.empty(); }
        @Override public URI uri() { return URI.create("https://api.deepseek.com/chat/completions"); }
        @Override public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
    }
}
