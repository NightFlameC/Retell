package com.retell.ai.gateway;

import com.retell.ai.common.AiException;

/**
 * 流式模型输出回调处理器。
 */
public interface LlmStreamHandler {

    void onDelta(String textDelta);

    void onComplete(LlmResult result);

    void onError(AiException error);

    default boolean isCancelled() {
        return false;
    }
}
