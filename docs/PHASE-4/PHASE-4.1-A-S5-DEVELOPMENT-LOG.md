# PHASE 4.1-A S5 开发日志：ChatController 与对外 HTTP 接口

- 项目：`D:\GraduationProject\LocalRAG`
- 文档整理：2026-12-09（S6 收尾阶段追溯整理）
- 阶段结论：**PASS**
- 实施日期：2026-12-09（会话实施）
- 资料来源：S5 实施报告（**仅存在于会话记录，未落盘**）+ `ChatController` 实际源码、三个测试类与 `mvn test` 结果交叉核对

> 追溯声明：S5 报告按当时指示"先在会话中提供、不擅自落盘"，因此项目内没有 `PHASE-4.1-A-S5-...-REPORT.md`。本日志依据会话实施结论与项目源码重新核对整理，凡源码可核实的结论以源码为准。

---

## 1. 阶段目标

把已完成的服务层暴露为对外 HTTP 接口，并证明契约、校验、异常映射在**真实 MVC 链路**上成立：

1. 实现 `POST /api/chat`。
2. 实现 `GET /api/chat/conversations/{conversationId}/messages`。
3. Controller 保持"薄"：不实现第二套校验、不访问数据库、不调用 Python、不拼装来源。
4. 用 HTTP 层测试验证状态码、响应结构、调用隔离与历史降级。
5. **不**提前进入 PHASE 4.2，**不**改服务层业务规则。

---

## 2. 实际完成内容

| 项 | 内容 |
|---|---|
| 新增 Controller | `ChatController`（两个端点，无任何 `@ExceptionHandler`） |
| 请求体处理 | `@RequestBody(required = false)`：空 body → 交给业务层按"问题不能为空"统一拒绝（400），而不是框架默认可读性异常 |
| 新增测试 | 三个类共 35 个方法（MVC 切片 7 / 全链路集成 23 / 故障隔离 5） |
| 测试支撑 | `MockPythonServer` **新增** `/internal/rag/answer` 桩（纯增量，见 §3） |

Java 测试基线：**269 → 304**（+35，BUILD SUCCESS）。

---

## 3. 新增和修改文件

| 文件 | 类型 | 大小 | 说明 |
|---|---|---|---|
| `controller/ChatController.java` | 新增（生产） | 2,934 B | 2 个端点，构造注入 `ChatService` |
| `test/ChatApiIntegrationTest.java` | 新增 | 21,911 B | 23 方法：真实 Controller→Service→**真实 SQLite** + Python 桩 |
| `test/ChatApiFailureIsolationTest.java` | 新增 | 7,580 B | 5 方法：`@MockitoBean ChatMessageRepository` 制造 DB 失败 / 验证 never-call |
| `test/controller/ChatControllerExceptionMappingTest.java` | 新增 | 7,324 B | 7 方法：`@WebMvcTest` 切片验证 502/504/400 与序列化 |
| `test/support/MockPythonServer.java` | 修改（测试支撑） | 7,388 → 10,286 B | **纯增量**：1 常量 + 5 字段 + 1 `createContext` + 1 handler + `reset()` 4 行 + javadoc |

`MockPythonServer` 修改理由：需要 `/internal/rag/answer` 桩才能验证 Controller→Client 的**真实 HTTP 调用**；既有 6 个接口的行为与默认值未变（PHASE 3 相关测试全量回归通过即为证据）。

未改动：Python 源码、Schema、`pom.xml`、`application.properties`、S2 DTO/Client、S3 校验器、S4 `ChatService`/事务/历史规则、前端。

---

## 4. 关键设计及原因

### 4.1 为什么 Controller 可以这么"薄"

- 校验：S3 已提供唯一一套规则，Controller 再校验会形成第二套。
- 持久化：S4 已把"成对写入 + 降级"封装进 `ChatService.ask`，Controller 若感知 `insertPair` 就会绕过事务边界。
- 来源：契约 §4.3 要求"来源只来自 Python"，Controller 若查询 `chunks` 补字段即违反 TU2。
- 结果：Controller 方法体只有一行转发，S5 的 net 生产代码仅 2,934 B（含 60 行 javadoc）。

### 4.2 为什么用 `@RequestBody(required = false)`

