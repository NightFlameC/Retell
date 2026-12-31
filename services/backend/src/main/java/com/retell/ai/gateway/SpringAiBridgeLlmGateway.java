package com.retell.ai.gateway;

import com.retell.ai.common.AiErrorCode;
import com.retell.ai.common.AiException;
import com.retell.ai.common.LlmUsage;
import com.retell.ai.common.json.AiJson;
import com.retell.ai.config.AiProperties;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Spring AI 2.1.1 原生 ChatModel 零强耦合反射桥接器（《回讲_技术实现文档_v1.0.md》7.2 节）：
 * - 当队友 B 在 pom.xml 引入 spring-ai-starter-model-deepseek:2.1.1 且配置 retell.ai.provider=spring-ai 时，
 *   可通过本桥接器直接委托 Spring AI 的 ChatModel 执行同步 call(Prompt) 与响应式 stream(Prompt)；
 * - 当未引入 Spring AI starter 或使用默认 deepseek-http 时，零编译期类依赖冲突，自动回退至 DeepSeekLlmGateway。
 */
public class SpringAiBridgeLlmGateway implements LlmGateway {

    private final Object springAiChatModel;
    private final AiProperties properties;
    private final DeepSeekLlmGateway httpFallback;

    public SpringAiBridgeLlmGateway(
            Object springAiChatModel,
            AiProperties properties,
            DeepSeekLlmGateway httpFallback
    ) {
        this.springAiChatModel = springAiChatModel;
        this.properties = properties;
        this.httpFallback = httpFallback;
    }

    @Override
    public String resolveModel(ModelClass modelClass) {
        return modelClass == ModelClass.DEEPSEEK_PRO
                ? properties.getModelPro()
                : properties.getModelFast();
    }

