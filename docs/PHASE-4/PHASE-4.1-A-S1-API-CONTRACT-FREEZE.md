# PHASE 4.1-A S1 冻结契约：Java 问答对外接口与 Python 内部问答接口

- 项目：`D:\GraduationProject\LocalRAG`
- 项目名称：《基于检索增强生成（RAG）的本地知识库智能问答系统设计与实现》
- 契约版本：**FINAL**（S1 冻结，S2～S5 按此实现；S4 阶段经用户确认补充 §5 持久化响应字段）
- 落盘日期：2026-12-09（S6 收尾阶段正式落盘）
- 资料来源：S1 契约冻结结论（会话实施记录）+ S2～S5 实际源码交叉核对；凡源码可核实的条款均以源码为准
- 适用范围：PHASE 4.1-A 全部子阶段（S1～S6）与 PHASE 4.2 的接口对齐

> **本契约的地位**：这是 PHASE 4.1-A 的唯一接口事实来源。S2～S5 的代码、测试与报告均不得与本文件冲突；若后续需要变更，必须另行提交并经人工确认，不得在实现中静默修改。
>
> **本契约不包含**：Python 侧真实实现（`POST /internal/rag/answer` 属 PHASE 4.2）、前端界面、分页/流式/鉴权等未定义能力。

---

## 1. 两类接口的区分

| 类别 | 接口 | 暴露对象 | 当前状态 |
|---|---|---|---|
| **Java 对外业务接口** | `POST /api/chat` | 浏览器（经 Java，端口 8080） | **已实现**（S5） |
| **Java 对外业务接口** | `GET /api/chat/conversations/{conversationId}/messages` | 浏览器 | **已实现**（S5） |
| **Python 内部 AI 接口** | `POST /internal/rag/answer` | 仅 Java 内部调用（127.0.0.1:8001，不对外暴露） | **未实现**（PHASE 4.2）；Java 侧调用方与 DTO **已实现**（S2） |

职责边界（PHASE 3 起沿用的架构原则）：

- 浏览器**只**访问 Java；Python 内部服务不对外暴露。
- SQLite 是唯一业务事实来源，**Java 是唯一业务库写入方**；Python 不写业务库。
- `conversationId` **只属于 Java 对外接口**，不进入 Python 内部请求（会话历史由 Java 的 `chat_messages` 承载）。
- Java 不重新执行检索、不改写 Python 返回的来源字段。

---

## 2. `POST /api/chat` 请求契约

请求体（JSON；字段名 camelCase）：

| 字段 | 必填 | 类型 | 规则 |
|---|---|---|---|
| `question` | 是 | string | 非 null；`strip()` 后长度 **1～1000**；不做自动截断、不补默认值 |
| `conversationId` | 否 | string | `strip()` 后长度 **1～64**，字符集 **`[A-Za-z0-9_-]`**；未提供 → Java 生成 32 位无连字符 UUID |
| `topK` | 否 | integer | 默认 **5**；范围 **1～20**；越界不修正为边界值 |
| `candidateK` | 否 | integer | 默认 **20**；范围 **1～100**；且必须 **≥ topK** |

校验顺序（首个错误即返回）：**question → conversationId → topK → candidateK**。

`conversationId` 统一规范化链：`raw → strip() → 校验 → 使用规范化值`；规范化值必须贯穿持久化、响应返回与历史查询，**禁止**"校验一个值、存储另一个值"。

**显式空白不等于未提供**：`"    "` 必须被拒绝（400），不得静默生成新会话。

`question` 的 strip 语义（S1 未冻结，S4 决定并已实现）：校验用 `strip()` 后文本；**发送给 Python 与入库同样使用 `strip()` 后文本**，只删除首尾空白（Unicode 空白），不改写中间内容。理由见 `PHASE-4.1-A-S4-DEVELOPMENT-LOG.md` §4。

校验失败消息（固定文本，逐字对应实现）：

