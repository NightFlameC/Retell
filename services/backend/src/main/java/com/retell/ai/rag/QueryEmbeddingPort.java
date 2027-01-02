package com.retell.ai.rag;

import java.util.List;
import java.util.Optional;

/**
 * 向量化查询可选扩展端口（P1 真实向量检索接入点）。
 * 初赛 P0 默认无需配置（自动走 BM25 + 数学公式词元检索）；
 * 当区域赛接入 BGE-M3 或远程 Embedding 服务时，只需注册本接口的 @Bean 即可激活混合 RRF 检索。
 */
public interface QueryEmbeddingPort {

    Optional<List<Double>> embedQuery(String queryText);

    class DisabledQueryEmbeddingAdapter implements QueryEmbeddingPort {
        @Override
        public Optional<List<Double>> embedQuery(String queryText) {
            return Optional.empty();
        }
    }
}
