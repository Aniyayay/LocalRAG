# PHASE 4.1-A / S4 — ChatService 问答业务编排与消息持久化 实施报告

- 阶段：PHASE 4.1-A（Java 问答接口与业务骨架）/ S4
- 实施日期：2026-12-09
- 前置验收：S1 契约冻结 FINAL（PASS）、S2 Client 层（PASS）、S3 参数校验与错误映射（PASS）
- 报告结论：**PASS**

---

## 1. 实施结论

**PASS**

`ChatService` 已完成问答业务编排：参数校验 → conversationId 规范化/生成 → Python 调用 → 结果处理 → 同一事务成对写入 user/assistant → 返回业务结果；持久化失败按 TU1 语义降级为「回答照常返回 + `persisted=false` + `warning`/`saveError`」，不伪造消息 ID、不声称已保存。历史查询能力（Service + Repository）就绪，Controller 未实现（属 S5）。

新增 41 个 JUnit 测试方法，Java 全量回归 **269/269 通过**，无回归、无越界改动。

进入实现前发现 **S1 冻结契约文档未落盘**（`docs/` 下无 PHASE-4 文档，工作区仅存 4 处代码注释引用），三项契约细节无法复原。按 S4 §8/S4-2 要求先提交确认，用户确认后实施：

| 缺口 | 用户裁决 |
|---|---|
| POST /api/chat 响应中「未保存」的表达 | `persisted`(boolean) + `warning`(可空文本) + `saveError`(可空原因码) |
| refused 是否落库 | 与普通回答一样成对持久化 |
| 历史查询结构 | 全量 + id 升序；`sources` 损坏降级 `[]`；未知会话 `[]`；不实现分页 |

---

## 2. 实施前检查（实际源码）

| 项目 | 实际内容 | 位置 |
|---|---|---|
| 消息表 | `chat_messages(id INTEGER PK AUTOINCREMENT, conversation_id TEXT NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL, sources TEXT, created_at TEXT NOT NULL)` + `idx_chat_messages_conversation_id`；无 UNIQUE、无外键 | `schema.sql:34-43` |
| Repository（改动前） | 仅 `insert(ChatMessageRecord)`（`GeneratedKeyHolder` 回填自增 id）、`findByConversationId(String)`（`SELECT * ... WHERE conversation_id = ? ORDER BY id`）；**无 `insertPair`、无 `@Transactional`** | `ChatMessageRepository.java`（2,258 B） |
| 实体 | `ChatMessageRecord(Long id, String conversationId, String role, String content, String sources, String createdAt)` | `model/ChatMessageRecord.java` |
| 事务现状 | `@Transactional` 已用于 `DocumentRepository.saveDocumentWithChunks` / `saveChunksAndMarkReady` / `markDeleting`，均由外部 Bean 调用（代理生效）；Spring Boot 自动配置 `DataSourceTransactionManager`；Hikari `maximumPoolSize=1`、`busy_timeout=5000`、`PRAGMA foreign_keys=ON` | `DocumentRepository.java:104/116/129`、`DatabaseConfig.java` |
| 校验器 | `validate(question, conversationId, topK, candidateK) → Params(conversationId, topK, candidateK)`；conversationId 为 `null` 返回 `null`（交业务层生成）；空白/非法抛 `ChatValidationException`；question 不入 `Params` | `ChatRequestValidator.java:165-181` |
| Client | `answerQuestion(RagAnswerRequest{question, topK, candidateK})`；`RagAnswerResponse{answer, refused(Boolean), model, sources, retrieval(Map)}`，校验 answer/refused/model/sources 非 null | `InternalAiClient.java:169-180,247-268` |
| 来源 DTO | `RagSource` 10 字段，`pageNumber/chunkIndex/startOffset/endOffset` 为 `Integer`、`score` 为 `Double`，缺失保持 `null` | `client/RagSource.java` |
| 既有约定 | 32 位无连字符 ID：`UUID.randomUUID().toString().replace("-", "")`；时间戳 `Instant.now().toString()`；JSON 使用注入的 `ObjectMapper`；响应结构用 Service 内嵌 `record`（`DocumentService.UploadResult` 已有 `indexSynced` + `indexWarning` 同类降级范式） | `DocumentService.java:105,349-391` |
| 错误映射 | `DocumentExceptionHandler.handleChatValidation → 400 VALIDATION_ERROR`；`InternalAiExceptionHandler → 502 INTERNAL_AI_UNAVAILABLE / INTERNAL_AI_HTTP_ERROR(+upstreamStatus)`（S5 接线，本轮未改） | `controller/*ExceptionHandler.java` |

