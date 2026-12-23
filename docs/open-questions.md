# Open Questions & Cross-Module Integration Notes

> 本文档按《回讲_参考目录结构_v1.0.md》第 8 & 9 节建立，用于记录跨模块联调契约、待 owner 确认项与推荐落地方案。

---

## 1. 工作包 C（AI 编排与智能体）→ 工作包 B（云端业务与数据）对接清单

### 1.1 API 路径前缀确认（@owner: B）
- **现状**：C 模块的 `QaController`、`TeachbackController`、`QuizController` 默认通过 `@RequestMapping("${retell.api.prefix:/api/v1}/ai...")` 映射到 `/api/v1/ai/**`。
- **对接方式**：
  - 若 B 的业务 Controller 同样采用方法/类级 `/api/v1/...`（即 `server.servlet.context-path` 为 `/`），**无需任何配置即可直接工作**。
  - 若 B 将全局 `server.servlet.context-path` 设为 `/api/v1`，只需在 `application.yml` 中配置 `retell.api.prefix: ""` 即可避免路径重复。

### 1.2 跨模块内部 Service 端口桥接（@owner: B）
C 模块严格未直接注入课程/文件的 Repository，并在 `com.retell.ai.port` 中提供了带 `@ConditionalOnMissingBean` 默认内存种子实现的四个解耦端口。B 模块准备就绪后，只需注册以下 `@Bean` 即可切换为真实数据库业务流：
1. `CurrentUserProvider`：当前已内置通过反射自动提取 Spring Security `Authentication` / `UserPrincipal`（支持 `UUID`、`String`、`getId()`、`getUserId()`、`getSubject()`）。若 B 的 JWT Principal 结构特殊，注册一个 `CurrentUserProvider` Bean 返回当前登录 `UUID` 即可。
2. `CourseAccessPort`：校验 `sessionId` 是否归属当前 `userId`，并返回课堂标题及 `knowledge_points` 信息。
3. `MasteryPort`：对应《技术实现文档》6.4 节 `MasteryService.applyAttempt(...)`；注意保持《接口规范》6.6 节硬约束——当 `help_level` 为 `L2` 或 `L3` 时，`mastery` 状态不得直接升为 `MASTERED`。
4. `SessionInsightPort`：对应 `SessionInsightService.saveRecap(...)`，离线任务（`AnalysisJobService`）需要生成课堂脉络时，可直接注入并调用 `AiOrchestrator.recap().generateAndSaveRecap(...)`。

### 1.3 Flyway `V1__init.sql` 中 C 模块 5 张表的建议字段定义（@owner: B）
数据库迁移脚本统一由 B 维护（`services/backend/src/main/resources/db/migration/V1__init.sql`）。当 B 建好以下表结构后，在配置中开启 `retell.ai.storage=jdbc` 即可让 `JdbcAiPersistenceAdapter` 自动接管持久化：

