# PHASE 4.1-A S1 开发日志：API 接口契约冻结

- 项目：`D:\GraduationProject\LocalRAG`
- 文档整理：2026-12-09（S6 收尾阶段追溯整理）
- 阶段结论：**PASS**（契约冻结完成；三项细节留待后续确认，已在 S4 前闭环）
- 资料来源：S1 契约冻结结论（会话实施记录）+ 契约已落盘为 `PHASE-4.1-A-S1-API-CONTRACT-FREEZE.md`

> **追溯声明**：S1 是**纯契约设计阶段，没有产生任何源码、测试或数据库改动**。S1 的原始实施报告只存在于会话记录，未在项目中落盘；本日志依据该结论与 S2～S5 的实际源码交叉核对整理，凡源码可核实的条款以源码为准。

---

## 1. 阶段目标

在写任何问答代码之前，先把"Java 对外接口 + Python 内部接口"的字段、语义、错误码、持久化规则一次性定死，避免后续 S2～S5 各写一套：

1. 确定 Java 对外两个接口的路径、请求/响应字段与取值规则。
2. 确定 Java → Python 内部问答接口的请求/响应契约。
3. 确定参数校验规则与校验顺序、固定错误文案。
4. 确定异常 → HTTP 状态码的映射表。
5. 确定"Python 成功但数据库写入失败"（TU1）等边界语义。
6. 明确 Java 与 Python 的职责边界，防止 Python 落库、Java 重新检索。

---

## 2. 实际完成内容

产出并通过冻结的契约条款（详见 `PHASE-4.1-A-S1-API-CONTRACT-FREEZE.md`）：

| 编号 | 冻结内容 |
|---|---|
| C-1 | 接口清单：`POST /api/chat`、`GET /api/chat/conversations/{conversationId}/messages`、内部 `POST /internal/rag/answer` |
| C-2 | question：非 null，`strip()` 后 1～1000，不截断、不补默认值 |
| C-3 | conversationId：可选，`strip()` 后 1～64，字符集 `[A-Za-z0-9_-]`；`raw → strip() → 校验 → 使用规范化值`；缺失时由业务层生成 32 位无连字符 UUID |
| C-4 | topK 默认 5（1～20）、candidateK 默认 20（1～100，且 ≥ topK）；越界不修正为边界值 |
| C-5 | 校验顺序 question → conversationId → topK → candidateK，首个错误即返回 |
| C-6 | 错误响应体 `{"error": code, "message": message}`；参数错误 400 `VALIDATION_ERROR` |
| C-7 | Python 内部请求只含 `question / top_k / candidate_k`，**不含 conversationId** |
| C-8 | Python 响应 `answer / refused / model / sources / retrieval`；`sources` 10 字段且可空字段必须保持 null |
| C-9 | 异常映射表：400 / 502（+upstreamStatus）/ 504（连接、读取）/ 502（无效响应）/ 200 + `persisted=false`（持久化失败） |
| C-10 | TU1：Python 成功但落库失败 → 仍返回已生成回答，不伪造记录、不声称已保存 |
| C-11 | TU2：来源只来自 Python，Java 不得重新查询 `chunks` 补字段 |
| C-12 | TU3：未知会话历史查询 → `200 []` |
| C-13 | TU4：问题长度上限 1000，手工校验（项目未引入 Bean Validation） |

**明确留给后续处理的开放项**（S1 当时未冻结，均有记录、未静默决定）：

1. `question` 发送给 Python 前是否 `strip`（S1 只冻结"校验用 strip 后长度"）。
2. 响应中"消息未保存"的具体表达结构（S1 只冻结"必须如实表达未保存"）。
3. `refused=true` 是否落库。
4. 历史查询的排序/分页/字段结构细节。

上述 1～3 在 **S4-2** 提交确认后闭环（用户裁决），4 亦在 S4-2 一并确认。确认结果已并入落盘契约 §3/§5/§6。

---

## 3. 新增和修改文件

| 阶段 | 生产代码 | 测试代码 | 文档 |
|---|---|---|---|
| S1 当轮 | **无** | **无** | 无（报告仅在会话中） |
| S6 补记 | 无 | 无 | `docs/PHASE-4/PHASE-4.1-A-S1-API-CONTRACT-FREEZE.md`（新增，契约正式落盘） |

S1 不新增依赖、不改 Schema、不改任何既有 Java/Python 文件——这是本阶段"零风险"的体现：契约阶段只产出决策。

---

## 4. 关键设计及原因

### 4.1 为什么先冻结契约

- 问答功能横跨 Java 三处（Controller/Service/Client）与 Python 一处，字段一旦分散定义就会漂移（例如 Java 用 `topK`、Python 用 `top_k`、前端再写一套）。
- 冻结后 S2（Client）、S3（校验）、S4（编排）、S5（Controller）可以**并行地按同一份字段表实现**，测试也能直接断言字段名。

### 4.2 为什么 `conversationId` 不传给 Python

- 会话历史在 Java 的 `chat_messages` 里，Python 不需要也不该感知会话概念；传入会导致 Python 侧出现第二套会话状态（与"SQLite 是唯一业务事实来源"冲突）。
- 因此 Python 内部接口是无状态化的：同样的 question + 同样的检索参数 → 同样的检索行为。

### 4.3 为什么来源字段用包装类型（`Integer` / `Double`）