    @Override
    public LlmResult complete(LlmRequest request) {
        if (springAiChatModel == null) {
            return httpFallback.complete(request);
        }
        long start = System.nanoTime();
        try {
            Object prompt = buildSpringAiPrompt(request.messages());
            Method callMethod = findPromptMethod(springAiChatModel.getClass(), "call");
            Object chatResponse = callMethod.invoke(springAiChatModel, prompt);

            String content = extractTextFromChatResponse(chatResponse);
            LlmUsage usage = extractUsageFromChatResponse(chatResponse);
            Map<String, Object> structured = request.jsonMode() ? AiJson.parseObject(content) : null;
            long latencyMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);

            return new LlmResult(
                    content,
                    structured,
                    List.of(),
                    usage,
                    resolveModel(request.modelClass()),
                    latencyMs,
                    "stop",
                    request.requestId(),
                    false
            );
        } catch (IllegalArgumentException parseEx) {
            throw new AiException(AiErrorCode.LLM_INVALID_OUTPUT, "Invalid JSON from Spring AI ChatModel", parseEx);
        } catch (Exception ex) {
            throw new AiException(AiErrorCode.LLM_UNAVAILABLE, "Spring AI ChatModel invocation failed", ex);
        }
    }

    @Override
    public void stream(LlmRequest request, LlmStreamHandler handler) {
        if (springAiChatModel == null) {
            httpFallback.stream(request, handler);
            return;
        }
        long start = System.nanoTime();
        try {
            Object prompt = buildSpringAiPrompt(request.messages());
            Method streamMethod = findPromptMethod(springAiChatModel.getClass(), "stream");
            Object fluxObj = streamMethod.invoke(springAiChatModel, prompt);

            // 兼容 Reactor Flux.toIterable() 逐块消费，客户端断连时立即终止迭代释放连接
            Method toIterable = fluxObj.getClass().getMethod("toIterable");
            Iterable<?> chunks = (Iterable<?>) toIterable.invoke(fluxObj);

            StringBuilder fullText = new StringBuilder();
            LlmUsage lastUsage = LlmUsage.zero();

            for (Object chatResp : chunks) {
                if (handler.isCancelled()) {
                    return;
                }
                String delta = extractTextFromChatResponse(chatResp);
                if (delta != null && !delta.isEmpty()) {
                    fullText.append(delta);
                    handler.onDelta(delta);
                }
                LlmUsage u = extractUsageFromChatResponse(chatResp);
                if (u.promptTokens() > 0 || u.completionTokens() > 0) {
                    lastUsage = u;
                }
            }

            if (!handler.isCancelled()) {
                long latencyMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
                handler.onComplete(new LlmResult(
                        fullText.toString(),
                        null,
                        List.of(),
                        lastUsage,
                        resolveModel(request.modelClass()),
                        latencyMs,
                        "stop",
                        request.requestId(),
                        false
                ));
            }
        } catch (Exception ex) {
            handler.onError(new AiException(AiErrorCode.LLM_UNAVAILABLE, "Spring AI stream failed", ex));
        }
    }

    private Object buildSpringAiPrompt(List<LlmMessage> messages) throws ReflectiveOperationException {
        Class<?> sysClass = Class.forName("org.springframework.ai.chat.messages.SystemMessage");
        Class<?> userClass = Class.forName("org.springframework.ai.chat.messages.UserMessage");
        Class<?> asstClass = Class.forName("org.springframework.ai.chat.messages.AssistantMessage");
        Class<?> promptClass = Class.forName("org.springframework.ai.chat.prompt.Prompt");

        Constructor<?> sysCtor = sysClass.getConstructor(String.class);
        Constructor<?> userCtor = userClass.getConstructor(String.class);
        Constructor<?> asstCtor = asstClass.getConstructor(String.class);

        List<Object> springMessages = new ArrayList<>(messages.size());
        for (LlmMessage msg : messages) {
            Object sm = switch (msg.role()) {
                case "system" -> sysCtor.newInstance(msg.content());
                case "assistant" -> asstCtor.newInstance(msg.content());
                default -> userCtor.newInstance(msg.content());
            };
            springMessages.add(sm);
        }
        return promptClass.getConstructor(List.class).newInstance(springMessages);
    }

    private Method findPromptMethod(Class<?> modelClass, String methodName) throws NoSuchMethodException {
        Class<?> promptClass;
        try {
            promptClass = Class.forName("org.springframework.ai.chat.prompt.Prompt");
        } catch (ClassNotFoundException e) {
            throw new NoSuchMethodException("Spring AI Prompt class not on classpath");
        }
        return modelClass.getMethod(methodName, promptClass);
    }

    private String extractTextFromChatResponse(Object chatResponse) {
        if (chatResponse == null) {
            return "";
        }
        try {
            Object generation = chatResponse.getClass().getMethod("getResult").invoke(chatResponse);
            if (generation == null) {
                return "";
            }
            Object outputMsg = generation.getClass().getMethod("getOutput").invoke(generation);
            if (outputMsg == null) {
                return "";
            }
            // Spring AI 2.x AssistantMessage.getText()（兼容旧版 getContent()）
            try {
                Object text = outputMsg.getClass().getMethod("getText").invoke(outputMsg);
                return text != null ? String.valueOf(text) : "";
            } catch (NoSuchMethodException fallback) {
                Object text = outputMsg.getClass().getMethod("getContent").invoke(outputMsg);
                return text != null ? String.valueOf(text) : "";
            }
        } catch (ReflectiveOperationException e) {
            return "";
        }
    }

    private LlmUsage extractUsageFromChatResponse(Object chatResponse) {
        if (chatResponse == null) {
            return LlmUsage.zero();
        }
        try {
            Object metadata = chatResponse.getClass().getMethod("getMetadata").invoke(chatResponse);
            if (metadata == null) {
                return LlmUsage.zero();
            }
            Object usage = metadata.getClass().getMethod("getUsage").invoke(metadata);
            if (usage == null) {
                return LlmUsage.zero();
            }
            Object prompt = usage.getClass().getMethod("getPromptTokens").invoke(usage);
            int p = prompt instanceof Number n ? n.intValue() : 0;
            int c = 0;
            for (String mName : new String[]{"getCompletionTokens", "getGenerationTokens"}) {
                try {
                    Object comp = usage.getClass().getMethod(mName).invoke(usage);
                    if (comp instanceof Number n) {
                        c = n.intValue();
                        break;
                    }
                } catch (NoSuchMethodException ignored) {
                    // try fallback getter
                }
            }
            return new LlmUsage(p, c);
        } catch (ReflectiveOperationException e) {
            return LlmUsage.zero();
        }
    }

    @SuppressWarnings("unused")
    private static void noop(Consumer<String> c) {
    }
}
