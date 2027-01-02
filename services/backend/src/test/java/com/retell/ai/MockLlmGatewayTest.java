package com.retell.ai;

import com.retell.analysis.TranscriptSegment;
import com.retell.finding.FindingType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MockLlmGatewayTest {
    @Test
    void generatesAllThreeTypesWithTraceableReferences() {
        TranscriptSegment segment = new TranscriptSegment();
        segment.id = UUID.randomUUID();
        segment.seq = 0;
        segment.startMs = 1000;
        segment.endMs = 5000;
        segment.text = "可导一定连续，但连续不一定可导。";
        segment.confidence = new BigDecimal("0.90");

        AiDraft draft = new MockLlmGateway().generate(List.of(segment));

        assertEquals(3, draft.findings().size());
        assertTrue(draft.findings().stream().map(FindingDraft::type).toList()
                .containsAll(List.of(FindingType.CONFLICT, FindingType.GAP, FindingType.UNCERTAINTY)));
        assertEquals(0, draft.findings().get(0).sourceRefs().get(0).segmentSeq());
        assertFalse(draft.summary().isBlank());
        assertEquals(3, draft.keyPoints().size());
    }
}
