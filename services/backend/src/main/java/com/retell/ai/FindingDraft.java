package com.retell.ai;

import com.retell.finding.FindingType;

import java.util.List;

public record FindingDraft(FindingType type, String title, String detail, List<SourceRef> sourceRefs,
                           double confidence) {}
