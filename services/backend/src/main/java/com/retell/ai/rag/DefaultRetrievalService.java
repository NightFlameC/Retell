package com.retell.ai.rag;

import com.retell.ai.port.AiPersistencePort;
import com.retell.ai.port.CourseAccessPort;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * 初赛 P0 RAG 检索实现：
 * 1. 强制校验课堂归属（禁止跨用户/跨课堂越权取资料）；
 * 2. 采用中英文二元词组（Character Bigram）+ 字母数字词元匹配计算相似度；
 * 3. 当查询与本堂课所有片段均无实质词元重合时返回空列表，确保 QaExpert 严格触发无依据拒答（unsupported=true）。
 */
public class DefaultRetrievalService implements RetrievalService {

    private static final Set<String> STOP_CHARS = Set.of(
            "的", "了", "吗", "呢", "吧", "啊", "是", "在", "有", "和", "与", "或",
            "这", "那", "个", "什", "么", "为", "怎", "样", "如", "何", "请", "问",
            "老", "师", "里", "面", "上", "下", "中", "能", "会", "要", "我", "你"
    );

    private final CourseAccessPort courseAccessPort;
    private final AiPersistencePort persistencePort;

    public DefaultRetrievalService(CourseAccessPort courseAccessPort, AiPersistencePort persistencePort) {
        this.courseAccessPort = courseAccessPort;
        this.persistencePort = persistencePort;
    }

    @Override
    public List<EvidenceChunk> search(
            UUID userId,
            String courseId,
            String sessionId,
            String query,
            int topK
    ) {
        CourseAccessPort.SessionInfo session = courseAccessPort.requireSessionAccess(userId, sessionId);
        if (courseId != null && !courseId.isBlank() && !courseId.equals(session.courseId())) {
            return List.of();
        }

        List<EvidenceChunk> candidates = persistencePort.findChunksBySession(userId, sessionId);
        if (candidates.isEmpty()) {
            return List.of();
        }
        int limit = Math.max(1, topK);
        if (query == null || query.isBlank()) {
            return candidates.subList(0, Math.min(limit, candidates.size()));
        }

        Set<String> queryFeatures = extractFeatures(query);
        if (queryFeatures.isEmpty()) {
            return List.of();
        }

        List<EvidenceChunk> scored = new ArrayList<>();
        for (EvidenceChunk chunk : candidates) {
            double score = computeOverlapScore(queryFeatures, chunk.content());
            if (score > 0.0) {
                scored.add(new EvidenceChunk(
                        chunk.chunkId(),
                        chunk.content(),
                        chunk.assetId(),
                        chunk.segmentId(),
                        chunk.page(),
                        chunk.startMs(),
                        chunk.endMs(),
                        Math.round(score * 1000.0) / 1000.0
                ));
            }
        }

        scored.sort(Comparator.comparingDouble(EvidenceChunk::score).reversed());
        return scored.subList(0, Math.min(limit, scored.size()));
    }

    private double computeOverlapScore(Set<String> queryFeatures, String content) {
        if (content == null || content.isBlank()) {
            return 0.0;
        }
        Set<String> docFeatures = extractFeatures(content);
        if (docFeatures.isEmpty()) {
            return 0.0;
        }
        int hits = 0;
        for (String f : queryFeatures) {
            if (docFeatures.contains(f)) {
                hits += f.length() >= 2 ? 2 : 1;
            }
        }
        if (hits == 0) {
            return 0.0;
        }
        return (double) hits / (queryFeatures.size() * 2.0);
    }

    private Set<String> extractFeatures(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        Set<String> features = new HashSet<>();

        // 提取连续中文字符的 2-gram 与有意义单字
        StringBuilder cjkRun = new StringBuilder();
        StringBuilder asciiWord = new StringBuilder();

        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            if (isCjk(ch)) {
                flushAsciiWord(asciiWord, features);
                cjkRun.append(ch);
            } else if (Character.isLetterOrDigit(ch) || ch == '\'' || ch == '-') {
                flushCjkRun(cjkRun, features);
                asciiWord.append(ch);
            } else {
                flushCjkRun(cjkRun, features);
                flushAsciiWord(asciiWord, features);
            }
        }
        flushCjkRun(cjkRun, features);
        flushAsciiWord(asciiWord, features);
        return features;
    }

    private void flushCjkRun(StringBuilder run, Set<String> out) {
        if (run.isEmpty()) {
            return;
        }
        StringBuilder filtered = new StringBuilder();
        for (int i = 0; i < run.length(); i++) {
            String ch = String.valueOf(run.charAt(i));
            if (!STOP_CHARS.contains(ch)) {
                filtered.append(ch);
            }
        }
        String s = filtered.toString();
        if (s.length() == 1) {
            out.add(s);
        } else {
            for (int i = 0; i < s.length() - 1; i++) {
                out.add(s.substring(i, i + 2));
            }
        }
        run.setLength(0);
    }

    private void flushAsciiWord(StringBuilder word, Set<String> out) {
        if (word.length() >= 2) {
            out.add(word.toString());
        }
        word.setLength(0);
    }

    private static boolean isCjk(char c) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(c);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A;
    }
}
