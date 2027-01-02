package com.retell.ai.rag;

import java.util.List;
import java.util.UUID;

/**
 * 知识库 RAG 检索接口（归属工作包 C，《回讲_技术实现文档_v1.0.md》6.3 & 6.4 节）。
 */
public interface RetrievalService {

    List<EvidenceChunk> search(
            UUID userId,
            String courseId,
            String sessionId,
            String query,
            int topK
    );
}
