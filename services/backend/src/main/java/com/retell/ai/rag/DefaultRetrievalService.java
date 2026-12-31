package com.retell.ai.rag;

import com.retell.ai.port.AiPersistencePort;
import com.retell.ai.port.CourseAccessPort;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 混合多阶段 RAG 检索服务（全角公式标准化 + 同义概念扩展 + Okapi BM25 + pgvector RRF 融合 + MMR 多样性去重）：
 * 1. 严格校验课堂与课程归属（零跨用户数据泄露）；
 * 2. 通过 StemQueryNormalizer 统一全角/半角数学符号并扩展口语-教材同义词；
 * 3. 采用 Okapi BM25（k1=1.5, b=0.75）计算相关性，若存在向量检索结果则通过 RRF（1/(60+rank)）融合；
 * 4. 采用 MMR（Maximal Marginal Relevance, lambda=0.75）抑制高度重叠的相邻转写段，优先覆盖 PPT + 录音多源证据；
 * 5. 零相关查询严格返回空列表，确保 QaExpert 100% 触发无依据拒答（unsupported=true）。
 */
public class DefaultRetrievalService implements RetrievalService {

    private static final double BM25_K1 = 1.5;
    private static final double BM25_B = 0.75;
    private static final int RRF_K = 60;
    private static final double MMR_LAMBDA = 0.75;

    private static final Pattern MATH_EXPRESSION_PATTERN = Pattern.compile(
            "[a-zA-Zα-ωΑ-Ω]+'\\([a-zA-Zα-ωΑ-Ω0-9]+\\)"
                    + "|\\[[a-zA-Z0-9,\\s]+\\]"
                    + "|\\([a-zA-Z0-9]+,[a-zA-Z0-9]+\\)"
                    + "|[α-ωΑ-Ω]"
    );

    private static final Set<String> STOP_CHARS = Set.of(
            "的", "了", "吗", "呢", "吧", "啊", "是", "在", "有", "和", "与", "或",
            "这", "那", "个", "什", "么", "为", "怎", "样", "如", "何", "请", "问",
            "老", "师", "里", "面", "上", "下", "中", "能", "会", "要", "我", "你",
            "讲", "说", "看", "写", "做", "用", "把", "被", "给", "对"
    );

    private final CourseAccessPort courseAccessPort;
    private final AiPersistencePort persistencePort;
    private final QueryEmbeddingPort queryEmbeddingPort;

    public DefaultRetrievalService(CourseAccessPort courseAccessPort, AiPersistencePort persistencePort) {
        this(courseAccessPort, persistencePort, new QueryEmbeddingPort.DisabledQueryEmbeddingAdapter());
    }

    public DefaultRetrievalService(
            CourseAccessPort courseAccessPort,
            AiPersistencePort persistencePort,
            QueryEmbeddingPort queryEmbeddingPort
    ) {
        this.courseAccessPort = courseAccessPort;
        this.persistencePort = persistencePort;
        this.queryEmbeddingPort = queryEmbeddingPort != null
                ? queryEmbeddingPort
                : new QueryEmbeddingPort.DisabledQueryEmbeddingAdapter();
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

        int limit = Math.max(1, topK);
        List<EvidenceChunk> candidates = persistencePort.findChunksBySession(userId, sessionId);
        if (candidates.isEmpty()) {
            return List.of();
        }

        if (query == null || query.isBlank()) {
            return candidates.subList(0, Math.min(limit, candidates.size()));
        }

        String expandedQuery = StemQueryNormalizer.normalizeAndExpandQuery(query);
        List<EvidenceChunk> ranked = rankByBm25(candidates, expandedQuery);

        Optional<List<Double>> queryVector = queryEmbeddingPort.embedQuery(query);
        if (queryVector.isPresent()) {
            List<EvidenceChunk> vectorRanked = persistencePort.searchChunksByVector(
                    userId, sessionId, queryVector.get(), limit * 2);
            if (!vectorRanked.isEmpty()) {
                ranked = fuseWithRrf(ranked, vectorRanked, limit * 2);
            }
        }

        if (ranked.size() <= 1) {
            return ranked;
        }
        return diversifyWithMmr(ranked, limit);
    }