| 场景 | `message` |
|---|---|
| question 为 null / 空白 | `问题不能为空` |
| question 超长 | `问题长度不能超过 1000 个字符` |
| conversationId 必填却缺失 / 空白 | `conversationId 不能为空` |
| conversationId 超长或含非法字符 | `conversationId 不合法` |
| topK 越界 | `topK 必须在 1~20 之间` |
| candidateK 越界 | `candidateK 必须在 1~100 之间` |
| candidateK < topK | `candidateK 必须大于或等于 topK` |

---

## 3. `POST /api/chat` 成功响应契约

HTTP 200，JSON：

| 字段 | 类型 | 语义 |
|---|---|---|
| `conversationId` | string | 本次问答使用的**规范化**会话标识（新建时为生成的 32 位 UUID） |
| `answer` | string | 回答正文；程序级拒答时为固定拒答文案 |
| `refused` | boolean | 是否因"检索无据"程序级拒答（**上游故障不得置为 true**） |
| `model` | string | 实际使用的模型名（由 Python 返回，Java 不推测） |
| `sources` | array | 来源记录列表（可为空数组，不得为 null），结构见 §4 |
| `retrieval` | object \| null | 检索**聚合统计**（诊断用途），不包含完整 Chunk 列表 |
| `persisted` | boolean | 本轮问答是否成功保存到 `chat_messages`（**S4 补充确认**） |
| `warning` | string \| null | 未保存时的提示文本；已保存为 `null`（**S4 补充确认**） |
| `saveError` | string \| null | 未保存时的原因码；已保存为 `null`（**S4 补充确认**） |

`saveError` 取值**仅限**：

- `PERSISTENCE_ERROR`：数据库写入失败（事务已整体回滚）
- `SOURCES_SERIALIZATION_FAILED`：来源 JSON 序列化失败（未写库）

约束：

- 成功保存时 `persisted=true` 且 `warning`、`saveError` 均为 `null`（字段存在，值为 `null`）。
- 未保存时 `persisted=false`，`warning` 非空（实现文案：`回答已生成，但消息历史保存失败`），`saveError` 为上表两个值之一。
- **禁止**在未保存时返回任何消息 ID；响应结构不包含消息 ID 字段。
- `refused=true` 是**正常业务回答**，不是 HTTP 错误，且仍按 §5 成对持久化。

---

## 4. `POST /internal/rag/answer`（Python 内部接口）

### 4.1 请求体（Java → Python，snake_case）

| 字段 | 类型 | 说明 |
|---|---|---|
| `question` | string | 已校验、已 strip 的问题文本 |
| `top_k` | integer | 生效的 topK |
| `candidate_k` | integer | 生效的 candidateK（≥ top_k） |

**不包含** `conversationId`。Java 侧对应 DTO：`com.localrag.client.RagAnswerRequest`。

### 4.2 成功响应体（Python → Java，snake_case）

| 字段 | 类型 | 必需 | 说明 |
|---|---|---|---|
| `answer` | string | 是 | 回答正文；程序级拒答时为固定文案 |
| `refused` | boolean | 是 | 检索无据的程序级拒答标志 |
| `model` | string | 是 | 实际模型名 |
| `sources` | array | 是 | 来源列表（可为空数组，不得缺失） |
| `retrieval` | object | 否 | 聚合统计，可为 null |

Java 侧在反序列化后校验 `answer` / `refused` / `model` / `sources` 非 null；缺失任一 → `INTERNAL_AI_INVALID_RESPONSE`（502）。响应中出现的未知字段被忽略（前向兼容）。

### 4.3 `sources` 元素结构（10 字段，snake_case）

| 字段 | 类型 | 可空 | 说明 |
|---|---|---|---|
| `chunk_id` | string | 否（Python 侧始终提供） | Chunk 唯一 ID，格式 `<document_id>:<5 位序号>` |
| `document_id` | string | 是 | 所属文档 ID |
| `source_file` | string | 否（Python 侧始终提供） | 来源文件名 |
| `source_type` | string | 否（Python 侧始终提供） | `pdf` / `docx` / `txt` |
| `page_number` | integer | 是 | 页码（PDF 物理页；DOCX/TXT 为 1） |
| `chunk_index` | integer | 是 | 文档内 Chunk 序号 |
| `start_offset` | integer | 是 | 规范化全文起始字符偏移 |
| `end_offset` | integer | 是 | 规范化全文结束字符偏移 |
| `score` | number | 是 | RRF 融合分（**仅诊断用途，不可解释为答案置信度**） |
| `snippet` | string | 是 | 来源文本预览 |

