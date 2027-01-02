# 回讲 Retell · 云端业务与数据 MVP

> 学生讲，AI 听；讲得出来，才算学会。

这是「回讲 Retell」的可运行云端切片：把**课程 → 课次 → 私有素材 → 分析任务 → 转写证据 → 发现项 / 回讲小结**这条数据链路真正跑通，并已集成工作包 C 的 AI 编排模块（课程答疑、回讲、出题、作答评分），供项目成员评审、后续联调和比赛演示使用。

**默认 `LLM_MODE=mock`、Worker 为 Mock**：不调用真实 ASR/OCR 或付费大模型，不需要 DeepSeek 密钥。AI 模块保留了 `live` 切换与 DeepSeek 适配代码，但本次合并没有用真实密钥/真实课堂验证 live 效果；不要把 Mock 基线报告当成真实模型或学习效果。

![课程工作台](docs/screenshots/02-courses.png)

## 已经能做什么

| 能力 | 当前实现 |
|---|---|
| 账号 | 邮箱注册、BCrypt 密码哈希、登录、当前用户、HMAC-SHA256 访问令牌（24 小时） |
| 课程与课次 | 创建、列表、查看、修改、删除；全部按资源所有者隔离 |
| 私有素材 | 申请预签名 PUT、浏览器直传 MinIO、确认时核验对象/大小、短时下载地址、未使用素材删除 |
| 分析任务 | 冻结输入素材、创建/查询、幂等键、PostgreSQL 租约领取、心跳、过期重领、尝试次数上限 |
| 工作流协议 | Worker 只写转写/切片和中间进度；后端通过内部回调校验租约后写 `SUCCEEDED` / `FAILED` |
| 结果 | 4 段带时间戳的转写、3 张带来源引用的发现项（冲突/缺口/疑点）、一页回讲小结；全链路标注 `MOCK` |
| Web 验证工作台 | 登录/注册、课程与课次、真实文件上传、任务进度轮询、结果展示、失败与空状态 |
| AI 编排（C 模块，已集成） | JWT 下的 `POST /api/v1/ai/qa`（SSE 或 `?stream=false` JSON）、回讲创建/多轮 SSE/结束、出题与独立作答；默认上下文感知 Mock，`live` 才接 DeepSeek |
| AI ↔ 云端桥接 | 当前用户直接取 JWT `UserPrincipal`；课次归属走真实数据库；知识点从最新成功任务的转写片段投影为 `kp-1…kp-N`；AI 5 张表持久化到 PostgreSQL |
| 工程化 | Flyway 初始迁移、OpenAPI 3.1、fixtures、JUnit/pytest、演示冒烟、可靠性验证、Dockerfile、Compose、CI |

详细的已实现 / 未实现边界见 [验证与边界](docs/verification.md)。

## 3 分钟体验

### 方式 A：Docker Compose（推荐给其他成员 / 云服务器）

前提：Docker Desktop 或 Docker Engine + Compose v2；本机端口 `8080`、`9000`、`5080`、`59001`、`55432` 可用。

```powershell
Copy-Item .env.example .env
# 打开 .env，把 DB_PASSWORD、MINIO_ROOT_PASSWORD、JWT_SECRET、WORKER_TOKEN 换成自己的值
docker compose up -d --build
```

打开 <http://localhost:8080>。演示账号已由 `demo` profile 自动写入：

- 邮箱：`demo@retell.local`
- 密码：`RetellDemo123!`
- 演示账号与 `local` profile 只用于本地/评审环境，不能直接用于公网。

在「第 3 讲：导数与连续性（演示）」中上传 `data/samples/demo_tone.wav`（或任意受支持的合成文件），确认已上传，点击「开始 Mock 分析」，页面自动轮询并出现小结、发现项和时间线。随后可在仓库根目录运行：

```powershell
python scripts/smoke.py
python scripts/ai_smoke.py
```

