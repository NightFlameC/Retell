# AI 编排与智能体模块（工作包 C）开发、技术亮点与联调指南

> **2027-01-02 合并后的实际联调说明（优先阅读）**
> - 本指南保留工作包 C 的设计说明。分支已合并进云端后端，实际运行参数以根 README、`docs/adr/ADR-002-ai-module-integration.md` 与 `docs/open-questions.md` 为准。
> - 默认 `LLM_MODE=mock`、`AI_STORAGE=jdbc`、`SEED_DEMO=false`，不需要真实 DeepSeek 密钥；live 模式未用真实密钥验证。
> - 请使用 B 的真实课次，例如演示课次 `00000000-0000-4000-8000-000000000201`；可回讲知识点来自最新成功 Mock 任务的转写投影 `kp-1…kp-N`。旧示例里的 `uuid-session`/内存种子只用于 C 自身单元测试，在运行中的整合应用中不可用。
> - 当前未启用 pgvector/Redis 适配器；向量候选为空，BM25/公式检索和 Mock 编排可用。完整自动化回归见 `scripts/ai_smoke.py`。

## 1. 目录清单与所有权边界

本模块严格限定在工作包 C 负责的路径内，未侵入 A/B/D 的独占目录：

```text
packages/contracts/schemas/
├── ai-qa.json                               # 课程答疑输出 Schema
├── ai-teachback.json                        # 回讲轮次与总结输出 Schema
├── ai-question.json                         # 出题内部输出 Schema（含服务端 rubric/answer）
├── ai-attempt.json                          # 作答评分输出 Schema
└── ai-recap.json                            # 课堂脉络与冲突发现项输出 Schema

services/backend/src/main/resources/prompts/
├── qa/v1.md                                 # 课程答疑 Prompt v1（两段式流式 + 防注入）
├── teachback/v1.md                          # 小惑回讲教练 Prompt v1（L0-L3 梯度 + 状态机）
├── quiz/v1.md                               # 出题与评分诊断 Prompt v1
├── recap/v1.md                              # 课堂脉络整理 Prompt v1
└── review/v1.md                             # 学情学习负债规划 Prompt v1

services/backend/src/main/java/com/retell/ai/
├── common/                                  # 响应/错误信封、SSE 心跳与断连取消、24h Idempotency-Key 幂等、限流、JSON & Schema 校验器
├── config/                                  # AiProperties、AiModuleConfiguration 自动装配
├── gateway/                                 # LlmGateway、DeepSeekLlmGateway（Retry-After 退避）、情境感知 MockLlmGateway、ResilientLlmGateway
├── orchestrator/                            # AiOrchestrator、苏格拉底多维追问 TeachbackStateMachine、StructuredOutputExecutor
├── expert/                                  # QaExpert、TeachbackExpert（滚动窗口压缩）、QuizExpert（判分不变量校准）、RecapExpert、ReviewExpert
├── prompt/                                  # PromptLoader、PromptTemplate（单遍防注入渲染）
├── rag/                                     # BM25+公式词元+pgvector RRF 混合检索、ContextWindowBuilder 防逃逸裁剪、CitationValidator
├── qa/                                      # POST /api/v1/ai/qa（SSE + 5 分钟课程级缓存 + ?stream=false 降级）
├── teachback/                               # POST /api/v1/ai/teachback、/{id}/turns（SSE）、/{id}/finish
├── quiz/                                    # POST /api/v1/ai/questions/generate、POST /api/v1/ai/attempts
├── port/                                    # 与 B 模块对接的 SPI 端口及内存/JDBC（含 pgvector 余弦相似度）适配器
└── eval/                                    # AiEvaluationRunner（18 条初赛黄金路径基准评测 + Markdown 报告导出）
```

---

## 2. 核心技术亮点（可直接提炼用于初赛《项目计划书》）

1. **理工科混合 RAG 与零幻觉引用闭环**：
   - 采用 **Okapi BM25（k1=1.5, b=0.75）+ 数学公式与希腊字母特征保留（如 `f'(ξ)`、`φ(x)`、`[a,b]`）+ `pgvector` 余弦检索 RRF（Reciprocal Rank Fusion）倒数秩融合**。
   - `CitationValidator` 对模型生成的每条引用强制对照本次召回的 `EvidenceChunk` 做存在性核验，伪造 `chunk_id` / `asset_id` 100% 过滤；无证据时零 Token 消耗直接返回 `unsupported=true`。
2. **两段式零泄漏 SSE 流式协议**：
   - 创新采用 `自然语言正文流 + <<<META_JSON>>> 元数据尾块` 协议，配合 `DelimiterStreamExtractor` 滑动尾窗缓冲，使前端实时接收纯净中文增量 `delta`（绝不出现半截 JSON 花括号），并在 `done` 事件原子交付经 Schema 校验的结构化元数据；客户端断连时立即关闭上游 HTTP 流终止计费。
