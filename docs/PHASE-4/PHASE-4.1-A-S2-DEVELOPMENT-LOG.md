# PHASE 4.1-A S2 开发日志：Java 内部 AI Client 层（RAG 问答 DTO 与调用）

- 项目：`D:\GraduationProject\LocalRAG`
- 文档整理：2026-12-09（S6 收尾阶段追溯整理）
- 阶段结论：**PASS**
- 实施日期：2026-12-09（会话实施）
- 资料来源：S2 实施报告（会话记录）+ `java-backend/src` 实际源码、测试与 `mvn test` 结果交叉核对

---

## 1. 阶段目标

在 S1 冻结契约的基础上，让 Java 具备**调用 Python 内部问答接口**的能力，且只做传输与响应结构校验，不掺业务规则：

1. 新增问答请求/响应/来源三个 DTO，字段与 Python snake_case 一一映射。
2. 在既有 `InternalAiClient` 中新增 `answerQuestion(...)`，复用既有异常体系与响应解析机制。
3. 对响应做**必需字段完整性校验**，避免把结构不完整的响应当成成功。
4. 不实现业务校验、不实现持久化、不实现 HTTP 接口（各归 S3/S4/S5）。
5. 新增独立单元测试，覆盖正常/异常/超时/非法响应。

---

## 2. 实际完成内容

| 项 | 内容 |
|---|---|
| 新增 DTO | `RagAnswerRequest`（`question` / `top_k` / `candidate_k`） |
| 新增 DTO | `RagSource`（10 字段，snake_case，定位字段可空） |
| 新增 DTO | `RagAnswerResponse`（`answer` / `refused` / `model` / `sources` / `retrieval`） |
| 扩展 Client | `InternalAiClient` 新增常量 `RAG_ANSWER_PATH`、方法 `answerQuestion(RagAnswerRequest)`、私有校验 `validateRagAnswerResponse(...)` |
| 新增测试 | `InternalAiClientRagAnswerTest`（21 个方法，自建 JDK `HttpServer` 桩，无 Spring 上下文、无网络依赖） |
| 既有能力 | 其余 6 个方法（health/process/index/delete/rebuild/indexStatus）**未改动** |

Java 测试基线：**162 → 183**（+21，BUILD SUCCESS）。

---

## 3. 新增和修改文件

| 文件 | 类型 | 大小 | 说明 |
|---|---|---|---|
| `client/RagAnswerRequest.java` | 新增 | 1,250 B | 请求体，仅 3 字段，**不含 conversationId** |
| `client/RagAnswerResponse.java` | 新增 | 1,980 B | 响应体，`refused` 用 `Boolean`、`retrieval` 用 `Map<String,Object>` |
| `client/RagSource.java` | 新增 | 2,292 B | 来源记录，`Integer`/`Double` 包装类型 + `@JsonProperty` snake_case |
| `client/InternalAiClient.java` | 修改 | 12,049 → 15,054 B | 新增 1 常量 + 1 公开方法 + 1 私有校验；既有 6 方法零改动 |
| `test/client/InternalAiClientRagAnswerTest.java` | 新增 | 15,880 B | 21 个方法，自包含 HTTP 桩 |

未改动：`InternalAiExceptionMapper`、5 个 `InternalAi*Exception`、`InternalAiClientConfig`、`pom.xml`、Python 源码。

---

## 4. 关键设计及原因

### 4.1 DTO 为什么用 `record` + `@JsonProperty`

- 项目既定风格是 `record`（Java 21），字段不可变、无 setter，避免"半构造"的 DTO。
- Python 侧是 snake_case（`top_k`/`chunk_id`），Java 侧保持 camelCase 需显式 `@JsonProperty`；不引入全局命名策略，避免影响既有 DTO。

### 4.2 为什么来源字段用包装类型而不是基本类型

- PHASE 4.2 之前 Python 只提供 5 个来源字段。若用 `int`/`double`，缺失字段会变成 `0`/`0.0`，前端会把"未知页码"显示成"第 0 页"，构成虚假的来源定位。
- 因此 `pageNumber/chunkIndex/startOffset/endOffset` → `Integer`，`score` → `Double`，缺失即 `null`，且**不写默认值、不加自定义反序列化器**。

### 4.3 为什么 Client 层不做参数校验

- 契约把校验责任放在业务层（S3 的 `ChatRequestValidator`）。Client 若再校验一遍，会出现两套规则（例如 Client 允许 topK=0 而 Service 拒绝），产生难以定位的分歧。
- Client 只做两件事：发请求、校验"响应结构是否完整"（`answer/refused/model/sources` 非 null）。结构不完整 → `InternalAiInvalidResponseException`，不是业务错误。

### 4.4 为什么复用既有异常体系而不是新造异常

- PHASE 1 已建立 `InternalAiConnectionException` / `InternalAiConnectTimeoutException` / `InternalAiReadTimeoutException` / `InternalAiHttpException` / `InternalAiInvalidResponseException` 五类，并已有 `@RestControllerAdvice` 映射。
- 复用意味着 S5 的接口**不需要新增任何异常处理代码**，错误码表天然一致（502/504/`upstreamStatus`）。

### 4.5 为什么响应先按 `String` 读取再显式反序列化

