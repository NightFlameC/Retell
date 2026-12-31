package com.retell.ai.gateway;

/**
 * 全系统唯一的大语言模型出口（《回讲_技术实现文档_v1.0.md》7.2 节）。
 * 所有专家节点只依赖本接口，严禁在业务代码中硬编码 HTTP 或 SDK 调用。
 */
public interface LlmGateway {

    LlmResult complete(LlmRequest request);

    void stream(LlmRequest request, LlmStreamHandler handler);

    String resolveModel(ModelClass modelClass);
}
