# 回讲 Retell · AI 编排与多专家智能体技术方案专章

> **用途说明**：本文档面向**第二十届全国大学生软件创新大赛 · AI 赋能学习生产力赛道**初赛必交材料《项目计划书》的技术方案章节编写，所有设计与指标均已在本仓库 `com.retell.ai` 模块（Java 21 + Spring Boot 4.2.1）中 100% 落地并通过自动化实测。全文严格遵守赛事匿名规范，不含任何学校、姓名或敏感密钥信息。

---

## 一、设计理念：从“给答案的通用聊天框”到“防虚假掌握的认知教练”

当前大学生使用通用大模型辅助理工科课程学习时，普遍面临三大痛点：
1. **脱离本堂课证据的幻觉风险**：通用模型不掌握老师在板书或口述中的临时勘误（例如“PPT 第 8 页公式漏写了一个负号”），容易用泛化知识误导复习；
2. **“看懂答案以为会了”的元认知错觉**：直接索要完整解析跳过了主动检索与逻辑重构，考试时依然在定理前提检验等步骤上失分；
3. **跨题无记忆的机械刷题**：缺乏围绕学生个人高频错因（如步骤遗漏 `PROCEDURE`、概念混淆 `CONCEPT`）的靶向出题与掌握度闭环。

为此，「回讲 Retell」在后端构建了**受控状态机驱动的多专家智能体编排层（AI Orchestration Layer）**，实现“**课堂多模态证据溯源 → 苏格拉底费曼回讲检验 → 个性化靶向命题与诊断 → 学习负债动态闭环**”。

---

## 二、总体编排架构与双模韧性网关

```mermaid
flowchart TB
  subgraph Client["终端交互层（Flutter Android / React Web）"]
    UI_QA["课程溯源答疑（SSE）"]
    UI_TB["小惑费曼回讲（SSE）"]
    UI_QZ["靶向巩固与评分（REST + Idempotency-Key）"]
  end

  subgraph Guard["接入安全与状态治理"]
    AUTH["JWT 用户隔离（禁止请求体伪造 user_id）"]
    RL["双窗口配额限流（Redis / 本地内存自动回退）"]
    IDEM["24h Idempotency-Key 幂等保护"]
    CACHE["5min 课程级问答缓存"]
  end

  subgraph Orch["AI 状态机与五专家编排层（com.retell.ai）"]
    LP["LearnerProfileAnalyzer<br/>个性化错因与掌握度画像"]
    SM["TeachbackStateMachine<br/>L0-L3 认知梯度与重验锁"]
    EX_QA["QaExpert<br/>证据答疑"]
    EX_TB["TeachbackExpert<br/>苏格拉底回讲教练"]
    EX_QZ["QuizExpert<br/>同构/迁移命题与判分校准"]
    EX_RC["RecapExpert<br/>跨模态脉络与冲突检出"]
    EX_RV["ReviewExpert<br/>学习负债优先级规划"]
  end

  subgraph RAG["理工科多阶段混合检索与安全防护"]
    NORM["StemQueryNormalizer<br/>全角公式归一化 + 口语同义扩展"]
    HYB["BM25 + 公式词元 + pgvector RRF + MMR 去重"]
    ALIGN["CrossModalEvidenceAligner<br/>PPT/录音冲突与缺口预对齐"]
    CTX["ContextWindowBuilder<br/>防标签逃逸 + 句末预算裁剪"]
    CIT["CitationValidator<br/>幻觉引用 100% 拦截"]
  end

  subgraph GW["统一模型网关（ResilientLlmGateway）"]
    CB["60s 熔断器 + Retry-After 指数退避重试"]
    DS_FAST["DeepSeek 在线低延迟模型（deepseek-flash）"]
    DS_PRO["DeepSeek 离线深度推理模型（deepseek-v4-pro）"]
    MOCK["情境感知 MockLlmGateway（离线联调与故障无缝降级）"]
    AUDIT["llm_calls 脱敏审计与 UTC 峰谷成本核算"]
  end

  Client --> Guard --> Orch
  Orch --> RAG
  Orch --> GW
  GW --> DS_FAST
  GW --> DS_PRO
  GW -.故障自动降级.-> MOCK
  GW --> AUDIT
```

### 模型分级路由与工程韧性策略

