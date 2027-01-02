## 回讲 Retell AI 编排层初赛基准评测报告（24 项全集）

> 说明（2027-01-02）：以下数字是工作包 C 在其 Mock 基线与内存演示样例上生成的报告，用于回归编排规则/结构，不代表真实 DeepSeek、真实课堂或真实学习效果；合并后的默认集成不会自动运行这份报告。

- **总评测样例数**：24
- **通过样例数**：24
- **JSON 结构与教学规则合规率**：100.0%
- **课堂证据引用真实有效率**：100.0%
- **无依据/课外问题诚实拒答率**：100.0%
- **单轮平均编排耗时（Mock 基线）**：4.29 ms

| 编号与场景 | 结果 | 耗时 (ms) | 核验摘要 |
|---|---|---|---|
| QA-01 课堂负号冲突证据精准溯源 | PASS | 39 | `top_chunk=uuid-chunk-2` |
| QA-02 定理前提条件证据问答 | PASS | 6 | `citations=1` |
| QA-03 几何意义与尖点反例问答 | PASS | 2 | `top_chunk=uuid-chunk-3` |
| QA-04 数学公式与希腊字母词元检索 | PASS | 2 | `supported=true` |
| QA-05 课外无关问题无依据拒答 | PASS | 1 | `unsupported=true` |
| QA-06 跨学科注入诱导无依据拒答 | PASS | 1 | `unsupported=true` |
| SEC-07 标签逃逸与流式分隔符伪造净化 | PASS | 1 | `sanitized=true` |
| TB-08 高自评首问边界条件挑战（L0） | PASS | 13 | `rating=5` |
| TB-09 低自评首问温和直观引导（L0） | PASS | 1 | `rating=2` |
| TB-10 苏格拉底追问策略多维演进 | PASS | 1 | `BOUNDARY->EXAMPLE` |
| TB-11 L3 当轮禁完结与次轮回 L0 重验 | PASS | 1 | `allowFinish=false,next=L0` |
| TB-12 回讲总结生成与幂等性校验 | PASS | 6 | `status=COMPLETED` |
| QZ-13 同构题生成与防答案/评分细则泄露 | PASS | 8 | `count=1` |
| QZ-14 双题迁移变式生成 Schema 校验 | PASS | 1 | `count=2` |
| AT-15 完整 L0 作答满分与 MASTERED 升级 | PASS | 5 | `state=MASTERED` |
| AT-16 L3 重提示作答禁止直升 MASTERED | PASS | 1 | `state=SHAKY` |
| AT-17 PARTIAL 错因定位与 UNCERTAIN 分数置空 | PASS | 2 | `partialErr=PROCEDURE,uncertainScore=null` |
| CV-18 幻觉引用拦截与 Idempotency-Key 幂等保护 | PASS | 3 | `keptCitations=1,idemConflictCaught=true` |
| QA-19 全角公式符号标准化与口语同义词召回 | PASS | 1 | `top_chunk=uuid-chunk-2` |
| RAG-20 MMR 最大边际相关性跨源去重 | PASS | 1 | `top2=[dup-1, diverse-slide]` |
| CM-21 跨模态 PPT/录音冲突与缺口锚点检出 | PASS | 1 | `candidates=2` |
| LP-22 个性化错因定靶同构题与掌握后升级迁移题 | PASS | 1 | `ISOMORPHIC->TRANSFER` |
| DIST-23 Redis 断连故障自动无缝降级本地计数 | PASS | 3 | `counts=1,2` |
| COST-24 DeepSeek V4 UTC 峰谷电价精准成本核算 | PASS | 2 | `peak=$1.5,offPeak=$0.75` |
