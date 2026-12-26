# 数据模型（V1）

迁移文件：`services/backend/src/main/resources/db/migration/V1__init.sql`。数据库 PostgreSQL 16，ID 为 UUID，时间为 UTC（`TIMESTAMPTZ`）。

## 关系

```text
users ─┬─< courses ──< sessions ──< assets
       │                    │
       │                    ├──< analysis_jobs >── analysis_job_assets ── assets
       │                    │          │
       │                    │          ├──< transcript_segments
       │                    │          ├──< knowledge_chunks
       │                    │          ├──< findings
       │                    │          └──── session_recaps (1:1 job)
       │                    ├──< findings
       │                    └──< session_recaps
       ├─< analysis_jobs (requested_by)
       └─< assets (uploader_id)
```

## 表与不变量

| 表 | 用途 | 重要约束 / 说明 |
|---|---|---|
| `users` | 邮箱、BCrypt 哈希、显示名 | 邮箱唯一（服务层小写归一化） |
| `courses` | 课程空间 | `owner_id` 决定归属；删除级联课次 |
| `sessions` | 一次课/课次 | 属课程；可保存开始时间和地点 |
| `assets` | 原素材元数据 | status=`PENDING_UPLOAD`/`UPLOADED`；object_key 唯一；大小 > 0 |
| `analysis_jobs` | 异步任务 | mode 本轮只 `MOCK`；status `PENDING/RUNNING/SUCCEEDED/FAILED`；progress 0-100；attempt_count/max_attempts；lease_owner/token/expires_at；idempotency_key；last_error_code/message；finished_at |
| `analysis_job_assets` | 任务冻结的输入素材 | 复合主键 (job_id, asset_id) |
| `transcript_segments` | Worker 写的带时间戳转写 | job_id + seq 唯一；end_ms ≥ start_ms ≥ 0；confidence 可为空 |
| `knowledge_chunks` | Worker 写的文本切片 | job_id + seq 唯一；`source_refs` 当前存 JSON 字符串 |
| `findings` | 待确认卡 | type `CONFLICT/GAP/UNCERTAINTY`；status `OPEN/CONFIRMED/REJECTED/UNCERTAIN`；provenance `MOCK/REAL`；source_refs JSON 文本 |
| `session_recaps` | 一页小结 | 每个 job 至多一条；summary + key_points JSON 文本；provenance |

## 索引与幂等

- `uq_jobs_idempotency (requested_by, idempotency_key) WHERE idempotency_key IS NOT NULL`：相同用户的同键重试得到同一任务。
- `uq_jobs_one_active_per_session (session_id) WHERE status IN ('PENDING','RUNNING')`：一个课次同时最多一个活动任务。
- `findings(job_id, seq)` 与 `recaps(job_id)` 唯一，后端的重复完成回调不会重复生成结果。
- Worker 重跑会先删除该 job 的旧转写段/切片再写入，保证中间结果可按任务重建。

## 类型选择

- 源引用、要点、切片引用目前用 JSON 文本存放，避免 MVP 阶段引入 JSONB 映射复杂度；它们仍是结构化 JSON，应用层负责序列化/解析。未来证据图谱可规范化为 `sources/segments/claims/edges` 等表。
- `findings.confidence`、`transcript_segments.confidence` 使用 `NUMERIC(5,4)`，实体用 BigDecimal，避免浮点显示漂移。
- `data_origin` 通过 job mode 与结果 provenance 表达；所有演示任务的 `findings`、`session_recaps` 与 `timeline` 均返回 `MOCK`。

## 本轮未建表

没有 `teachback_*`、`questions`、`attempts`、`mastery`、`review`、通知/日历、refresh token、审计、用户同意/导出等表。它们属于后续真实产品；先建会形成没有真实行为的空壳。新增时应追加 Flyway V2+，不要改已应用的 V1。
