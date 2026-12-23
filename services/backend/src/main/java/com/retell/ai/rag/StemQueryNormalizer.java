package com.retell.ai.rag;

import java.util.List;
import java.util.Locale;

/**
 * 理工科课堂查询标准化与同义概念扩展器：
 * 1. 将学生全角输入的数学括号、运算符、导数撇号统一为标准半角形式（如 "ｆ′（ξ）" -> "f'(ξ)"，"［ａ，ｂ］" -> "[a,b]"）；
 * 2. 针对大学生口语提问与教材术语之间的表达鸿沟（如“减号”<->“负号”、“最值”<->“最大值/最小值/极值”、“写错了”<->“少了一个”）
 *    做轻量无损同义词扩展，提升课堂口述录音与 PPT 讲义的联合召回率。
 */
public final class StemQueryNormalizer {

    private static final List<SynonymRule> SYNONYM_RULES = List.of(
            new SynonymRule(List.of("减号", "负号"), "负号 减号"),
            new SynonymRule(List.of("最值"), "最大值 最小值 极值"),
            new SynonymRule(List.of("尖点", "折点"), "尖点 不可导"),
            new SynonymRule(List.of("割线", "端点连线"), "割线 平行 切线"),
            new SynonymRule(List.of("写错", "印错", "勘误", "漏写"), "少了一个 修正"),
            new SynonymRule(List.of("不连续", "间断"), "连续 跳跃间断")
    );

    private StemQueryNormalizer() {
    }

    public static String normalizeSymbols(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            // 全角 ASCII（FF01~FF5E）转半角（0021~007E）
            if (c >= 0xFF01 && c <= 0xFF5E) {
                sb.append((char) (c - 0xFEE0));
                continue;
            }
            switch (c) {
                case '′', '’', '‘', '`' -> sb.append('\'');
                case '−', '—', '–' -> sb.append('-');
                case '【' -> sb.append('[');
                case '】' -> sb.append(']');
                case '\u3000' -> sb.append(' ');
                default -> sb.append(c);
            }
        }
        return sb.toString().toLowerCase(Locale.ROOT).trim();
    }

    public static String normalizeAndExpandQuery(String rawQuery) {
        String norm = normalizeSymbols(rawQuery);
        if (norm.isEmpty()) {
            return "";
        }
        StringBuilder expanded = new StringBuilder(norm);
        for (SynonymRule rule : SYNONYM_RULES) {
            for (String trigger : rule.triggers()) {
                if (norm.contains(trigger)) {
                    expanded.append(' ').append(rule.expansion());
                    break;
                }
            }
        }
        return expanded.toString();
    }

    private record SynonymRule(List<String> triggers, String expansion) {
    }
}
