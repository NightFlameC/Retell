package com.retell.ai.rag;

import com.retell.ai.port.AiPersistencePort;
import com.retell.ai.port.CourseAccessPort;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 升级版混合 RAG 检索服务（BM25 词法评分 + 数学公式/希腊字母特征保留 + 可选 pgvector 向量检索 RRF 倒数秩融合）：
 * 1. 严格校验课堂与课程归属（零跨用户数据泄露）；
 * 2. 针对理工科课堂专门保留希腊字母（ξ/φ/α/β/Δ）、导数符号 f'(x)、区间 [a,b]/(a,b) 等公式特征；
 * 3. 采用 Okapi BM25（k1=1.5, b=0.75）计算文档区分度，若存在向量检索结果则通过 RRF（1/(60+rank)）融合排序；
 * 4. 零相关查询严格返回空列表，确保 QaExpert 100% 触发无依据拒答（unsupported=true）。
 */
public class DefaultRetrievalService implements RetrievalService {

    private static final double BM25_K1 = 1.5;
    private static final double BM25_B = 0.75;
    private static final int RRF_K = 60;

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

        List<EvidenceChunk> bm25Ranked = rankByBm25(candidates, query);

        // 若启用了查询向量化且持久化层支持 pgvector 检索，执行 RRF（Reciprocal Rank Fusion）混合重排
        Optional<List<Double>> queryVector = queryEmbeddingPort.embedQuery(query);
        if (queryVector.isPresent()) {
            List<EvidenceChunk> vectorRanked = persistencePort.searchChunksByVector(
                    userId, sessionId, queryVector.get(), limit * 2);
            if (!vectorRanked.isEmpty()) {
                return fuseWithRrf(bm25Ranked, vectorRanked, limit);
            }
        }

        return bm25Ranked.subList(0, Math.min(limit, bm25Ranked.size()));
    }

    private List<EvidenceChunk> rankByBm25(List<EvidenceChunk> docs, String query) {
        Map<String, Integer> queryTerms = extractTermFrequencies(query);
        if (queryTerms.isEmpty()) {
            return List.of();
        }

        int nDocs = docs.size();
        List<Map<String, Integer>> docTermMaps = new ArrayList<>(nDocs);
        List<Integer> docLengths = new ArrayList<>(nDocs);
        Map<String, Integer> docFreq = new HashMap<>();
        double totalLen = 0.0;

        for (EvidenceChunk doc : docs) {
            Map<String, Integer> tfMap = extractTermFrequencies(doc.content());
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
                double termWeight = term.length() >= 2 ? 1.25 : 0.65;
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

    private Map<String, Integer> extractTermFrequencies(String text) {
        Map<String, Integer> tf = new HashMap<>();
        if (text == null || text.isBlank()) {
            return tf;
        }
        String lower = text.toLowerCase(Locale.ROOT);

        // 1. 提取数学公式符号与希腊字母（如 f'(ξ)、[a,b]、(0,2)、φ、ξ）
        Matcher mathMatcher = MATH_EXPRESSION_PATTERN.matcher(lower);
        while (mathMatcher.find()) {
            String token = mathMatcher.group().replaceAll("\\s+", "");
            if (!token.isEmpty()) {
                tf.merge("math:" + token, 2, Integer::sum);
            }
        }

        // 2. 提取连续中文字符 2-gram 与英文数字词元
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
}
