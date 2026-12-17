# PHASE 4.1-A 开发日志：Java 问答业务接口与业务骨架

- 项目：`D:\GraduationProject\LocalRAG`
- 项目名称：《基于检索增强生成（RAG）的本地知识库智能问答系统设计与实现》
- 文档整理日期：2026-12-09
- 文档性质：PHASE 4.1-A 总体开发记录（索引 1 份冻结契约 + 6 份小阶段日志 + 1 份 S4 实施报告）
- **PHASE 4.1-A 整体结论：PASS**

> **严格声明**：本阶段完成的是 **Java 侧的问答业务骨架与对外接口**。Python 的真实问答接口 `POST /internal/rag/answer` **尚未实现**，因此本阶段**没有**真实 Python / Ollama 端到端问答验证。本文所有"问答链验证"均指 Java 侧实现 + 桩服务（`MockPythonServer` / 测试内嵌 `HttpServer`）。真实联调属 **PHASE 4.2**。

---

## 1. 阶段基本信息

| 项 | 内容 |
|---|---|
| 主阶段 | PHASE 4：RAG 核心问答系统 |
| 本阶段 | PHASE 4.1-A：Java 问答业务接口与业务骨架 |
| 实施时间 | 2026-12-09（S1～S5 同日连续实施，S6 同日收尾） |
| 小阶段 | S1 契约冻结 / S2 Client 层 / S3 参数校验与错误映射 / S4 业务编排与持久化 / S5 Controller 与 HTTP 接口 / S6 收尾验收 |
| 生产代码改动范围 | 仅 Java 后端：新增 7 个类（`RagAnswerRequest` / `RagAnswerResponse` / `RagSource` / `ChatValidationException` / `ChatRequestValidator` / `ChatService` / `ChatController`）、扩展 2 个既有类（`InternalAiClient` 加 `answerQuestion`、`ChatMessageRepository` 加 `insertPair`）、新增 1 条异常映射（`DocumentExceptionHandler`） |
| Python 生产代码 | **零修改** |
| 数据库 Schema | **零修改** |
| 依赖 | **零新增**（未引入 Bean Validation、未改 `pom.xml`） |
| 前端 | 零修改 |
| 测试 | Java 162 → **304**（+142）；Python 保持 **309** |
| 阶段验收 | **PASS**（详见 §10） |

---

## 2. 阶段目标与架构位置

### 2.1 为什么需要这一阶段

PHASE 2 已在 Python 侧完成文档解析、切片、BGE Embedding、FAISS + BM25 双路检索、RRF 融合与本地 Ollama 问答，并通过真实运行验证——但那是**Python 进程内部的独立能力**。PHASE 3 完成了 Java ↔ Python 的索引通信与启动恢复，让"文档管理 + 索引"成为可恢复的系统，却**从未有过问答入口**：

- 浏览器没有问答接口；
- SQLite 的 `chat_messages` 表从 PHASE 1 建好之后**从未被写入过**；
- Python 的 `RAGPipeline` 在内部服务里**尚未被装配**，也没有 HTTP 路由。

### 2.2 阶段目标

1. **冻结接口契约**（S1）：Java 对外 2 个接口 + Python 内部 1 个接口的字段、语义、错误码。
2. **打通 Java 侧调用能力**（S2）：DTO + `InternalAiClient.answerQuestion`。
3. **统一参数校验与错误映射**（S3）：唯一一套规则 + 400 映射。
4. **实现业务编排与成对持久化**（S4）：`ChatService` + `insertPair` 事务 + 失败降级。
5. **对外暴露 HTTP 接口**（S5）：`POST /api/chat`、`GET /api/chat/conversations/{id}/messages`。
6. **收尾核验与文档整理**（S6）：契约落盘、日志补齐、全量回归。

**不包含**（属 PHASE 4.2 及以后）：Python 真实问答接口、真实 Ollama 联调、阈值拒答策略、前端界面、分页/流式。

### 2.3 架构位置