**可空字段必须保持 `null`，禁止用 0 / 0.0 / 空串填充**——否则会向用户呈现"来源定位完整"的虚假信息。Java 侧因此使用包装类型（`Integer` / `Double`）。

> **PHASE 4.2 待办**：Python 现有 `SourceCitation` 只提供 `chunk_id / source_file / source_type / page_number / score` 五个字段（`document_id / chunk_index / start_offset / end_offset / snippet` 尚缺）。Java 侧已按"可空"实现，PHASE 4.2 补齐后 Java 无需改动。

### 4.4 `retrieval` 结构

聚合统计，契约内记录三个键：`top_k`、`candidate_k`、`hits`。Java 以 `Map<String, Object>` 承载，对 Python 侧新增聚合字段保持兼容；**不得**把 `retrieval` 存入 `sources` 列。

---

## 5. Java 持久化契约（`chat_messages`）

表结构（PHASE 1 已定，PHASE 4.1-A **零修改**）：

```sql
chat_messages(
  id              INTEGER PRIMARY KEY AUTOINCREMENT,
  conversation_id TEXT NOT NULL,
  role            TEXT NOT NULL,      -- 'user' | 'assistant'
  content         TEXT NOT NULL,
  sources         TEXT,               -- 仅 assistant 写 JSON；user 为 NULL
  created_at      TEXT NOT NULL       -- ISO-8601 文本
)
```

规则：

1. 一次成功问答写入**一对**消息：`user`（question）+ `assistant`（answer）。
2. 两条消息必须在**同一数据库事务**中提交；任一条失败 → **整对回滚**，禁止出现"只有 user、没有 assistant"的半成品。
3. 两条消息使用**同一个规范化 conversationId**。
4. `assistant.sources` 保存来源 JSON（camelCase 数组，与对外响应同构）；`user.sources` 为 `NULL`。
5. 不保存 `retrieval`；不在持久化阶段重新查询或改写 Python 返回的来源。
6. `refused=true` 的问答与应用正常回答走**同一路径**（成对写入；`sources` 为 `[]`）。
7. 参数校验失败、Python 调用失败 → **不写任何消息**。

---

## 6. `GET /api/chat/conversations/{conversationId}/messages` 契约

- 路径参数 `conversationId` **必填**，使用与 POST **同一个**规范化/校验函数（`normalizeConversationId(raw, required=true)`）。
- 排序：按数据库 `id` **升序**；**全量返回，不分页**（PHASE 4.1-A 范围外）。
- 未知会话 → `200` + `[]`。
- 元素结构：`{ id, role, content, sources[], createdAt }`，`sources` 为来源数组（与 §4.3 的 camelCase 结构一致）。
- `sources` JSON 为 `NULL`/空白/解析失败 → 该条降级为 `[]` 并记 WARN，**不得**导致整次历史查询失败。
- 参数非法 → `400` `VALIDATION_ERROR`，且**不得访问 Repository**。

---

## 7. 错误映射契约