---

## 3. 文件变更清单

| 文件 | 类型 | 大小 | 职责 |
|---|---|---|---|
| `java-backend/src/main/java/com/localrag/service/ChatService.java` | 新增 | 14,170 B | 问答编排 + 成对持久化降级 + 历史查询 + 4 个业务 record（`ChatRequest`/`ChatSource`/`AnswerResult`/`MessageView`） |
| `java-backend/src/main/java/com/localrag/repository/ChatMessageRepository.java` | 修改 | 2,258 → 3,318 B | 新增 `@Transactional void insertPair(user, assistant)`；`insert` / `findByConversationId` 未改动 |
| `java-backend/src/test/java/com/localrag/service/ChatServiceTest.java` | 新增 | 25,889 B | 35 个方法：A 校验隔离 / B Python 契约 / C 成对持久化与降级 / D 历史查询 |
| `java-backend/src/test/java/com/localrag/repository/ChatMessageRepositoryTransactionTest.java` | 新增 | 7,551 B | 6 个方法：真实 SQLite 下的成对写入、两种失败回滚、会话隔离、id 升序 |

未改动：Python 源码/测试、`schema.sql`、`pom.xml`、`application.properties`、Controller、S1/S2/S3 已验收契约与 DTO、PHASE 2/3 历史文档、前端。正式数据库 `data/localrag.db` SHA256 仍为 `07CFC2B2172631244C6E05B0CF6C3062B77ACC54E9374E05C6A141C3B0B7BAF4`（与进入本轮前一致）。

---

## 4. ChatService 调用链

```
ChatService.ask(ChatRequest)
  │
  ├─1  request == null → ChatValidationException("问题不能为空")
  │
  ├─2  ChatRequestValidator.validate(question, conversationId, topK, candidateK)
  │      question → conversationId → topK → candidateK，首个错误即抛（异常原样上抛，不 catch）
  │      → Params(conversationId 规范化值 | null, topK, candidateK)
  │
  ├─3  conversationId = params.conversationId() != null ? 该值 : UUID(32 位无连字符)
  │      全程唯一来源：响应、Python 之外的一切（持久化）都用这一个变量
  │
  ├─4  question = request.question().strip()   ← 唯一一次去空白，见 §5
  │
  ├─5  InternalAiClient.answerQuestion(new RagAnswerRequest(question, topK, candidateK))
  │      无 conversationId；HTTP/连接/超时/结构异常原样上抛（不写库、不伪装拒答）
  │
  └─6  persist(conversationId, question, answer)
        ├─ sources = RagSource → ChatSource（camelCase，10 字段，缺失保持 null）
        ├─ sourcesJson = objectMapper.writeValueAsString(sources)
        │     失败 → persisted=false, saveError=SOURCES_SERIALIZATION_FAILED（不写库）
        ├─ messages.insertPair(user(question,null), assistant(answer,sourcesJson))  ← 单事务
        │     失败 → persisted=false, saveError=PERSISTENCE_ERROR（事务已整体回滚）
        └─ 成功 → persisted=true, warning=null, saveError=null
```

历史查询：

```
ChatService.history(conversationId)
  ├ validator.normalizeConversationId(raw, required=true)  ← 与 POST 同一个规范化函数
  ├ repository.findByConversationId(normalized)            ← ORDER BY id ASC
  └ 逐条 sources JSON → List<ChatSource>；null/空白 → []；解析失败 → [] + WARN（不中断整次查询）
```