```
浏览器（PHASE 5 才实现界面）
   │  HTTP  /api/chat  ·  /api/chat/conversations/{id}/messages
   ▼
┌──────────────────────────── Java Spring Boot :8080 ────────────────────────────┐
│ 门闸层   BusinessReadinessInterceptor（PHASE 3，拦截 /api/**，未就绪 503）        │
│ 接口层   ChatController（S5）← 只转发，不校验/不查库/不拼来源                      │
│ 业务层   ChatService（S4）← 编排 + 成对持久化 + 降级                             │
│ 校验层   ChatRequestValidator（S3）← 唯一一套参数规则                            │
│ 通信层   InternalAiClient.answerQuestion（S2）← DTO + 异常体系                   │
│ 数据层   ChatMessageRepository.insertPair（S4，@Transactional）+ JdbcTemplate    │
│ 存储     SQLite  data/localrag.db  ·  chat_messages                             │
└───────────────────────────────────────────────────────────────────────────────┘
   │  本机 HTTP  POST /internal/rag/answer        （PHASE 4.2 才存在）
   ▼
Python FastAPI 内部 AI 服务 127.0.0.1:8001（不对外暴露）
   ├─ PHASE 2 已有：parsers / chunking / embedding / faiss / bm25 / rrf / rag_pipeline
   └─ PHASE 4.2 待建：/internal/rag/answer 路由 + 装配 RAGPipeline
```

---

## 3. Java 对外接口与 Python 内部接口的职责划分

| 维度 | Java 对外接口（`/api/chat`） | Python 内部接口（`/internal/rag/answer`） |
|---|---|---|
| 暴露对象 | 浏览器 | 仅 Java（127.0.0.1，不对外） |
| 会话概念 | **有**（`conversationId`，历史存 SQLite） | **无**（无状态，不感知会话） |
| 参数校验 | **有**（S3，唯一一套） | 防御性校验（PHASE 4.2） |
| 检索与生成 | 不做 | **全部在此**（Embedding + FAISS + BM25 + RRF + Prompt + Ollama） |
| 来源来源 | 原样透传 Python 结果，**不**查 `chunks` 补字段 | 由真实 Chunk 元数据生成 |
| 持久化 | **唯一写入方**（`chat_messages`） | **不写**业务库 |
| 故障表达 | 参数错 400 / 上游错 502·504 / 落库失败 200+`persisted=false` | Ollama 故障须返回 502，**不得**伪装 `refused=true` |

**为什么这样切**：SQLite 是唯一业务事实来源，索引是可重建的运行时数据（PHASE 3 原则）。会话历史只在 Java 有意义；检索需要向量与索引，只在 Python 有。让 Java 也掌握检索会引入两套检索实现与两套结果语义。

---

## 4. 阶段推进（S1 → S6 时间顺序）

| 阶段 | 目标 | 关键产出 | 新增测试 | Java 基线 |
|---|---|---|---|---|
| **S1** | 契约冻结 | 2 个对外接口 + 1 个内部接口的字段/语义/错误码；TU1～TU4；3 项留白待确认 | 0 | 162 |
| **S2** | Client 层 | 3 个 DTO + `answerQuestion` + 响应完整性校验 | 21 | 183 |
| **S3** | 校验与映射 | `ChatRequestValidator` + `ChatValidationException` + 400 映射 | 45 | 228 |
| **S4** | 编排与持久化 | `ChatService` + `@Transactional insertPair` + `persisted/warning/saveError` + 历史查询 | 41 | 269 |
| **S5** | HTTP 接口 | `ChatController` 两端点 + 三层测试（切片/集成/故障隔离） | 35 | 304 |
| **S6** | 收尾 | 契约落盘 + 6 份小阶段日志 + 总体记录 + 全量回归（Java 304、Python 309） | 0 | 304 |

各阶段详情见 `PHASE-4.1-A-S1` ～ `S6-DEVELOPMENT-LOG.md`。

**过程要点**：

- S1 留白（`question` 是否 strip、"未保存"响应结构、refused 是否落库、历史查询结构）在 S4-2 集中提交确认，用户裁决后实施——契约没有被实现者单方面改写。
- S2 与 S3 之间无耦合可并行；S4 依赖 S2（调用）+ S3（校验）；S5 依赖 S4（服务）+ 既有 Advice。
- S6 只做核验与文档，不改源码。

---

## 5. 请求参数的传递路径

```
① HTTP 请求体
   {"question":"…","conversationId":"conv-1","topK":3,"candidateK":8}
        │
        │  Spring MVC：Jackson 反序列化（records；未知字段被忽略）
        ▼
② ChatController.ask(@RequestBody(required=false) ChatService.ChatRequest)
   · 空 body → null（由业务层统一拒绝，避免框架默认错误体）
   · 不做任何校验/规范化
        │
        ▼
③ ChatService.ask(request)
   · request == null → ChatValidationException("问题不能为空")
        │
        ▼
④ ChatRequestValidator.validate(question, conversationId, topK, candidateK)
   · 顺序：question → conversationId → topK → candidateK（首个错误即抛）
   · question：strip 后 1～1000
   · conversationId：raw → strip() → 校验(1～64, [A-Za-z0-9_-]) → 返回规范化值
   · topK：缺省 5，1～20      candidateK：缺省 20，1～100，≥ topK
   · 返回 Params(conversationId, topK, candidateK)（刻意不含 question）
        │
        ▼
⑤ ChatService：conversationId = Params.conversationId() ?: UUID(32 位无连字符)
   question = request.question().strip()      ← S4 决策：校验/传输/入库同一份文本
        │
        ▼
⑥ InternalAiClient.answerQuestion(new RagAnswerRequest(question, topK, candidateK))
   · JSON：{"question":"…","top_k":3,"candidate_k":8}   ← 无 conversationId
        │
        ▼
⑦ Python（PHASE 4.2）：Embedding → FAISS + BM25 → RRF → Prompt → Ollama
```