3. **教学法驱动的苏格拉底回讲状态机**：
   - 首问随学生自评（`self_rating` 1~5）自适应切换直观引导或反例边界挑战；
   - 多轮对话沿 `EXPLAIN → BOUNDARY → EXAMPLE → EVIDENCE → TRANSFER` 动态推进追问维度，并对超过 6 轮的长会话执行滚动摘要压缩；
   - 硬性锁定 **“L3 完整讲解当轮禁完结（`is_final=false`）+ 下一轮强制回落 L0 重新验证”** 与 **“L2/L3 提示作答禁止直升 `MASTERED`”** 的防虚假掌握闭环。
4. **纵深提示词注入防御与工程韧性**：
   - `ContextWindowBuilder` 对不可信 OCR/ASR 文本与学生输入自动净化闭合标签逃逸（`</evidence>`、`</student_answer>`）与分隔符伪造（`<<<META_JSON>>>`），并按单块/总预算智能按句截断。
   - 全链路具备 `Idempotency-Key` 24 小时幂等保护、5 分钟课程级问答缓存、`Retry-After` 感知退避重试、60 秒熔断器及 Live → Mock 故障自动无缝降级（审计记入 `llm_calls`）。

---

## 3. 模式切换（Mock vs DeepSeek Live）

### 3.1 Mock 模式（默认，零网络依赖联调；下列环境变量为 C 分支原始说明）
```bash
export LLM_MODE=mock
export SEED_DEMO=true
```
- 预置演示课堂 `session_id`: `uuid-session`（或 `11111111-1111-1111-1111-111111111101`），预置知识点：`kp-1`、`kp-2`。

### 3.2 DeepSeek Live 模式（真实大模型调用 + 故障自动降级）
```bash
export LLM_MODE=live
export DEEPSEEK_API_KEY=sk-your-deepseek-key
export DEEPSEEK_BASE_URL=https://api.deepseek.com
export DEEPSEEK_MODEL_FAST=deepseek-flash
export DEEPSEEK_MODEL_PRO=deepseek-v4-pro
```

---

## 4. 接口黄金路径冒烟示例（curl）

```bash
# 1. 课程答疑（SSE 流式）
curl -N -X POST http://localhost:8080/api/v1/ai/qa \
  -H "Authorization: Bearer <JWT>" \
  -H "Content-Type: application/json" \
  -H "Accept: text/event-stream" \
  -d '{"session_id":"uuid-session","question":"老师这里为什么少了个负号？","knowledge_point_id":"kp-2"}'

# 2. 创建回讲（支持 Idempotency-Key 24 小时幂等）
curl -X POST http://localhost:8080/api/v1/ai/teachback \
  -H "Authorization: Bearer <JWT>" \
  -H "Idempotency-Key: 550e8400-e29b-41d4-a716-446655440001" \
  -H "Content-Type: application/json" \
  -d '{"session_id":"uuid-session","knowledge_point_id":"kp-1","self_rating":5}'

# 3. 提交一轮回讲（SSE 流式）
curl -N -X POST http://localhost:8080/api/v1/ai/teachback/<TEACHBACK_ID>/turns \
  -H "Authorization: Bearer <JWT>" \
  -H "Content-Type: application/json" \
  -H "Accept: text/event-stream" \
  -d '{"content":"因为闭区间不连续的话可能取不到最大值和最小值","input_mode":"TEXT","help_level":"AUTO"}'

# 4. 结束回讲并获取总结（天然幂等）
curl -X POST http://localhost:8080/api/v1/ai/teachback/<TEACHBACK_ID>/finish \
  -H "Authorization: Bearer <JWT>" \
  -H "Content-Type: application/json" \
  -d '{}'

# 5. 生成巩固题（公开响应不含 answer 和 rubric）
curl -X POST http://localhost:8080/api/v1/ai/questions/generate \
  -H "Authorization: Bearer <JWT>" \
  -H "Idempotency-Key: 550e8400-e29b-41d4-a716-446655440002" \
  -H "Content-Type: application/json" \
  -d '{"session_id":"uuid-session","knowledge_point_id":"kp-1","count":1,"type":"AUTO","difficulty":"MEDIUM"}'

# 6. 提交独立作答获取评分、错因与掌握度更新
curl -X POST http://localhost:8080/api/v1/ai/attempts \
  -H "Authorization: Bearer <JWT>" \
  -H "Idempotency-Key: 550e8400-e29b-41d4-a716-446655440003" \
  -H "Content-Type: application/json" \
  -d '{"question_id":"<QUESTION_ID>","answer":"函数在闭区间 [0,2] 连续且开区间 (0,2) 可导，令 2ξ+2=4 得 ξ=1","help_level":"L0"}'
```