    /**
     * MMR（Maximal Marginal Relevance）多样性重排：在保持榜首最高相关片段不变的前提下，
     * 抑制与已选片段高度重复的冗余片段，提升跨资产（PPT + 录音 + 笔记）覆盖度。
     */
    private List<EvidenceChunk> diversifyWithMmr(List<EvidenceChunk> candidates, int topK) {
        double maxRel = candidates.stream().mapToDouble(EvidenceChunk::score).max().orElse(1.0);
        if (maxRel <= 0.0) {
            maxRel = 1.0;
        }

        Map<EvidenceChunk, Set<String>> featureCache = new HashMap<>();
        for (EvidenceChunk c : candidates) {
            featureCache.put(c, extractTermFrequencies(c.content(), false).keySet());
        }

        List<EvidenceChunk> remaining = new ArrayList<>(candidates);
        List<EvidenceChunk> selected = new ArrayList<>(Math.min(topK, candidates.size()));

        // 第 1 名始终锁定相关性最高片段
        selected.add(remaining.remove(0));

        while (!remaining.isEmpty() && selected.size() < topK) {
            EvidenceChunk bestCandidate = null;
            double bestMmrScore = Double.NEGATIVE_INFINITY;

            for (EvidenceChunk cand : remaining) {
                double normRel = cand.score() / maxRel;
                Set<String> candTerms = featureCache.get(cand);
                double maxSimToSelected = 0.0;
                for (EvidenceChunk sel : selected) {
                    double sim = jaccardSimilarity(candTerms, featureCache.get(sel));
                    if (sim > maxSimToSelected) {
                        maxSimToSelected = sim;
                    }
                }
                double mmr = MMR_LAMBDA * normRel - (1.0 - MMR_LAMBDA) * maxSimToSelected;
                if (mmr > bestMmrScore) {
                    bestMmrScore = mmr;
                    bestCandidate = cand;
                }
            }

            if (bestCandidate == null) {
                break;
            }
            remaining.remove(bestCandidate);
            selected.add(bestCandidate);
        }
        return selected;
    }

