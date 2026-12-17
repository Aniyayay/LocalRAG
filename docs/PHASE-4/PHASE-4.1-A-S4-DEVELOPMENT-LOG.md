# PHASE 4.1-A S4 开发日志：ChatService 业务编排与消息成对持久化

- 项目：`D:\GraduationProject\LocalRAG`
- 文档整理：2026-12-09（S6 收尾阶段追溯整理）
- 阶段结论：**PASS**
- 实施日期：2026-12-09（会话实施）
- 资料来源：`docs/PHASE-4/PHASE-4.1-A-S4-CHAT-SERVICE-IMPLEMENTATION-REPORT.md`（本阶段报告已落盘）+ 实际源码与测试

---

## 1. 阶段目标

把已验收的三个部件（S3 校验器、S2 Python Client、既有 `ChatMessageRepository`）串成完整业务链，并明确"失败时到底发生了什么"：

1. 实现 `ChatService`：`ChatRequest → 校验 → conversationId 处理 → Python 调用 → 结果处理 → user/assistant 成对持久化 → 返回业务结果`。
2. 参数校验失败 / Python 失败 → **零写入**。
3. 持久化失败 → **回答不丢失**、如实表达"未保存"、不伪造消息 ID。
4. 成对写入必须**同一事务**，禁止半成品记录。
5. `conversationId` 全链路只用同一个规范化值。
6. 补齐 S1 留白（strip 语义、`persisted/warning/saveError`、refused 落库、历史查询结构）。
7. **不**实现 Controller、**不**实现 HTTP 接口、**不**改 Schema/Python/前端。

---

## 2. 实际完成内容

| 项 | 内容 |
|---|---|
| 新增服务 | `ChatService`（`ask` / `history` + 4 个 record：`ChatRequest`/`ChatSource`/`AnswerResult`/`MessageView`） |
| 扩展 Repository | `ChatMessageRepository.insertPair(user, assistant)`，标注 `@Transactional` |
| 持久化降级 | `persisted` / `warning` / `saveError`（`PERSISTENCE_ERROR`、`SOURCES_SERIALIZATION_FAILED`） |
| 历史查询 | `history(conversationId)`：规范化 → `findByConversationId`（`ORDER BY id`）→ `sources` JSON 解析，损坏降级 `[]` |
| 新增测试 | `ChatServiceTest`（35）+ `ChatMessageRepositoryTransactionTest`（6） |

Java 测试基线：**228 → 269**（+41，BUILD SUCCESS）。

**进入实现前发现的契约缺口**：`docs/` 下当时**没有** PHASE-4 文档，S1 冻结契约只存在于会话记录，三项细节无法复原。按流程停止实现并提交确认，用户裁决后继续：

| 缺口 | 用户裁决 |
|---|---|
| 响应中"未保存"的表达结构 | `persisted`(boolean) + `warning`(可空文本) + `saveError`(可空原因码) |
| `refused=true` 是否落库 | 与普通回答一样成对持久化 |
| 历史查询结构 | 全量 + id 升序；`sources` 损坏降级 `[]`；未知会话 `[]`；不分页 |

---

## 3. 新增和修改文件

| 文件 | 类型 | 大小 | 说明 |
|---|---|---|---|
| `service/ChatService.java` | 新增 | 14,170 B | 编排 + 降级 + 历史查询 + 业务 record |
| `repository/ChatMessageRepository.java` | 修改 | 2,258 → 3,318 B | 仅新增 `@Transactional insertPair`；`insert` / `findByConversationId` 零改动 |
| `test/service/ChatServiceTest.java` | 新增 | 25,889 B | 35 方法（A 校验隔离 12 / B 调用契约 10 / C 持久化 6 / D 历史 7） |
| `test/repository/ChatMessageRepositoryTransactionTest.java` | 新增 | 7,551 B | 6 方法，真实 SQLite 事务 |

未改动：`schema.sql`、`pom.xml`、`application.properties`、Controller、S2 DTO/Client、S3 校验器与异常、Python 源码、前端、PHASE 2/3 文档。正式数据库 `data/localrag.db` SHA256 未变。

