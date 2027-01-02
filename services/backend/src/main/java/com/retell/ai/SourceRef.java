package com.retell.ai;

public record SourceRef(String kind, Integer segmentSeq, Integer startMs, Integer endMs, String quote) {}
