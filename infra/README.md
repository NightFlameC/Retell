# Infrastructure

当前 MVP 的一体化部署入口是仓库根目录的 `docker-compose.yml`。Web 容器内置 Nginx，配置位于 `apps/web/nginx.conf`：提供 SPA 静态文件、把 `/api/` 反代到 `backend:5080`，并拒绝公网访问 `/internal/` 与 `/actuator/`。

本目录保留给后续 TLS 反代、MinIO CORS、备份和云初始化脚本；当前没有额外脚本。部署步骤与待人工处理事项见 `docs/deployment.md`。

初赛目标：一个仓库、一个后端、一个数据库、一个 Compose；不拆微服务、不上 K8s、不加消息中间件。
