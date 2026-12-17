# PHASE 5-C 只读现状核查清单（READONLY INVENTORY）

- 项目：`D:\GraduationProject\LocalRAG`
- 核查性质：**只读**（未修改任何产品源码/测试/配置/依赖/数据库，未启停服务，未调用 `/api/chat`）
- 核查时间：2026-12-11 20:35 – 20:50
- 本轮授权：仅只读核查 + 计划编制，**不构成 PHASE 5-C 实施授权**

## 0. 证据标记约定

| 标记 | 含义 |
|---|---|
| 【现存文件复核】 | 本轮直接读取当前磁盘文件/探测当前运行状态所得，可复现 |
| 【历史文档引用】 | 来自已归档的阶段报告，本轮未重新执行 |
| 【实测】 | 本轮执行的只读探测（含对 Ollama 的 GET 探测） |
| 【推测】 | 推理结论，无直接证据，不作为验收依据 |
| 【未验证】 | 本环境无法证明，不得当作已通过 |

---

## 1. 结论摘要

**一句话：RAG 核心链路（Python）与问答业务接口（Java）都已完整实现且有测试固化（PHASE 4 交付）；前端问答页完成度为 0%（72 行占位），前端也没有任何问答 API 封装。PHASE 5-C 的实质是「把已有问答后端接到前端」，与 5-B-1 的结构相同。**

| 层 | 问答能力 | 完成度 | 依据 |
|---|---|---|---|
| Python RAG | 检索 + 融合 + 预算 + Prompt + Ollama + 引用 | **100%** | `rag_pipeline.py` 413 行 + `service.answer_question` + `app.py:361` |
| Java 接口 | `POST /api/chat`、`GET /api/chat/conversations/{id}/messages` | **100%** | `ChatController` 两条路由 |
| Java 持久化 | 成对事务写入 + 降级语义 + 历史回读 | **100%** | `ChatService` 334 行 + `ChatMessageRepository` |
| 前端 API 封装 | **零**（`api/` 只有 `http.js`、`system.js`、`documents.js`） | **0%** | 全仓检索仅 `http.js:13` 一句注释提到 `/api/chat` |
| 前端问答页 | 占位页：标题 + `el-empty` + 服务状态表 | **0%** | `ChatView.vue` 72 行 |
| 状态管理 | **无 Pinia、无 Vuex** | **0%** | `package.json` 依赖仅 vue / vue-router / element-plus |

**两项必须先说清的语义（影响验收口径）**：

1. **"多轮对话"在本系统中不等于"上下文连续的对话"**：Java 与 Python 都**不把历史消息传给模型**（见 §4.5）。历史只被持久化与回读展示，每次提问都是独立检索+独立生成。
2. **Ollama 的模型驻留状态是「共享且易变」的**（见 §5.1a）：本轮两次探测相隔约 5 分钟，结论相反（先为空、后为 qwen2.5:7b 驻留），原因是非本项目的其他本机应用也在使用同一个 Ollama。因此冷启动**不能按需复现**，也不能假定"一定冷"或"一定热"。

---

## 2. 前端问答页面现状

### 2.1 文件与职责【现存文件复核】

`frontend/src/` 共 12 个源文件，与问答**相关**的只有 3 个，且都不是问答实现：

| 文件 | 与问答的关系 |
|---|---|
| `views/ChatView.vue`（1,894 B，72 行） | **占位页**，不调用任何问答接口 |
| `api/http.js`（7,747 B） | 通用 fetch 封装，可复用；第 13 行注释提到 `/api/chat` 非幂等、不自动重试 |
| `composables/useReadiness.js`（5,847 B） | 服务就绪轮询；`state.ollama` 携带 Ollama 可达性（可复用于"模型是否可用"提示） |
| `components/common/StatusBanner.vue`（3,040 B） | 未就绪/离线横幅；已含"Ollama 当前不可达，问答请求可能失败"文案 |

**不存在**：`api/chat.js`、任何会话 store、任何消息组件、任何引用展示组件。

### 2.2 `ChatView.vue` 逐项核对（72 行全文已读）

| 功能点 | 现状 | 证据 |
|---|---|---|
| 输入框 | **无** | 无 `<textarea>` / `<input>` / `el-input` |
| 发送按钮 | **无** | 无提交按钮 |
| 加载状态 | **无** | 无 `loading` 状态 |
| 历史消息展示 | **无** | 无消息列表容器 |
| 引用来源展示 | **无** | 无来源区 |
| 多轮对话 | **无** | 无 `conversationId` 概念 |
| 空会话态 | 仅 `el-empty`「智能问答界面将在 PHASE 5-C 实现」 | `ChatView.vue:23` |
| 错误提示 | **无** | 无 `ApiError` 处理 |
| 硬编码占位 | `el-tag`「PHASE 5-C 实现」 | `ChatView.vue:20` |
| 服务状态回显 | 4 项：服务状态 / 索引可用 / 索引已构建 / Ollama 可达 | `ChatView.vue:25-36` |

