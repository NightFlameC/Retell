package com.retell.finding;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record FindingView(UUID id, UUID jobId, FindingType type, String title, String detail,
                          List<Map<String, Object>> sourceRefs, double confidence, FindingStatus status,
                          String provenance, Instant createdAt) {
    public static FindingView from(Finding value, List<Map<String, Object>> refs) {
        return new FindingView(value.id, value.jobId, value.type, value.title, value.detail, refs,
                value.confidence.doubleValue(), value.status, value.provenance, value.createdAt);
    }
}