---

## 5. question 处理决策

**决策：校验用 strip 后文本，发送给 Python 与落库也使用 strip 后文本。**

- 处理层次：`ChatService.ask` 第 4 步，`request.question().strip()`；**只 strip 首尾空白（`String.strip()`，Unicode 空白），不动任何中间内容**。
- 依据：S1 未冻结该点（`ChatRequestValidator` 注释明确「是否使用 strip 后的值由 S4 业务层决定」）；`Params` 刻意不携带 question，正是为把该决策留在业务层。
- 为什么不用原始文本：
  1. **口径一致性**：冻结规则是「`strip()` 后长度 1～1000」。若校验用 strip、传输/存储用原文，则 `1000 字符 + 5000 空格` 的问题可以通过校验却以 6005 字符发往 Python 并入库，1～1000 的边界形同虚设。
  2. **检索语义**：`RAGPipeline.answer(question)` 直接 `embedder.embed([question])`，首尾空白会进入向量化输入，但不携带任何语义；strip 后文本才是用户意图的规范形式。
  3. **历史一致性**：历史回读的 user 消息与实时响应必须同构，否则前端展示与"当时的提问"不一致。
- 未删除有意义内容：`strip()` 只删首尾空白字符，不截断、不改写、不做归一化（不折叠中间空白、不做全角转半角）。
- 测试证据：`ChatServiceTest#pythonReceivesStrippedQuestionAndValidatedRetrievalParams`（`"   什么是 RAG？  "` → Python 收到 `"什么是 RAG？"`）、`#successfulAnswerPersistsUserAndAssistantPair`（入库 user.content 同为 `"什么是 RAG？"`）。
- 回退点：若后续要求"原文发送"，只需改 `ChatService.ask` 中一行（`String question = request.question();`），校验逻辑无需变动。

---

## 6. refused 处理决策

**决策：`refused=true` 视为一次成功完成的问答业务响应，与普通回答一样成对持久化。**

- 依据：S1 未明确规定（本轮由用户在 S4-2 确认）。语义上 `refused` 是 Python 在"检索无据"时的**程序级拒答**（LLM 零调用、`answer` 为固定文案、`sources=[]`），属正常业务结果；S1 的异常路径只覆盖"上游故障"，明确要求不得把故障伪装成拒答。
- 实现：`persist` 对 refused 与普通回答走同一条代码路径，无分支。assistant.content = 拒答文案，assistant.sources = `"[]"`（`ChatSource` 空列表序列化）。
- 不写入历史的只有两类：参数校验失败（不调用 Python）、Python 调用失败（异常上抛）。
- 测试证据：`ChatServiceTest#refusedResponseIsSuccessfulBusinessAnswerAndIsPersisted`（`refused=true` → `persisted=true`、`pair[1].content` 为拒答文案、`pair[1].sources == "[]"`）；`#pythonFailureIsNotDisguisedAsRefusal`（502 异常上抛，`verify(messages, never()).insertPair`）。

---

## 7. 成对持久化与事务证据

`insertPair` 位于 `ChatMessageRepository`，标注 `@Transactional`，由 `ChatService`（外部 Bean）调用 → Spring 事务代理生效；两条 `INSERT` 共用一个连接与事务，任一条失败整体回滚。

### 7.1 六种场景的实测结果

