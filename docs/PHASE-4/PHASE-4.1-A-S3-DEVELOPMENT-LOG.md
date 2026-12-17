# PHASE 4.1-A S3 开发日志：问答参数校验与 400 错误映射

- 项目：`D:\GraduationProject\LocalRAG`
- 文档整理：2026-12-09（S6 收尾阶段追溯整理）
- 阶段结论：**PASS**
- 实施日期：2026-12-09（会话实施）
- 资料来源：S3 实施报告（会话记录）+ `ChatRequestValidator` / `ChatValidationException` / `DocumentExceptionHandler` 实际源码与 45 个测试方法交叉核对

---

## 1. 阶段目标

把 S1 冻结的参数规则落成**唯一一套**可复用的校验实现，并让校验失败稳定映射为 400，同时不碰问答业务、不动数据库：

1. 实现 question / conversationId / topK / candidateK 的校验与规范化。
2. conversationId 的 `strip → 校验 → 规范化值` 必须是**同一个函数**，供 POST（可选）与 GET（必填）共用。
3. 提供一次性按冻结顺序校验的入口，首个错误即返回。
4. 新增异常类型 `ChatValidationException` 并映射为 `400 VALIDATION_ERROR`。
5. **不**实现 `ChatService`、**不**实现 `POST /api/chat`、**不**改 `ChatMessageRepository`。

---

## 2. 实际完成内容

| 项 | 内容 |
|---|---|
| 新增校验器 | `ChatRequestValidator`（`@Component`，纯内存、无协作者、无字段状态） |
| 新增异常 | `ChatValidationException extends RuntimeException` |
| 新增映射 | `DocumentExceptionHandler.handleChatValidation(...)` → `400 VALIDATION_ERROR` |
| 新增测试 | `ChatRequestValidatorTest`（38 方法，纯单元）+ `ErrorMappingChatValidationTest`（7 方法，直接调用 Advice 方法） |
| 常量公开 | `QUESTION_MAX_LENGTH=1000`、`DEFAULT_TOP_K=5`、`TOP_K_MIN/MAX=1/20`、`DEFAULT_CANDIDATE_K=20`、`CANDIDATE_K_MIN/MAX=1/100`、`CONVERSATION_ID_MAX_LENGTH=64` |

Java 测试基线：**183 → 228**（+45，BUILD SUCCESS）。

对外 API 一览：

| 方法 | 语义 |
|---|---|
| `validateQuestion(String)` | 只校验不返回（question 是否 strip 留给业务层决定） |
| `normalizeConversationId(String raw, boolean required)` | `raw → strip() → 校验 → 返回规范化值`；`null && !required` 返回 `null`（交业务层生成） |
| `resolveTopK(Integer)` | 缺省 5，范围 1～20，越界不修正 |
| `resolveCandidateK(Integer, int topK)` | 缺省 20，范围 1～100 且 ≥ topK |
| `validate(question, conversationId, topK, candidateK)` | 按冻结顺序一次性校验，返回 `Params(conversationId, topK, candidateK)` |

---

## 3. 新增和修改文件

| 文件 | 类型 | 大小 | 说明 |
|---|---|---|---|
| `service/ChatRequestValidator.java` | 新增 | 8,396 B | 8 个 `static final` 常量 + 5 个方法 + 1 个 `record Params`；无实例字段 |
| `service/exception/ChatValidationException.java` | 新增 | 831 B | `extends RuntimeException`，仅承载消息 |
| `controller/DocumentExceptionHandler.java` | 修改 | 4,047 → 4,643 B | 新增 1 个 `@ExceptionHandler`（+1 import）；既有 9 个映射与 `error(...)` 未动 |
| `test/service/ChatRequestValidatorTest.java` | 新增 | 13,291 B | 38 个方法，不加载 Spring 上下文 |
| `test/controller/ErrorMappingChatValidationTest.java` | 新增 | 4,385 B | 7 个方法，直接调用两个 Advice 的方法（含 5 条既有映射回归） |

未改动：`InternalAiClient` 与 3 个 RAG DTO、`ChatMessageRepository`、`schema.sql`、`pom.xml`、Python 源码、PHASE 2/3 文档。

---

## 4. 关键设计及原因

### 4.1 为什么手写校验而不用 Bean Validation

- 项目从 PHASE 1 起就是"手动校验 + 手写错误文案"风格（`DocumentService` 同款），未引入 `spring-boot-starter-validation`。
- 引入 Bean Validation 会新增依赖（本轮明确禁止）、把文案搬到注解、且难以表达"candidateK ≥ topK"这种跨字段约束。手写能保证**文案逐字可控**（前端与测试直接断言中文文案）。

### 4.2 为什么 `validateQuestion` 只校验不返回

- S1 只冻结了"校验用 strip 后长度"，没冻结"发给 Python 的文本是否 strip"。
- 若校验器返回 strip 后文本，就等于在校验层**替业务层做了决定**；返回 `void` 则把该决策显式留在 `ChatService`（S4 决定并记录理由）。这是有意的职责切分。

### 4.3 为什么 conversationId 必须是同一个函数

- POST 的 conversationId 可选、GET 必填，若各写一套，很容易出现"POST 用原始值持久化、GET 用另一套规则查询"的裂口。
- `normalizeConversationId(raw, required)` 用 `required` 参数区分两种场景，**规范化与字符集校验只有一份实现**；S4 的 `ChatService` 与 S5 的 GET 都调它。

### 4.4 为什么显式空白要拒绝而不是当作"未提供"