**判定：完成度 0%。该页面是诚实的占位页，不含 mock 数据、不含假接口。**

### 2.3 可复用的既有能力（不计入完成度，但影响实施成本）

| 能力 | 位置 | 复用方式 |
|---|---|---|
| 五类错误区分 + 错误体保留 | `http.js:25-72` | `ApiError.kind`（network/timeout/aborted/http/parse）+ `code` + `upstreamStatus` |
| 超时与中断 | `http.js:154-202` | 问答需覆盖为长超时（见计划 §超时方案） |
| 就绪状态与 Ollama 可达性 | `useReadiness.js:38-50`、`:80-93` | `state.ready` 控制发送按钮；`state.ollama.reachable` 提示模型状态 |
| 轮询间隔策略 | `useReadiness.js:32-36` | READY 30s / NOT_READY 3s / OFFLINE 5s（5-B-1 收尾已验证修复有效） |
| 错误码→中文文案模式 | `api/documents.js:120-232` | 可沿用同一 `describeXxxError()` 形态 |

---

## 3. Java 问答接口现状

### 3.1 路由【现存文件复核】

| 方法 | 路径 | 位置 | 返回 |
|---|---|---|---|
| `POST` | `/api/chat` | `ChatController.java:54-58` | 200 + `AnswerResult` |
| `GET` | `/api/chat/conversations/{conversationId}/messages` | `ChatController.java:66-69` | 200 + `MessageView[]` |

- 请求体 `required = false`：空 body 由业务层按"问题不能为空"拒绝 → **400**，不是框架 400 不可读请求。
- 两条路由都受 **业务就绪门闸** 拦截（`/api/**`，`/api/chat` 不在放行名单）→ 未就绪时 **503 `SERVICE_NOT_READY`**。

### 3.2 请求结构

`POST /api/chat` 请求体（`ChatService.ChatRequest`，camelCase）：

```json
{ "question": "…", "conversationId": "可选", "topK": 5, "candidateK": 20 }
```

校验规则（`ChatRequestValidator`，S1 冻结）：
- `question`：非 null；`strip()` 后长度 **1–1000**；不补默认、不截断
- `conversationId`：可选（POST）；`strip()` 后 **1–64** 字符；字符集 **`[A-Za-z0-9_-]`**
- `topK`：缺省 5，范围 **1–20**
- `candidateK`：缺省 20，范围 **1–100**，且 **≥ topK**
- 校验顺序：question → conversationId → topK → candidateK，首个错误即抛 → **400 `VALIDATION_ERROR`**

### 3.3 响应结构（`ChatService.AnswerResult`）

```json
{
  "conversationId": "32 位 UUID（无横线）",
  "answer": "回答正文",
  "refused": false,
  "model": "qwen2.5:7b",
  "sources": [ { "chunkId","documentId","sourceFile","sourceType","pageNumber","chunkIndex","startOffset","endOffset","score","snippet" } ],
  "retrieval": { "top_k": 5, "candidate_k": 20, "hits": 3 },
  "persisted": true,
  "warning": null,
  "saveError": null
}
```

**关键契约细节**：

| 字段 | 语义 | 前端易错点 |
|---|---|---|
| `conversationId` | 服务端返回的**规范化/新生成**值；前端后续请求必须**回用该值** | 若不回用，每次提问都会新建会话，历史断裂 |
| `refused` | **仅**表示"检索无据的程序级拒答"（LLM 零调用） | 不得把 502 当拒答展示 |
| 十个来源字段 | 全部可空（Integer/Double/String），缺失保持 `null` **不是 0** | 前端不得把 `null` 显示成 `0` 页/`0` 片 |
| `score` | RRF 融合分，**不可解释为置信度** | 不要把 score 当"可信度百分比" |
| `retrieval.hits` | 真实入选条数，**恒等于 `sources.length`** | 可用于交叉校验 |
| `persisted` | 历史是否保存成功 | `false` 时**不得**声称已保存 |
| `warning` / `saveError` | 未保存时的提示与原因码（`SOURCES_SERIALIZATION_FAILED` / `PERSISTENCE_ERROR`） | 需展示为"降级"而非"失败" |

### 3.4 持久化语义（`ChatService.persist` + `ChatMessageRepository.insertPair`）

- 成功路径：`insertPair(user, assistant)` 在**同一事务**内写入两条；`assistant.sources` 为该来源列表的 JSON 文本。
- **拒答也落库**（`refused=true` 属正常业务响应，`sources=[]`）。
- **失败路径不写库**：参数校验失败（400）、Python 调用失败（502/504）→ 异常上抛，**不写任何消息**（`ChatApiIntegrationTest` 已用 `writesNothing` 断言固化）。
- 持久化降级：回答已生成但写库失败 → 仍返回 **200**，`persisted=false` + `warning`，**不伪造消息 ID、不改写为失败**。