关键点：

- **校验只有一处**（S3）；Controller 与 Client 都不重复校验。
- **规范化只有一个函数**（`normalizeConversationId`），POST（可选）与 GET（必填）共用。
- **规范化值贯穿全程**：持久化、响应、历史查询都使用同一个值（`"  conv-1  "` → `conv-1`）。
- **question 三处一致**：校验口径（strip 后长度）、发给 Python 的文本、入库的文本完全相同。

---

## 6. Python 返回结果的转换、保存与返回

```
Python 响应（snake_case）
{
  "answer": "…", "refused": false, "model": "qwen2.5:7b",
  "sources": [{"chunk_id":"doc-1:00001","document_id":"doc-1","source_file":"rag.txt",
               "source_type":"txt","page_number":1,"chunk_index":0,
               "start_offset":0,"end_offset":356,"score":0.253,"snippet":"…"}],
  "retrieval": {"top_k":5,"candidate_k":20,"hits":1}
}
        │
        │  InternalAiClient.getJson：先读 String 再显式反序列化
        │  validateRagAnswerResponse：answer/refused/model/sources 非 null
        │  （缺失 → INTERNAL_AI_INVALID_RESPONSE 502；未知字段忽略）
        ▼
RagAnswerResponse（Java record，snake_case 映射）
        │
        │  source 可空字段用 Integer/Double：缺失保持 null，绝不补 0
        ▼
ChatService：RagSource[] → ChatSource[]（camelCase，前端契约）
        │
        ├───────────────────────────────┬──────────────────────────────┐
        ▼                               ▼                              ▼
sources → JSON 字符串            insertPair（单事务）            AnswerResult
（chat_messages.sources）      user/assistant 两条记录          （含 persisted/warning/saveError）
                                        │                              │
                                        ▼                              ▼
                             SQLite chat_messages               ChatController 直接返回
                                                               → Jackson → 前端 JSON
```

要点：

- **来源只来自 Python**（TU2）：Java 不查 `chunks`、不补字段、不重算分数。
- **两套来源 DTO 的边界**：`client.RagSource`（snake_case，Python 契约）与 `service.ChatSource`（camelCase，前端契约 + 持久化格式）分离，避免 Python 字段名泄露到前端。
- **持久化与响应同构**：`sources` 列存的就是 `ChatSource` JSON，所以历史回读与实时响应结构完全一致（有 `assertEquals` 整条记录相等的测试）。
- **`retrieval` 只做透传**：不进数据库、不参与判定。

---

## 7. user / assistant 成对持久化与事务回滚

### 7.1 写入设计

```java
// ChatMessageRepository
@Transactional
public void insertPair(ChatMessageRecord userMessage, ChatMessageRecord assistantMessage) {
    insert(userMessage);       // role='user',      sources=NULL
    insert(assistantMessage);  // role='assistant', sources=来源 JSON
}
```

- 事务边界贴着 SQL：两条 `INSERT` 共用一个连接与事务。Service 若自己开事务，会把"Python 调用（最长 60s）"包进事务并长期占用 SQLite 的唯一连接（Hikari `maximumPoolSize=1`）。
- `insertPair` 由 `ChatService`（外部 Bean）调用，Spring 事务代理生效。
- 失败时 `DataAccessException` **原样上抛**，本层不 catch、不重试、不降级为部分成功。

### 7.2 回滚验证（真实 SQLite，非 Mock）

| 场景 | 手段 | 结果 |
|---|---|---|
| 正常写入 | 真实临时库 | 2 行、role 正确、`conversation_id` 相同、assistant.sources 原样、id 递增 |
| 第一条失败 | user `content = null`（NOT NULL 约束） | 抛 `DataAccessException`，`COUNT(*)==0` |
| 第二条失败 | assistant `content = null` | 抛 `DataAccessException`，`COUNT(*)==0` → **证明 user 行被真实回滚** |
| 回滚隔离 | 已提交另一会话 + 制造失败 | 已提交数据仍为 2 行，失败会话 0 行 |

