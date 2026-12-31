package com.retell.ai.eval;

import com.retell.ai.config.AiProperties;
import com.retell.ai.gateway.LlmGateway;
import com.retell.ai.gateway.ResilientLlmGateway;
import com.retell.ai.port.AiPersistencePort;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * AI 运行时可观测性、专家级 P50/P95 延迟统计与 DeepSeek V4 官方峰谷计费成本估算服务
 * （落实《回讲_技术实现文档_v1.0.md》7.1 & 7.6 节成本管控与排障要求；仅作为内部 Service Bean 暴露，不私自新增公开 REST 路径）。
 *
 * 官方费率基准（2026-12，按每百万 Token 美元计，非缓存命中上限估算）：
 * - 高峰时段（UTC 周一至周五 01:00–04:00 及 06:00–10:00）：
 *   - deepseek-flash：输入 $0.30 / 1M，输出 $1.20 / 1M
 *   - deepseek-v4-pro：输入 $1.32 / 1M，输出 $3.96 / 1M
 * - 错峰半价时段（其余全部 UTC 时段及周末全天）：
 *   - deepseek-flash：输入 $0.15 / 1M，输出 $0.60 / 1M
 *   - deepseek-v4-pro：输入 $0.66 / 1M，输出 $1.98 / 1M
 */
public class AiDiagnosticsService {

    private final AiPersistencePort persistencePort;
    private final AiProperties properties;
    private final LlmGateway llmGateway;

    public AiDiagnosticsService(
            AiPersistencePort persistencePort,
            AiProperties properties,
            LlmGateway llmGateway
    ) {
        this.persistencePort = persistencePort;
        this.properties = properties;
        this.llmGateway = llmGateway;
    }

    public DiagnosticsSnapshot summarizeRecentCalls(int sampleLimit) {
        List<AiPersistencePort.LlmCallRecord> calls = persistencePort.listRecentLlmCalls(Math.max(1, sampleLimit));
        int total = calls.size();
        int succeeded = 0;
        int degraded = 0;
        int failed = 0;
        long totalPromptTokens = 0L;
        long totalCompletionTokens = 0L;
        double estimatedUsd = 0.0;

        Map<String, List<Long>> latenciesByExpert = new LinkedHashMap<>();
        Map<String, Long> tokensByExpert = new LinkedHashMap<>();

        for (AiPersistencePort.LlmCallRecord c : calls) {
            switch (c.status() == null ? "" : c.status().toUpperCase(Locale.ROOT)) {
                case "SUCCEEDED" -> succeeded++;
                case "DEGRADED" -> degraded++;
                default -> failed++;
            }
            totalPromptTokens += c.promptTokens();
            totalCompletionTokens += c.completionTokens();

            if ("live".equalsIgnoreCase(c.mode())) {
                estimatedUsd += estimateSingleCallUsd(
                        c.model(),
                        c.promptTokens(),
                        c.completionTokens(),
                        c.createdAt()
                );
            }

            String exp = c.expert() != null ? c.expert() : "unknown";
            latenciesByExpert.computeIfAbsent(exp, k -> new ArrayList<>()).add(c.latencyMs());
            tokensByExpert.merge(exp, (long) c.promptTokens() + c.completionTokens(), Long::sum);
        }

        Map<String, ExpertMetrics> expertStats = new LinkedHashMap<>();
        for (Map.Entry<String, List<Long>> entry : latenciesByExpert.entrySet()) {
            List<Long> sorted = new ArrayList<>(entry.getValue());
            Collections.sort(sorted);
            long p50 = percentile(sorted, 0.50);
            long p95 = percentile(sorted, 0.95);
            expertStats.put(entry.getKey(), new ExpertMetrics(
                    sorted.size(),
                    p50,
                    p95,
                    tokensByExpert.getOrDefault(entry.getKey(), 0L)
            ));
        }

        boolean circuitOpen = (llmGateway instanceof ResilientLlmGateway rg) && rg.isCircuitOpen();

        return new DiagnosticsSnapshot(
                properties.getLlmMode(),
                circuitOpen,
                total,
                succeeded,
                degraded,
                failed,
                totalPromptTokens,
                totalCompletionTokens,
                Math.round(estimatedUsd * 1_000_000.0) / 1_000_000.0,
                expertStats
        );
    }

    public static double estimateSingleCallUsd(
            String model,
            int promptTokens,
            int completionTokens,
            Instant timestampUtc
    ) {
        boolean peak = isDeepSeekPeakHourUtc(timestampUtc != null ? timestampUtc : Instant.now());
        boolean isPro = model != null && model.toLowerCase(Locale.ROOT).contains("pro");

        double inputRatePerMillion;
        double outputRatePerMillion;
        if (isPro) {
            inputRatePerMillion = peak ? 1.32 : 0.66;
            outputRatePerMillion = peak ? 3.96 : 1.98;
        } else {
            inputRatePerMillion = peak ? 0.30 : 0.15;
            outputRatePerMillion = peak ? 1.20 : 0.60;
        }

        return (promptTokens / 1_000_000.0) * inputRatePerMillion
                + (completionTokens / 1_000_000.0) * outputRatePerMillion;
    }

    public static boolean isDeepSeekPeakHourUtc(Instant instant) {
        ZonedDateTime utc = instant.atZone(ZoneOffset.UTC);
        DayOfWeek dow = utc.getDayOfWeek();
        if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) {
            return false;
        }
        int hour = utc.getHour();
        return (hour >= 1 && hour < 4) || (hour >= 6 && hour < 10);
    }

    private static long percentile(List<Long> sortedAsc, double p) {
        if (sortedAsc.isEmpty()) {
            return 0L;
        }
        int idx = (int) Math.ceil(p * sortedAsc.size()) - 1;
        idx = Math.max(0, Math.min(sortedAsc.size() - 1, idx));
        return sortedAsc.get(idx);
    }

    public record ExpertMetrics(
            int callCount,
            long p50LatencyMs,
            long p95LatencyMs,
            long totalTokens
    ) {
    }

    public record DiagnosticsSnapshot(
            String configuredMode,
            boolean circuitBreakerOpen,
            int sampledCalls,
            int succeededCalls,
            int degradedCalls,
            int failedCalls,
            long totalPromptTokens,
            long totalCompletionTokens,
            double estimatedLiveCostUsd,
            Map<String, ExpertMetrics> perExpertMetrics
    ) {
    }
}