### 3.5 历史查询语义

- `ORDER BY id`（自增主键）→ 消息顺序由数据库自增保证，**不依赖 created_at**。
- 未知会话 → **`[]`**（不是 404）。
- 单条 `sources` JSON 损坏 → 该条降级为 `[]` + 服务端告警，**不影响整次查询**。
- **不分页**（全量返回该会话所有消息）。

### 3.6 Java → Python 调用【现存文件复核】

`InternalAiClient.answerQuestion()`（`:169-180`）→ `POST /internal/rag/answer`，请求体 `RagAnswerRequest(question, top_k, candidate_k)`。

**⚠️ 关键发现（影响"多轮对话"验收口径）**：
- `RagAnswerRequest` **不包含 `conversationId`**，也**不包含任何历史消息**（`RagAnswerRequest.java:12-16` 明确声明）；
- `ChatService.ask()` 只传 `question + topK + candidateK`（`ChatService.java:115-116`）；
- 因此**模型看不到前几轮问答**。

**结论："多轮对话"= 同一 `conversationId` 下多组独立问答的线程化展示与历史留存，不是"上下文感知的连续对话"。** 这一口径必须写进验收标准，否则会误判。

### 3.7 错误码映射（Java 对外）

| HTTP | `error` | 触发点 | 附加 |
|---|---|---|---|
| 400 | `VALIDATION_ERROR` | 参数校验失败（`ChatValidationException`） | — |
| 502 | `INTERNAL_AI_HTTP_ERROR` | Python 非 2xx（含 Python 的 **503/502/422/500**） | **`upstreamStatus`** |
| 502 | `INTERNAL_AI_UNAVAILABLE` | 连接被拒/不可达 | — |
| 502 | `INTERNAL_AI_INVALID_RESPONSE` | 响应空/非 JSON/缺必需字段 | — |
| 504 | `INTERNAL_AI_CONNECT_TIMEOUT` | 连接超时（2s） | — |
| 504 | `INTERNAL_AI_READ_TIMEOUT` | 读超时（**60s**） | — |
| 503 | `SERVICE_NOT_READY` | Java 业务就绪门闸 | — |
| 500 | `DATABASE_ERROR` / `FILE_STORAGE_ERROR` | 持久化异常（问答路径基本不触发） | — |

**⚠️ 易错点**：Python 返回 503（索引/Embedding 未就绪）经 Java 后会变成 **502 `INTERNAL_AI_HTTP_ERROR` + `upstreamStatus=503`**，与 Java 自身未就绪的 **503 `SERVICE_NOT_READY`** 是两种完全不同的故障，前端必须分开提示。

### 3.8 既有测试覆盖（本轮未执行，仅清点）

| 测试 | 覆盖 | 是否真实模型 |
|---|---|---|
| `ChatApiIntegrationTest`（21,911 B，26 个用例） | 成功+成对持久化、UUID 生成/复用、strip、拒答落库、来源 null 保持 null、6 类校验 400、Python 4 类故障 502/504 且不写库、历史 id 序、未知会话 `[]`、坏 JSON 降级、POST↔GET 来源往返一致 | **否**（MockPythonServer） |
| `ChatServiceTest`（25,889 B） | 服务层单元 | 否 |
| `ChatRequestValidatorTest`（13,291 B） | 校验规则 | 否 |
| `ChatApiFailureIsolationTest`（7,580 B） | 故障隔离 | 否 |
| `RealPythonIntegrationTest#realPythonChainAnswersWithRealSourcesAndPersists`（`RealPythonIntegrationTest.java:103`） | **真实 Python + 真实 Ollama**，来源与持久化 | **是**，但 `@EnabledIfEnvironmentVariable(LOCALRAG_REAL_PYTHON=true)` **默认跳过** |

**⚠️ 结论：真实模型问答的自动化验证目前处于"默认不执行"状态；PHASE 5-C 必须自行完成真实链路的端到端验证，不能引用 PHASE 4 的历史结果充当 5-C 证据。**

---

## 4. Python RAG 问答链路现状

### 4.1 12 步链路逐条对应（`rag_pipeline.py` + `app.py` + `service.py`）