停止：`docker compose down`；连同本地卷清空：`docker compose down -v`（会删除演示数据库与 MinIO 数据）。

> 当前开发机没有 Docker 引擎，因此本仓库的 Compose 文件做了 YAML/配置静态校验，但尚未在本机实际执行 `docker compose up`。下面的本机验证使用原生 PostgreSQL、MinIO 和独立进程完成。

### 方式 B：本机分别启动

前提：JDK 21、Maven 或 Maven Wrapper、Python 3.12、Node 24 / pnpm 11、PostgreSQL 16、MinIO。MinIO 可使用社区二进制或支持的镜像；本项目不提交任何二进制或密钥。

```powershell
# 1) PostgreSQL：创建数据库 retell；MinIO：启动在 127.0.0.1:59000
#    本机默认连接见 services/backend/src/main/resources/application.yml 与 .env.example

# 2) 后端（Git Bash / Linux 用 ./mvnw；Windows 可用 mvnw.cmd）
$env:SPRING_PROFILES_ACTIVE = "local,demo"
cd services/backend
.\mvnw.cmd spring-boot:run

# 3) Worker：另开终端
cd services/worker
python -m pip install -r requirements.txt
$env:PYTHONPATH = (Get-Location)
$env:WORKER_TOKEN = "retell-local-worker-token-change-me"   # 与后端 local 默认值一致
python -m app.main

# 4) Web：另开终端
cd apps/web
pnpm install
pnpm dev
```

打开 <http://127.0.0.1:5173>。本地默认值见 `application-local.yml` 与前端 Vite 代理配置；仅在本地使用。Docker Compose 环境全部通过 `.env` 注入。

## 架构与数据流

```text
Browser
  │  1. JSON API（JWT）                4. 预签名 PUT（大文件不经过后端）
  ▼                                      │
Spring Boot 后端 ──── 私有 MinIO 桶 ◀────┘
  │   │                   ▲
  │   └── PostgreSQL      │ 读取对象校验
  │       ├─ 业务/素材元数据
  │       ├─ 分析任务与租约
  │       └─ findings / recap
  │                         │
  │  5. 完成/失败回调        │ 2. 原子领取 / 心跳 / 写中间结果
  ▼                         │
Worker（Python）────────────┘
```

1. 客户端把邮箱密码发给后端，得到 JWT；之后所有业务请求带 `Authorization: Bearer …`。
2. 客户端请求预签名地址，后端只保存素材元数据；客户端把文件直接 PUT 到私有 MinIO。
3. 客户端调用 `complete`，后端用 HEAD 核对对象存在及大小，再把素材标为 `UPLOADED`。
4. 创建任务时冻结素材集合。Worker 用一条原子 SQL 领取 `PENDING` 或租约过期的任务，成为 `RUNNING`。
5. Worker 写 `transcript_segments`、`knowledge_chunks` 和中间进度，然后用服务令牌 + 租约令牌回调后端。
6. 后端校验身份、租约、尝试次数和中间输出，在事务中写 `SUCCEEDED` 并生成 Mock 发现项/小结；失败则由后端决定回到 `PENDING` 或写 `FAILED`。
7. AI 模块通过 `CourseAccessPort` 校验课次归属并读取最新成功任务的 `knowledge_chunks`，经 `LlmGateway`（默认 Mock，可切换 DeepSeek）输出 SSE/JSON；回讲/题目/作答/调用元数据落入 V2 表。AI 数据流目前可经 HTTP API 使用，本版 Web 工作台主要演示业务与数据闭环，尚未加入完整 AI 对话界面。

架构取舍和边界写入 [ADR-001](docs/adr/ADR-001-cloud-mvp-architecture.md)。详细数据表见 [数据模型](docs/data-model.md)，接口见 [openapi.yaml](packages/contracts/openapi.yaml)。

## 仓库结构

