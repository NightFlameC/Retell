package com.retell.ai;

import com.retell.ai.common.AiExceptionHandler;
import com.retell.ai.common.CurrentUserProvider;
import com.retell.ai.common.IdempotencyExecutor;
import com.retell.ai.config.AiModuleConfiguration;
import com.retell.ai.config.AiProperties;
import com.retell.ai.gateway.DeepSeekLlmGateway;
import com.retell.ai.gateway.LlmGateway;
import com.retell.ai.gateway.MockLlmGateway;
import com.retell.ai.orchestrator.AiOrchestrator;
import com.retell.ai.port.AiPersistencePort;
import com.retell.ai.port.CourseAccessPort;
import com.retell.ai.port.MasteryPort;
import com.retell.ai.port.SessionInsightPort;
import com.retell.ai.qa.QaController;
import com.retell.ai.qa.QaService;
import com.retell.ai.quiz.QuizController;
import com.retell.ai.quiz.QuizService;
import com.retell.ai.rag.RetrievalService;
import com.retell.ai.teachback.TeachbackController;
import com.retell.ai.teachback.TeachbackService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 独立于全局 Security/DataSource 的 Controller 层 HTTP & SSE 契约集成测试（基于 MockMvc standaloneSetup）。
 * 确保所有 /api/v1/ai/** 接口在真实 Spring MVC + Jackson 序列化下的 snake_case 字段、SSE 事件流与错误信封 100% 合规。
 */
class AiControllersMockMvcTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        AiModuleConfiguration cfg = new AiModuleConfiguration();
        AiProperties props = new AiProperties();
        props.setLlmMode("mock");
        props.setAllowAnonymousDemo(true);
        props.setSeedDemo(true);

        CurrentUserProvider userProvider = cfg.currentUserProvider(props);
        CourseAccessPort courseAccess = cfg.courseAccessPort(props);
        MasteryPort masteryPort = cfg.masteryPort();
        SessionInsightPort insightPort = cfg.sessionInsightPort();
        AiPersistencePort persistencePort = cfg.inMemoryAiPersistencePort(props);
        IdempotencyExecutor idempotency = cfg.idempotencyExecutor();

        var promptLoader = cfg.promptLoader(props);
        var schemaValidator = cfg.aiJsonSchemaValidator(props);
        var citationValidator = cfg.citationValidator();
        RetrievalService retrievalService = cfg.retrievalService(
                courseAccess, persistencePort, cfg.queryEmbeddingPort());

        MockLlmGateway mockGw = cfg.mockLlmGateway(props);
        DeepSeekLlmGateway liveGw = cfg.deepSeekLlmGateway(props);
        LlmGateway gateway = cfg.llmGateway(props, liveGw, mockGw, persistencePort);
        var structExec = cfg.structuredOutputExecutor(gateway, schemaValidator);
        var sseHelper = cfg.sseStreamHelper(props);
        var stateMachine = cfg.teachbackStateMachine(props);

        AiOrchestrator orchestrator = cfg.aiOrchestrator(
                cfg.aiUserRateLimiter(props),
                cfg.qaExpert(gateway, promptLoader, citationValidator, schemaValidator),
                cfg.teachbackExpert(gateway, structExec, promptLoader, citationValidator, schemaValidator),
                cfg.quizExpert(structExec, promptLoader, citationValidator),
                cfg.recapExpert(structExec, promptLoader, citationValidator, insightPort),
                cfg.reviewExpert(structExec, promptLoader)
        );

        QaService qaService = cfg.qaService(orchestrator, courseAccess, retrievalService, gateway, sseHelper, props);
        TeachbackService tbService = cfg.teachbackService(
                orchestrator, courseAccess, retrievalService, persistencePort, stateMachine, gateway, sseHelper, props);
        QuizService quizService = cfg.quizService(
                orchestrator, courseAccess, retrievalService, persistencePort, masteryPort, props);

        this.mockMvc = MockMvcBuilders.standaloneSetup(
                        new QaController(qaService, userProvider),
                        new TeachbackController(tbService, userProvider, idempotency),
                        new QuizController(quizService, userProvider, idempotency)
                )
                .setControllerAdvice(new AiExceptionHandler())
                .addPlaceholderValue("retell.api.prefix", "/api/v1")
                .build();
    }

    @Test
    void allSixP0EndpointsAndSseWireFormatShouldMatchInterfaceSpec() throws Exception {
        // 1. POST /api/v1/ai/qa (SSE 流式 + snake_case 校验)
        MvcResult qaAsync = mockMvc.perform(post("/api/v1/ai/qa")
                        .header("X-Request-Id", "req_mvc_qa")
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .content("{\"session_id\":\"uuid-session\",\"question\":\"老师为什么说PPT少了个负号？\",\"knowledge_point_id\":\"kp-2\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        String qaSse = mockMvc.perform(asyncDispatch(qaAsync))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertTrue(qaSse.contains("event:meta"));
        assertTrue(qaSse.contains("event:delta"));
        assertTrue(qaSse.contains("event:done"));
        assertTrue(qaSse.contains("\"message_id\":"));
        assertTrue(qaSse.contains("\"asset_id\":"));
        assertTrue(qaSse.contains("\"prompt_tokens\":"));
        assertFalse(qaSse.contains("\"assetId\":")); // 严禁混入 camelCase

        // 2. POST /api/v1/ai/qa?stream=false 同步 JSON 降级模式
        mockMvc.perform(post("/api/v1/ai/qa?stream=false")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"session_id\":\"uuid-session\",\"question\":\"红烧肉怎么做？\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unsupported").value(true))
                .andExpect(jsonPath("$.data.citations").isEmpty())
                .andExpect(jsonPath("$.request_id").isNotEmpty());

        // 3. POST /api/v1/ai/teachback + Idempotency-Key 幂等与冲突拦截
        String createPayload = "{\"session_id\":\"uuid-session\",\"knowledge_point_id\":\"kp-1\",\"self_rating\":5}";
        String tbCreateBody = mockMvc.perform(post("/api/v1/ai/teachback")
                        .header("Idempotency-Key", "idem-mvc-tb-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.first_turn.question_type").value("EXPLAIN"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        String tbId = tbCreateBody.split("\"teachback_id\":\"")[1].split("\"")[0];

        mockMvc.perform(post("/api/v1/ai/teachback")
                        .header("Idempotency-Key", "idem-mvc-tb-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"session_id\":\"uuid-session\",\"knowledge_point_id\":\"kp-2\",\"self_rating\":1}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONFLICT"));

        // 4. POST /api/v1/ai/teachback/{id}/turns (SSE snake_case 核验)
        MvcResult turnAsync = mockMvc.perform(post("/api/v1/ai/teachback/" + tbId + "/turns")
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .content("{\"content\":\"闭区间连续才能保证辅助函数取到极值\",\"input_mode\":\"TEXT\",\"help_level\":\"AUTO\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        String turnSse = mockMvc.perform(asyncDispatch(turnAsync))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertTrue(turnSse.contains("\"user_turn_id\":"));
        assertTrue(turnSse.contains("\"assistant_turn_id\":"));
        assertTrue(turnSse.contains("\"question_type\":"));
        assertTrue(turnSse.contains("\"help_level\":"));
        assertTrue(turnSse.contains("\"is_final\":"));

        // 5. POST /api/v1/ai/teachback/{id}/finish
        mockMvc.perform(post("/api/v1/ai/teachback/" + tbId + "/finish")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED"))
                .andExpect(jsonPath("$.data.next_actions[0].knowledge_point_id").value("kp-1"));

        // 6. POST /api/v1/ai/questions/generate + POST /api/v1/ai/attempts
        String genBody = mockMvc.perform(post("/api/v1/ai/questions/generate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"session_id\":\"uuid-session\",\"knowledge_point_id\":\"kp-1\",\"count\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.questions[0].knowledge_point_id").value("kp-1"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertFalse(genBody.contains("\"answer\""));
        assertFalse(genBody.contains("\"rubric\""));

        String qId = genBody.split("\"id\":\"")[1].split("\"")[0];
        mockMvc.perform(post("/api/v1/ai/attempts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question_id\":\"" + qId + "\",\"answer\":\"闭区间连续且开区间可导，ξ=1\",\"help_level\":\"L0\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.attempt_id").isNotEmpty())
                .andExpect(jsonPath("$.data.result").value("CORRECT"))
                .andExpect(jsonPath("$.data.mastery.state").value("MASTERED"));
    }

    @Test
    void shouldReturnStandard400And404ErrorEnvelopesOnInvalidRequests() throws Exception {
        // 缺少 question_id 必须返回 400 VALIDATION_ERROR + details.field
        mockMvc.perform(post("/api/v1/ai/attempts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answer\":\"缺少题目ID\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.details.field").value("question_id"))
                .andExpect(jsonPath("$.request_id").isNotEmpty());

        // 不存在的课堂 ID 必须返回 404 NOT_FOUND
        mockMvc.perform(post("/api/v1/ai/teachback")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"session_id\":\"non-existent-session\",\"knowledge_point_id\":\"kp-1\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));

        // 非法 JSON 请求体必须返回 400 VALIDATION_ERROR，不泄漏内部堆栈
        mockMvc.perform(post("/api/v1/ai/questions/generate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{broken_json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"));
    }

    @Test
    void shouldRejectUnauthenticatedCallsWith401WhenAnonymousDemoDisabled() throws Exception {
        AiModuleConfiguration cfg = new AiModuleConfiguration();
        AiProperties strictProps = new AiProperties();
        strictProps.setAllowAnonymousDemo(false);
        CurrentUserProvider strictUserProvider = cfg.currentUserProvider(strictProps);

        MockMvc strictMvc = MockMvcBuilders.standaloneSetup(
                        new QaController(null, strictUserProvider)
                )
                .setControllerAdvice(new AiExceptionHandler())
                .addPlaceholderValue("retell.api.prefix", "/api/v1")
                .build();

        strictMvc.perform(post("/api/v1/ai/qa")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"session_id\":\"uuid-session\",\"question\":\"hi\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_TOKEN_EXPIRED"));
    }
}
