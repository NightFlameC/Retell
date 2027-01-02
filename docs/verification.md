# 验证结果、证据与边界

初轮验证日期：2026-12-26；代码完善复验：2026-12-31；合入 C 的 AI 分支后复验：2027-01-02（Asia/Shanghai）。

## 本机验证环境

- Windows 11、16 GB 内存。
- GitHub Desktop 自带 Git 2.53；JDK 21.0.13.1（Temurin）、Maven 3.9.11 便携；Python 3.12.14；Node 24.22.3、pnpm 11.28.5。
- PostgreSQL 16.10 便携二进制（127.0.0.1:55432，数据库 `retell`）。
- MinIO 社区版 `RELEASE.2025-09-07T16-13-09Z`（127.0.0.1:59000，桶 `retell-private`）。
- Microsoft Edge 无头 + Playwright Core 进行真实浏览器验收。
- **Docker 引擎不在本机**，所以不声称 Compose 容器在本机运行过；Compose 只做 YAML 校验，功能用原生进程验证。

## 自动/可重复验证

| 检查 | 结果 |
|---|---|
| `services/backend`：JUnit：B 的 `JwtServiceTest`、`WorkerGuardTest`、`MockLlmGatewayTest` + C 的 `AiModuleUnitTest`、`AiControllersMockMvcTest` | **31 tests，0 failures，0 errors**（B 6 + C 25） |
| `services/worker`：pytest：fixture 顺序/边界、完成路径、存储错误回报、丢失租约停止、写结果时租约丢失 | 5 passed |
| `apps/web`：`tsc -b && vite build` | 通过，49 modules transformed |
| OpenAPI 3.1 静态校验 | 20 paths、25 schemas，通过 |
| Docker Compose / GitHub Actions YAML 解析 | 通过；Compose 未实际启动 |
| `scripts/smoke.py` HTTP 端到端 | 通过 |
| `scripts/verify_reliability.py`（Worker 停止，直接 SQL 模拟任务） | 通过 |
| `scripts/ai_smoke.py`（JWT + 真实数据库桥接 + Mock LLM 编排） | 通过 |
| 真实浏览器（1440×1000）登录→课程→课次→文件上传→任务轮询→结果展示 | 通过；3 张发现项、4 段时间线、0 个页面/控制台错误 |

## smoke 覆盖内容

1. `/health` 为 UP。
2. 注册隔离的 A、B 两个账号；未登录访问课程返回 401。
3. A 创建课程、课次；B 访问/删除 A 的资源返回 404。
4. 不支持 MIME 被拒；未上传完成就确认返回 `UPLOAD_NOT_FOUND`。
5. 预签名 PUT 成功；确认后素材 `UPLOADED`；重复确认幂等。
6. 创建任务 → Worker 原子领取/写中间结果/回调 → 后端完成 → 状态 `SUCCEEDED`/100%。
7. 同幂等键重试不产生新任务。
8. 时间线 4 段、发现项 3 条且带 sourceRefs、Recap 3 要点；全部 provenance 为 `MOCK`。
9. B 读 A 的结果/任务返回 404；错误 Worker 令牌访问内部接口返回 401。
10. 删除课程后资源不可读取。

另做了 API 负向实测：超过 500 MB 的申请返回 `400 INVALID_FILE_SIZE`；没有任何已上传素材的课次创建任务返回 `400 NO_UPLOADED_ASSETS`。

## reliability 覆盖内容

- 使用错误租约令牌完成 → `INVALID_LEASE`。
- 使用正确租约但没有 Worker 中间输出就报告成功 → `OUTPUT_MISSING`。
- 可重试失败且 attempt=1、2 → 后端改回 `PENDING`。
- 达到 maxAttempts=3 的可重试失败 → 后端写 `FAILED` 并保存错误码。
- 过期且已耗尽尝试的 RUNNING → 后台清扫写 `FAILED` / `LEASE_EXPIRED`。
- 另做手工验证：将任务置为过期 RUNNING（attempt=1、旧令牌、进度 42），启动 Worker 后它重新领取，终态 `SUCCEEDED`，`attemptCount=2`、progress=100。