| 场景 | 用例 | 结果 |
|---|---|---|
| 正常保存（真实 SQLite） | `insertPairWritesBothMessagesInOneTransaction` | 2 行、role 正确、`conversation_id` 相同、assistant.sources 原样、id 递增 |
| 第一条写入失败 | `firstMessageFailureLeavesNoRow`（user.content=null → NOT NULL） | 抛 `DataAccessException`，`COUNT(*)==0` |
| 第二条写入失败 | `secondMessageFailureRollsBackTheFirstMessage`（assistant.content=null） | 抛 `DataAccessException`，`COUNT(*)==0`，`findByConversationId` 为空 → **证明 user 行被真实回滚** |
| 回滚不波及其他会话 | `rollbackDoesNotDiscardOtherConversations` | 已提交的 conv-keep 仍为 2 行，失败会话 0 行 |
| 事务真实生效（非 Mock 调用顺序） | 上述 3 条均在 `@SpringBootTest` + 临时 SQLite 中执行，测试类**不加** `@Transactional`，故提交/回滚是数据库真实行为 | 通过 |
| 持久化失败仍返回回答 | `ChatServiceTest#persistenceFailureStillReturnsTheGeneratedAnswer` | `answer` 原样、`sources` 原样、`conversationId` 原样、`persisted=false` |
| 不伪造保存成功 | `#persistenceFailureDoesNotClaimHistoryWasSaved` | `persisted=false`、`warning` 非空；`AnswerResult` 结构本身**不含任何消息 ID 字段** |

### 7.2 降级响应结构（用户已确认）

```json
{
  "conversationId": "conv-1",
  "answer": "回答正文",
  "refused": false,
  "model": "qwen2.5:7b",
  "sources": [ { "chunkId": "doc-1:00001", "documentId": "doc-1", "sourceFile": "a.pdf",
                 "sourceType": "pdf", "pageNumber": 2, "chunkIndex": 7,
                 "startOffset": 100, "endOffset": 356, "score": 0.253, "snippet": "相关片段" } ],
  "retrieval": { "top_k": 5, "candidate_k": 20 },
  "persisted": false,
  "warning": "回答已生成，但消息历史保存失败",
  "saveError": "PERSISTENCE_ERROR"
}
```

- `saveError` 取值：`PERSISTENCE_ERROR`（事务回滚）/ `SOURCES_SERIALIZATION_FAILED`（未写库）——后者用 `ChatServiceTest#sourcesSerializationFailureIsReportedAsNotSaved` 覆盖（Mock `ObjectMapper` 抛 `JsonProcessingException`，`verify(messages, never()).insertPair`）。
- 保存成功时 `persisted=true`、`warning=null`、`saveError=null`。
- 服务端诊断：`log.warn` 只记录 `conversationId` 与异常**类型**，不记录异常 message（避免泄露用户问题内容）。

---

## 8. conversationId 证据

| 环节 | 规则 | 证据 |
|---|---|---|
| 校验与规范化 | 唯一入口 `ChatRequestValidator.normalizeConversationId`（POST 与 GET 共用） | S3 已验收；`history` 亦调用同一函数 |
| 未提供 | 业务层生成 `UUID.randomUUID().toString().replace("-", "")` → 32 位、无连字符、满足 `[A-Za-z0-9_-]` | `#missingConversationIdGenerates32CharHyphenlessUuid`（长度 32、无 `-`、正则 `[A-Za-z0-9_-]{32}`、且 insertPair 两条记录均为该值） |
| 多次新建 | 互不相同 | `#generatedConversationIdDiffersBetweenCalls` |
| 带空白输入 | `"  conv-1  "` → `conv-1`，响应与持久化都用规范化值 | `#paddedConversationIdIsNormalizedForResponseAndPersistence` |
| 显式空白 | `"    "` 拒绝（不等于未提供） | `#blankConversationIdIsRejectedNotTreatedAsMissing`（`conversationId 不能为空`） |
| Python 调用 | 不传 conversationId | `#requestToPythonCarriesNoConversationId`（序列化 `RagAnswerRequest` 后不含 `conversation`） |
| 数据库 | 两条消息使用同一规范化值 | `#successfulAnswerPersistsUserAndAssistantPair`、repository 集成测试 |
| 返回 | `AnswerResult.conversationId` = 同值 | 同上 |
| 历史查询 | 先规范化再查 | `#historyNormalizesConversationIdBeforeQuery`（`"  conv-1  "` → `findByConversationId("conv-1")`） |

---

## 9. 历史查询实现