| 业务链路 | 专家节点 | 路由模型 | 交互协议 | 核心工程保障 |
|---|---|---|---|---|
| 课程内溯源问答 | `QaExpert` | `deepseek-flash` | SSE 流式 / JSON 降级 | 无证据零 Token 直接拒答；5 分钟课程缓存 |
| 费曼回讲逐轮追问 | `TeachbackExpert` | `deepseek-flash` | SSE 两段式流式 | >6 轮滚动摘要压缩；仅在 `done` 原子落库 |
| 靶向单题生成与判分 | `QuizExpert` | `deepseek-flash` | Strict JSON Object | 公开响应剥离答案与细则；Schema 失败自动修复重试 1 次 |
| 课堂脉络与冲突检出 | `RecapExpert` | `deepseek-v4-pro` | 离线异步任务 | 开启高强度推理（`reasoning_effort=high`）+ 跨模态预对齐 |
| 学情诊断与复习规划 | `ReviewExpert` | `deepseek-v4-pro` | 离线/按需计算 | 基于 `SHAKY / DUE / UNVERIFIED` 动态控制单次复习时长 |

---

## 三、核心算法与技术创新

### 1. 面向理工科课堂的多阶段混合检索（Hybrid STEM-RAG）

传统中文分词器与纯通用向量模型常丢失微积分、物理等理工科课堂中的关键符号（如导数撇号 `f'(ξ)`、开闭区间 `[a,b]` / `(a,b)`、希腊字母 `φ(x)`）以及口语勘误表达。本系统设计了四阶段检索流水线：

1. **全角符号归一化与口语-教材同义扩展**：将移动端输入法常见的全角公式符号（如 `ｆ′（ξ）`、`【ａ，ｂ】`）统一映射为标准半角形式，并对口语高频提问（如“印错/漏写了减号”↔“少了一个/负号”、“最值”↔“最大值/最小值/极值”）执行轻量扩展。
2. **公式加权 Okapi BM25 与 `pgvector` 倒数秩融合（RRF）**：对保留数学表达式特征后的词元计算 BM25 得分，并与 `pgvector` 余弦相似度检索列表通过倒数秩融合（Reciprocal Rank Fusion）消除异构分数量纲差异：

$$
\text{RRF}(d) = \sum_{r \in \{\text{BM25}, \text{Vector}\}} \frac{1}{k + \text{rank}_r(d)}, \quad k = 60
$$

3. **最大边际相关性（MMR）跨源多样性去重**：为避免连续相邻的课堂录音转写段占满 Top-$K$ 窗口而挤掉关键 PPT 页证据，引入 MMR 迭代重排（$\lambda = 0.75$）：

$$
d^* = \arg\max_{d_i \in C \setminus S} \left[ \lambda \cdot \widehat{\text{Rel}}(d_i, q) - (1 - \lambda) \cdot \max_{d_j \in S} \text{Jaccard}(d_i, d_j) \right]
$$

4. **跨模态冲突预对齐与零幻觉引用核验**：
   - `CrossModalEvidenceAligner` 在离线整理前按页码与时间戳自动配对 PPT 片段与老师录音中的勘误信号（如“少了一个负号”），生成 `CONFLICT / GAP` 候选锚点；
   - `CitationValidator` 强制校验模型输出的每条 `chunk_id / asset_id` 是否真实存在于当次召回集合中，伪造引用拦截率达 **100%**。

---

### 2. 防虚假掌握的苏格拉底回讲状态机与个性化画像联动

```mermaid
stateDiagram-v2
  [*] --> ASK: 按自评(1-5)与历史错因自适应生成 L0 首问
  ASK --> WAIT_ANSWER: 等待学生自主回讲
  WAIT_ANSWER --> EVALUATE: 接收学生本轮表述
  EVALUATE --> HINT: 发现卡壳或请求 L1/L2/L3 脚手架
  HINT --> WAIT_ANSWER: L3 当轮锁定 is_final=false，次轮强制回 L0 重验
  EVALUATE --> ASK: 回答正确但推进新维度(BOUNDARY/EXAMPLE/EVIDENCE/TRANSFER)
  EVALUATE --> SUMMARY: 核心推理闭环达成或达轮次上限(8轮)
  WAIT_ANSWER --> SUMMARY: 学生主动点击结束(/finish 幂等生成诊断报告)
  SUMMARY --> [*]
```

