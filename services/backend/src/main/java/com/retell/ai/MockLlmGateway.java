package com.retell.ai;

import com.retell.analysis.TranscriptSegment;
import com.retell.finding.FindingType;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component("recapMockLlmGateway")
public class MockLlmGateway implements LlmGateway {
    @Override
    public AiDraft generate(List<TranscriptSegment> segments) {
        List<SourceRef> refs = new ArrayList<>();
        for (int i = 0; i < Math.min(4, segments.size()); i++) {
            TranscriptSegment segment = segments.get(i);
            String quote = segment.text.length() > 72 ? segment.text.substring(0, 72) + "…" : segment.text;
            refs.add(new SourceRef("TRANSCRIPT", segment.seq, segment.startMs, segment.endMs, quote));
        }
        if (refs.isEmpty()) refs.add(new SourceRef("TRANSCRIPT", 0, 0, 0, "无可用转写片段"));
        List<FindingDraft> findings = List.of(
                new FindingDraft(FindingType.UNCERTAINTY,
                        "“可导”和“连续”的关系需要核对",
                        "演示转写讨论了连续与可导的关系，但板书识别置信度较低。建议先核对条件，再用于回讲。",
                        List.of(refs.get(Math.min(0, refs.size() - 1))), 0.72),
                new FindingDraft(FindingType.CONFLICT,
                        "课件旧表述与老师口头补充可能不一致",
                        "演示数据：课件中的表述较旧，口头讲解补充了可导条件。两种说法都保留，等待学生确认，不静默改写。",
                        List.of(refs.get(Math.min(1, refs.size() - 1)), refs.get(Math.min(2, refs.size() - 1))), 0.86),
                new FindingDraft(FindingType.GAP,
                        "链式法则的复合步骤可能漏记",
                        "演示转写提到复合函数求导，但你的笔记未记录中间变量。建议在回讲时补上每一步对应的变量。",
                        List.of(refs.get(Math.min(3, refs.size() - 1))), 0.81));
        return new AiDraft(findings,
                "这是一份由演示转写生成的课堂小结（Mock）：本课围绕极限、连续与导数展开，重点是理解导数作为瞬时变化率的意义，并区分“连续”和“可导”的条件。",
                List.of("导数来自平均变化率的极限，表示瞬时变化率。",
                        "可导一定连续，但连续不一定可导。",
                        "使用复合函数求导时，要先确认内层函数可导并写清中间变量。"));
    }
}