- **已实现**：`ChatService.history(conversationId)` + 复用既有 `ChatMessageRepository.findByConversationId`（**未新增 Repository 查询方法**——现有 `ORDER BY id` 已满足冻结的升序要求）。
- 查询规则：`normalizeConversationId(raw, required=true)` → 按规范化值查询 → 返回 `List<MessageView>`。
- 排序：`ORDER BY id` 升序（数据库层），Service 保持顺序不做重排：`#historyPreservesRepositoryOrder`、`ChatMessageRepositoryTransactionTest#findByConversationIdOrdersByIdAscending`（4 条按 id 严格递增）。
- 返回结构：`MessageView(Long id, String role, String content, List<ChatSource> sources, String createdAt)`；无分页（S1 未定义分页，用户确认本轮不实现）。
- `sources` JSON 降级：`null`/空白 → `[]`；解析失败 → `[]` + `log.warn`，**不中断整次查询**，同批其他消息正常返回：`#corruptSourcesJsonDegradesToEmptyListWithoutFailingHistory`（4 条中第 2 条损坏，其余 3 条正常）。
- 空历史：未知会话返回 `[]`（TU3）：`#historyReturnsEmptyListForUnknownConversation`。
- 读写同构：真正写入 `sources` 列的 JSON 原样喂回历史查询，得到的 `ChatSource` 与实时响应**完全相等**（`assertEquals` 整条记录）：`#persistedSourcesJsonRoundTripsThroughHistory`。
- 解析严格性（有意设计）：`ChatSource` **未**加 `@JsonIgnoreProperties(ignoreUnknown=true)`。生产的 `sources` 永远由本服务写入（camelCase），若出现异构 JSON（如 Python 侧 snake_case），宁可降级 `[]` + WARN，也不解析出"字段全空"的虚假来源卡片。
- 校验失败：`conversationId` 空白/非法 → `ChatValidationException`，且 `verify(messages, never()).findByConversationId`：`#historyRejectsBlankConversationIdWithoutQuerying`。

---

## 10. 测试证据

### 10.1 执行命令

```powershell
# 定向
mvn -B "-Dmaven.repo.local=D:\GraduationProject\LocalRAG\.tmp\m2-3c1" -f java-backend\pom.xml test "-Dtest=ChatServiceTest,ChatMessageRepositoryTransactionTest"
# 全量回归
mvn -B "-Dmaven.repo.local=D:\GraduationProject\LocalRAG\.tmp\m2-3c1" -f java-backend\pom.xml test
```

### 10.2 结果

| 范围 | 方法数 | Failures | Errors | Skipped |
|---|---|---|---|---|
| `ChatServiceTest` | 35 | 0 | 0 | 0 |
| `ChatMessageRepositoryTransactionTest` | 6 | 0 | 0 | 0 |
| **全量 Java 回归** | **269** | **0** | **0** | **0** |

`BUILD SUCCESS`。269 = 228（S3 基线）+ 41（本轮）。既有 S2 Client 测试（`InternalAiClientRagAnswerTest` 21）、S3 校验与映射测试（`ChatRequestValidatorTest` 38、`ErrorMappingChatValidationTest` 7）、PHASE 3 相关（`StartupRecovery*` 26、`IndexStatus*` 24、`Document*` 等）全部无回归。

### 10.3 场景覆盖（方法数 ≠ 场景数）

| 需求 | 覆盖方式 | 场景数 |
|---|---|---|
| A1–A4 非法参数不调用 Python | 6 个方法（question null/空白/超长、conversationId 非法/空白、topK、candidateK 两例），均 `verifyNoInteractions(aiClient, messages)` | ≥8 |
| A5 校验失败不写 Repository | `#validationFailureNeverTouchesRepository`（`never().insertPair`、`never().findByConversationId`） | 1 |
| A6 生成合法 UUID / A7 规范化 | 3 个方法 | 3 |
| B1–B9 Python 调用 | 10 个方法（参数、无 conversationId、字段透传、null 保持 null、refused、HTTP/连接/读超时、不伪装拒答） | ≥12 |
| C1–C10 成对持久化 | Service 6 个 + Repository 6 个（含真实回滚两种失败点） | ≥12 |
| D1–D6 历史查询 | 7 个方法（规范化、隔离由 Repository 测试覆盖、排序、正常解析、损坏降级、空历史、读写同构） | 7 |
| E 回归 | 全量 269/269 | — |