| # | 步骤 | 位置 | 关键实现 |
|---|---|---|---|
| 1 | 接收问题 | `app.py:361-379` | Pydantic `RAGAnswerRequest`（`question` strip 后 1–1000；`top_k` 1–20；`candidate_k` 1–100 且 ≥top_k；`extra=forbid`） |
| 2 | Query 处理 | `rag_pipeline.py:282-284` | `embedder.embed([question])` **只向量化一次**，取 `matrix[0]` |
| 3 | 向量检索 | `hybrid_retriever.search` → `FaissVectorStore` | IndexFlatIP + 归一化向量（余弦） |
| 4 | BM25 检索 | 同上 → `BM25Retriever` | jieba 分词 + BM25Okapi(k1=1.5,b=0.75) |
| 5 | RRF 融合 | `hybrid_retriever.py` | k=60，只按排名融合 |
| 6 | 上下文构建 | `rag_pipeline.py:299`、`:376-400` | 按 RRF 顺序**整条贪心**选取放进预算的 Chunk |
| 7 | Prompt 组装 | `rag_pipeline.py:402-413` | system（5 条规则）+ user（资料列表 + 问题） |
| 8 | Ollama 调用 | `rag_pipeline.py:189-232` | `POST /api/chat`，`stream=false`，`temperature=0.2`，`num_predict=512` |
| 9 | 回答生成 | 同上 | 取 `message.content`，空内容视为失败 |
| 10 | 引用返回 | `rag_pipeline.py:310-324` | 十个字段全部取自**同一个** `HybridSearchResult.chunk` |
| 11 | 空检索拒答 | `rag_pipeline.py:295-296`、`:343-351` | 固定文案 + `sources=[]` + `refused=True` + **LLM 零调用** |
| 12 | 异常/超时 | `rag_pipeline.py:326-333`、`app.py:380-396` | 生成故障 → `LlmGenerationError` → **502**；未就绪 → **503**；Token 超限 → **422**；其他 → **500** |

### 4.2 拒答的三种触发（同一个 `_refusal()`）

1. 检索结果为空（`results == []`）
2. 首条来源本身超预算 → `_select_within_budget` 返回空
3. 预算余量 ≤ 0（问题过长导致 `_context_budget_tokens` 返回 0）

三者都：`refused=true`、`answer=REFUSAL_ANSWER`、`sources=[]`、`retrieval=[]`、**不调用 LLM**。

`REFUSAL_ANSWER = "未检索到相关资料，无法根据当前知识库回答该问题。"`（`rag_pipeline.py:32`）

### 4.3 引用与检索结果的一致性（可验证的强约束）

- `sources` 由 `selected`（预算筛选后的列表）逐条构造，**与送进模型的上下文同源同序**；
- `retrieval=selected` → **`retrieval.hits == len(sources)` 恒成立**（代码注释 `:337` 明确声明）；
- 十个字段全部来自**同一个** `result.chunk`，不存在跨 Chunk 拼接；
- `snippet = _snippet_of(chunk.text)`：最多 **120 字符**（Unicode 码点），**不追加省略号、不修改原文**；
- `score = float(result.score)` = **RRF 融合分**，不可解释为余弦相似度或置信度。

**⚠️ 重要区分**：`sources` 是**程序生成的可靠元数据**；`answer` 正文里的 `[1] [2]` 编号是**模型生成的文本**，可能错引、漏引或不用。验收时"引用正确"必须指前者（元数据与 Chunk 真实对应），不得用后者作为判据。

### 4.4 上下文预算（PHASE 4.4 v5 方案，代码常量）

| 常量 | 值 | 用途 |
|---|---|---|
| `NUM_CTX_TOKENS` | 4096 | Ollama 默认上下文窗口（不修改） |
| `NUM_PREDICT_TOKENS` | 512 | 输出上限 |
| `CONTEXT_SAFETY_TOKENS` | 384 | 消息框架/特殊 token 余量 |
| `CONTEXT_INFLATION` | 1.25 | 只对上下文累计估算乘一次 |
| 估算 | 纯字符分类 | 汉字/宽字符/ASCII = 1 Token/字符，非 BMP = 2；**不引入 Tokenizer**，是启发式上界 |

### 4.5 **关键发现：Python 也不接收历史**

`_build_messages(question, results)` 只产出 **2 条消息**：`system` + `user`（`rag_pipeline.py:410-413`）。`RAGAnswerRequest` 无 `history` 字段（`schemas.py:68-105`）。

→ **与 §3.6 互相印证：系统在结构上就不支持"基于上一轮回答继续追问"。** 这是设计现状，不是缺陷；但必须写进文档与验收，避免把它当成"多轮对话失败"。

### 4.6 Ollama 调用细节

```python
payload = {
  "model": "qwen2.5:7b",
  "messages": [...],
  "stream": False,
  "options": {"temperature": 0.2, "num_predict": 512},
}
```
- **无 `keep_alive` 字段** → 采用 Ollama 默认生命周期（PHASE 4.5 实测 keep-alive **4 分钟**，`/api/ps` 显示 `expires_at`）。
- 无重试、无预热、无流式。

---

## 5. Ollama 与三层超时（本轮重点）

### 5.1 当前 Ollama 状态【实测，2026-12-11 20:40】

