package com.retell.ai.rag;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 与《回讲_技术实现文档_v1.0.md》6.3 节一致的 RAG 检索证据块。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record EvidenceChunk(
        @JsonProperty("chunk_id") String chunkId,
        @JsonProperty("content") String content,
        @JsonProperty("asset_id") String assetId,
        @JsonProperty("segment_id") String segmentId,
        @JsonProperty("page") Integer page,
        @JsonProperty("start_ms") Long startMs,
        @JsonProperty("end_ms") Long endMs,
        @JsonProperty("score") double score
) {
}