---

## 4. 关键设计及原因

### 4.1 `question` 的 strip 语义（S1 未冻结，本阶段决定）

**决定**：校验用 `strip()` 后文本，**发送给 Python 与入库同样使用 `strip()` 后文本**。理由：

1. **口径一致性**：冻结规则是"`strip()` 后 1～1000"。若校验用 strip、传输/入库用原文，则"1000 字符 + 5000 空格"能过校验却以 6005 字符发出，边界形同虚设。
2. **检索语义**：Python `RAGPipeline.answer(question)` 直接 `embedder.embed([question])`，首尾空白会进入向量化输入但不携带语义。
3. **历史一致性**：`chat_messages` 里的 user 消息必须与"当时实际提问"一致，否则历史回读与实时响应不同构。

`strip()` 只删首尾 Unicode 空白，不截断、不改写、不归一化中间内容。回退点单一：`ChatService.ask` 中一行。

### 4.2 为什么"成对写入"放在 Repository 而不是 Service

- 事务边界应贴着 SQL：`insertPair` 内两条 `INSERT` 共用一个连接/事务，`@Transactional` 由外部调用触发代理。Service 若自己 `@Transactional`，会把"Python 调用（可能 60s）"也包进事务，长时间占用 SQLite 唯一连接。
- 失败时 `DataAccessException` **原样上抛**，由 Service 决定降级语义；Repository 不 catch、不重试、不降级为部分成功。

### 4.3 为什么持久化失败不改写回答（TU1）

- 回答生成成本高（检索 + LLM），一次 SQLite 写入失败不应丢弃已生成的回答。
- 但"未保存"必须可见：`persisted=false` + `warning` + `saveError`，且 `AnswerResult` 结构**不含任何消息 ID 字段**，从类型层面杜绝伪造。
- 日志只记录 `conversationId` 与异常**类型**，不记录异常 message（可能含用户问题内容）。

### 4.4 为什么 `sources` 存 camelCase 的 `ChatSource` 而不是 Python 的 `RagSource`

- `sources` 列既是持久化格式也是对外响应格式；存 `ChatSource`（camelCase）使"实时响应"与"历史回读"天然同构，前端只有一种结构。
- 两套 DTO 分离（`client.RagSource` snake_case ↔ `service.ChatSource` camelCase）也避免把 Python 内部字段名泄露到前端。

### 4.5 为什么历史 `sources` 解析采取"严格 + 降级"

- 生产的 `sources` 只由本服务写入，形状可控；因此 `ChatSource` **不加** `@JsonIgnoreProperties(ignoreUnknown)`。
- 异构 JSON（例如误写成 snake_case）若被宽松解析，会得到"字段全空的来源卡片"，比 `[]` 更具误导性。故解析失败 → 降级 `[]` + WARN，且**不中断整次历史查询**。

### 4.6 为什么不把 `retrieval` 存进 `sources`

- `retrieval` 是聚合统计（诊断），`sources` 是来源证据。混存会让"来源"字段含义失真，也违反契约 §4.4。

---

## 5. 核心实现流程

```
ChatService.ask(ChatRequest)
  ├─1 request == null → ChatValidationException("问题不能为空")
  ├─2 validator.validate(question, conversationId, topK, candidateK) → Params
  ├─3 conversationId = params.conversationId() != null ? 该值 : UUID(32 位无连字符)
  ├─4 question = request.question().strip()          ← §4.1 决策
  ├─5 aiClient.answerQuestion(RagAnswerRequest(question, topK, candidateK))  ← 不含会话标识
  │      任意 InternalAi*Exception 原样上抛（不写库、不伪装拒答）
  └─6 persist(conversationId, question, answer)
        ├─ RagSource[] → ChatSource[]
        ├─ writeValueAsString(sources)  失败 → persisted=false / SOURCES_SERIALIZATION_FAILED
        ├─ repository.insertPair(user(question,NULL), assistant(answer,sourcesJson))  ← 单事务
        │      失败 → persisted=false / PERSISTENCE_ERROR（整对已回滚）
        └─ 成功 → persisted=true / warning=null / saveError=null
```