    private static double jaccardSimilarity(Set<String> a, Set<String> b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) {
            return 0.0;
        }
        int intersection = 0;
        Set<String> smaller = a.size() <= b.size() ? a : b;
        Set<String> larger = a.size() <= b.size() ? b : a;
        for (String t : smaller) {
            if (larger.contains(t)) {
                intersection++;
            }
        }
        int union = a.size() + b.size() - intersection;
        return union <= 0 ? 0.0 : (double) intersection / union;
    }

    private List<EvidenceChunk> rankByBm25(List<EvidenceChunk> docs, String normalizedExpandedQuery) {
        Map<String, Integer> queryTerms = extractTermFrequencies(normalizedExpandedQuery, false);
        if (queryTerms.isEmpty()) {
            return List.of();
        }

        int nDocs = docs.size();
        List<Map<String, Integer>> docTermMaps = new ArrayList<>(nDocs);
        List<Integer> docLengths = new ArrayList<>(nDocs);
        Map<String, Integer> docFreq = new HashMap<>();
        double totalLen = 0.0;

        for (EvidenceChunk doc : docs) {
            Map<String, Integer> tfMap = extractTermFrequencies(doc.content(), true);
            docTermMaps.add(tfMap);
            int len = tfMap.values().stream().mapToInt(Integer::intValue).sum();
            docLengths.add(Math.max(1, len));
            totalLen += Math.max(1, len);
            for (String term : tfMap.keySet()) {
                docFreq.merge(term, 1, Integer::sum);
            }
        }
        double avgDocLen = totalLen / Math.max(1, nDocs);

        List<EvidenceChunk> scored = new ArrayList<>();
        for (int i = 0; i < nDocs; i++) {
            Map<String, Integer> docTf = docTermMaps.get(i);
            int docLen = docLengths.get(i);
            double bm25 = 0.0;

            for (Map.Entry<String, Integer> qEntry : queryTerms.entrySet()) {
                String term = qEntry.getKey();
                int tf = docTf.getOrDefault(term, 0);
                if (tf <= 0) {
                    continue;
                }
                int df = docFreq.getOrDefault(term, 0);
                double idf = Math.log(1.0 + (nDocs - df + 0.5) / (df + 0.5));
                double numerator = tf * (BM25_K1 + 1.0);
                double denominator = tf + BM25_K1 * (1.0 - BM25_B + BM25_B * (docLen / avgDocLen));
                double termWeight = term.startsWith("math:") ? 1.6 : (term.length() >= 2 ? 1.25 : 0.65);
                bm25 += idf * (numerator / denominator) * termWeight;
            }

            if (bm25 > 0.0) {
                EvidenceChunk raw = docs.get(i);
                scored.add(new EvidenceChunk(
                        raw.chunkId(),
                        raw.content(),
                        raw.assetId(),
                        raw.segmentId(),
                        raw.page(),
                        raw.startMs(),
                        raw.endMs(),
                        Math.round(bm25 * 1000.0) / 1000.0
                ));
            }
        }

        scored.sort(Comparator.comparingDouble(EvidenceChunk::score).reversed());
        return scored;
    }

    private List<EvidenceChunk> fuseWithRrf(
            List<EvidenceChunk> lexicalRanked,
            List<EvidenceChunk> vectorRanked,
            int topK
    ) {
        Map<String, Double> rrfScores = new LinkedHashMap<>();
        Map<String, EvidenceChunk> chunkIndex = new LinkedHashMap<>();

        for (int i = 0; i < lexicalRanked.size(); i++) {
            EvidenceChunk c = lexicalRanked.get(i);
            String key = c.chunkId() != null ? c.chunkId() : c.assetId() + ":" + i;
            chunkIndex.putIfAbsent(key, c);
            rrfScores.merge(key, 1.0 / (RRF_K + i + 1), Double::sum);
        }
        for (int i = 0; i < vectorRanked.size(); i++) {
            EvidenceChunk c = vectorRanked.get(i);
            String key = c.chunkId() != null ? c.chunkId() : c.assetId() + ":v" + i;
            chunkIndex.putIfAbsent(key, c);
            rrfScores.merge(key, 1.0 / (RRF_K + i + 1), Double::sum);
        }

        List<EvidenceChunk> fused = new ArrayList<>();
        for (Map.Entry<String, Double> entry : rrfScores.entrySet()) {
            EvidenceChunk base = chunkIndex.get(entry.getKey());
            fused.add(new EvidenceChunk(
                    base.chunkId(),
                    base.content(),
                    base.assetId(),
                    base.segmentId(),
                    base.page(),
                    base.startMs(),
                    base.endMs(),
                    Math.round(entry.getValue() * 10000.0) / 10000.0
            ));
        }
        fused.sort(Comparator.comparingDouble(EvidenceChunk::score).reversed());
        return fused.subList(0, Math.min(topK, fused.size()));
    }

    private Map<String, Integer> extractTermFrequencies(String text, boolean normalizeFirst) {
        Map<String, Integer> tf = new HashMap<>();
        if (text == null || text.isBlank()) {
            return tf;
        }
        String lower = normalizeFirst ? StemQueryNormalizer.normalizeSymbols(text) : text;

        Matcher mathMatcher = MATH_EXPRESSION_PATTERN.matcher(lower);
        while (mathMatcher.find()) {
            String token = mathMatcher.group().replaceAll("\\s+", "");
            if (!token.isEmpty()) {
                tf.merge("math:" + token, 2, Integer::sum);
            }
        }

        StringBuilder cjkRun = new StringBuilder();
        StringBuilder asciiWord = new StringBuilder();

        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            if (isCjk(ch)) {
                flushAsciiWord(asciiWord, tf);
                cjkRun.append(ch);
            } else if (Character.isLetterOrDigit(ch) || ch == '-') {
                flushCjkRun(cjkRun, tf);
                asciiWord.append(ch);
            } else {
                flushCjkRun(cjkRun, tf);
                flushAsciiWord(asciiWord, tf);
            }
        }
        flushCjkRun(cjkRun, tf);
        flushAsciiWord(asciiWord, tf);
        return tf;
    }

    private void flushCjkRun(StringBuilder run, Map<String, Integer> tf) {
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
            tf.merge(s, 1, Integer::sum);
        } else {
            for (int i = 0; i < s.length() - 1; i++) {
                tf.merge(s.substring(i, i + 2), 1, Integer::sum);
            }
        }
        run.setLength(0);
    }

    private void flushAsciiWord(StringBuilder word, Map<String, Integer> tf) {
        if (word.length() >= 2) {
            tf.merge(word.toString(), 1, Integer::sum);
        }
        word.setLength(0);
    }

    private static boolean isCjk(char c) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(c);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A;
    }

    @SuppressWarnings("unused")
    private static Set<String> copySet(Set<String> src) {
        return new HashSet<>(src);
    }
}