- `"   "` 若被当成未提供而生成新会话，用户会以为"沿用旧会话"，实际创建了新会话，历史消息"消失"。因此空白 → 400，与"null（真的没传）"严格区分。

### 4.5 为什么校验顺序固定、首个错误即返回

- 契约要求顺序 `question → conversationId → topK → candidateK`。固定顺序让错误信息可预测、便于前端定位，也避免"同一请求在不同实现返回不同错误"。

### 4.6 为什么异常映射加在 `DocumentExceptionHandler`

- 该项目所有业务异常（文档、就绪门闸）都由这个 `@RestControllerAdvice` 统一出口；新增一条映射即可让 S5 的 Controller 零改动获得 400 行为。
- 没有新建 Advice 类：新建会出现两个 Advice 抢同一异常的风险，且与既有风格不一致。

---

## 5. 核心实现流程

```
ChatService.ask(request)（S4 才有）
   │
   ├─ validator.validate(question, conversationId, topK, candidateK)
   │     ├─ validateQuestion(question)
   │     │     ├─ null → ChatValidationException("问题不能为空")
   │     │     ├─ strip().isEmpty() → 同上
   │     │     └─ strip().length() > 1000 → "问题长度不能超过 1000 个字符"
   │     ├─ normalizeConversationId(raw, false)
   │     │     ├─ null → 返回 null（业务层生成 UUID）
   │     │     ├─ strip().isEmpty() → "conversationId 不能为空"
   │     │     ├─ length > 64 → "conversationId 不合法"
   │     │     └─ 任一字符合不在 [A-Za-z0-9_-] → "conversationId 不合法"
   │     ├─ resolveTopK(topK)         → 缺省 5 / 越界 → "topK 必须在 1~20 之间"
   │     └─ resolveCandidateK(ck,k)   → 缺省 20 / 越界 / < topK → 对应文案
   │
   └─ 抛出 ChatValidationException
         → DocumentExceptionHandler.handleChatValidation
         → 400 {"error":"VALIDATION_ERROR","message":"<逐字文案>"}
```

---

## 6. 测试与验证证据

```powershell
mvn -B "-Dmaven.repo.local=D:\GraduationProject\LocalRAG\.tmp\m2-3c1" -f java-backend\pom.xml test `
    "-Dtest=ChatRequestValidatorTest,ErrorMappingChatValidationTest"
# Tests run: 45, Failures: 0, Errors: 0, Skipped: 0

mvn ... test    # 全量
# Tests run: 228, Failures: 0, Errors: 0, Skipped: 0 —— BUILD SUCCESS
```

`ChatRequestValidatorTest`（38）：question 的 null/空/全空白（含 `\t`、`\n`、`　`）/边界 1000/1001/中文；conversationId 的 null 两态、strip 规范化、空白、64/65 边界、合法字符集与各类非法字符（空格、`!`、`.`、中文、`/`）；topK 的缺省/边界/越界；candidateK 的缺省/越界/小于 topK；校验顺序与首个错误；以及 `validatorHasNoCollaborators`（断言非静态实例字段数为 0，证明无状态、无协作者）。

`ErrorMappingChatValidationTest`（7）：`ChatValidationException → 400 VALIDATION_ERROR` 且消息逐字保留；5 条既有映射回归（文档 404/400、503、`INTERNAL_AI_UNAVAILABLE` 502、`INTERNAL_AI_HTTP_ERROR` 502 + `upstreamStatus`）。

---

## 7. 遇到的问题及处理过程

| 问题 | 处理 |
|---|---|
| `validatorHasNoCollaborators` 首次运行失败：`expected: <0> but was: <8>` | 原断言 `getDeclaredFields().length == 0`，但类中有 8 个 `static final` 常量。改为过滤 `Modifier.isStatic` 后计数（非静态字段 = 0），既保留"无状态"意图，又不与常量共存冲突 |
| `mvn -Dtest=A+B` 报 "No tests matching pattern" | PowerShell 把 `+` 当管道/运算符处理导致参数被改写；改用逗号分隔 `-Dtest=A,B`，并在报告中固定该写法 |

---

## 8. 已知局限

1. **"GET 非法 id 不访问 Repository"在本阶段只是结构性保证**（`normalizeConversationId` 在查询前抛异常），当时尚无 Controller 可断言；该断言在 S4（`ChatServiceTest#historyRejectsBlankConversationIdWithoutQuerying`）与 S5（`ChatApiFailureIsolationTest#historyInvalidConversationIdNeverQueriesRepository`）补齐。
2. 错误映射测试是**直接调用 Advice 方法**，没有经过 DispatcherServlet；真实 MVC 路径的 400 在 S5 的集成测试中验证。
3. 文案为中文硬编码，未做 i18n（项目未设计多语言）。
4. 未校验 `question` 的字符集/内容安全（项目为本地单用户场景，且 SQL 全部参数化）。
5. 未覆盖一个请求同时多个参数非法的"优先级矩阵"全组合（只验证了顺序与首个错误）。

---

## 9. 与下一阶段的关系

- **S4**：`ChatService` 是唯一调用方；`Params` 只携带 `conversationId/topK/candidateK`（不含 question）正是为了让 S4 显式决定 strip 语义。
- **S5**：Controller 不做任何校验，参数错误全部来自 S3；GET 的历史校验复用同一 `normalizeConversationId`。
- **PHASE 4.2**：Python 侧的 `top_k`/`candidate_k` 取值约束建立在 S3 已校验的前提下，Python 无需重复做范围校验（但需防御非法输入）。
