# AI 编排与智能体模块（工作包 C）开发与联调指南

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
├── common/                                  # 响应/错误信封、SSE 心跳与断连取消、限流、轻量 JSON & Schema 校验器
├── config/                                  # AiProperties、AiModuleConfiguration 自动装配
├── gateway/                                 # LlmGateway、DeepSeekLlmGateway、MockLlmGateway、ResilientLlmGateway（熔断/重试/降级/审计）
├── orchestrator/                            # AiOrchestrator、TeachbackStateMachine、StructuredOutputExecutor
├── expert/                                  # QaExpert、TeachbackExpert、QuizExpert、RecapExpert、ReviewExpert
├── prompt/                                  # PromptLoader、PromptTemplate（单遍防注入渲染）
├── rag/                                     # RetrievalService、DefaultRetrievalService、CitationValidator
├── qa/                                      # POST /api/v1/ai/qa（SSE + ?stream=false 降级）
├── teachback/                               # POST /api/v1/ai/teachback、/{id}/turns（SSE）、/{id}/finish
├── quiz/                                    # POST /api/v1/ai/questions/generate、POST /api/v1/ai/attempts
├── port/                                    # 与 B 模块对接的 SPI 端口及内存/JDBC 适配器
└── eval/                                    # AiEvaluationRunner（12 条初赛黄金路径基准评测）
```

---

## 2. 模式切换（Mock vs DeepSeek Live）

### 2.1 Mock 模式（默认，零网络依赖联调）
```bash
export LLM_MODE=mock
export SEED_DEMO=true
```
- 所有 `/api/v1/ai/**` 接口均可直接返回确定性结构化数据与真实 SSE 流事件（`meta` → `delta` → `done`）。
- 预置演示课堂 `session_id`: `uuid-session`（或 `11111111-1111-1111-1111-111111111101`），预置知识点：`kp-1`、`kp-2`。

### 2.2 DeepSeek Live 模式（真实大模型调用 + 故障自动降级）
```bash
export LLM_MODE=live
export DEEPSEEK_API_KEY=sk-your-deepseek-key
export DEEPSEEK_BASE_URL=https://api.deepseek.com
export DEEPSEEK_MODEL_FAST=deepseek-flash
export DEEPSEEK_MODEL_PRO=deepseek-v4-pro
```
- 在线接口（QA / 回讲 / 单题生成与评分）路由至 `deepseek-flash`；离线重活（课堂脉络 `RecapExpert` / 学情规划 `ReviewExpert`）路由至 `deepseek-v4-pro`。
- 对 `429 / 500 / 502 / 503 / 504` 自动执行指数退避 + Jitter 重试（默认最多 3 次）；对 `400 / 401 / 402 / 422` 不盲目重试。
- 默认开启 `retell.ai.fallback-to-mock=true`：演示现场若网络波动或限流熔断，自动无缝降级至 `MockLlmGateway` 并在 `llm_calls` 表记录 `DEGRADED` 与降级原因；如需严格报错可将 `retell.ai.fallback-to-mock` 设为 `false`。

---

## 3. 接口黄金路径冒烟示例（curl）

> 假设已通过 B 模块 `/api/v1/auth/login` 取得 `<JWT>`（或在本地独立联调配置下开启 `retell.ai.allow-anonymous-demo=true`）：

```bash
# 1. 课程答疑（SSE 流式）
curl -N -X POST http://localhost:8080/api/v1/ai/qa \
  -H "Authorization: Bearer <JWT>" \
  -H "Content-Type: application/json" \
  -H "Accept: text/event-stream" \
  -d '{"session_id":"uuid-session","question":"老师这里为什么少了个负号？","knowledge_point_id":"kp-2"}'

# 2. 创建回讲
curl -X POST http://localhost:8080/api/v1/ai/teachback \
  -H "Authorization: Bearer <JWT>" \
  -H "Content-Type: application/json" \
  -d '{"session_id":"uuid-session","knowledge_point_id":"kp-1","self_rating":4}'

# 3. 提交一轮回讲（SSE 流式）
curl -N -X POST http://localhost:8080/api/v1/ai/teachback/<TEACHBACK_ID>/turns \
  -H "Authorization: Bearer <JWT>" \
  -H "Content-Type: application/json" \
  -H "Accept: text/event-stream" \
  -d '{"content":"因为闭区间不连续的话可能取不到最大值和最小值","input_mode":"TEXT","help_level":"AUTO"}'

# 4. 结束回讲并获取总结
curl -X POST http://localhost:8080/api/v1/ai/teachback/<TEACHBACK_ID>/finish \
  -H "Authorization: Bearer <JWT>" \
  -H "Content-Type: application/json" \
  -d '{}'

# 5. 生成巩固题（公开响应不含 answer 和 rubric）
curl -X POST http://localhost:8080/api/v1/ai/questions/generate \
  -H "Authorization: Bearer <JWT>" \
  -H "Content-Type: application/json" \
  -d '{"session_id":"uuid-session","knowledge_point_id":"kp-1","count":1,"type":"AUTO","difficulty":"MEDIUM"}'

# 6. 提交独立作答获取评分、错因与掌握度更新
curl -X POST http://localhost:8080/api/v1/ai/attempts \
  -H "Authorization: Bearer <JWT>" \
  -H "Content-Type: application/json" \
  -d '{"question_id":"<QUESTION_ID>","answer":"函数在闭区间 [0,2] 连续且开区间 (0,2) 可导，令 2ξ+2=4 得 ξ=1","help_level":"L0"}'
```
