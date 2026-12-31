package com.retell.ai.orchestrator;

/**
 * 回讲教练状态机阶段（严格对应《回讲_技术实现文档_v1.0.md》6.4 节状态图）：
 * [*] -> ASK -> WAIT_ANSWER -> EVALUATE -> (HINT | ASK | SUMMARY) -> [*]
 */
public enum TeachbackState {
    ASK,
    WAIT_ANSWER,
    EVALUATE,
    HINT,
    SUMMARY
}
