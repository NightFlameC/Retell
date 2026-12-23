package com.retell.ai.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 与《回讲_接口规范_v1.0.md》第 8 节对齐的课堂证据引用对象。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Citation(
        @JsonProperty("chunk_id") String chunkId,
        @JsonProperty("asset_id") String assetId,
        @JsonProperty("segment_id") String segmentId,
        @JsonProperty("page") Integer page,
        @JsonProperty("start_ms") Long startMs,
        @JsonProperty("end_ms") Long endMs,
        @JsonProperty("quote") String quote
) {
}
