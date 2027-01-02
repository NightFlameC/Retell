package com.retell.analysis;

import java.util.UUID;

    public record TranscriptSegmentView(UUID id, int seq, UUID assetId, int startMs, int endMs, String text,
                                    Double confidence) {
        public static TranscriptSegmentView from(TranscriptSegment value) {
            return new TranscriptSegmentView(value.id, value.seq, value.assetId, value.startMs, value.endMs,
                    value.text, value.confidence == null ? null : value.confidence.doubleValue());
        }
    }
