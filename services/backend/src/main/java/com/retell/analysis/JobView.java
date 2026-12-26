package com.retell.analysis;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record JobView(UUID id, UUID sessionId, JobMode mode, JobStatus status, int progress,
                      int attemptCount, int maxAttempts, List<UUID> assetIds, String lastErrorCode,
                      String lastErrorMessage, Instant createdAt, Instant updatedAt, Instant finishedAt) {}
