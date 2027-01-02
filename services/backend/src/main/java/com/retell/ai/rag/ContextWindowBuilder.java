package com.retell.ai.rag;

import com.retell.ai.common.json.AiJson;
import com.retell.ai.gateway.DelimiterStreamExtractor;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 上下文预算裁剪与提示词注入净化构建器（《回讲_技术实现文档_v1.0.md》7.6 & 7.7 节）：
 * 1. 控制单块证据最大字符数与单轮总上下文预算，避免把整堂课长全文无脑塞入每轮请求；
 * 2. 净化不可信的 OCR/ASR 证据与学生输入中的 XML 闭合标签（如 </evidence>、</student_input>）
 *    以及流式协议分隔符 <<<META_JSON>>>，从根源阻断标签逃逸与元数据伪造攻击。
 */
public class ContextWindowBuilder {

    private static final int DEFAULT_MAX_CHUNK_CHARS = 600;
    private static final int DEFAULT_MAX_TOTAL_EVIDENCE_CHARS = 3600;

    private static final Pattern DANGEROUS_CLOSING_TAGS = Pattern.compile(
            "(?i)</\\s*(evidence|student_question|student_input|student_answer|history|question_with_rubric)\\s*>"
    );

    private final int maxChunkChars;
    private final int maxTotalEvidenceChars;

    public ContextWindowBuilder() {
        this(DEFAULT_MAX_CHUNK_CHARS, DEFAULT_MAX_TOTAL_EVIDENCE_CHARS);
    }

    public ContextWindowBuilder(int maxChunkChars, int maxTotalEvidenceChars) {
        this.maxChunkChars = Math.max(40, maxChunkChars);
        this.maxTotalEvidenceChars = Math.max(this.maxChunkChars, maxTotalEvidenceChars);
    }

    /**
     * 净化并按字符预算裁剪证据列表，序列化为安全的 JSON 字符串供 Prompt 嵌入。
     */
    public String buildSafeEvidenceJson(List<EvidenceChunk> chunks) {
        if (chunks == null || chunks.isEmpty()) {
            return "[]";
        }
        List<EvidenceChunk> trimmedList = new ArrayList<>(chunks.size());
        int usedChars = 0;

        for (EvidenceChunk chunk : chunks) {
            if (maxTotalEvidenceChars - usedChars < 30) {
                break;
            }
            String cleanContent = sanitizeUntrustedText(chunk.content());
            int remaining = maxTotalEvidenceChars - usedChars;
            int limit = Math.min(maxChunkChars, remaining);
            String clipped = smartTruncate(cleanContent, limit);
            usedChars += clipped.length();

            trimmedList.add(new EvidenceChunk(
                    chunk.chunkId(),
                    clipped,
                    chunk.assetId(),
                    chunk.segmentId(),
                    chunk.page(),
                    chunk.startMs(),
                    chunk.endMs(),
                    chunk.score()
            ));
        }
        return AiJson.stringify(trimmedList);
    }

    /**
     * 净化学生输入或资料文本中的协议控制标记（不破坏正常数学不等号如 a < b）。
     */
    public static String sanitizeUntrustedText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String s = raw.replace(DelimiterStreamExtractor.DELIMITER, "[META_TAG_ESCAPED]");
        s = DANGEROUS_CLOSING_TAGS.matcher(s).replaceAll("[/$1]");
        return s.trim();
    }

    private static String smartTruncate(String text, int maxLen) {
        if (text.length() <= maxLen) {
            return text;
        }
        int cut = maxLen;
        for (int i = maxLen - 1; i >= Math.max(0, maxLen - 60); i--) {
            char c = text.charAt(i);
            if (c == '。' || c == '；' || c == '.' || c == ';' || c == '\n') {
                cut = i + 1;
                break;
            }
        }
        return text.substring(0, cut) + "……";
    }
}
