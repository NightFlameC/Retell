package com.retell.ai.rag;

import com.retell.ai.common.Citation;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 引用真实性校验器（《回讲_技术实现文档_v1.0.md》6.3 & 7.4 节）：
 * 强制校验模型输出的每条 citation 是否真实存在于本次检索出的 EvidenceChunk 列表中；
 * 任何编造的 chunk_id / asset_id 一律丢弃，绝不向客户端返回幻觉引用。
 */
public class CitationValidator {

    @SuppressWarnings("unchecked")
    public List<Citation> validateAndFilter(Object rawCitationsObj, List<EvidenceChunk> retrievedEvidence) {
        if (retrievedEvidence == null || retrievedEvidence.isEmpty()) {
            return List.of();
        }
        if (!(rawCitationsObj instanceof List<?> rawList) || rawList.isEmpty()) {
            return List.of();
        }

        List<Citation> verified = new ArrayList<>();
        Set<String> dedupKeys = new LinkedHashSet<>();

        for (Object item : rawList) {
            if (!(item instanceof Map<?, ?> rawMap)) {
                continue;
            }
            Map<String, Object> m = (Map<String, Object>) rawMap;
            String chunkId = asNullableString(m.get("chunk_id"));
            String assetId = asNullableString(m.get("asset_id"));
            String segmentId = asNullableString(m.get("segment_id"));
            Integer page = m.get("page") instanceof Number n ? n.intValue() : null;

            EvidenceChunk matched = matchEvidence(chunkId, assetId, segmentId, page, retrievedEvidence);
            if (matched == null) {
                // 丢弃不在本次检索上下文中的幻觉引用
                continue;
            }

            String quote = asNullableString(m.get("quote"));
            if (quote == null || quote.isBlank()) {
                quote = matched.content();
            }
            quote = normalizeCompactQuote(quote, 140);

            Citation normalized = new Citation(
                    matched.chunkId(),
                    matched.assetId(),
                    matched.segmentId(),
                    matched.page(),
                    matched.startMs(),
                    matched.endMs(),
                    quote
            );
            String key = normalized.chunkId() + "|" + normalized.assetId() + "|" + normalized.quote();
            if (dedupKeys.add(key)) {
                verified.add(normalized);
            }
        }
        return verified;
    }

    private EvidenceChunk matchEvidence(
            String chunkId,
            String assetId,
            String segmentId,
            Integer page,
            List<EvidenceChunk> evidence
    ) {
        if (chunkId != null && !chunkId.isBlank()) {
            for (EvidenceChunk e : evidence) {
                if (chunkId.equals(e.chunkId())) {
                    return e;
                }
            }
            // 指定了不存在的 chunk_id，直接判定为伪造
            return null;
        }
        if (assetId == null || assetId.isBlank()) {
            return null;
        }
        for (EvidenceChunk e : evidence) {
            if (!assetId.equals(e.assetId())) {
                continue;
            }
            boolean segMatches = segmentId == null || Objects.equals(segmentId, e.segmentId());
            boolean pageMatches = page == null || Objects.equals(page, e.page());
            if (segMatches && pageMatches) {
                return e;
            }
        }
        return null;
    }

    private static String normalizeCompactQuote(String raw, int maxLen) {
        String collapsed = raw.replaceAll("\\s+", " ").trim();
        if (collapsed.length() <= maxLen) {
            return collapsed;
        }
        return collapsed.substring(0, maxLen) + "……";
    }

    private static String asNullableString(Object val) {
        if (val == null) {
            return null;
        }
        String s = String.valueOf(val).trim();
        return s.isEmpty() || "null".equalsIgnoreCase(s) ? null : s;
    }
}
