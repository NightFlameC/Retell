package com.retell.ai.gateway;

import com.retell.ai.common.Citation;
import com.retell.ai.common.LlmUsage;
import com.retell.ai.common.json.AiJson;
import com.retell.ai.config.AiProperties;
import com.retell.ai.rag.EvidenceChunk;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 确定性 Mock 模型网关（LLM_MODE=mock 或 live 故障自动降级时使用）。
 * 优先读取 packages/contracts/fixtures/mock_llm_responses.json（若 D 已放置），
 * 否则使用与接口规范示例完全对齐的内置确定性响应，确保单测与离线演示零外部依赖。
 */
public class MockLlmGateway implements LlmGateway {

    private final AiProperties properties;
    private final Map<String, Object> externalFixtures;

    public MockLlmGateway(AiProperties properties) {
        this.properties = properties;
        this.externalFixtures = tryLoadFixtures(properties.getMockFixturesPath());
    }

    @Override
    public String resolveModel(ModelClass modelClass) {
        return modelClass == ModelClass.DEEPSEEK_PRO
                ? properties.getModelPro()
                : properties.getModelFast();
    }

    @Override
    public LlmResult complete(LlmRequest request) {
        long start = System.nanoTime();
        String output = buildMockOutput(request, false);
        Map<String, Object> structured = null;
        if (request.jsonMode()) {
            structured = AiJson.parseObject(output);
        }
        long latencyMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
        return new LlmResult(
                output,
                structured,
                List.of(),
                new LlmUsage(320, 128),
                resolveModel(request.modelClass()),
                latencyMs,
                "stop",
                request.requestId(),
                true
        );
    }

    @Override
    public void stream(LlmRequest request, LlmStreamHandler handler) {
        long start = System.nanoTime();
        String fullOutput = buildMockOutput(request, true);
        int chunkSize = 14;
        for (int i = 0; i < fullOutput.length(); i += chunkSize) {
            if (handler.isCancelled()) {
                return;
            }
            int end = Math.min(fullOutput.length(), i + chunkSize);
            handler.onDelta(fullOutput.substring(i, end));
        }
        long latencyMs = Math.max(1L, (System.nanoTime() - start) / 1_000_000L);
        handler.onComplete(new LlmResult(
                fullOutput,
                null,
                List.of(),
                new LlmUsage(410, 150),
                resolveModel(request.modelClass()),
                latencyMs,
                "stop",
                request.requestId(),
                true
        ));
    }

    @SuppressWarnings("unchecked")
    private String buildMockOutput(LlmRequest request, boolean streaming) {
        String expert = request.expert() == null ? "qa" : request.expert().toLowerCase();
        String mode = request.metadata().getOrDefault("mode", "").toUpperCase();
        List<Map<String, Object>> validCitations = buildCitationMapsFromEvidence(request.evidence(), 1);

        if (externalFixtures != null && externalFixtures.containsKey(expert)) {
            Object custom = externalFixtures.get(expert);
            if (custom instanceof String s && !s.isBlank()) {
                return s;
            }
        }

        return switch (expert) {
            case "qa" -> buildQaMock(request, validCitations);
            case "teachback" -> buildTeachbackMock(request, mode, validCitations, streaming);
            case "quiz" -> buildQuizMock(request, mode, validCitations);
            case "recap" -> buildRecapMock(request, validCitations);
            case "review" -> buildReviewMock(request);
            default -> "{\"content\":\"Mock response\"}";
        };
    }

    private String buildQaMock(LlmRequest request, List<Map<String, Object>> citations) {
        if (request.evidence().isEmpty()) {
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("unsupported", true);
            meta.put("citations", List.of());
            return "这节课的材料里没有找到依据。\n"
                    + DelimiterStreamExtractor.DELIMITER + "\n"
                    + AiJson.stringify(meta);
        }

        String text = "根据课堂录音与讲义记录，老师在推导辅助函数 φ(x) 时专门指出 PPT 第 8 页漏写了一个负号："
                + "只有写成减号才能保证端点 φ(a)=φ(b)=0，进而满足罗尔定理的前提条件。";
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("unsupported", false);
        meta.put("citations", citations);
        return text + "\n" + DelimiterStreamExtractor.DELIMITER + "\n" + AiJson.stringify(meta);
    }