- 这是既有 `getJson(...)` 的模式：把"HTTP 通了但内容不是 JSON"与"网络没通"区分开，前者映射为 `INTERNAL_AI_INVALID_RESPONSE`，后者按连接/超时分类。新增方法沿用同一 helper，保证语义一致。

### 4.6 `retrieval` 为什么用 `Map<String,Object>`

- 它是聚合统计（诊断用途），Python 侧字段可能增加；用 `Map` 承载可前向兼容，不在 Java 侧重复定义内部结构，避免每次 Python 加字段都要改 Java。

---

## 5. 核心实现流程

```
业务层（S4 ChatService，本阶段尚未存在）
   │  answerQuestion(RagAnswerRequest{question, topK, candidateK})
   ▼
InternalAiClient.answerQuestion(...)
   ├─ restClient.post().uri("/internal/rag/answer")
   │      .contentType(APPLICATION_JSON).body(request).retrieve().body(String.class)
   ├─ translate(...)：RestClientResponseException → InternalAiHttpException(statusCode)
   │                  RestClientException → InternalAiExceptionMapper.map(...)（连接/连接超时/读取超时）
   ├─ body 为 null/空白 → InternalAiInvalidResponseException("返回空响应体")
   ├─ objectMapper.readValue(body, RagAnswerResponse.class)
   │      失败 → InternalAiInvalidResponseException("不是合法 JSON")
   └─ validateRagAnswerResponse(...)：answer/refused/model/sources 任一为 null
          → InternalAiInvalidResponseException("缺少必要字段: ...")
   ▼
返回 RagAnswerResponse（answer / refused / model / sources / retrieval）
```

---

## 6. 测试与验证证据

命令与结果（当时执行）：

```powershell
mvn -B "-Dmaven.repo.local=D:\GraduationProject\LocalRAG\.tmp\m2-3c1" -f java-backend\pom.xml test
# Tests run: 183, Failures: 0, Errors: 0, Skipped: 0 —— BUILD SUCCESS
```

`InternalAiClientRagAnswerTest`：21 个方法，surefire 记录 `Tests run: 21, Failures: 0`。覆盖：

| 类别 | 覆盖点 |
|---|---|
| 请求形状 | 发送到 `/internal/rag/answer`；body 为 snake_case 三字段；`contentType` 为 JSON |
| 成功解析 | 五字段完整解析；`retrieval` 任意键透传；未知字段被忽略；`sources` 空数组合法 |
| 结构不完整 | 缺 `answer` / `refused` / `model` / `sources` 分别抛 `InvalidResponse` 且消息含字段名 |
| 空/非法响应 | 空响应体、纯空白、非 JSON 文本 → `InvalidResponse` |
| HTTP 异常 | 4xx/5xx → `InternalAiHttpException` 且保留 `statusCode` |
| 连接异常 | 连接被拒 → `InternalAiConnectionException` |
| 连接超时 | 不可路由地址 + 300ms 连接超时 → `InternalAiConnectTimeoutException` |
| 读取超时 | 桩延迟超过读超时 → `InternalAiReadTimeoutException` |

测试用桩为测试类内部自建的 `com.sun.net.httpserver.HttpServer`（随机端口），**不依赖真实 Python 服务**，也不修改共享的 `MockPythonServer`（该扩展在 S5 才做）。

---

## 7. 遇到的问题及处理过程

| 问题 | 处理 |
|---|---|
| 连接超时用例初版写成无意义 helper 调用（无法真实触发 `HttpConnectTimeoutException`） | 重写为"不可路由地址 `10.255.255.1:65000` + 300ms 连接超时"，使 JDK 客户端真实抛 `HttpConnectTimeoutException`；本机实测通过 |
| 如何在不启动 Spring 的情况下验证真实 HTTP 行为 | 采用测试类内嵌 `HttpServer`（与 PHASE 3 的 `MockPythonServer` 同一技术路线），随机端口、测试内自洽、`@AfterAll` 关闭 |

---

## 8. 已知局限

1. 全部验证基于桩服务：**未与真实 Python/Ollama 联调**（`/internal/rag/answer` 尚不存在，PHASE 4.2）。
2. `RagSource` 的 10 字段中 5 个在 PHASE 4.2 之前恒为 `null`；"真实字段齐全时能否正确解析"尚无真实数据验证（仅按契约形状的桩数据验证）。
3. 读取超时在 S2 用桩延迟验证过一次；S5 在 HTTP 全链路再次验证（读超时 1s / 延迟 1500ms）。
4. 未做并发/连接池行为验证（项目单用户场景，暂不需要）。
5. `retrieval` 的具体键集合未被断言（仅透传），Python 侧若改变聚合字段名 Java 不会报错也不会感知。

---

## 9. 与下一阶段的关系

- **S3**：Client 不做参数校验，因此 S3 必须提供唯一一套校验器；Client 的异常类型决定了 S3 只需补 `ChatValidationException → 400` 一条映射。
- **S4**：`ChatService` 直接调用 `answerQuestion`，并依赖"Client 已校验结构完整性"这一前提，因此 S4 不必重复判空。
- **S5**：Controller 不含任何异常处理代码，完全依赖 S2 的异常类型 + 既有 Advice。
- **PHASE 4.2**：Python 实现 `/internal/rag/answer` 时，请求/响应形状必须与 S2 的 DTO 对齐；补齐 5 个来源字段后 Java 侧无需改动。
