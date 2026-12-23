package com.retell.ai.prompt;

import java.util.Map;

/**
 * 版本化 Prompt 模板实体。
 * 采用单遍扫描替换 {{var}} 占位符，确保学生输入中包含 {{...}} 时不会被二次展开（防御模板注入）。
 */
public record PromptTemplate(
        String expert,
        String version,
        String rawBody
) {
    public String render(Map<String, String> variables) {
        if (rawBody == null || rawBody.isEmpty() || variables == null || variables.isEmpty()) {
            return rawBody == null ? "" : rawBody;
        }
        StringBuilder out = new StringBuilder(rawBody.length() + 256);
        int i = 0;
        int len = rawBody.length();
        while (i < len) {
            int open = rawBody.indexOf("{{", i);
            if (open < 0) {
                out.append(rawBody, i, len);
                break;
            }
            int close = rawBody.indexOf("}}", open + 2);
            if (close < 0) {
                out.append(rawBody, i, len);
                break;
            }
            out.append(rawBody, i, open);
            String varName = rawBody.substring(open + 2, close).trim();
            String replacement = variables.getOrDefault(varName, "");
            out.append(replacement != null ? replacement : "");
            i = close + 2;
        }
        return out.toString();
    }
}