```text
Retell/
├─ apps/web/                  React + Vite + TS 验证工作台
├─ services/backend/          Spring Boot 4.2.1 / Java 21 / Maven 单体
│  ├─ src/main/java/com/retell/{auth,course,file,analysis,ai,finding,recap,common,config,bridge}
│  ├─ src/main/resources/db/migration/  V1 业务/证据 + V2 AI 编排表
│  └─ src/test/java/          B 单测 + C 的 22 个单元测试与 3 个 MockMvc 测试
├─ services/worker/           Python Mock Worker 与 pytest
├─ packages/contracts/        openapi.yaml + fixtures
├─ data/samples/              合成演示 WAV
├─ docs/                      架构、ADR、数据模型、验证、演示脚本、待确认事项
├─ scripts/smoke.py           HTTP 黄金路径 + 权限/幂等/Worker 鉴权
├─ scripts/ai_smoke.py        JWT 下 QA/回讲 SSE/出题/作答/越权隔离
├─ scripts/verify_reliability.py  可选：直接 SQL 注入到期租约，验证重试/清扫
├─ infra/                     Nginx 说明与本地部署注意
├─ docker-compose.yml
├─ .env.example
└─ .github/workflows/ci.yml
```

## 关键边界（请先读）

- **本轮不是完整产品**：未实现 Android、真实 ASR/OCR、真实 DeepSeek 验证、前端 AI 对话页、持久化掌握度/SRS、完整离线与多端同步。AI 后端已有回讲/出题/作答接口，但不能据此声称真实学习效果。
- **Mock 的含义**：Worker 不读取音频语义，只流式读取对象确认可访问；随后写入固定合成转写；`MockLlmGateway` 生成固定发现项/小结。文件的内容与结论没有关系。
- **部署范围**：按本次任务要求，本轮同时交付云端业务/数据代码与可移植的部署文件；真实云服务器、域名与 HTTPS 尚未购买和配置。
- **数据表**：V1 覆盖业务/素材/任务/证据；V2 在合入 C 后新增 `teachback_sessions`、`teachback_turns`、`questions`、`attempts`、`llm_calls`。Mastery 仍是内存适配器，`SessionInsightPort` 仍为 No-op。
- **检索边界**：当前 `knowledge_chunks` 没有向量列，JDBC 适配器的向量候选返回空，实际走 BM25/公式分支；C 指南中的 pgvector/Redis 适配器是可选实现，默认未启用。
- **尚未写刷新令牌、找回密码**：访问令牌 24 小时；比赛演示可接受，公开上线前需补。
- `demo` profile 的固定账号与 `local` 的默认密钥是**开发便利**，不能用于公网部署；Compose 必须填入自己的 `.env`。

## 文档索引

- [验证结果与已知边界](docs/verification.md)
- [演示脚本与评审说明](docs/demo.md)
- [架构决策 ADR-001](docs/adr/ADR-001-cloud-mvp-architecture.md)
- [数据模型](docs/data-model.md)
- [云端部署说明](docs/deployment.md)
- [待确认事项](docs/open-questions.md)
- [工作包 C AI 模块开发与联调指南](docs/ai-module-guide.md)（合并后的实际边界以本文与 open-questions 为准）
- [AI 集成决策 ADR-002](docs/adr/ADR-002-ai-module-integration.md)
- [共享契约 README](packages/contracts/README.md)
- [合成数据说明](data/README.md)

## 测试命令

```powershell
cd services/backend; .\mvnw.cmd test    # 31 个测试通过（B 6 + C 25）
cd services/worker;  python -m pytest -q # 5 个单元测试通过
cd apps/web;         pnpm build          # TypeScript + Vite 生产构建通过
# 准备好本地/Compose 服务后：
python scripts/smoke.py                  # HTTP 端到端冒烟
python scripts/ai_smoke.py               # AI 端到端冒烟（Mock）
```

项目采用 MIT License，见 [LICENSE](LICENSE)。
