# 回讲 Retell 共享契约

- `openapi.yaml` 是当前云端 MVP 的 REST 接口源文件，OpenAPI 3.1。
- `fixtures/` 是供前端、Mock Worker、测试和后续 AI/移动端共用的合成演示数据。
- 所有时间使用 UTC ISO 8601，ID 使用 UUID，状态枚举在 `openapi.yaml` 中定义。
- 演示任务与结果固定为 `MOCK`；后续真实 AI 能力使用同一接口时改为 `REAL`，不能静默混用。
- `openapi.yaml` 覆盖 B 的云端业务/数据接口；合入的工作包 C AI 接口前缀为 `/api/v1/ai/**`，其请求/响应与 5 个 `schemas/ai-*.json` 见 `docs/ai-module-guide.md` 和对应代码。默认 LLM 为 Mock。

校验契约（需要 Python 与 `openapi-spec-validator`）：

```powershell
python -c "import yaml; from openapi_spec_validator import validate; validate(yaml.safe_load(open('packages/contracts/openapi.yaml', encoding='utf-8'))); print('valid')"
```

修改接口时先改本目录，再同步后端 DTO、测试和 Web 类型；不要在代码里悄悄改字段。
