package com.retell.ai;

import java.util.List;

public record AiDraft(List<FindingDraft> findings, String summary, List<String> keyPoints) {}