| 探测 | 结果 |
|---|---|
| `GET /api/version` | `0.40.21` |
| `GET /api/tags` | `nomic-embed-text:latest`（274 MB）、**`qwen2.5:7b`（4,683,087,332 B ≈ 4.36 GB）**、`deepseek-r1:7b` |
| **`GET /api/ps`（20:40 探测）** | **空 —— 当时无任何模型驻留内存** |
| **`GET /api/ps`（20:45 复测）** | **`qwen2.5:7b` 已驻留**：`size=4,755,397,016 B`（≈4.43 GB）、`size_vram` 同值（100% GPU）、`context_length=4096`、`expires_at=2026-12-11T20:45:43` |
| 端口 11434 | LISTENING（pid 22248，启动于 18:42:24） |
| 本项目 Java / Python / Vite | **全部未运行**（8080 / 8001 / 5173 空闲） |

### 5.1a **模型驻留状态是共享且易变的（本轮最重要的环境发现）**

- 20:40 探测：`/api/ps` **为空**（无模型驻留）
- 20:45 复测：`qwen2.5:7b` **已驻留**（4.43 GB VRAM，context 4096，expires_at ≈ 5 分钟后）

这 5 分钟内**本项目没有发起任何 Ollama 调用**（本轮只做了 GET 探测），因此是**本机其他应用**（例如同时运行的另一个对话类应用，其界面显示"Ollama 已连接 · 3 个模型"）加载了 `qwen2.5:7b`。

**对本阶段的三个直接影响**：

1. **冷启动不能按需复现**：若另一应用把 `qwen2.5:7b` 预热驻留，PHASE 5-C 的首问就是热启动，**64 s 冷启动场景可能根本测不到**。
2. **冷启动可能"意外发生"**：若另一应用改为加载 `deepseek-r1:7b`（同为 7B），会触发模型切换并把 `qwen2.5:7b` 挤出显存 → 我方问答突然变成冷启动 → 可能 502。**这不是 bug，是不可控的环境变量。**
3. **验收必须记录每次问答前的 `/api/ps` 快照**，把"模型驻留状态"当作**受观测的外部条件**而不是可假定为前提；冷启动项若当次不可复现，只能判 BLOCKED/NOT RUN 并说明原因，**不得用"预热后成功"冒充冷启动结论**。

**当前倾向（仅陈述事实，不作结论）**：`expires_at` 显示约 4–5 分钟 keep-alive；若期间无调用，模型会自动卸载，届时冷启动窗口可能重新出现。该时序不可控，需在实施时**实时探测**而非提前假定。

### 5.2 三层超时（当前源码与配置的**生效值**）

| 层 | 位置 | 生效值 | 备注 |
|---|---|---|---|
| ① 浏览器 → Java | 前端 `http.js` `DEFAULT_TIMEOUT` | **15,000 ms** | 对问答**完全不够**，必须在 `api/chat.js` 里覆盖 |
| ② Java → Python | `application.properties:7` `localrag.internal-ai.read-timeout` | **60 s** | 连接超时 `connect-timeout=2s` |
| ③ Python → Ollama | `service.py:39` `DEFAULT_OLLAMA_CHAT_TIMEOUT = 55.0` | **55 s** | 由 `InternalAIService.__init__` 传入 `OllamaChatClient(timeout=55.0)` |
| （旁）Python → Ollama 版本探测 | `service.py:40` `DEFAULT_OLLAMA_VERSION_TIMEOUT` | 2.0 s | 仅 `/api/version` 健康探测 |
| （旁）`OllamaChatClient` 类默认 | `rag_pipeline.py:173` `timeout: float = 120.0` | **120 s（未生效）** | 被 service 层 55.0 覆盖 |

**⚠️ 必须记录的"默认值 ≠ 生效值"陷阱**：`rag_pipeline.py:173` 的类默认是 120 s，只看类签名会得出"Python 侧超时 120 s"的错误结论。真实生效值由 `service.py:39` 的 55 s 决定。这是 PHASE 4 文档与代码之间最容易被误读的一处（见 §7）。

### 5.3 层级冲突分析

- **55 s < 60 s 是刻意的**（`service.py:37-38` 有明确注释）：让"生成过慢"由 Python 主动返回 **502**，而不是让 Java 先断开、Python 继续空转。设计意图正确。
- **但存在窄边界**：55 s 只覆盖 **Ollama chat 调用**，不含 ② 之前的 Embedding + 检索 + 预算计算（约数秒）。极端情况下 Python 整个请求耗时可达 55 + 3~5 ≈ **58–60 s**，与 Java 的 60 s 读超时几乎重合 → 可能出现 **Java 504 先到、Python 502 后到（被丢弃）** 的竞态。
- **冷启动必然击穿 ③**：64 s（【历史文档引用】PHASE 4.2-E 实测）> 55 s → Python 必然超时 → `RuntimeError("Ollama 请求超时（55.0 秒）")` → `LlmGenerationError` → **502 `INTERNAL_AI_HTTP_ERROR`**（`upstreamStatus=502`）。