- 若用默认的 `required = true`，空 body 会抛 `HttpMessageNotReadableException`，走 Spring 默认 `/error` 响应结构（`timestamp/path/status`），与项目统一错误体 `{error, message}` 不一致。
- 设为 `false` 后空 body 得到 `null` → `ChatService` 抛出 `ChatValidationException("问题不能为空")` → 400 `VALIDATION_ERROR`，**不需要新增全局异常处理器**（避免影响其他端点的既有行为）。

### 4.3 为什么异常处理一行都不写

- S2 的异常类型 + 既有两个 `@RestControllerAdvice` 已覆盖全部契约错误码（400/502/504/503）。
- 契约 §7 的错误表在 S5 之前就已被实现，S5 只需**验证**它，不需要**重建**它。新增 `@ExceptionHandler` 反而会引入偏离风险。

### 4.4 为什么测试分三层而不是一个大类

| 层 | 能证明什么 | 不能证明什么 |
|---|---|---|
| MVC 切片（`@WebMvcTest`） | 真实 DispatcherServlet + Advice + Jackson 的状态码与响应体；可稳定制造连接超时 | 业务规则、数据库 |
| 全链路集成（`@SpringBootTest`+MockMvc） | 真实 Controller→Service→Validator→Client→**真实 SQLite**→序列化 | 连接超时（`base-url` 固定）；DB 失败降级 |
| 故障隔离（`@SpringBootTest`+`@MockitoBean` Repository） | DB 失败 → 200 + `persisted=false`；`verify(never())` 证明"失败不落库" | 真实事务回滚（S4 已证） |

单一测试类无法同时满足"真实数据库"与"稳定制造特定故障"，分层是必要的取舍，且每层职责在报告中写清楚，避免把 Mock 验证说成端到端联调。

---

## 5. 核心实现流程

```
浏览器
  │ POST /api/chat {"question":"…","conversationId":"…","topK":3,"candidateK":8}
  ▼
BusinessReadinessInterceptor（PHASE 3 门闸，覆盖 /api/**；未就绪 → 503）
  ▼
ChatController.ask(@RequestBody(required=false) ChatRequest)
  ▼
ChatService.ask(...)  → 校验 → conversationId → Python → insertPair → AnswerResult
  ▼
Jackson 序列化 AnswerResult（camelCase，9 字段，含 persisted/warning/saveError）
  ▼
200 OK

浏览器
  │ GET /api/chat/conversations/{conversationId}/messages
  ▼
ChatController.history(@PathVariable String conversationId)
  ▼
ChatService.history(...) → 规范化 → findByConversationId（ORDER BY id）→ sources 解析降级
  ▼
200 OK  [ {id, role, content, sources[], createdAt}, … ]
```

异常出口（S5 未新增代码，全部复用）：

```
ChatValidationException            → 400 VALIDATION_ERROR
InternalAiHttpException            → 502 INTERNAL_AI_HTTP_ERROR + upstreamStatus
InternalAiConnectTimeoutException  → 504 INTERNAL_AI_CONNECT_TIMEOUT
InternalAiReadTimeoutException     → 504 INTERNAL_AI_READ_TIMEOUT
InternalAiInvalidResponseException → 502 INTERNAL_AI_INVALID_RESPONSE
InternalAiConnectionException      → 502 INTERNAL_AI_UNAVAILABLE
ServiceNotReadyException           → 503 SERVICE_NOT_READY（门闸）
DataAccessException                → 注意：问答路径**不会**冒到这里（S4 已降级为 200 + persisted=false）
```

---

## 6. 测试与验证证据

```powershell
mvn ... test "-Dtest=ChatControllerExceptionMappingTest,ChatApiFailureIsolationTest,ChatApiIntegrationTest"
# Tests run: 35, Failures: 0, Errors: 0, Skipped: 0
mvn ... test    # 全量
# Tests run: 304, Failures: 0, Errors: 0, Skipped: 0 —— BUILD SUCCESS
```

覆盖矩阵（23 + 5 + 7）：

