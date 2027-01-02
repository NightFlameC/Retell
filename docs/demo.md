# 演示与评审说明

## 给评审者看的主路径（约 3 分钟）

1. 打开 Web，展示登录页文案与演示边界。点击「填入演示账号」，再点「进入课程工作台」。
2. 展示「高等数学（演示课程）」。点进课程，看到「第 3 讲：导数与连续性（演示）」。
3. 进入课次页，上传 `data/samples/demo_tone.wav`（或任意合成音频/PDF/图片/文本）。说明：
   - 浏览器只从后端取预签名地址；
   - 文件直接 PUT 到私有 MinIO，不经过后端内存；
   - 确认上传时后端检查对象真实存在与大小。
4. 点击「开始 Mock 分析」。说明页面的状态来自轮询后端任务；Worker 原子领取、写中间结果，再把完成回报给后端。
5. 约一秒后页面出现「处理完成」。指出 `MOCK 演示`、`MOCK` 标签和顶部演示声明。
6. 展示「一页课堂小结」：3 个关键要点。
7. 展示「待确认发现项」：
   - 待确认疑点：可导与连续关系；
   - 可能冲突：课件旧表述 vs 口头补充；
   - 可能缺口：链式法则漏记。
   每张都有置信度、来源片段（序号、时间段、引文）和「待学生确认」。强调系统不静默覆盖，发现项目前是演示输出。
8. 展示「课堂证据时间线」：4 段、带时间戳和置信度的合成转写。
9. 结尾说明下一步：真实 ASR/OCR 与模型接入走同一 Worker/LlmGateway 边界，真实回讲/验证是后续阶段；当前已验证的是云端业务与数据主干。

![登录页](screenshots/01-login.png)

![课次结果](screenshots/03-session-result.png)

## 可在本地重复的命令

```powershell
# 服务运行后（例如 Compose 或原生进程）
python scripts/smoke.py
python scripts/ai_smoke.py

# 可选边界验证；运行前先停止 Worker，并确认只有本地演示数据库
python scripts/verify_reliability.py
```

## 答辩时怎么介绍这份云端的价值

- 它不是“把 AI 回答存进数据库”那么简单：先保存可追溯的素材/转写来源，任务状态有租约、幂等、重试，后端与 Worker 写权限分开。
- AI 编排接口已并入同一后端：上传并完成 Mock 分析后，可用演示账号 JWT 调 `/api/v1/ai/qa?stream=false`、`/api/v1/ai/teachback`、`/api/v1/ai/questions/generate`、`/api/v1/ai/attempts`。默认是上下文感知 Mock，不调用真实 DeepSeek；Web 工作台暂未做 AI 聊天界面，可用 `scripts/ai_smoke.py` 或 curl 验证。
- 数据被资源所有者隔离；大文件不穿后端；密钥不出服务端，日志不打印正文。
- `findings/recap` 留了 provenance 和 sourceRefs，后续真实模型接入时不需要推翻页面和数据结构。
- UI 清楚标注 Mock，不把计划/演示说成真实识别或真实学习效果。