### 5.4 模型加载失败 / 模型不可用 / 生成超时 能否区分？

**当前代码不能区分**（`rag_pipeline.py:213-220` 四类异常全部 `raise RuntimeError(...)`，措辞不同但类型相同）：

| 情况 | Python 抛出的消息 | 类型 | 对外 |
|---|---|---|---|
| Ollama 进程未启动/端口不通 | `无法连接 Ollama 服务（http://127.0.0.1:11434）: …` | `RuntimeError` | 502 |
| 模型不存在（404） | `Ollama 返回 HTTP 错误: 404 Not Found` | `RuntimeError` | 502 |
| 生成超时 | `Ollama 请求超时（55.0 秒）: …` | `RuntimeError` | 502 |
| 响应非法/空 | `Ollama 响应不是合法 JSON` / `响应内容为空` | `RuntimeError` | 502 |

对外**统一是 502 `INTERNAL_AI_HTTP_ERROR` + `message="模型生成失败，请稍后重试"`**（`app.py:385-389` 的 detail 是固定文案，**丢失了具体原因**）。

**这是本轮最重要的一条风险**：4 种完全不同的模型故障，对外文案完全一致，用户与测试都无法区分。**它不构成 FAIL（PHASE 4 契约如此），但 PHASE 5-C 验收时"如何区分"只能靠"读 Python 侧日志"，不能靠接口响应。**

### 5.5 是否存在重试或预热策略？

- **重试**：无。Java 与 Python 都没有对模型调用的重试。
- **预热**：产品代码中**无**任何预热入口（`app.py` 7 条路由中无 warm-up）。
- **keep_alive**：请求体未设置 → 用 Ollama 默认（实测 4 分钟），空闲 4 分钟后模型卸载，再问即又冷启动。
- **历史做法**【历史文档引用】：PHASE 4.5 采用"**联调前由测试方直接 POST 一次极简 `/api/chat`（`num_predict=16`）**"预热，**不算正式问答**，模型页缓存热时预热约 8.2 s，真冷启动约 64 s。

### 5.6 冷启动风险的可测性

| 场景 | 可构造性 | 说明 |
|---|---|---|
| 真冷启动（模型未驻留） | **当前即可**（`/api/ps` 为空） | 首问预期 502 或 504；**这是最容易复现的一次机会** |
| 预热后热启动 | 需一次预热调用 | 预热后同问题预期亚秒级 |
| 请求超时 | 可通过超长问题/超小 timeout 构造 | Python 侧 422（Token 超限）与 502（生成超时）需区分 |

---

## 6. 数据库结构与历史记录

### 6.1 `chat_messages` 表（`schema.sql:34-43`）

```sql
CREATE TABLE IF NOT EXISTS chat_messages (
    id              INTEGER PRIMARY KEY AUTOINCREMENT,
    conversation_id TEXT NOT NULL,
    role            TEXT NOT NULL,
    content         TEXT NOT NULL,
    sources         TEXT,
    created_at      TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_chat_messages_conversation_id ON chat_messages (conversation_id);
```

| 要点 | 结论 |
|---|---|
| 会话表 | **不存在**。`conversation_id` 只是一个普通列，**无独立会话表、无外键、无标题/创建时间元数据** |
| 会话发现 | 只能通过已知 `conversation_id` 查询；**没有"列出所有会话"的接口**（`ChatController` 只有 2 条路由） |
| 消息顺序 | 靠 `id` 自增（`ORDER BY id`）；`created_at` 只作展示，不参与排序 |
| `sources` | 可空 TEXT（JSON 数组）；`user` 消息为 NULL；`assistant` 为其来源列表 JSON |
| 孤立消息风险 | **单体事务保证成对**：`insertPair` 在同一事务写两条，任一条失败整体回滚 → 不会出现"只有 user 没有 assistant" |
| 失败请求写入 | **不写**（校验失败 / Python 失败都不进 `persist`） |
| Java 重启后历史 | 数据在 SQLite 中，重启后按 `conversationId` 可完整回读；**但前端必须自己记住 conversationId**（无会话列表接口，浏览器 localStorage 是唯一可行载体） |

### 6.2 **⚠️ 前端必须解决的"会话延续"问题**

- 服务端**没有**"我的会话列表"接口；
- `conversationId` 只在**响应**里返回；
- 因此前端必须：首次提问后保存返回的 `conversationId`（localStorage），后续提问回传；刷新页面后从 localStorage 恢复并用 `GET /api/chat/conversations/{id}/messages` 拉回历史。

**若前端不这么做，刷新后历史全部"消失"（数据在库里，但前端不知道该查哪个 id）** —— 这是 PHASE 5-C 最容易漏掉的一个功能点，必须写进验收。

### 6.3 数据库只读现状

