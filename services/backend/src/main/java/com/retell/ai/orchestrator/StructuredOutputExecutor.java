package com.retell.ai.orchestrator;

import com.retell.ai.common.AiErrorCode;
import com.retell.ai.common.AiException;
import com.retell.ai.common.json.AiJson;
import com.retell.ai.common.json.AiJsonSchemaValidator;
import com.retell.ai.gateway.LlmGateway;
import com.retell.ai.gateway.LlmMessage;
import com.retell.ai.gateway.LlmRequest;
import com.retell.ai.gateway.LlmResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 结构化 JSON 输出调用与 Schema 校验执行器（《回讲_技术实现文档_v1.0.md》7.4 节）：
 * 剥离可能的代码块围栏 -> JSON 解析 -> JSON Schema 校验；
 * 若解析失败或违反 Schema，携带具体校验错误最多自动修复重试 1 次，仍不合法则抛出 LLM_INVALID_OUTPUT（HTTP 502）。
 */
public class StructuredOutputExecutor {

    private final LlmGateway llmGateway;
    private final AiJsonSchemaValidator schemaValidator;

    public StructuredOutputExecutor(LlmGateway llmGateway, AiJsonSchemaValidator schemaValidator) {
        this.llmGateway = llmGateway;
        this.schemaValidator = schemaValidator;
    }

    public ValidatedLlmOutput executeAndValidate(LlmRequest baseRequest, String schemaFileName) {
        AiException firstFailure = null;
        LlmRequest currentReq = ensureJsonMode(baseRequest, schemaFileName);

        for (int attempt = 1; attempt <= 2; attempt++) {
            LlmResult rawResult = llmGateway.complete(currentReq);
            String rawContent = rawResult.content();
            if (rawContent == null || rawContent.isBlank()) {
                firstFailure = new AiException(AiErrorCode.LLM_INVALID_OUTPUT, "Empty JSON output from model");
                currentReq = appendRepairInstruction(baseRequest, schemaFileName, "Output was empty.");
                continue;
            }

            Map<String, Object> parsed;
            try {
                parsed = rawResult.structured() != null ? rawResult.structured() : AiJson.parseObject(rawContent);
            } catch (IllegalArgumentException parseEx) {
                firstFailure = new AiException(
                        AiErrorCode.LLM_INVALID_OUTPUT,
                        "Model output is not valid JSON: " + parseEx.getMessage(),
                        parseEx
                );
                currentReq = appendRepairInstruction(baseRequest, schemaFileName, parseEx.getMessage());
                continue;
            }

            if (schemaFileName != null && !schemaFileName.isBlank()) {
                List<String> errors = schemaValidator.validate(schemaFileName, parsed);
                if (!errors.isEmpty()) {
                    firstFailure = new AiException(
                            AiErrorCode.LLM_INVALID_OUTPUT,
                            "Model JSON failed schema validation (" + schemaFileName + "): " + errors
                    );
                    currentReq = appendRepairInstruction(baseRequest, schemaFileName, String.join("; ", errors));
                    continue;
                }
            }

            return new ValidatedLlmOutput(parsed, rawResult);
        }

        throw firstFailure != null
                ? firstFailure
                : new AiException(AiErrorCode.LLM_INVALID_OUTPUT, "Invalid structured output from model");
    }

    private LlmRequest ensureJsonMode(LlmRequest req, String schemaFileName) {
        if (req.jsonMode()) {
            return req;
        }
        return LlmRequest.builder()
                .expert(req.expert())
                .promptVersion(req.promptVersion())
                .userId(req.userId())
                .courseId(req.courseId())
                .sessionId(req.sessionId())
                .messages(req.messages())
                .evidence(req.evidence())
                .responseSchema(schemaFileName)
                .jsonMode(true)
                .modelClass(req.modelClass())
                .reasoningEffort(req.reasoningEffort())
                .temperature(req.temperature())
                .maxTokens(req.maxTokens())
                .requestId(req.requestId())
                .metadata(req.metadata())
                .build();
    }

    private LlmRequest appendRepairInstruction(LlmRequest req, String schemaFileName, String errorDetail) {
        List<LlmMessage> msgs = new ArrayList<>(req.messages());
        msgs.add(LlmMessage.user(
                "Your previous output failed JSON Schema validation (" + schemaFileName + "): "
                        + errorDetail
                        + ". Please return ONLY one valid JSON object matching all required fields and enum constraints."
        ));
        return LlmRequest.builder()
                .expert(req.expert())
                .promptVersion(req.promptVersion())
                .userId(req.userId())
                .courseId(req.courseId())
                .sessionId(req.sessionId())
                .messages(msgs)
                .evidence(req.evidence())
                .responseSchema(schemaFileName)
                .jsonMode(true)
                .modelClass(req.modelClass())
                .reasoningEffort(req.reasoningEffort())
                .temperature(0.1)
                .maxTokens(req.maxTokens())
                .requestId(req.requestId())
                .metadata(req.metadata())
                .build();
    }

    public record ValidatedLlmOutput(
            Map<String, Object> data,
            LlmResult rawResult
    ) {
    }
}
