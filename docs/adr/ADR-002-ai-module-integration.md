# ADR-002：合入工作包 C 的 AI 编排模块

- 状态：已采纳并完成本地验证
- 日期：2027-01-02
- 关联：`feat/C-ai-orchestration`、`integrate/cloud-ai`

## 背景

B 的云端 MVP 先建立了真实课程/素材/任务/证据数据链路；C 在独立分支提交了 QA、回讲、出题/作答、Mock/DeepSeek 网关、评测等 AI 编排代码。两条分支都基于初始提交，C 分支没有构建工程文件和应用配置，且其 JDBC 适配器假设了与 B 不同的表结构。直接拼接会导致 Bean 冲突、AI 无法读取真实课次和持久化失败。

## 决策

1. **保留 C 的模块边界和算法实现**：不重写其专家/编排/状态机，只在 `com.retell.bridge` 注册 B 的端口实现。
2. **JWT 用户身份**：`CurrentUserProvider` 读取 B 的 Spring Security `UserPrincipal.id()`，不信任请求体中的 user_id。
3. **真实课次归属**：`DatabaseCourseAccessPort` 通过 `SessionService.require` 校验资源归属；越权映射为 AI 模块的 404 `NOT_FOUND`，不泄露是否存在。
4. **知识点投影**：当前数据模型没有独立知识点表。AI 端使用的 `kp-1…kp-N` 是“最新成功任务的 4 段转写”的透明临时投影（N ≤ 4）。无成功任务时提供两条明确标注“待生成证据”的联调占位。后续有真实知识点抽取/确认后替换投影实现。
5. **持久化**：Flyway V2 建 C 的 5 张表，`retell.ai.storage=jdbc` 启用持久化。C 的 JDBC 读证据查询改为读取 B 的真实列，并沿 `knowledge_chunks.job_id → analysis_jobs → sessions → courses.owner_id` 校验，只取最新成功任务。
6. **向量分支降级**：V1 知识切片没有 embedding 列，JDBC 适配器的向量候选返回空，检索使用 C 的 BM25/公式分支。保留未来启用 pgvector 的迁移空间，不虚报当前具备向量检索。
7. **SSE 鉴权**：Spring Security 默认不重新执行 ASYNC dispatch 的 JWT 过滤器，导致 C 的 SSE 在异步完成时被 403 拒绝。`JwtAuthenticationFilter` 对 async dispatch 重新解析同一 Bearer 令牌；请求初始仍必须已认证。
8. **错误信封与请求 ID 隔离**：AI 异常器仅作用于 `com.retell.ai`、优先级最高；B 的全局处理降为最低。B 的 RequestIdFilter 同时写入 C 读取的 attribute/MDC 名称。
9. **Mock 优先**：默认 `LLM_MODE=mock` 且无 DeepSeek key。live 代码保留但未用真实密钥验证；评测文档中数字来自 C 的 Mock 基线与固定样例，不代表真实模型或学习效果。

## 后果

- AI 接口现在可走真实 JWT、真实课次归属、真实 B 的 Mock 转写/切片，数据存入 PostgreSQL。
- 回讲/出题/作答的 Mastery 仍为内存适配器（重启会丢状态）；Recap 自动联动未启用；AI 多轮 SSE 和出题尚未做 Web UI。
- 知识点投影是最小联调方案，不等同于真实知识图谱或老师确认的知识点。
- 真实 DeepSeek live、真实 ASR/OCR、pgvector、Redis 分布式状态、Docker 运行仍需后续独立验证。
