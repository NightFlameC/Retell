# Open Questions & Cross-Module Integration Notes

> 状态更新：2027-01-02。合并工作包 C 的 `feat/C-ai-orchestration` 后，原 C 侧对接清单中已经由 B 落地的部分标为已完成，未完成部分保留。

## 1. 需要团队/用户决定

- [ ] 云资源最终来源：老师华为云资助、学生优惠还是团队自行购买？预算、租用时长、付款/续费由谁负责？
- [ ] 域名、HTTPS、ICP 备案：是否已有可用域名？由学校/老师还是团队购买？没有域名时先以本地 Compose/录屏评审为保底。
- [ ] 云端部署最终负责人：按本次任务要求由当前执行者完成云端业务/数据与部署文件，实际服务器操作需团队确认。
- [ ] 真实模型上线授权与密钥：当前默认 `LLM_MODE=mock`，不调用 DeepSeek；切换 live 前需确认账户、预算、数据政策和测试。
- [ ] 真实 Worker/ASR/OCR 的负责人与排期；本仓库 Worker 仍是明确标注的 Mock。
- [ ] 初赛提交是否包含 Beta/视频；当前代码不等同于官方初赛材料全部完成。

## 2. 工作包 C → B 对接状态（2027-01-02 合并时审查）

### 2.1 API 路径前缀

C 的控制器映射为 `${retell.api.prefix:/api/v1}/ai/...`。B 的业务接口同样以 `/api/v1` 开头且没有设置全局 `server.servlet.context-path`，因此无需额外前缀配置，路径对齐为：

- `POST /api/v1/ai/qa`（SSE；`?stream=false` 返回 JSON）
- `POST /api/v1/ai/teachback`、`POST /api/v1/ai/teachback/{id}/turns`、`POST /api/v1/ai/teachback/{id}/finish`
- `POST /api/v1/ai/questions/generate`、`POST /api/v1/ai/attempts`

同 `/api/v1/ai/**` 的请求仍由 B 的 JWT 安全过滤保护；内部 Worker 回调路径独立。

### 2.2 跨模块端口桥接（已由 B 注册）

`com.retell.bridge.CloudAiBridgeConfiguration` 注册以下 `@Primary` Bean：

1. `CurrentUserProvider`：直接读取 B 的 Spring Security `UserPrincipal.id()`，不再依赖 C 的反射默认实现。已验证 JWT 登录后 AI 接口能读取当前用户。
2. `CourseAccessPort`：`DatabaseCourseAccessPort` 通过 `SessionService` 校验真实课次归属；知识点是“最新成功任务的转写片段”的透明投影，ID 为 `kp-1…kp-N`。尚无成功任务时提供两条明确标注“待生成证据”的联调占位，不把它们当作真实课程知识。

仍然使用 C 提供的内存实现/无操作实现：

- `MasteryPort`：当前掌握状态仅在进程内；真实掌握表和 SRS 属于后续阶段。
- `SessionInsightPort`：当前为 No-op；尚未把 AI Recap 自动回写课堂小结。
- `QueryEmbeddingPort`：当前 Disabled；不声称已具备真实向量检索。

### 2.3 持久化与迁移

- 合并时新增 `services/backend/src/main/resources/db/migration/V2__ai_orchestration.sql`，创建 `teachback_sessions`、`teachback_turns`、`questions`、`attempts`、`llm_calls` 五张表。
- `application.yml` 默认 `retell.ai.storage=jdbc`，启用 `JdbcAiPersistenceAdapter`；测试仍可用内存适配器。
- B 原有 `knowledge_chunks` 使用 `text/source_refs` 的轻量表结构，而 C 原适配器假设 `content/segment_id/start_ms/end_ms/embedding`。整合时已将适配器的只读查询改为 B 的真实列，并从 `analysis_jobs → sessions → courses.owner_id` 校验归属、仅取最新成功任务。
- 当前 `knowledge_chunks` 没有向量列。C 的向量检索分支在 JDBC 适配器中暂时返回空候选，混合检索退化到 BM25/公式分支；不宣称当前已完成 pgvector 语义检索。若后续启用嵌入，应新增迁移、填充任务和嵌入维度约定。

### 2.4 AI 配置/环境变量

`.env.example` 与 Compose 已加入并由后端读取：

- `LLM_MODE=mock`（默认；`live` 才会尝试 DeepSeek）
- `AI_STORAGE=jdbc`
- `SEED_DEMO=false`（使用真实演示课程的 Mock 分析结果作为证据；C 内存演示种子仅用于其单测）
- `ALLOW_ANONYMOUS_DEMO=false`
- `DEEPSEEK_API_KEY=`（默认空；仅后端持有，mock 下不需要）
- `DEEPSEEK_BASE_URL=https://api.deepseek.com`
- `DEEPSEEK_MODEL_FAST=deepseek-flash`
- `DEEPSEEK_MODEL_PRO=deepseek-v4-pro`

未设置真实密钥或使用旧文档的 `session_id=uuid-session / kp-1` 示例时，不应期待旧内存演示数据存在；联调请使用 B 建立的课次 UUID（演示课次 `00000000-0000-4000-8000-000000000201`）与数据库投影的 `kp-编号`。

## 3. 技术债务 / 上线前补齐

- [ ] refresh token / 邮箱验证 / 登录限流 / 找回密码；当前只有 24 小时访问令牌。
- [ ] 内容安全扫描、文件内容类型复核、限流与配额。
- [ ] 生产 profile 禁止默认开发密钥与 demo 账号；当前由 `.env` 覆盖并文档警告。
- [ ] 在具备 Docker 的机器实际跑通 `docker compose up --build`，验证 Nginx/MinIO 公网地址与 TLS。当前本机无 Docker 引擎。
- [ ] 真实模型/ASR/OCR 的准确率、延迟、成本、数据政策和学习效果；不要将 Mock 评测或固定样例写成真实效果。
- [ ] 为真实课堂规模评估数据库备份、监控告警、成本上限与数据保留/删除 SLA。
- [ ] 用 AI 模块真实持久化表做重启恢复、并发/幂等/失败降级和真实 DeepSeek live 模式测试；本次只验证 Mock 联调。
- [ ] 真正实现 pgvector 嵌入、Mastery 持久化、SessionInsight 自动生成 Recap 和完整回讲/出题前端。

## 4. 已完成/已澄清

- [x] 仓库建立：`https://github.com/NightFlameC/Retell`，默认分支 `main`；合并前上游仅有初始提交，C 侧已有 `feat/C-ai-orchestration` 分支（3 个提交、82 个文件）。
- [x] 云端业务/数据 MVP 与 Mock Worker/前端生产构建、端到端与可靠性测试。
- [x] AI 分支与云端 MVP 合并后，后端 31 个测试全部通过（含 C 的 22 个单元测试与 3 个 MockMvc 测试、B 的 6 个测试）。
- [x] 默认 Mock AI 场景不依赖付费 API 或真实密钥；真实模型能力保留为可切换实现，需独立验证。
- [x] 真实 Android 客户端、离线多端同步等不在本仓库当前范围。