历史查询：

```
history(raw)
  ├─ validator.normalizeConversationId(raw, required=true)
  ├─ repository.findByConversationId(normalized)   ← ORDER BY id
  └─ 逐条 sources JSON → List<ChatSource>；null/空白 → []；解析失败 → [] + WARN
```

---

## 6. 测试与验证证据

```powershell
mvn ... test "-Dtest=ChatServiceTest,ChatMessageRepositoryTransactionTest"
# Tests run: 41, Failures: 0, Errors: 0, Skipped: 0
mvn ... test
# Tests run: 269, Failures: 0, Errors: 0, Skipped: 0 —— BUILD SUCCESS
```

关键证据：

| 结论 | 证据 |
|---|---|
| 校验失败零副作用 | 6 类非法参数用例全部 `verifyNoInteractions(aiClient, messages)` |
| UUID 生成合规 | 长度 32、无连字符、匹配 `[A-Za-z0-9_-]{32}`、两条消息同值 |
| 规范化贯穿 | `"  conv-1  "` → 响应/持久化均为 `conv-1`；Python 请求体不含 `conversation` |
| strip 语义 | Python 收到 `"什么是 RAG？"`（原文 `"   什么是 RAG？  "`）；入库 user.content 相同 |
| 事务真实回滚（**非 Mock**） | assistant `content=null` → `DataAccessException` → `COUNT(*)==0`；回滚不波及其他会话 |
| 降级不丢回答 | Repository 抛 `DataIntegrityViolationException` → 200 + 回答/来源原样 + `persisted=false` + `warning` + `saveError` |
| 序列化失败路径 | Mock `ObjectMapper` 抛 `JsonProcessingException` → `SOURCES_SERIALIZATION_FAILED`，`verify(never()).insertPair` |
| 历史降级 | 4 条中第 2 条 `sources` 损坏 → 该条 `[]`，其余正常返回 |
| 读写同构 | 真正写入的 `sources` JSON 回读后与实时响应整条记录 `assertEquals` |

---

## 7. 遇到的问题及处理过程

| 问题 | 处理 |
|---|---|
| S1 契约文档未落盘，3 项细节无法复原 | 停止实现 → 提交缺口与建议 → 用户裁决 → 继续（见 §2 表格） |
| 测试用 `when(messages.insertPair(...))` 打桩编译失败 | `insertPair` 返回 `void`，`when(void)` 非法；改 `doThrow(...).when(messages).insertPair(...)` |
| 历史解析用例误用 Python 侧 `RagSource`（snake_case）构造历史 JSON，导致降级 `[]`（`expected: <1> but was: <0>`） | 改为按生产写入的 `ChatSource`（camelCase）构造，并补一条"写入→回读"同构用例，防止测试夹具与生产格式脱节 |

---

## 8. 已知局限

1. 持久化失败的 HTTP 层验证在 S5 完成（Repository 用 Mock）；本阶段真实 SQLite 只证明了"回滚"，未证明"经 Service 返回 warning"的单一端到端用例（需在 Service 内人为制造 NOT NULL 失败）。
2. 历史查询**无分页**、无条数上限（契约未定义）。
3. 未与真实 Python 联调（`/internal/rag/answer` 尚不存在）。
4. 两套来源 DTO 并存，字段扩展需同步两处（显式逐字段拷贝，编译期可发现签名变化）。
5. `saveError` 为 S4 新增字段，S1 原文未定义（已由用户确认并写入落盘契约）。

---

## 9. 与下一阶段的关系

- **S5**：Controller 直接返回 `AnswerResult` / `List<MessageView>`，不需要任何字段转换；持久化降级在 HTTP 层表现为"200 + persisted=false"。
- **S6**：本阶段报告成为收尾整理的依据；S1 契约文档在本阶段留白处（§3/§5/§6）必须与本节一致。
- **PHASE 4.2**：`ChatService` 已把 Python 调用隔离在 `InternalAiClient` 后；Python 实现完成后本层无需改动。
