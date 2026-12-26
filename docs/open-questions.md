# 待确认事项

状态更新：2026-12-26。

## 需要团队/用户决定

- [ ] 云资源最终来源：老师华为云资助、学生优惠还是团队自行购买？预算、租用时长、付款/续费由谁负责？
- [ ] 域名、HTTPS、ICP 备案：是否已有可用域名？由学校/老师还是团队购买？没有域名时先以本地 Compose/录屏评审为保底，不把它当已解决。
- [ ] 部署最终负责人：原始参考目录写 D，但后续对话将云端业务与数据连同服务器准备工作交给当前执行者；需要团队确认写入 README/分工，避免重叠。
- [ ] 真实 AI/Worker 接入：由 C 实现 `LlmGateway`、D 实现真实 ASR/OCR Worker 的时间表？是否继续用 Mock 作为初赛展示后备？
- [ ] 初赛提交是否包含 Beta/视频；本轮代码只支持评审与后续开发，不自动等于官方初赛材料已完成。

## 技术债务 / 上线前补齐

- [ ] 增加 refresh token / 邮箱验证 / 登录限流 / 找回密码；当前访问令牌 24 小时。
- [ ] 增加内容安全扫描、文件内容类型复核、限流与配额；当前只做声明的 MIME allowlist、大小/对象存在校验。
- [ ] 为真实课堂规模评估数据库备份、监控告警、成本上限与数据保留/删除 SLA。
- [ ] 更严格的生产 profile：禁止默认开发密钥和 demo 账号；当前由 `.env` 覆盖并在文档警告。
- [ ] 在具备 Docker 的机器实际跑通 `docker compose up --build`、验证 Nginx/MinIO 公网地址与 TLS。目前未验证。
- [ ] 实测真实模型/ASR/OCR、冲突检测准确率和学习效果——当前无这类结论，勿在提交材料中暗示已有。
- [ ] 数据表后续增量迁移：teachback、questions、attempts、mastery、review、consent/export/delete、审计和 refresh token。

## 已完成/已澄清

- [x] 仓库为 `https://github.com/NightFlameC/Retell`，公开，默认分支 `main`；开始实现时仅有 LICENSE 与空 README。
- [x] 当前评审版在本机使用 Mock，不依赖真实外部模型或付费 API。
- [x] 真实手机/Android 与离线同步不在本轮。