    private String buildTeachbackMock(
            LlmRequest request,
            String mode,
            List<Map<String, Object>> citations,
            boolean streaming
    ) {
        String kpId = request.metadata().getOrDefault("knowledge_point_id", "kp-1");
        String kpTitle = request.metadata().getOrDefault("knowledge_point_title", "拉格朗日中值定理");
        String helpLevel = request.metadata().getOrDefault("target_help_level", "L0");
        boolean forceFinal = "true".equalsIgnoreCase(request.metadata().getOrDefault("force_final", "false"));

        if ("FIRST_TURN".equals(mode)) {
            Map<String, Object> obj = new LinkedHashMap<>();
            obj.put("content", "我想听你先用自己的话讲讲，「" + kpTitle + "」为什么必须同时满足“闭区间连续”和“开区间可导”这两个条件？");
            obj.put("question_type", "EXPLAIN");
            obj.put("help_level", "L0");
            obj.put("citations", List.of());
            obj.put("is_final", false);
            return AiJson.stringify(obj);
        }

        if ("SUMMARY".equals(mode)) {
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("summary", "你能清晰讲出定理核心结论与几何直觉，但在闭区间端点连续性与可导蕴含关系上还可以更严谨。");
            summary.put("strengths", List.of("能准确表述割线与切线平行的几何意义", "能主动结合反例思考前提条件"));
            summary.put("gaps", List.of("闭区间端点连续性对极值存在性的作用需进一步巩固"));
            Map<String, Object> action = new LinkedHashMap<>();
            action.put("type", "REVIEW");
            action.put("knowledge_point_id", kpId);
            action.put("text", "结合课堂反例复习“闭区间连续与开区间可导”的边界条件");
            summary.put("next_actions", List.of(action));
            return AiJson.stringify(summary);
        }

        // TURN 模式
        String replyText = switch (helpLevel) {
            case "L1" -> "你的思路方向对了！不过再想一想：如果函数只在开区间 (a,b) 连续，而在端点 x=a 处发生跳跃间断，割线斜率和切线斜率会出现什么情况？";
            case "L2" -> "关键一步在于：证明时我们要在闭区间 [a,b] 上对辅助函数 φ(x) 用极值定理（最值定理），如果端点不连续就无法保证极值在内部取到。结合这个线索，你能把最后一步串起来吗？";
            case "L3" -> "完整来看：闭区间 [a,b] 连续是为了保证辅助函数在 [a,b] 上必有最大值与最小值；开区间 (a,b) 可导是为了在内部极值点处用费马引理得到导数为零。现在请你用自己的话复述一下：为什么开区间端点本身不需要可导？";
            default -> "你说到了连续性的作用，那如果把“开区间 (a,b) 可导”减弱成“只有个别点不可导（比如带有尖点）”，结论还一定成立吗？能举个例子吗？";
        };
        String questionType = switch (helpLevel) {
            case "L1", "L2" -> "HINT";
            case "L3" -> "EXPLAIN";
            default -> "BOUNDARY";
        };

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("question_type", questionType);
        meta.put("help_level", helpLevel);
        meta.put("citations", citations);
        meta.put("is_final", forceFinal);

        if (streaming) {
            return replyText + "\n" + DelimiterStreamExtractor.DELIMITER + "\n" + AiJson.stringify(meta);
        }
        meta.put("content", replyText);
        return AiJson.stringify(meta);
    }