- PHASE 2 的 Python `SourceCitation` 只有 5 个字段，`document_id / chunk_index / start_offset / end_offset / snippet` 在 PHASE 4.2 之前可能缺失。
- 若用基本类型，缺失会被反序列化成 `0`，前端会显示"第 0 页、偏移 0"，属于**伪造来源定位**。故契约强制"缺失保持 null"。

### 4.4 为什么把"检索无据拒答"与"上游故障"彻底分开

- PHASE 2 已确认两种拒答：程序级拒答（检索为空，`refused=true`，LLM 零调用）与模型级拒答（检索非空但资料不足，`refused=false`）。
- 上游故障（Ollama 挂掉、Python 500、超时）若被包装成 `refused=true`，前端会把"服务坏了"显示成"知识库没有相关内容"，属于最危险的误导。契约因此规定：故障**必须**走 5xx 映射。

### 4.5 为什么"落库失败仍返回回答"（TU1）

- 回答生成成本高（检索 + LLM 推理），若因一次 SQLite 写入失败就丢弃回答，用户体验与资源使用都不合理。
- 但"未保存"必须**可见**：因此要求响应中显式表达未保存，禁止伪造消息 ID，禁止声称历史已保存。具体字段结构留待确认后补充（S4 确认 `persisted/warning/saveError`）。

---

## 5. 核心实现流程

S1 无代码流程，实际产出是决策流程：

```
PHASE 3 交付（Java 文档管理 + 就绪门闸；Python 解析/索引；RAG Pipeline 已在 Python 侧独立可用）
        │
        ├─ 梳理问答需要的数据流：前端 → Java(会话/持久化) → Python(检索+生成) → 返回
        ├─ 逐个字段确定：谁产生、谁校验、谁存储、谁展示
        ├─ 确定错误分层：参数错误(Java) / 上游故障(Python+Java 映射) / 落库失败(Java 降级)
        └─ 冻结 → 输出契约 → 进入 S2 实现
```

---

## 6. 测试与验证证据

| 项 | 结果 |
|---|---|
| S1 新增测试 | **0**（契约阶段无代码） |
| 进入 S1 时 Java 测试基线 | 162/162（PHASE 3-C-4-5-C 交付状态） |
| 契约自检方式 | 条款逐条对照 PHASE 2/3 的既有实现（Python `RAGAnswer` 字段、`SourceCitation` 字段、错误码表）确认无冲突 |
| 契约落地验证 | S2～S5 累计新增 142 个测试方法（S2 21 + S3 45 + S4 41 + S5 35），全部按本契约断言字段与错误码 |

> 注：S3 的 45 个方法中含 7 个错误映射回归测试；S4 的 41 个含 6 个 Repository 真实事务测试。Java 基线由 162 → 183 → 228 → 269 → 304。

---

## 7. 遇到的问题及处理过程

| 问题 | 处理 |
|---|---|
| `question` 是否 strip 未定 | S1 明确"不冻结"，交由业务层决定并记录理由（S4 已决定：校验/传输/入库统一 strip，见 S4 日志 §4） |
| "未保存"的响应结构未定 | S1 只冻结语义（必须如实表达），结构留待确认；S4-2 由用户裁决为 `persisted + warning + saveError`，已写入落盘契约 §3 |
| `refused` 是否落库未定 | S1 未规定；S4-2 由用户裁决为"与普通回答一样成对持久化" |
| 历史查询排序/分页未定 | S1 未规定；S4-2 裁决为"全量、id 升序、不分页" |
| S1 报告未落盘 | 本阶段（S6）正式落盘为 `PHASE-4.1-A-S1-API-CONTRACT-FREEZE.md`，并在此日志中如实标注资料来源 |

以上"未定"项均为**显式留白**（有记录、走确认流程），不是遗漏。

---

## 8. 已知局限

1. 契约只覆盖 PHASE 4.1-A 需要的部分：不含分页、会话列表、流式输出、鉴权、限流。
2. 契约对 Python 侧的要求（`POST /internal/rag/answer`、`sources` 10 字段）**尚未被 Python 实现验证**——PHASE 4.2 才能真正闭环。
3. `retrieval` 的三个键（`top_k/candidate_k/hits`）是聚合统计的**约定值**，Python 侧字段集合可能扩展；Java 侧以 `Map` 承载，不保证键名稳定。
4. `min_retrieval_score` 阈值拒答策略未在契约内定义（参数存在、默认未启用），属 PHASE 4.4。
5. S1 原始讨论中的细化过程（备选方案取舍的逐条记录）只存在于会话记录，本日志给出的是最终结论与理由。

---

## 9. 与下一阶段的关系

- **S2**：按契约 §4 实现 Java 侧 DTO 与 `InternalAiClient.answerQuestion`；契约的"不含 conversationId""缺失字段保持 null"直接决定了 DTO 设计。
- **S3**：按契约 §2/§7 实现校验器与 400 映射；校验顺序与固定文案逐字来自契约。
- **S4**：按契约 §3/§5 实现编排与成对事务持久化；同时补齐 S1 留白（strip 语义、`persisted/warning/saveError`、refused 落库）。
- **S5**：按契约 §2/§3/§6/§7 实现两个对外接口；Controller 不得实现第二套校验。
- **PHASE 4.2**：按契约 §4 实现 Python `POST /internal/rag/answer`，并补齐 `sources` 的 5 个缺失字段。