## 第二轮代码完善（12-31）

- Worker 写转写/切片前在同一个数据库事务中锁定任务行并再次比对 `RUNNING` 与 `lease_token`；旧 Worker 在新 Worker 重领后无法覆盖新结果。
- Worker 主循环对临时数据库领取错误做指数退避，不再因一次瞬时连接错误永久退出；重试中的任务进度归零。
- 课程/课次/素材删除后的对象存储清理改到数据库事务提交之后，避免数据库回滚时已误删对象。
- Web 收到 401 时清理令牌并回到登录状态；清除一个未使用的变量。

## 界面上真实看到的内容

- 登录页明示“不调用真实 AI、ASR、OCR”，提供填入演示账号按钮。
- 课程页只有一门合成课程，带“Mock 云端 MVP”标识。
- 课次页显示真实存在的浏览器上传文件（`browser-demo.mp3`，4 KB 合成字节）、`已上传核验`、`已用于任务`。
- 任务区显示 `处理完成`、`第 1 / 3 次尝试`、`MOCK 演示`。
- 结果区三张发现项各有类型、置信度、来源引文与待确认状态；小结与时间线均标注 Mock/合成。

截图保存在 `docs/screenshots/`。

## 合入 AI 分支后的集成验证（2027-01-02）

- 合并 `origin/feat/C-ai-orchestration`（3 个提交）到 `integrate/cloud-ai`，保留 C 的 82 个文件；唯一文本冲突 `docs/open-questions.md` 按双方内容合并。
- Flyway 在空库依次应用 V1、V2，应用成功启动（31 个测试）；B 的 `recapMockLlmGateway` 与 C 的 `mockLlmGateway` Bean 名称冲突已消除。
- `scripts/ai_smoke.py`：JWT 登录后 `qa?stream=false` 返回答案、引用和 `request_id`；回讲创建同幂等键返回同一 ID；SSE 追问返回 `event:meta`、`event:delta`、`event:done`；finish 返回 COMPLETED；出题返回无 `answer/rubric`，作答返回评分/掌握度响应。
- 数据库中确认写入 `teachback_sessions`、`teachback_turns`、`questions`、`attempts`、`llm_calls`；应用重启后 V2 表仍可用。
- 发现并修复：JWT 过滤器默认跳过 ASYNC dispatch，导致回讲 SSE 被 Spring Security 403 拒绝；Jdbc 适配器把 B 的 0-based seq 当作 page 导致 schema 校验失败；越权访问曾返回 500，现映射为 AI 模块 404 `NOT_FOUND`。
- 仍使用 Mock/内存的边界：Mastery 为内存状态，AI 幂等为 C 的进程内实现，SessionInsight 无操作，pgvector 向量分支为空（只用 BM25/公式分支）；未验证真实 DeepSeek。

## 明确没有验证 / 没有实现

- 没有真实 ASR/OCR，不评测 WER/CER 或识别质量。
- 没有用真实密钥验证 DeepSeek `LLM_MODE=live`、真实 Redis/pgvector 开关；默认 Mock 下的 QA/回讲/出题/评分都是 Mock 输出。C 的 `docs/ai-eval-report.md` 是 Mock 基线，不等于真实模型效果或学习效果。
- 没有 Android App、Web 端 AI 对话/出题界面、持久化掌握度/复习队列/多端同步。
- 没有在 Docker Desktop 或云服务器实际运行；未验证真实 HTTPS、域名、ICP、带宽、公网安全组、云盘/备份恢复。
- 没有负载/并发/长时 45 分钟录音/弱网/大文件（500 MB）性能测试。
- 没有刷新令牌、找回密码、邮箱验证、登录限流、恶意文件扫描。
- Compose 里的镜像标签和构建流程需在有 Docker 引擎的机器上完成首次实际启动验证。
