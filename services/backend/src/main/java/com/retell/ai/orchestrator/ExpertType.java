package com.retell.ai.orchestrator;

/**
 * 五大专家节点类型枚举（《回讲_技术实现文档_v1.0.md》6.4 节）。
 */
public enum ExpertType {
    RECAP("recap"),
    QA("qa"),
    TEACHBACK("teachback"),
    QUIZ("quiz"),
    REVIEW("review");

    private final String code;

    ExpertType(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