正式库 `data/localrag.db`：40,960 B，mtime `2026-12-07T12:17:54`，SHA `07CFC2B2…B0B7BAF4`（本轮未改）。
`chat_messages` 表存在（由 `schema.sql` 在启动时创建），**本轮未查询其行数**（避免打开正式库；5-B-0 曾在隔离库上验证 `ROW_COUNTS={"documents":0,"chunks":0,"chat_messages":0}`）。

---

## 7. 前置阶段证据（区分历史 / 当前）

### 7.1 已归档证据（**不得直接当作 5-C 当前联调证据**）

| 阶段 | 与本阶段相关的内容 |
|---|---|
| PHASE 2 | RAG 核心：BGE 512 维、FAISS IndexFlatIP、BM25 k1=1.5/b=0.75、RRF k=60、Pipeline 拒答语义；Python 侧 403 单测 |
| PHASE 3 | Java↔Python 协作、启动恢复、SQLite 唯一事实源、索引可重建 |
| PHASE 4.1-A（S1–S6） | **问答契约冻结**：请求/响应字段、可空性、校验规则、错误码 |
| PHASE 4.2-E | **冷启动实测 64.0 s**；`CONTEXT 4096` |
| PHASE 4.4 | 上下文预算 v5（4096/512/384/1.25）；`min_retrieval_score` **保持关闭**（None） |
| PHASE 4.5 | 真实集成测试 I-00…I-13；预热 8,182 ms；keep-alive 4 分钟；**Ollama 全程未启停未改配置** |
| PHASE 4.6 | 文档体系收口 |
| PHASE 5-A | 前端骨架：路由、`http.js`、`useReadiness`、`StatusBanner` |
| PHASE 5-B-0 run2 | 持久后台作业 + 双身份 + 关停流程（`SHUTDOWN_COMPLETE=True`、`ORPHAN_UNVERIFIED=0`） |
| PHASE 5-B-1 + 收尾 | 文档管理端到端通过；四源同证方法；隔离夹具与延迟转发器；`useReadiness` 轮询缺陷已修 |

### 7.2 当前代码与 PHASE 4 契约的差异比对（本轮抽查）

| 比对项 | PHASE 4 记录 | 当前代码 | 一致？ |
|---|---|---|---|
| 请求字段 | `question/topK/candidateK` | `ChatRequest` 同 | ✅ |
| 校验规则 | 1–1000 / 1–64 / `[A-Za-z0-9_-]` / topK 1–20 / candidateK 1–100 且 ≥topK | `ChatRequestValidator` 同 | ✅ |
| 响应字段 | answer/refused/model/sources/retrieval + persisted/warning/saveError | `AnswerResult` 同 | ✅ |
| 来源十字段 + 可空性 | 全部可空、缺失为 null 不为 0 | `RagSource` / `ChatSource` 同（包装类型） | ✅ |
| 拒答语义 | 程序级拒答 200 + LLM 零调用 | `_refusal()` 同 | ✅ |
| 预算常量 | 4096/512/384/1.25 | 同 | ✅ |
| `min_retrieval_score` | 保持关闭（None） | `RAGPipeline.__init__` 默认 None，`answer_question` 不传 | ✅ |
| Python chat 超时 | "55 秒" | `DEFAULT_OLLAMA_CHAT_TIMEOUT=55.0` | ✅ |
| **类默认超时** | 文档未强调 | `OllamaChatClient` 类默认 **120.0**，被 service 覆盖为 55.0 | ⚠️ **表述差异**（易误读，非缺陷） |
| **历史消息进模型** | 4.x 未把历史纳入设计 | 确认**不传历史** | ⚠️ **需在 5-C 明确口径**（不是差异，是此前未显式声明） |

**结论：未发现 PHASE 4 契约与当前代码之间的功能性不一致。** 两处"⚠️"分别是文档表述陷阱与验收口径需澄清，均非产品缺陷。

---

## 8. 已知问题清单（PHASE 5-C 必须正面处理）