测试类不加 `@Transactional`，因此提交/回滚是数据库真实行为；这满足"不能用 Mock 调用顺序代替事务证明"的要求。

---

## 8. 保存失败降级机制（TU1）

```
Python 成功（拿到 answer）
   │
   ├─ 来源序列化失败 → 未写库 → 200 + persisted=false + saveError=SOURCES_SERIALIZATION_FAILED
   │
   └─ insertPair 抛异常（事务已整体回滚）
        → 200 + 已生成回答/来源原样返回
        + persisted=false
        + warning="回答已生成，但消息历史保存失败"
        + saveError="PERSISTENCE_ERROR"
        → 服务端 log.warn（只记 conversationId 与异常类型，不记异常 message，避免泄露用户问题）
```

四条不可违背的约束（均有测试）：

1. **不丢弃回答**：回答与来源原样返回（`persistenceFailureStillReturnsTheGeneratedAnswer`）。
2. **不假装成功**：`persisted=false`，`AnswerResult` 结构本身**不含任何消息 ID 字段**（类型层面杜绝伪造）。
3. **不改成错误响应**：HTTP 仍是 200，不是 5xx。
4. **只留服务端诊断**：日志不含用户内容。

`refused=true`（检索无据的**程序级拒答**）走完全相同的路径：它是正常业务回答，成对落库、`sources=[]`。上游故障（HTTP/连接/超时/无效响应）则**绝不**进入这条路径，而是以异常上抛并由既有 Advice 映射为 502/504。

---

## 9. 历史查询与 `sources` 解析失败降级

```
GET /api/chat/conversations/{conversationId}/messages
   │
   ├─ ChatRequestValidator.normalizeConversationId(raw, required=true)   ← 与 POST 同一函数
   │      非法 → ChatValidationException → 400 VALIDATION_ERROR（不访问 Repository）
   ▼
   ├─ ChatMessageRepository.findByConversationId(normalized)
   │      SELECT * FROM chat_messages WHERE conversation_id = ? ORDER BY id
   │      未知会话 → 空列表
   ▼
   └─ 逐条 sources JSON → List<ChatSource>
          null / 空白        → []
          解析失败（异构/损坏）→ [] + log.warn（**不中断整次查询**）
   ▼
200 OK  [ {id, role, content, sources[], createdAt}, … ]    全量、id 升序、不分页
```

设计取舍：

- **严格解析**：`ChatSource` 不加 `@JsonIgnoreProperties(ignoreUnknown)`。生产的 `sources` 只由本服务写入，形状可控；异构 JSON 若被宽松解析会得到"字段全空的来源卡片"，比 `[]` 更误导。
- **单条降级而非整体失败**：一条坏数据不应让整个会话历史打不开。
- **排序下沉数据库**（`ORDER BY id`）：Service 不重排，避免出现两处排序规则。

---

## 10. 测试与验证结果汇总

### 10.1 最终基线（S6 实测）

| 项 | 命令 | 结果 |
|---|---|---|
| Java 全量 | `mvn -B "-Dmaven.repo.local=D:\GraduationProject\LocalRAG\.tmp\m2-3c1" -f java-backend\pom.xml test` | **304 / 0 失败 / 0 错误 / 0 跳过 / BUILD SUCCESS** |
| Python 全量 | `.venv\Scripts\python.exe -m unittest discover -s tests` | **Ran 309 tests — OK**（0 失败 / 0 错误 / 0 跳过） |

### 10.2 各阶段测试增量

| 阶段 | 新增测试类 | 方法数 | 累计 Java |
|---|---|---|---|
| S1 | —（契约阶段） | 0 | 162 |
| S2 | `InternalAiClientRagAnswerTest` | 21 | 183 |
| S3 | `ChatRequestValidatorTest`(38) + `ErrorMappingChatValidationTest`(7) | 45 | 228 |
| S4 | `ChatServiceTest`(35) + `ChatMessageRepositoryTransactionTest`(6) | 41 | 269 |
| S5 | `ChatApiIntegrationTest`(23) + `ChatApiFailureIsolationTest`(5) + `ChatControllerExceptionMappingTest`(7) | 35 | 304 |
| S6 | —（只做回归） | 0 | 304 |

合计新增 **142** 个 Java 测试方法（+87.7%），Python 侧零改动、零新增、回归保持 309。

### 10.3 证据分层（**务必区分**）