- **四级认知脚手架（L0~L3）与重验闭环**：默认锁定 `L0`（绝不替学生说出答案）；当学生请求 `L3` 完整讲解时，状态机在代码层强制令当轮 `is_final = false`，并在下一轮 `AUTO` 请求时强制回落至 `L0`，要求学生必须用自己的语言完成复述重验。
- **掌握度防越级封顶**：在独立作答评分链路中，若学生借助了 `L2` 或 `L3` 较重提示才答对题目，系统将其掌握状态上限封顶为 `SHAKY`（待巩固），杜绝“抄完提示算已掌握”。
- **个性化学习画像（`LearnerProfileAnalyzer`）靶向命题**：系统实时统计该用户在当前知识点下的历史高频错因（`PROCEDURE / CONCEPT / PREREQUISITE / READING / CALCULATION / EXPRESSION`）：
  - 若存在未修复错因或处于 `LEARNING / SHAKY`，`AUTO` 出题自动定靶 `ISOMORPHIC`（同构巩固题）并在命题指令中定向考察该薄弱步骤；
  - 若已在无提示（`L0`）下达成 `MASTERED`，`AUTO` 出题自动升级为 `TRANSFER`（跨场景迁移变式题），严格保证用户间数据零混用。

---

### 3. 两段式零泄漏 SSE 流式协议与纵深注入防御

```mermaid
sequenceDiagram
  participant App as 手机/Web 客户端
  participant API as Spring MVC (SseEmitter)
  participant Ext as DelimiterStreamExtractor
  participant LLM as DeepSeek API (deepseek-flash)

  App->>API: POST /api/v1/ai/teachback/{id}/turns (Accept: text/event-stream)
  API-->>App: event: meta {"request_id": "...", "model": "deepseek-flash"}
  API->>LLM: 流式请求（经 ContextWindowBuilder 净化标签与分隔符）
  loop 实时增量流（每 15s 自动发送 : ping 保活）
    LLM-->>Ext: 文本 Token 块（自动剥离 reasoning_content 内部草稿）
    Ext-->>API: 滑动尾窗安全刷出纯自然语言正文（零 JSON 花括号泄漏）
    API-->>App: event: delta {"text": "你说到了连续性的作用……"}
  end
  LLM-->>Ext: <<<META_JSON>>> + 结构化元数据尾块
  Ext->>API: Schema 强校验 + CitationValidator 过滤幻觉引用 + 原子持久化轮次
  API-->>App: event: done {"user_turn_id": "...", "question_type": "BOUNDARY", ...}
```

- **彻底解决流式结构化输出的体验矛盾**：直接流式推送 JSON 会导致前端展示出 `{"content": "` 等语法噪声；等待完整 JSON 生成完毕再推送又会丧失流式首字响应速度。本方案通过 `DelimiterStreamExtractor` 维护固定长度滑动尾窗，实现**正文毫秒级流式吐字**与**尾块元数据 100% JSON Schema 校验**兼得（同时内置模型意外输出纯 JSON 时的自动解析兜底）。
- **纵深防注入（Defense-in-Depth）**：
  1. `PromptTemplate` 采用单遍扫描变量替换，防止用户输入中的 `{{...}}` 触发二次模板展开；
  2. `ContextWindowBuilder` 自动转义不可信资料与作答文本中的 `</evidence>`、`</student_answer>` 等闭合标签及 `<<<META_JSON>>>` 协议分隔符；
  3. 公开出题响应 DTO 在类型层面物理隔离 `answer` 与 `rubric` 字段，从根源杜绝前端抓包泄题。

---

## 四、量化基准评测与成本可控性验证

在 **Java 21 + Spring Boot 4.2.1** 环境下，针对本编排层构建了 **25 项自动化单元与 `MockMvc` 集成测试** 以及 **24 条初赛黄金基准评测集**（详见 `docs/ai-eval-report.md`）：

- **JSON Schema 与教学规则合规率**：**100.0%**（24 / 24 全部通过）
- **课堂证据引用真实有效率**：**100.0%**（伪造 `chunk_id / asset_id` 零放行）
- **课外无关问题与注入诱导诚实拒答率**：**100.0%**
- **单堂课成本测算（基于 DeepSeek V4 官方峰谷费率）**：
  - 在线交互（1 次课程答疑 + 5 轮苏格拉底回讲 + 1 次出题与评分，合计约 1.2 万输入 Token、2,500 输出 Token）路由至 `deepseek-flash`：高峰时段单生单课成本仅约 **\$0.0066（约合人民币 0.048 元）**，错峰时段（50% 折扣）低至 **\$0.0033（约合人民币 0.024 元）**，具备极高的大规模高校推广经济可行性。