| 编号 | 问题 | 证据 | 严重度 | 处置方 |
|---|---|---|---|---|
| **C1** | **前端默认超时 15 s ≪ 问答所需时间** | `http.js:22` vs `application.properties:7` | **高** | 前端：`api/chat.js` 覆盖为长超时（或 0） |
| **C2** | **Ollama 当前无模型驻留；冷启动 64 s > Python 55 s → 首问必然 502** | `/api/ps` 空【实测】+ 4.2-E 64 s【历史】 | **高** | 实施阶段：测试前预热；并**单独测试冷启动行为**并如实记录 |
| **C3** | 4 种模型故障对外文案完全相同（不可区分） | `app.py:385-389` 固定 detail | 中 | 前端提示需保守（"模型生成失败"），不得猜测具体原因；诊断靠日志 |
| **C4** | 窄边界竞态：Python 总耗时可能逼近 Java 60 s | 55 s 只覆盖 LLM，不含前序 | 中 | 验收时记录实测总耗时；极端慢场景如实标注 |
| **C5** | **无会话列表接口**，`conversationId` 只能由前端保存 | `ChatController` 仅 2 路由 | 中 | 前端必须用 localStorage 持久化 conversationId |
| **C6** | **历史不进模型**：多轮≠上下文连续 | `ChatService.java:115`、`rag_pipeline.py:410-413` | 中 | 写进验收口径；前端不得声称"记得上一轮" |
| **C7** | Python 503 经 Java 变 502+`upstreamStatus=503`，与 Java 自身 503 易混 | `InternalAiExceptionHandler:39-46` | 中 | 前端按 `error` 码 + `upstreamStatus` 分别提示 |
| **C8** | 来源十字段可空，`score` 非置信度 | `RagSource.java:12-17` | 中 | 前端 null 显示"—"；score 只作诊断展示或干脆不展示 |
| **C9** | `retrieval.hits` 恒等于 `sources.length`，可用于一致性交叉校验 | `rag_pipeline.py:337` | 低（是机会） | 验收时用该等式做断言 |
| **C10** | 历史查询不分页，长会话全量返回 | `ChatMessageRepository:78-84` | 低 | 前端不做分页；文档说明 |
| **C11** | 无 `keep_alive`，空闲 4 分钟模型卸载 → 再次冷启动 | `rag_pipeline.py:197-203` | 中 | 测试矩阵需覆盖"空闲后再次提问" |
| **C12** | 回答正文里的 `[n]` 编号是模型生成，可能错引 | `_SYSTEM_PROMPT` 规则 3 | 中 | 验收只以 `sources` 元数据判定引用正确性 |
| **C13** | `OllamaChatClient` 类默认 120 s 与生效 55 s 不一致 | `rag_pipeline.py:173` vs `service.py:39` | 低 | 文档固定说明；不改代码 |

---

## 9. 关键源码位置索引

```
frontend/src/views/ChatView.vue:1-72                占位页（整体重写）
frontend/src/api/http.js:22                         DEFAULT_TIMEOUT=15000（需覆盖）
frontend/src/api/http.js:132-243                    request / get / post / del
frontend/src/composables/useReadiness.js:38-50       state 含 ollama
frontend/src/composables/useReadiness.js:80-93       probeInternal → state.ollama
frontend/src/api/documents.js:120-232               describeXxxError 模式（可参照）

java-backend/.../controller/ChatController.java:54-69       两条路由
java-backend/.../service/ChatService.java:96-120            ask 主流程
java-backend/.../service/ChatService.java:128-178           persist + 降级
java-backend/.../service/ChatService.java:196-226           history
java-backend/.../service/ChatService.java:262-333           4 个 record
java-backend/.../service/ChatRequestValidator.java:33-46    校验常量
java-backend/.../repository/ChatMessageRepository.java:72-84 insertPair / findByConversationId
java-backend/.../client/RagAnswerRequest.java:23-27         内部请求（无 conversationId）
java-backend/.../client/RagAnswerResponse.java:34-40        内部响应
java-backend/.../client/RagSource.java:32-43                来源十字段
java-backend/src/main/resources/application.properties:6-7  2s / 60s
java-backend/src/main/resources/schema.sql:34-43            chat_messages

backend/rag_pipeline.py:32                          REFUSAL_ANSWER
backend/rag_pipeline.py:106-115                     _SYSTEM_PROMPT
backend/rag_pipeline.py:166-232                     OllamaChatClient（类默认 120 未生效）
backend/rag_pipeline.py:275-341                     answer 主流程
backend/rag_pipeline.py:343-351                     _refusal
backend/rag_pipeline.py:353-400                     预算
backend/rag_pipeline.py:402-413                     _build_messages（只有 system+user）
backend/internal_api/service.py:37-40               55s / 2s 常量（生效值）
backend/internal_api/service.py:391-419             answer_question
backend/internal_api/app.py:361-427                 /internal/rag/answer
backend/internal_api/schemas.py:68-157              RAG 请求/响应模型
```

---

## 10. 本轮自检

| 项 | 状态 |
|---|---|
| 未修改任何产品源码/测试/配置/依赖 | ✅ |
| 未修改正式数据库（SHA 未变，未打开） | ✅ |
| 未上传/删除/修改文档 | ✅ |
| **未调用 `/api/chat` 或任何问答接口** | ✅ |
| 未启停任何服务（8080/8001/5173 全程空闲） | ✅ |
| 未下载/更新/切换模型；未改 Ollama 配置 | ✅（仅 GET `/api/version`、`/api/tags`、`/api/ps`） |
| 未重建 JAR | ✅ |
| 未修改 5-B-0 / 5-B-1 的任何报告或证据 | ✅ |
| 未进入 PHASE 5-C 实施 | ✅ |