```sql
-- 1. 回讲会话表
CREATE TABLE IF NOT EXISTS teachback_sessions (
    id                  UUID PRIMARY KEY,
    user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    session_id          UUID NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,
    knowledge_point_id  VARCHAR(128) NOT NULL,
    self_rating         INT,
    status              VARCHAR(32) NOT NULL,              -- ACTIVE | COMPLETED
    state_machine_stage VARCHAR(32) NOT NULL,              -- ASK | WAIT_ANSWER | EVALUATE | HINT | SUMMARY
    summary_payload     JSONB,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 2. 回讲轮次表
CREATE TABLE IF NOT EXISTS teachback_turns (
    id                  UUID PRIMARY KEY,
    teachback_id        UUID NOT NULL REFERENCES teachback_sessions(id) ON DELETE CASCADE,
    turn_index          INT NOT NULL,
    role                VARCHAR(16) NOT NULL,              -- USER | ASSISTANT
    content             TEXT NOT NULL,
    question_type       VARCHAR(32),                       -- EXPLAIN | HINT | EXAMPLE | BOUNDARY | EVIDENCE | CORRECT | TRANSFER
    help_level          VARCHAR(16),                       -- L0 | L1 | L2 | L3
    input_mode          VARCHAR(16),                       -- TEXT | VOICE
    citations           JSONB NOT NULL DEFAULT '[]'::jsonb,
    is_final            BOOLEAN NOT NULL DEFAULT FALSE,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 3. AI 生成题目表（answer 与 rubric 仅存服务端，公开 API 不返回）
CREATE TABLE IF NOT EXISTS questions (
    id                  UUID PRIMARY KEY,
    user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    session_id          UUID NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,
    knowledge_point_id  VARCHAR(128) NOT NULL,
    type                VARCHAR(32) NOT NULL,              -- ISOMORPHIC | TRANSFER
    stem                TEXT NOT NULL,
    options             JSONB NOT NULL DEFAULT '[]'::jsonb,
    difficulty          VARCHAR(16) NOT NULL,              -- EASY | MEDIUM | HARD
    answer              TEXT NOT NULL,
    rubric              JSONB NOT NULL,
    citations           JSONB NOT NULL DEFAULT '[]'::jsonb,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 4. 学生独立作答与评分记录表
CREATE TABLE IF NOT EXISTS attempts (
    id                  UUID PRIMARY KEY,
    user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    question_id         UUID NOT NULL REFERENCES questions(id) ON DELETE CASCADE,
    knowledge_point_id  VARCHAR(128) NOT NULL,
    answer              TEXT NOT NULL,
    help_level          VARCHAR(16) NOT NULL DEFAULT 'L0',
    result              VARCHAR(32) NOT NULL,              -- CORRECT | PARTIAL | INCORRECT | UNCERTAIN
    score               DOUBLE PRECISION,
    feedback            TEXT NOT NULL,
    error_type          VARCHAR(32),                       -- PROCEDURE | CONCEPT | PREREQUISITE | READING | CALCULATION | EXPRESSION | NULL
    citations           JSONB NOT NULL DEFAULT '[]'::jsonb,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 5. LLM 调用脱敏元数据表（不含 prompt 原文与密钥）
CREATE TABLE IF NOT EXISTS llm_calls (
    id                  UUID PRIMARY KEY,
    request_id          VARCHAR(64),
    user_id             UUID,
    expert              VARCHAR(32) NOT NULL,
    prompt_version      VARCHAR(16) NOT NULL,
    model               VARCHAR(64) NOT NULL,
    mode                VARCHAR(32) NOT NULL,              -- live | mock | fallback_mock
    prompt_tokens       INT NOT NULL DEFAULT 0,
    completion_tokens   INT NOT NULL DEFAULT 0,
    latency_ms          BIGINT NOT NULL DEFAULT 0,
    status              VARCHAR(32) NOT NULL,              -- SUCCEEDED | DEGRADED | FAILED
    error_code          VARCHAR(64),
    fallback_reason     TEXT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
```

### 1.4 Maven 依赖说明（@owner: B）
- C 模块实现了**零额外第三方依赖锁定**：仅使用标准 Spring Boot WebMVC（`spring-boot-starter-webmvc` / `spring-boot-starter-web`）、Spring JDBC（`spring-boot-starter-jdbc` / `spring-boot-starter-data-jpa`）、`jackson-annotations` 以及 JDK 21 标准库 `java.net.http.HttpClient`。
- 兼容 **Spring Boot 4.2.1 + Spring AI 2.1.1（Jackson 3）** 以及回退方案 **Spring Boot 4.1.4 + Spring AI 2.0.4**，不会因 `DEEPSEEK_API_KEY` 在 `LLM_MODE=mock` 下留空而导致启动失败。

---

## 2. 工作包 C → 工作包 D（Fixtures 与环境变量）对接清单

### 2.1 `packages/contracts/fixtures/mock_llm_responses.json` 建议内容（@owner: D）
根据所有权矩阵，`packages/contracts/fixtures/**` 由 D 统一维护提交。`MockLlmGateway` 已内置全套确定性响应，同时支持自动读取 `packages/contracts/fixtures/mock_llm_responses.json` 进行覆盖。D 初始化 `fixtures/` 目录时可直接放入以下示例：

```json
{
  "_comment": "Optional external override fixtures for MockLlmGateway; omit keys to use built-in structured mocks."
}
```

### 2.2 `.env.example` AI 环境变量核对（@owner: D）
C 模块已完整绑定《接口规范》9.2 节环境变量：
- `LLM_MODE=mock`（切换 `live` 即真实调用 DeepSeek）
- `DEEPSEEK_API_KEY=`（仅后端持有）
- `DEEPSEEK_BASE_URL=https://api.deepseek.com`
- `DEEPSEEK_MODEL_FAST=deepseek-flash`
- `DEEPSEEK_MODEL_PRO=deepseek-v4-pro`
- `SEED_DEMO=true`
