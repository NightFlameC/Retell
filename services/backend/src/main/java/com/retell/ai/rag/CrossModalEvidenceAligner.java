package com.retell.ai.rag;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 跨模态课堂证据预对齐与冲突/缺口候选检测器（服务于 RecapExpert 课堂整理）：
 * 1. 按页码（page）与时间轴将 PPT/讲义片段与老师录音转写片段做跨模态分组关联；
 * 2. 自动识别老师口述中的勘误/符号修正信号（CONFLICT 候选）及反例/悬念信号（GAP / UNCERTAIN 候选），
 *    生成结构化对齐线索注入 RecapExpert，显著降低大模型在长转写中的漏检率与幻觉率。
 */
public class CrossModalEvidenceAligner {

    private static final List<String> CONFLICT_CUES = List.of(
            "少了一个", "漏了", "写错", "印错", "勘误", "不一致", "这里不是", "改成", "注意符号", "负号"
    );
    private static final List<String> GAP_OR_QUESTION_CUES = List.of(
            "反例", "如果去掉", "留作思考", "课后自己证", "为什么不能", "失效", "不一定成立"
    );

    public List<AlignmentCandidate> detectCrossModalCandidates(List<EvidenceChunk> sessionChunks) {
        if (sessionChunks == null || sessionChunks.isEmpty()) {
            return List.of();
        }

        Map<Integer, List<EvidenceChunk>> byPage = new LinkedHashMap<>();
        for (EvidenceChunk chunk : sessionChunks) {
            if (chunk.page() != null) {
                byPage.computeIfAbsent(chunk.page(), k -> new ArrayList<>()).add(chunk);
            }
        }

        List<AlignmentCandidate> candidates = new ArrayList<>();

        for (EvidenceChunk chunk : sessionChunks) {
            String text = chunk.content() == null ? "" : chunk.content();
            boolean hasConflictCue = CONFLICT_CUES.stream().anyMatch(text::contains);
            boolean hasGapCue = GAP_OR_QUESTION_CUES.stream().anyMatch(text::contains);

            if (hasConflictCue) {
                List<String> relatedChunkIds = new ArrayList<>();
                if (chunk.chunkId() != null) {
                    relatedChunkIds.add(chunk.chunkId());
                }
                if (chunk.page() != null) {
                    for (EvidenceChunk sibling : byPage.getOrDefault(chunk.page(), List.of())) {
                        if (sibling.chunkId() != null && !relatedChunkIds.contains(sibling.chunkId())) {
                            relatedChunkIds.add(sibling.chunkId());
                        }
                    }
                }
                candidates.add(new AlignmentCandidate(
                        "CONFLICT",
                        chunk.page(),
                        chunk.startMs(),
                        relatedChunkIds,
                        summarizeSnippet(text)
                ));
            } else if (hasGapCue) {
                List<String> ids = chunk.chunkId() != null ? List.of(chunk.chunkId()) : List.of();
                candidates.add(new AlignmentCandidate(
                        "GAP",
                        chunk.page(),
                        chunk.startMs(),
                        ids,
                        summarizeSnippet(text)
                ));
            }
        }
        return candidates;
    }

    private static String summarizeSnippet(String text) {
        String clean = ContextWindowBuilder.sanitizeUntrustedText(text);
        return clean.length() > 80 ? clean.substring(0, 80) + "……" : clean;
    }

    public record AlignmentCandidate(
            String suggestedType,
            Integer page,
            Long startMs,
            List<String> relatedChunkIds,
            String triggerExcerpt
    ) {
    }
}
