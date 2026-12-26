# 部署说明（Docker Compose 优先）

## 目标拓扑

一台 Linux 云主机（建议初期 2 vCPU / 4 GB 内存 / 40 GB SSD，Ubuntu 22.04 或 24.04 LTS）运行：

`postgres`、`minio`、`backend`、`worker`、`web` 五个容器。大文件经 Web → 后端签名 → 浏览器直传 MinIO，不经过后端内存。

## 上线前由人操作的事项

1. 在云厂商注册/实名/付款，或领取老师提供的华为云资源；确认预算、期限和负责人。
2. 生成强随机密码/密钥并写入服务器上的 `.env`，不要提交仓库、不要发到聊天。建议：
   - `DB_PASSWORD`、`MINIO_ROOT_PASSWORD` 随机至少 24 字符；
   - `JWT_SECRET` 至少 32 字节随机；
   - `WORKER_TOKEN` 随机至少 32 字符。
3. 如果用于正式移动端/公网访问：准备域名与 HTTPS。中国大陆服务器绑定网站域名通常需要 ICP 备案/平台审核；可先问老师是否有现成域名与证书。
4. 云安全组/防火墙：
   - 公网：`80/443`（Web/HTTPS），以及当使用 MinIO 直传时配置的 `MINIO_API_PORT`（默认 9000，可只对必要范围开放）；
   - SSH 端口仅告诉部署者；`5432`、`6379`、`9001`、后端 `5080` 不应直接对公网；
   - Compose 已将数据库/后台管理映射到 `127.0.0.1`，减少暴露。
5. 把 GitHub 仓库拉到服务器/部署机，复制 `.env.example` 为 `.env` 并修改。

## 本机/单机演示启动

```bash
docker compose up -d --build
docker compose ps
curl http://127.0.0.1:5080/api/v1/health
```

浏览器访问 `http://localhost:${WEB_PORT}`（默认 8080）。

`.env` 中两个地址最容易配错：

- `MINIO_PUBLIC_ENDPOINT`：必须是**用户浏览器**能访问的地址，例如 `http://<服务器公网IP>:9000` 或 `https://files.example.com`；不能写 `http://minio:9000`。
- `CORS_ALLOWED_ORIGINS`：必须包含用户打开网页的源，如 `https://app.example.com`。
- 后端容器内部仍用 `http://minio:9000`，由 Compose 注入，不受 public endpoint 影响。

## 公网部署的注意事项

- 若要正式对外，**不要使用 `demo` profile 的固定账号**。把 `.env` 的 `SPRING_PROFILES_ACTIVE` 改为 `prod`（只使用 `application.yml` 与环境变量，不加载 `application-local.yml` 的本地默认值），并确保 `JWT_SECRET`、`WORKER_TOKEN`、数据库与存储密钥都已设置为强随机值。当前 Compose 会强制要求这三类关键值；上线前仍建议增加生产配置审计。
- 当前 Compose 的 Nginx 是 HTTP，TLS 应由云负载均衡/反向代理（Caddy/Nginx）提供，再把 Web 上游指向本机 8080。MinIO 的 HTTPS 端点需独立反代到 9000，并同步改 `MINIO_PUBLIC_ENDPOINT`。
- 不要直接把 55432/5432、59001/9001、5080 暴露到公网。
- 每天/每次演示前备份 Postgres 卷和 MinIO 卷；最简命令：`docker compose exec postgres pg_dump -U postgres retell > backup.sql`，对象数据另备份卷。未做真实备份恢复演练，上线前补。
- 当前只有本地演示数据；未经授权不要把真实课堂录音或姓名上传到服务器/仓库。
- 比赛演示准备离线备份（录屏/本地 Compose 环境）；真实公网依赖尚未验证。

## 后续真实 ASR/OCR / LLM 接入时

- Worker 可替换为真实解析实现，但保留 `analysis_jobs` 领取/租约协议与内部回调；大模型调用统一放后端 C 的 `LlmGateway` 实现，Worker 不调用 Chat 模型。
- 需调大租约/心跳策略、评估 4 GB 内存是否足够，并考虑把重计算放到独立实例或托管服务。
- 真实模型前，应补充 prompt 版本、输出 schema、评测集、误报与人工抽检、供应商数据处理协议。