| 证据类型 | 范围 | 本阶段是否具备 | 说明 |
|---|---|---|---|
| **Java 单元测试** | 校验器、异常映射、Client 解析 | ✅ 已完成 | 纯内存/自建桩，不依赖外部服务 |
| **Java 集成测试（桩服务）** | Controller → Service → SQLite → HTTP 桩 | ✅ 已完成 | Python 侧由 `MockPythonServer` 提供固定应答 |
| **Java 真实数据库事务测试** | `insertPair` 提交/回滚 | ✅ 已完成 | 独立临时 SQLite 文件 |
| **真实 Python 接口联调** | Java ↔ 真实 FastAPI + 真实 RAG 链路 | ❌ **未做** | `/internal/rag/answer` 尚未实现，属 PHASE 4.2 |
| **真实 Ollama 端到端问答** | 检索 → 生成 → 来源关联 | ❌ **未做** | 属 PHASE 4.2 / 4.4 |

> **304/304 不等于 RAG 端到端验证通过。** 它证明的是"Java 侧问答业务骨架与对外接口按冻结契约工作"，其中所有"Python 应答"都是桩数据。这一点在 S2～S6 的每份文档中都明确标注。

---

## 11. 尚未完成的工作（PHASE 4.2 的输入）

| 项 | 现状 | 归属 |
|---|---|---|
| `POST /internal/rag/answer` | **不存在**（`internal_api/app.py` 只有 6 条路由：health、index/status、documents/process、index/documents POST+DELETE、index/rebuild） | PHASE 4.2 |
| `RAGPipeline` 装配 | 存在于 `backend/rag_pipeline.py`，但未在内部服务中实例化 | PHASE 4.2 |
| `SourceCitation` 字段 | 现有 `chunk_id / source_file / source_type / page_number / score`（缺 5 个） | PHASE 4.2 |
| Ollama 故障表达 | `OllamaChatClient` 抛 `RuntimeError`；需映射为 HTTP 502（不得 `refused=true`） | PHASE 4.2 |
| 会话上下文使用 | 当前 Python 不接收历史（单轮问答） | 需另行讨论（PHASE 4.3+） |
| 阈值拒答 | `min_retrieval_score` 参数存在但默认 `None`（未启用） | PHASE 4.4 |
| 前端界面 | 无（浏览器直连 Java 需手写请求） | PHASE 5 |
| 历史分页/会话列表/流式 | 契约外、未实现 | 未排期 |

---

## 12. 阶段结论与 PHASE 4.2 任务边界

### 12.1 结论

**PASS**。PHASE 4.1-A 完成了 Java 问答业务骨架：契约冻结、Client 层、参数校验与错误映射、业务编排与成对事务持久化、对外 HTTP 接口，并以 142 个新增测试（Java 304/304、Python 309/309 无回归）作为证据。文档已完整落盘（契约 + 6 份小阶段日志 + 本总体记录 + S4 实施报告）。

### 12.2 PHASE 4.2 的明确边界（不越界、不提前）

**只做**：

1. Python 新增 `POST /internal/rag/answer`：装配 `RAGPipeline(embedder, hybrid_retriever, llm_client, top_k, candidate_k)`，接收 `question/top_k/candidate_k`，返回 `answer/refused/model/sources/retrieval`。
2. `SourceCitation` 扩展为 10 字段（从**同一个 Chunk 对象**取数，字段缺失即不输出/输出 null）。
3. 错误语义：Ollama/网络故障 → HTTP 502（不得返回 `refused=true`）；检索为空 → `refused=true` + 固定拒答文案（LLM 零调用）。
4. Python 单测 + Java ↔ 真实 Python 联调（用真实服务替换 `MockPythonServer` 桩，验证 §7 错误表全部分支）。
5. 索引未就绪/Embedding 未加载 → 503（沿用既有 `EmbeddingNotReadyError → 503`）。

**不做**（留给后续阶段）：

- 前端界面（PHASE 5）；
- 阈值拒答策略与取值（PHASE 4.4）；
- 多轮对话上下文、会话列表、分页、流式（未定义，需先冻结契约）；
- 修改 S1 冻结契约、S3 校验规则、S4 事务与降级语义、S5 接口结构。

---

## 相关文档

| 类型 | 文档 |
|---|---|
| 契约（事实来源） | `PHASE-4.1-A-S1-API-CONTRACT-FREEZE.md` |
| 小阶段日志 | `PHASE-4.1-A-S1` ～ `PHASE-4.1-A-S6-DEVELOPMENT-LOG.md` |
| 阶段实施报告 | `PHASE-4.1-A-S4-CHAT-SERVICE-IMPLEMENTATION-REPORT.md` |
| 上游阶段 | `docs/PHASE-2/`、`docs/PHASE-3/` |
| 阶段规划 | `docs/PROJECT-ROADMAP-PHASE-1-7.md` |
