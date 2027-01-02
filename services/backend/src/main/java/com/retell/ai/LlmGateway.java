package com.retell.ai;

import com.retell.analysis.TranscriptSegment;

import java.util.List;

/**
 * C's future model integration point. The rest of the backend never depends on a model vendor.
 * This MVP only ships a deterministic demo implementation.
 */
public interface LlmGateway {
    AiDraft generate(List<TranscriptSegment> segments);
}
