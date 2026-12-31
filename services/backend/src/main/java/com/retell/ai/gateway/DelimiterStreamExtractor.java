package com.retell.ai.gateway;

import com.retell.ai.common.json.AiJson;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 两段式流式提取器（正文流 + <<<META_JSON>>> 元数据尾块）：
 * 保证实时向客户端推送纯文本 delta，绝不把半截 JSON 花括号流式泄露给终端（技术实现文档 7.4 节），
 * 同时兼容模型意外直接输出完整 JSON 对象 {"content":"...", ...} 的兜底解析。
 */
public class DelimiterStreamExtractor {

    public static final String DELIMITER = "<<<META_JSON>>>";
    private static final int TAIL_GUARD = DELIMITER.length() + 2;

    private enum Mode {
        UNDETERMINED,
        DELIMITED_TEXT,
        RAW_JSON_FALLBACK
    }

    private final Consumer<String> deltaConsumer;
    private Mode mode = Mode.UNDETERMINED;
    private boolean delimiterFound = false;

    private final StringBuilder pending = new StringBuilder();
    private final StringBuilder fullCleanText = new StringBuilder();
    private final StringBuilder metaBuffer = new StringBuilder();

    public DelimiterStreamExtractor(Consumer<String> deltaConsumer) {
        this.deltaConsumer = deltaConsumer;
    }

    public void acceptChunk(String chunk) {
        if (chunk == null || chunk.isEmpty()) {
            return;
        }
        if (mode == Mode.UNDETERMINED) {
            pending.append(chunk);
            int firstNonWs = firstNonWhitespaceIndex(pending);
            if (firstNonWs < 0) {
                return;
            }
            if (pending.charAt(firstNonWs) == '{') {
                mode = Mode.RAW_JSON_FALLBACK;
                return;
            }
            mode = Mode.DELIMITED_TEXT;
            processDelimitedPending();
            return;
        }

        if (mode == Mode.RAW_JSON_FALLBACK) {
            pending.append(chunk);
            return;
        }

        if (delimiterFound) {
            metaBuffer.append(chunk);
        } else {
            pending.append(chunk);
            processDelimitedPending();
        }
    }

    private void processDelimitedPending() {
        int idx = pending.indexOf(DELIMITER);
        if (idx >= 0) {
            String before = stripTrailingNewlines(pending.substring(0, idx));
            if (!before.isEmpty()) {
                fullCleanText.append(before);
                deltaConsumer.accept(before);
            }
            metaBuffer.append(pending.substring(idx + DELIMITER.length()));
            pending.setLength(0);
            delimiterFound = true;
            return;
        }

        int safeFlushLen = pending.length() - TAIL_GUARD;
        if (safeFlushLen > 0) {
            String toFlush = pending.substring(0, safeFlushLen);
            fullCleanText.append(toFlush);
            deltaConsumer.accept(toFlush);
            pending.delete(0, safeFlushLen);
        }
    }

    public ExtractedPayload finish() {
        if (mode == Mode.RAW_JSON_FALLBACK) {
            Map<String, Object> parsed = AiJson.parseObject(pending.toString());
            String content = parsed.get("content") != null ? String.valueOf(parsed.get("content")) : "";
            if (!content.isEmpty()) {
                deltaConsumer.accept(content);
            }
            Map<String, Object> meta = new LinkedHashMap<>(parsed);
            meta.remove("content");
            return new ExtractedPayload(content, meta);
        }

        if (!delimiterFound && !pending.isEmpty()) {
            String rest = pending.toString();
            fullCleanText.append(rest);
            deltaConsumer.accept(rest);
            pending.setLength(0);
        }

        String finalContent = fullCleanText.toString().stripTrailing();
        Map<String, Object> meta = Map.of();
        String rawMeta = metaBuffer.toString().trim();
        if (!rawMeta.isEmpty()) {
            meta = AiJson.parseObject(rawMeta);
        }
        return new ExtractedPayload(finalContent, meta);
    }

    private static int firstNonWhitespaceIndex(CharSequence seq) {
        for (int i = 0; i < seq.length(); i++) {
            if (!Character.isWhitespace(seq.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    private static String stripTrailingNewlines(String s) {
        int end = s.length();
        while (end > 0 && (s.charAt(end - 1) == '\n' || s.charAt(end - 1) == '\r')) {
            end--;
        }
        return s.substring(0, end);
    }

    public record ExtractedPayload(
            String content,
            Map<String, Object> metadata
    ) {
    }
}
