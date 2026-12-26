# ADR-001：回讲云端 MVP 的模块化单体与可追溯任务流

- 状态：已采纳（本地实现已完成，云端部署待资源）
- 日期：2026-12-26
- 范围：云端业务与数据 MVP、最小验证工作台

## 背景

仓库起初只有 LICENSE 和空 README。团队需要一条能真正运行、能由非资深开发者理解和接手的云端主线，为后续移动端、真实解析 Worker、AI 能力与比赛计划书提供稳定契约。完整产品包含大量后续功能，不适合在本轮全部铺开。

## 决策

### 1. 一个 Spring Boot 模块化单体

采用 Java 21、Spring Boot 4.2.1、Maven、Spring MVC、Spring Security、Spring Data JPA、Flyway 和 PostgreSQL 16。业务按 `auth/course/file/analysis/finding/recap` 分包；AI 预留独立 `ai` 包。暂不拆微服务、不上 K8s/消息中间件/图数据库。

**原因**：人数少、初赛周期短；模块边界足够清晰，未来可以拆，但现在拆分只会增加部署与调试成本。

### 2. 任务队列先用 PostgreSQL 任务表与租约

`analysis_jobs` 保存状态、进度、租约 owner/token/到期时间、尝试次数与幂等键。Worker 通过单条带 `FOR UPDATE SKIP LOCKED` 的 SQL 原子领取。租约为 60 秒，Worker 默认每 15 秒续租。

**原因**：当前并发与吞吐量很小；避免为 Demo 引入 Redis/RabbitMQ/Kafka。数据库事务能同时保护业务状态和数据一致性。

### 3. Worker 只写中间结果，后端写终态

Worker 直连数据库领取任务，写 `transcript_segments`、`knowledge_chunks` 以及进度/租约，不写 `SUCCEEDED`/`FAILED`。完成或失败经 `/internal/v1/analysis-jobs/{id}/...` 回调。回调需同时通过 `X-Worker-Token` 服务认证，以及任务当前 RUNNING 状态、UUID 租约令牌、尝试次数校验。后端确认已有转写输出后，才在事务中写终态并生成结果。重复成功回调幂等。

**原因**：让终态只有一个写入者，便于审计、重试和避免 Worker 崩溃留下半成品。该协议是后续真实 ASR/OCR Worker 的接入契约。

**失败策略**：可重试失败且尝试次数未耗尽 → 后端改回 `PENDING`；耗尽或不可重试 → `FAILED`；租约到期且达到最大尝试次数 → 后端定时清扫为 `FAILED`（`LEASE_EXPIRED`）。过期且尚可重试的 `RUNNING` 可被 Worker 重新领取。

### 4. 私有对象存储 + 预签名直传

原文件保存在私有 MinIO 桶，后端只保存元数据和服务端生成的 object key。上传/下载 URL 有效期 10 分钟；后端用内部 endpoint，预签名给客户端用 `MINIO_PUBLIC_ENDPOINT` 的独立客户端，禁止先签内网 URL 再字符串替换。

**原因**：大文件不穿过后端 JVM；私有桶便于权限与生命周期控制。MinIO 的 S3 兼容接口为以后切换对象存储留余地。

### 5. Mock 优先，且 Mock 必须可见

本版 `JobMode` 只创建 `MOCK`。`LlmGateway` 是 C 后续接入真实模型的唯一接口，当前 `MockLlmGateway` 输出固定的 3 张卡片、3 个小结要点；`findings.provenance`、`session_recaps.provenance`、`jobs.mode` 和 UI 均标记 MOCK。Worker 只验证能读到对象字节，不用其语义。

**原因**：先验证协议和界面，不依赖付费 API 或 ASR/OCR 进度；明确标注避免成员或评委把它误认为真实能力。Spring AI 真实适配本轮未引入。

### 6. 最小 Web 工作台也纳入本次交付

虽然参考分工把完整 Web 给 D，但仓库为空且需要让用户直接验证后端，因此交付一个 React+Vite+TS 响应式工作台，只覆盖本 MVP 主链路。

**影响**：D 后续可保留 API 客户端与页面结构扩展，或替换为完整 PC 端；本版没有实现回讲/复习/报告等完整页面。

### 7. 可移植的 Compose 部署

Postgres、MinIO、backend、worker、web 五个容器，镜像只使用通用组件；业务代码不依赖华为云专有 API。提供多阶段 Dockerfile、Nginx 反代与健康检查。

**验证限制**：开发机无 Docker 引擎，Compose 做了静态校验，未执行容器启动。实际功能以 Windows 原生 Postgres 16.10 + MinIO 社区版 + JDK 21 + Python 3.12 + Node 24 验证。

## 后果

- 正面：易本地运行、关键路径可验证、可同时支持后续真实 Worker/AI 替换、成本低。
- 代价：无高可用；单机数据库和对象存储是单点；长耗时真实解析需要调大租约/加强心跳和超时；目前没有刷新令牌、限流、审计表、病毒扫描。
- 非目标：本题不是生产级分布式系统；不声称已验证 Docker Compose 实际启动或真实云服务器。