    private String buildQuizMock(LlmRequest request, String mode, List<Map<String, Object>> citations) {
        String kpId = request.metadata().getOrDefault("knowledge_point_id", "kp-1");
        if ("GRADE".equals(mode)) {
            String studentAnswer = request.metadata().getOrDefault("student_answer", "");
            boolean mentionsContinuous = studentAnswer.contains("连续");
            boolean mentionsDifferentiable = studentAnswer.contains("可导");

            Map<String, Object> grade = new LinkedHashMap<>();
            if (mentionsContinuous && mentionsDifferentiable) {
                grade.put("result", "CORRECT");
                grade.put("score", 1.0);
                grade.put("feedback", "推导完整准确：既检验了闭区间连续与开区间可导两个前提条件，也正确求解出了中值点。");
                grade.put("error_type", null);
            } else if (mentionsContinuous || mentionsDifferentiable || studentAnswer.length() >= 8) {
                grade.put("result", "PARTIAL");
                grade.put("score", 0.7);
                grade.put("feedback", "结论方向正确，但步骤中未完整验证“闭区间连续、开区间可导”两项定理前提条件。");
                grade.put("error_type", "PROCEDURE");
            } else {
                grade.put("result", "INCORRECT");
                grade.put("score", 0.2);
                grade.put("feedback", "作答未能体现拉格朗日中值定理的条件检验与导数方程建立，请先回顾课堂公式。");
                grade.put("error_type", "CONCEPT");
            }
            grade.put("citations", citations);
            return AiJson.stringify(grade);
        }

        // GENERATE 模式
        int count = Integer.parseInt(request.metadata().getOrDefault("count", "1"));
        String reqType = request.metadata().getOrDefault("question_type", "AUTO");
        String resolvedType = "TRANSFER".equalsIgnoreCase(reqType) ? "TRANSFER" : "ISOMORPHIC";
        String difficulty = request.metadata().getOrDefault("difficulty", "MEDIUM");

        List<Map<String, Object>> questions = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            Map<String, Object> q = new LinkedHashMap<>();
            q.put("type", i == 2 ? "TRANSFER" : resolvedType);
            q.put("stem", i == 1
                    ? "已知函数 f(x) = x^2 + 2x 在闭区间 [0, 2] 上满足拉格朗日中值定理条件，求开区间 (0, 2) 内满足定理结论的 ξ 值，并写出前提验证步骤。"
                    : "利用拉格朗日中值定理证明：当 x > 0 时，ln(1 + x) < x，并指出所用区间的连续性与可导性条件。");
            q.put("options", List.of());
            q.put("difficulty", difficulty);
            q.put("knowledge_point_id", kpId);
            q.put("answer", i == 1
                    ? "f(x) 在 [0,2] 连续、在 (0,2) 可导；由 f'(ξ) = 2ξ + 2 = (f(2)-f(0))/(2-0) = 4，解得 ξ = 1 ∈ (0,2)。"
                    : "设 f(t)=ln(1+t) 在 [0,x] 连续、(0,x) 可导，存在 ξ∈(0,x) 使 ln(1+x)-ln(1)=x/(1+ξ) < x。");
            q.put("rubric", List.of(
                    Map.of("criterion", "明确验证闭区间连续与开区间可导两个前提条件", "weight", 0.4),
                    Map.of("criterion", "正确建立拉格朗日中值等式并解出 ξ ∈ (a,b)", "weight", 0.6)
            ));
            q.put("citations", citations);
            questions.add(q);
        }
        return AiJson.stringify(Map.of("questions", questions));
    }

    private String buildRecapMock(LlmRequest request, List<Map<String, Object>> citations) {
        String title = request.metadata().getOrDefault("session_title", "拉格朗日中值定理");
        Map<String, Object> recap = new LinkedHashMap<>();
        recap.put("title", title);
        recap.put("summary", "本节课讲解了拉格朗日中值定理的前提条件、几何意义以及利用罗尔定理构造辅助函数的证明方法。");
        recap.put("key_points", List.of(
                Map.of(
                        "id", "kp-1",
                        "title", "定理前提条件",
                        "summary", "函数在闭区间 [a,b] 上连续、开区间 (a,b) 内可导。",
                        "citations", citations
                )
        ));
        recap.put("formulas", List.of(
                Map.of(
                        "id", "f-1",
                        "text", "f'(ξ) = (f(b) - f(a)) / (b - a)",
                        "citations", citations
                )
        ));
        recap.put("unresolved", List.of(
                Map.of(
                        "id", "u-1",
                        "question", "若去掉闭区间端点的连续性条件，定理结论会发生怎样的破坏？",
                        "citations", List.of()
                )
        ));
        recap.put("findings", List.of(
                Map.of(
                        "type", "CONFLICT",
                        "title", "PPT 公式与老师口述不一致",
                        "description", "PPT 第 8 页辅助函数推导少写了一个负号，老师口述提醒以板书减号为准。",
                        "evidence", citations
                )
        ));
        return AiJson.stringify(recap);
    }

    private String buildReviewMock(LlmRequest request) {
        return AiJson.stringify(Map.of(
                "items", List.of(
                        Map.of(
                                "type", "REVIEW",
                                "title", "复习拉格朗日中值定理前提条件检验",
                                "reason", "近期作答出现步骤遗漏（PROCEDURE），建议花 5 分钟完成一次独立验证",
                                "estimated_minutes", 5,
                                "ref_type", "knowledge_point",
                                "ref_id", "kp-1"
                        )
                )
        ));
    }

    private List<Map<String, Object>> buildCitationMapsFromEvidence(List<EvidenceChunk> evidence, int limit) {
        if (evidence == null || evidence.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (int i = 0; i < Math.min(limit, evidence.size()); i++) {
            EvidenceChunk e = evidence.get(i);
            Map<String, Object> c = new LinkedHashMap<>();
            if (e.chunkId() != null) {
                c.put("chunk_id", e.chunkId());
            }
            c.put("asset_id", e.assetId());
            if (e.segmentId() != null) {
                c.put("segment_id", e.segmentId());
            }
            if (e.page() != null) {
                c.put("page", e.page());
            }
            if (e.startMs() != null) {
                c.put("start_ms", e.startMs());
            }
            if (e.endMs() != null) {
                c.put("end_ms", e.endMs());
            }
            String quote = e.content().length() > 36 ? e.content().substring(0, 36) + "……" : e.content();
            c.put("quote", quote);
            list.add(c);
        }
        return list;
    }

    private static Map<String, Object> tryLoadFixtures(String configuredPath) {
        if (configuredPath == null || configuredPath.isBlank()) {
            return null;
        }
        List<Path> candidates = List.of(
                Path.of(configuredPath),
                Path.of("..", "..").resolve(configuredPath).normalize()
        );
        for (Path p : candidates) {
            if (Files.isRegularFile(p)) {
                try {
                    return AiJson.parseObject(Files.readString(p, StandardCharsets.UTF_8));
                } catch (IOException | IllegalArgumentException ignored) {
                    return null;
                }
            }
        }
        return null;
    }

    @SuppressWarnings("unused")
    private static Citation toCitation(EvidenceChunk chunk) {
        String quote = chunk.content().length() > 36 ? chunk.content().substring(0, 36) + "……" : chunk.content();
        return new Citation(
                chunk.chunkId(),
                chunk.assetId(),
                chunk.segmentId(),
                chunk.page(),
                chunk.startMs(),
                chunk.endMs(),
                quote
        );
    }
}
