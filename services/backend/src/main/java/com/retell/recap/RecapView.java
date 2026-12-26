package com.retell.recap;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record RecapView(UUID id, UUID jobId, String summary, List<String> keyPoints, String provenance,
                        Instant createdAt) {}