| 需求（S5 §7） | 用例 | 层 |
|---|---|---|
| POST 成功结构完整 | `validRequestReturnsFullResponseAndPersistsPair` | 集成 |
| 未提供 conversationId → 生成 32 位 ID | `missingConversationIdGeneratesUuidAndUsesItEverywhere` | 集成 |
| conversationId 首尾空白规范化 | `paddedConversationIdIsNormalizedAtHttpLayer` | 集成 |
| question strip 符合 S4 | `paddedQuestionIsStrippedForPythonAndStorage` | 集成 |
| 非法 question/conversationId/topK/candidateK/<topK → 400 | 6 个用例（含空 body、空 JSON） | 集成 |
| Python 失败不写历史 | `pythonHttpErrorReturns502WithUpstreamStatusAndWritesNothing` 等 5 个 | 集成 + 故障隔离 |
| refused=true 正常返回并保存 | `refusedAnswerReturns200AndIsPersisted` | 集成 |
| SQLite 保存失败仍返回回答、persisted=false | `persistenceFailureReturns200WithAnswerAndWarning` | 故障隔离 |
| 保存成功 persisted=true、warning/saveError 为 null | `validRequestReturnsFullResponseAndPersistsPair` | 集成 |
| sources/retrieval 不丢字段、缺失保持 null | `validRequest…`、`nullSourceFieldsStayNullInsteadOfZero` | 集成 |
| 读取超时 → 504（真实触发） | `pythonReadTimeoutReturns504AndWritesNothing`（桩延迟 1500ms / 读超时 1s） | 集成 |
| 连接超时 → 504 | `connectTimeoutMapsTo504` | 切片 |
| GET 历史 id 升序 / 未知会话 `[]` / 非法 id 400 | 3 个用例 | 集成 |
| GET 非法 id 不查 Repository | `historyInvalidConversationIdNeverQueriesRepository` | 故障隔离 |
| sources 损坏降级 `[]` 且不影响其他消息 | `corruptSourcesDegradesToEmptyArrayWithoutFailingHistory` | 集成 |
| 读写同构 | `sourcesAndAnswerRoundTripBetweenPostAndHistory` | 集成 |

---

## 7. 遇到的问题及处理过程

| 问题 | 处理 |
|---|---|
| 连接超时无法在集成测试中制造（Spring 上下文 `internal-ai.base-url` 固定，不能按用例切换目标） | 拆出 `@WebMvcTest` 切片，用 Mock 的 `ChatService` 直接抛 `InternalAiConnectTimeoutException`，在真实 MVC 链路中验证 504 映射；读取超时则在集成测试中**真实触发** |
| 空请求体的错误体与项目统一格式不一致（Spring 默认 `/error` 结构） | 改用 `@RequestBody(required = false)`，让空 body 走业务层统一 400，且不新增全局处理器 |
| DB 失败降级与 `verify(never())` 需要"让 Repository 抛异常/不被打扰" | 单独建 `ChatApiFailureIsolationTest`，用 `@MockitoBean` 替换 `ChatMessageRepository`，避免污染集成测试的真实数据库 |

S5 首次运行即全绿（35/35），无失败修复记录。

---

## 8. 已知局限

1. **Python 是桩**：`/internal/rag/answer` 由 `MockPythonServer` 提供，真实 Python/Ollama 联调属 PHASE 4.2；本阶段所有"问答链"结论仅覆盖 Java 侧。
2. 连接超时为切片验证（非真实网络）；"真机连接超时"未做。
3. 未验证 `/api/chat` 的 503 门闸路径（门闸由 PHASE 3 测试覆盖；集成测试在就绪后才发请求）。
4. 无分页、无消息条数上限；无鉴权/限流（项目整体未设计）。
5. 未测超大 `sources` 数量下的响应体积与序列化耗时。
6. `MockPythonServer` 的 `retrieval` 与 `sources` 是固定桩数据，不代表真实 Python 的字段集合。

---

## 9. 与下一阶段的关系

- **S6**：本阶段是 4.1-A 的最后一段实现；S6 只做核验、契约落盘与日志整理，不再改源码。
- **PHASE 4.2**：前端/调用方按本阶段确定的响应结构对接；Python 实现 `/internal/rag/answer` 后，`ChatApiIntegrationTest` 的桩可替换为真实服务做联调。
- **PHASE 5**：前端问答页不再需要从后端"拼装"来源，直接消费 `sources` 与 `persisted/warning`。
