package com.retell.ai.gateway;

/**
 * 模型能力等级路由分类（技术实现文档 7.2 & 7.3）：
 * - FAST：在线低延迟场景（deepseek-flash）
 * - DEEPSEEK_PRO：离线重活/复杂推理场景（deepseek-v4-pro）
 */
public enum ModelClass {
    FAST,
    DEEPSEEK_PRO
}
