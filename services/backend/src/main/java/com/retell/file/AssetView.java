package com.retell.file;

import java.time.Instant;
import java.util.UUID;

public record AssetView(UUID id, UUID sessionId, AssetKind kind, String filename, String contentType,
                        long sizeBytes, AssetStatus status, Instant createdAt, Instant updatedAt) {
    public static AssetView from(Asset value) {
        return new AssetView(value.id, value.sessionId, value.kind, value.filename, value.contentType,
                value.sizeBytes, value.status, value.createdAt, value.updatedAt);
    }
}