| 场景 | HTTP | `error` 码 | 附加字段 | 实现状态 |
|---|---:|---|---|---|
| 请求参数非法 | 400 | `VALIDATION_ERROR` | `message` | **已实现**（`DocumentExceptionHandler.handleChatValidation`） |
| Python 返回非 2xx | 502 | `INTERNAL_AI_HTTP_ERROR` | `upstreamStatus`、`message` | **已实现**（桩服务验证） |
| Python 连接超时 | 504 | `INTERNAL_AI_CONNECT_TIMEOUT` | `message` | **已实现**（MVC 切片验证；真机连接超时未做真实联调） |
| Python 读取超时 | 504 | `INTERNAL_AI_READ_TIMEOUT` | `message` | **已实现**（集成测试真实触发：桩延迟 1500ms / 读超时 1s） |
| Python 空响应 / 非法 JSON / 缺少必需字段 | 502 | `INTERNAL_AI_INVALID_RESPONSE` | `message` | **已实现**（桩服务验证） |
| Python 连接被拒/不可达 | 502 | `INTERNAL_AI_UNAVAILABLE` | `message` | **已实现**（PHASE 1 起沿用，PHASE 3 已验收） |
| SQLite 持久化失败 | **200** | （无 error 码） | `persisted=false`、`warning`、`saveError` | **已实现**（Repository 层真实回滚 + HTTP 层降级验证） |
| 业务未就绪（启动恢复中/失败） | 503 | `SERVICE_NOT_READY` | `message` | **已实现**（PHASE 3 门闸，覆盖 `/api/**`） |

错误响应体统一为 `{"error": code, "message": message}`（`INTERNAL_AI_HTTP_ERROR` 额外含 `upstreamStatus`）。

**不得**将上游故障伪装成 `refused=true`；`refused` 只表示"检索无据"。

---

## 8. 已实现 / 未实现 一览（避免把计划写成成果）

| 能力 | 状态 | 说明 |
|---|---|---|
| Java 对外两个接口 | ✅ 已实现 | S5，含 35 个测试方法 |
| Java 侧 Python 调用与 DTO | ✅ 已实现 | S2，21 个测试方法（自建 JDK HttpServer 桩） |
| 参数校验与错误映射 | ✅ 已实现 | S3，45 个测试方法 |
| 问答编排 + 成对事务持久化 + 失败降级 | ✅ 已实现 | S4，41 个测试方法（含真实 SQLite 回滚） |
| Python `POST /internal/rag/answer` | ❌ **未实现** | PHASE 4.2 |
| `SourceCitation` 补齐 5 个字段 | ❌ **未实现** | PHASE 4.2 |
| 真实 Python / Ollama 端到端问答联调 | ❌ **未做** | PHASE 4.2；当前所有"问答链"验证均为桩服务 |
| `min_retrieval_score` 阈值拒答策略 | ❌ 参数存在但默认 `None`（未启用） | 阈值取值与策略属 PHASE 4.4 |
| 历史分页 / 会话列表 / 流式输出 | ❌ 未定义 | 契约外，需另行确认 |

---

## 9. 本契约的验证方式

| 契约条款 | 验证证据 |
|---|---|
| §2 参数规则与顺序 | `ChatRequestValidatorTest`（38 方法）+ `ChatApiIntegrationTest` 7 个 400 用例 |
| §3 响应结构与 `persisted/warning/saveError` | `ChatServiceTest`（35）+ `ChatApiIntegrationTest`（23）+ `ChatApiFailureIsolationTest`（5） |
| §5 成对事务与回滚 | `ChatMessageRepositoryTransactionTest`（6，真实 SQLite） |
| §6 历史查询与降级 | `ChatServiceTest` D 组 + `ChatApiIntegrationTest` 5 个 GET 用例 |
| §7 错误映射 | `ErrorMappingChatValidationTest`（7）+ `ChatControllerExceptionMappingTest`（7）+ `ChatApiIntegrationTest` 上游失败用例 |
| §4 Python 契约（Java 侧） | `InternalAiClientRagAnswerTest`（21，桩） |

**注意**：以上全部为 Java 侧（含桩）验证。§4 的 **Python 侧实现**尚无任何验证，属 PHASE 4.2。

---

## 相关文档

- `PHASE-4.1-A-DEVELOPMENT-LOG.md`（阶段总体开发记录）
- `PHASE-4.1-A-S1-DEVELOPMENT-LOG.md` ～ `PHASE-4.1-A-S6-DEVELOPMENT-LOG.md`（小阶段日志）
- `PHASE-4.1-A-S4-CHAT-SERVICE-IMPLEMENTATION-REPORT.md`（S4 实施报告）
- `docs/PROJECT-ROADMAP-PHASE-1-7.md`（阶段体系与 PHASE 4.2 边界）