失败与修复记录（过程稿）：初版两条用例用 `when(messages.insertPair(...))` 打桩，因 `insertPair` 返回 `void` 编译失败 → 改为 `doThrow(...).when(messages).insertPair(...)`；另一条用例误用 Python 侧 `RagSource`（snake_case）构造历史 JSON，导致解析降级 `[]` → 改为按生产写入的 `ChatSource`（camelCase）构造，并补一条"写入→回读"同构用例。

---

## 11. 未解决问题

1. **S1 冻结文档未落盘**（本轮最需要补齐的项）：`docs/` 下无 PHASE-4 文档，S1/S2/S3 报告均只在会话中提交；本轮三项契约由用户口头确认后实施。建议把 S1 冻结契约落盘为 `docs/PHASE-4/` 文档，否则后续阶段仍要依赖会话记忆。
2. **持久化失败的端到端强度**：Service 层用 Mockito 让 `insertPair` 抛 `DataIntegrityViolationException` 验证降级语义；真实事务回滚由 Repository 集成测试（临时 SQLite，`content=null`）证明。但没有"真实数据库故障 → 经 `ChatService` 返回 `persisted=false`"的单一端到端用例（要在 Service 内人为制造 NOT NULL 失败才可能，属注入式破坏）。
3. **question strip 是首次落地**：若 S5/前端期望"原文（含首尾空白）"返回，需回退一行（见 §5）；历史已写入库的旧数据不受影响（本轮无生产数据）。
4. **历史查询无分页**：全量返回。单会话消息量很大时的响应体积/查询耗时未评估，需在后续阶段按 S1 补充分页契约。
5. **未与真实 Python 联调**：`/internal/rag/answer` 尚不存在（PHASE 4.2 才实现），本轮 Python 调用全部为 Mock；Python 侧 `SourceCitation` 目前只提供 5 个字段（缺 `documentId/chunkIndex/startOffset/endOffset/snippet`），Java 侧已按可空处理，PHASE 4.2 补齐后无需改 S4 代码。
6. **两套来源 DTO**：`client.RagSource`（snake_case）与 `service.ChatService.ChatSource`（camelCase）并存，字段扩展时需同步两处（当前映射为显式逐字段拷贝，编译器会在签名字段变化时暴露）。
7. **`saveError` 为新增的可选字段**：S1 原文未定义，本轮按用户确认加入；若后续统一为单一 `warning` 文本，删除该字段即可，不影响持久化与降级语义。

---

## 12. 操作边界确认

- 未实现或修改任何 Controller；未新增 `POST /api/chat` 或历史查询 HTTP 接口（S5）。
- 未修改 Python 源码/接口/测试（`backend/` 全树无改动）。
- 未修改数据库 Schema、未新增字段、未触碰正式数据（`data/localrag.db` SHA256 未变）。
- 未修改 Vue 前端、FAISS/BM25/RRF/Embedding/Prompt/Ollama 逻辑。
- 未修改 S1/S2/S3 已验收契约与 DTO（`RagAnswerRequest`/`RagAnswerResponse`/`RagSource`/`InternalAiClient` 均未改）。
- 未引入新依赖、未修改 `pom.xml` 与 `application.properties`。
- 未修改 PHASE 2/3 历史文档、README、AGENTS、论文或 Project SELF；未初始化 Git。
- 未启动、停止或重启任何正式服务；未提前进入 S5/S6 或 PHASE 4.2。
- 未做无关重构、格式化或清理。

**S4 到此停止，等待人工审核与 S5 单独授权。**
