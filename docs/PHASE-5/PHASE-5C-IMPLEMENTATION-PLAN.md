# PHASE 5-C 实施计划（实施前文档，未获批准不得执行）

- 项目：`D:\GraduationProject\LocalRAG`
- 依据：`PHASE-5C-READONLY-INVENTORY.md`（同目录）+ PHASE 2/3/4 记录 + 5-B-0 run2 / 5-B-1 验收报告
- 状态：**待批准**。本文档不代表任何代码已修改、任何问答已执行。
- 工作根（实施时）：`.tmp/phase-5c-run/`（新建，与 5-B-0、5-B-1 目录并列）

---

## 一、阶段目标与边界

**目标**：把 Java 已有的问答能力接到前端页面上，并在隔离环境中完成**真实 RAG 问答**的端到端联调（含真实 Ollama 生成与真实引用）。

**范围内**：
1. 问答页面：输入、发送、加载、消息流、引用展示、错误提示
2. 会话标识的生成与持久化（`conversationId` 由前端记住并回用）
3. 历史消息回读（刷新页面后恢复当前会话）
4. 真实问答联调（Python 检索 + Ollama 生成 + Java 持久化）
5. 冷启动 / 热启动 / 异常路径的实测与记录

**明确不做**：
- 不改 Java / Python 任何代码（问答后端已完整，见清单 §3、§4）
- 不做"上下文连续的追问"（系统结构不支持，见清单 §4.5；本阶段只做线程化多轮，并在文档中明确）
- 不做流式输出（后端 `stream=false`，改流式属产品改造）
- 不做会话列表页 / 会话重命名 / 删除会话（无后端接口）
- 不做 Pinia（项目无该依赖，本阶段不新增依赖；用组合式函数 + localStorage）
- 不做便携部署（PHASE 6）

---

## 二、必须回答的 14 个问题

### Q1. 当前问答页面真实完成度是多少？

**0%**。`ChatView.vue` 72 行，只有标题、`el-empty` 占位、4 项服务状态回显（`ChatView.vue:1-72`）。无输入框、无发送、无消息列表、无引用展示、无错误处理、无会话概念。前端也没有任何问答 API 封装。

### Q2. 哪些功能已有代码，哪些仍是占位？

| 功能 | 前端 | 后端 |
|---|---|---|
| 提问发送 | **占位** | ✅ `POST /api/chat` 完整 |
| 回答展示 | **占位** | ✅ 返回 `answer` |
| 引用来源展示 | **占位** | ✅ 返回 `sources[]`（十字段） |
| 拒答展示 | **占位** | ✅ `refused=true` + 固定文案 + 零 LLM 调用 |
| 会话 ID 管理 | **占位**（无 localStorage 逻辑） | ✅ 服务端生成/规范化/回用 |
| 历史消息 | **占位** | ✅ `GET /api/chat/conversations/{id}/messages` |
| 持久化 | — | ✅ 成对事务 + 降级 `persisted=false` |
| 错误提示 | **占位** | ✅ 8 种错误码 |
| 服务就绪门控 | ✅ 已有 `useReadiness`（`state.ready`、`state.ollama`） | ✅ 门闸 503 |
| Ollama 状态提示 | ✅ `StatusBanner` 已有"Ollama 不可达"文案 | ✅ `/api/internal/health` |

**即：后端全有，前端全无。**

### Q3. 从浏览器发送问题到 Ollama 返回答案的完整调用链

```
[浏览器] ChatView 提交
  POST /api/chat  { question, conversationId?, topK?, candidateK? }
    ↓ 同源 /api（Vite dev 代理 5173 → 8080；生产由静态托管转发）
[Java 8080]
  BusinessReadinessInterceptor（ready=false → 503 SERVICE_NOT_READY，不进业务）
  ChatController.ask → ChatService.ask
    1) ChatRequestValidator.validate(question, conversationId, topK, candidateK)   → 400
    2) conversationId：用校验后的规范化值；为空则生成 32 位 UUID
    3) question = strip(question)
    4) InternalAiClient.answerQuestion(RagAnswerRequest(question, top_k, candidate_k))
         POST http://127.0.0.1:8001/internal/rag/answer
              ↓（connect-timeout 2s / read-timeout 60s）
[Python 8001]
  app.py /internal/rag/answer → svc.answer_question
    a) embedder（BGE）——未就绪 → 503
    b) 锁内快照 HybridRetriever —— None → 503
    c) 新建轻量 RAGPipeline(top_k, candidate_k)
    d) pipeline.answer(question)
         · embed([question]) 仅一次
         · hybrid.search(top_k, candidate_k)   → FAISS(余弦) + BM25(jieba) + RRF(k=60)
         · 结果为空 → _refusal()（refused=true，LLM 零调用）→ 200
         · 上下文预算筛选（4096/512/384/1.25，整条取舍）
         · 构造 sources（十字段，取自同一 Chunk）+ messages（system + user）
         · OllamaChatClient.chat(messages)
              POST http://127.0.0.1:11434/api/chat
                   { model, messages, stream:false, options:{temperature:0.2, num_predict:512} }
                   （timeout = 55.0s，无 keep_alive → Ollama 默认生命周期）
              → message.content（空内容视为失败）
         · 生成失败 → LlmGenerationError → 502
    e) 组装 RAGAnswerResponse{answer, refused, model, sources, retrieval} → 200
      ↓
[Java 继续]
    5) ChatService.persist：sources → JSON；insertPair(user, assistant) 同一事务
         失败 → persisted=false + warning（仍 200，不伪造保存）
    6) 返回 AnswerResult（含 conversationId / sources / retrieval / persisted）
      ↓
[浏览器] 渲染 answer + sources；保存 conversationId
```

### Q4. 前端与后端接口是否完全匹配？

**后端接口自身一致且已被测试固化；前端目前完全没有调用代码，所以"匹配"要在实施时建立。** 已识别的 6 处必须在前端消化的契约细节：

| # | 契约细节 | 前端处置 |
|---|---|---|
| P1 | 上传成功是 **201**（文档）；问答成功是 **200** | 问答用 `response.ok`，不硬编码 |
| P2 | `conversationId` 必须回用响应返回值 | localStorage 保存 + 后续请求携带 |
| P3 | 来源十字段**可空**，缺失是 `null` 不是 `0` | 渲染时 `null → "—"` |
| P4 | `score` 是 RRF 分，**不是置信度** | 只作诊断/不展示百分比 |
| P5 | `retrieval.hits` 恒等于 `sources.length` | 可作一致性断言 |
| P6 | Python 503 → Java **502 + `upstreamStatus=503`**；Java 自身未就绪是 **503 `SERVICE_NOT_READY`** | 按 `error` 码分别提示，不可混淆 |

### Q5. 引用信息如何从 Python 一直传递到前端？

```
Python `SourceCitation`（10 字段，来自 selected 的同一 Chunk）
  → RAGSourceResponse（snake_case，schemas.py:108-127）
  → Java `RagSource`（@JsonProperty snake_case → camelCase，全可空）
  → ChatService.toChatSources() 逐字段搬运（不重排、不补全、不改写）
  → `ChatService.ChatSource`（camelCase，同一 record 兼作持久化结构）
  → 响应 JSON `sources[]` / 存档进 `chat_messages.sources`（同一 JSON）
  → 前端 `answer.sources` 直接渲染
```
**关键性质**：实时响应与历史回读**完全同构**（同一个 record 两用），因此"刷新后引用是否一致"可精确验证。

### Q6. 多轮对话的历史上下文如何处理？

**结论：系统不使用历史作为模型上下文。**

- Java `ChatService.ask` 只传 `question + topK + candidateK`（`ChatService.java:115-116`）；
- `RagAnswerRequest` 无 history 字段（`RagAnswerRequest.java:12-16`）；
- Python `_build_messages` 只产出 `system + user`（`rag_pipeline.py:410-413`）。

**因此本阶段的"多轮"明确定义为**：同一 `conversationId` 下的多组独立问答，**线程化展示 + 历史留存 + 可回读**；**不声称**"模型记得上一轮"。前端 UI 不得出现"已结合上下文"之类的误导性表述。

### Q7. 空检索、模型异常、服务不可达和超时如何展示？

| 场景 | 后端实际返回 | 前端展示 |
|---|---|---|
| 空检索 / 预算不足 | **200**，`refused=true`，固定拒答文案，`sources=[]` | 正常气泡 + 特殊样式（"未检索到相关资料"），**不是错误** |
| 知识库为空（无文档） | 同上（索引已构建但 0 命中）→ **200 拒答** | 同上 + 引导去「文档管理」上传 |
| Python 索引/Embedding 未就绪 | Java **502** `INTERNAL_AI_HTTP_ERROR` + `upstreamStatus=503` | "检索服务未就绪，请稍后重试" |
| Ollama 不可达/超时/内容非法 | Java **502** `INTERNAL_AI_HTTP_ERROR`（upstreamStatus=502） | "模型生成失败"（不含未经证实的细节）+ "若为首次提问，模型可能正在加载，请重试" |
| Java 未就绪 | **503** `SERVICE_NOT_READY` | "服务恢复中"，发送按钮禁用 |
| Java→Python 读超时 | **504** `INTERNAL_AI_READ_TIMEOUT` | "处理超时" |
| Java→Python 连接失败 | **502** `INTERNAL_AI_UNAVAILABLE` | "内部 AI 服务不可达" |
| 参数不合法 | **400** `VALIDATION_ERROR` | 行内提示（问题为空/过长） |
| 网络不可达（后端未起） | 无响应 | 同 5-B-1 的 `PROXY_ERROR` 风格提示 |
| 历史保存失败 | **200** + `persisted=false` + `warning` | 回答正常显示 + 黄色降级提示"回答已生成，但消息历史保存失败" |

### Q8. 冷启动 64 秒与 60/55 秒超时如何解决？（本轮重点）

**先明确事实**（清单 §5）：生效值是 **Java 60 s / Python 55 s**；`OllamaChatClient` 类默认的 120 s **不生效**。冷启动 ~64 s > 55 s → **首问必然 502**。

**方案对比**：

| 方案 | 做法 | 优点 | 缺点 | 建议 |
|---|---|---|---|---|
| **A. 不改超时，联调前预热** | 服务端超时保持不变；实施时在测试开始前由测试方直接 `POST 127.0.0.1:11434/api/chat`（`num_predict=16`）预热 | 零产品改动；与 PHASE 4.5 一致；不掩盖真实故障 | 用户首次使用（模型未驻留）仍会失败一次 | **推荐（默认）** |
| B. 抬高两层超时 | Python 55→110 s，Java 60→130 s（必须成对改，否则仍然断裂） | 冷启动可成功 | 最长等待 2 分钟；掩盖真实卡死；两层需同步改并重跑回归；改动面扩大到 Java 配置 + Python 常量 | 不推荐（除非用户明确要求"首次即可成功"） |
| C. 请求体加 `keep_alive` | `rag_pipeline.py` 的 Ollama payload 增加 `"keep_alive": "30m"` | 显著减少"空闲 4 分钟后再冷启动" | 仍是产品改动（触及 RAG 核心文件）；首次冷启动问题不变；需重新验证 | 可选（需单独批准） |
| D. 新增预热接口 | 新增 `POST /api/chat/warm` | 用户可手动预热 | 新增对外契约、需保证不写 `chat_messages`、扩大改动面 | 不推荐 |

**本计划的采用方案（默认 A，前端配合）**：

1. **服务端超时一律不改**（55 s / 60 s 保持）。理由：这是 `service.py:37-38` 写明意图的分层设计；抬高会同时掩盖"模型卡死"与"冷启动"，使故障不可分辨，且需成对修改两层并重跑。
2. **前端不设客户端超时**（`api/chat.js` 用 `timeout: 0`）。理由：后端自己会在 55 s / 60 s 给出确定答案，浏览器提前放弃只会造成"前端说失败、后端说成功"的错位（这与 5-B-1 的 C1 同类问题）。
3. **前端给出诚实的等待反馈**：发送后显示"已等待 N 秒"，并在等待超过 20 s 时追加提示"首次提问需要加载本地模型，可能耗时约 1 分钟"。**不伪造进度百分比**。
4. **前端对 502 的提示措辞保守且可操作**："模型生成失败。若这是本次启动后的第一次提问，模型可能仍在加载，请稍后重试一次。"——不声称具体原因（因为接口无法区分，见清单 §5.4）。
5. **实施阶段必须实测并记录两种场景，但必须承认"冷启动不可按需复现"**（清单 §5.1a：本轮相隔 5 分钟的两次 `/api/ps` 探测结论相反，因为本机其他应用也在用同一个 Ollama）：
   - **冷启动**：**每次问答前先快照 `/api/ps`**；仅当快照显示 `qwen2.5:7b` 未驻留时，才把本次记为"冷启动场景"，并记录耗时与实际返回（预期 502，也可能 504）；
   - 若实施期间 `/api/ps` 始终显示 `qwen2.5:7b` 已驻留，则**冷启动项判 NOT RUN / BLOCKED**，原因写"模型被本机其他应用驻留、且授权禁止启停 Ollama 与改配置，无法构造无驻留状态"，**不得用任何手段强行卸载模型**；
   - **热启动**：模型驻留时同一问题，记录耗时（预期亚秒级到数秒）与正常 200 响应；
   - 两种场景的耗时与 `/api/ps` 快照必须成对记录，供对照。
6. **是否调用预热由用户在批准实施时确认**（预热 = 一次真实 LLM 调用，属"外部资源消耗"，需明确授权）。

### Q9. 是否需要修改产品代码？逐文件列出原因

**总体：只改前端。0 行 Java、0 行 Python。**

#### 新增（3 个脚本/组件）

| # | 文件 | 目的 | 预估 |
|---|---|---|---|
| N1 | `frontend/src/api/chat.js` | 问答接口封装：`askQuestion()`（`timeout: 0`）、`getConversationHistory()`、`CHAT_*` 常量、`describeChatError()`（8~14 种错误码 + 5 种 `ApiError.kind` → 中文文案与处置建议）、`isRefusal()` 等判定辅助 | ~200 行 |
| N2 | `frontend/src/composables/useChatSession.js` | 会话状态机：`conversationId` 的 localStorage 读写、`messages[]`、`sending`/`loading`/`loadError`、`send()`（含"发送中禁止重复提交"）、`restore()`（刷新后拉历史）、`reset()`（开新会话，**新会话不会删除服务端历史**，仅切换 id） | ~180 行 |
| N3 | `frontend/src/components/chat/ChatMessageItem.vue` | 单条消息气泡：role 区分、拒答样式、**来源卡片列表**（文件名/类型/页码/片段序号/预览片段/score 仅诊断）、`persisted=false` 降级提示 | ~150 行 |

#### 重写（1 个）

| # | 文件 | 修改内容 | 理由 |
|---|---|---|---|
| M1 | `frontend/src/views/ChatView.vue` | 整体重写：消息列表区（滚动到底）、输入区（`el-input` textarea + 发送按钮 + Enter 提交/Ctrl+Enter 换行 + 字数计数 ≤1000）、等待反馈（已等待秒数 + 冷启动提示）、三态（空会话/加载中/错误）、顶部工具栏（新会话/刷新历史/当前会话 id 短码） | 本阶段主体交付物 |

#### 明确不改（并说明原因）

| 文件 | 原因 |
|---|---|
| `frontend/src/api/http.js` | fetch 封装能力足够；问答超时在 `chat.js` 覆盖即可 |
| `frontend/src/composables/useReadiness.js` | 已修好（5-B-1 收尾）；直接复用 `state.ready` / `state.ollama` |
| `frontend/src/views/DocumentsView.vue`、`api/documents.js`、`DocumentStatusTag.vue` | 属 5-B-1 已验收产物，本阶段无理由改动 |
| `frontend/src/App.vue`、`vite.config.js`、`package.json` | 不改（不新增依赖、不改代理、不改页脚） |
| 全部 `java-backend/**` | 问答后端完整且有 21 个集成用例固化；改它只扩大风险面 |
| 全部 `backend/**` | RAG 链路冻结；超时值经论证不改（Q8） |
| `application.properties` | 60 s 读超时是刻意分层，不改 |

**预计改动量：约 530 行前端代码，0 行后端代码。**

### Q10. 如何在隔离环境中完成真实问答测试？

**三层隔离 + 一次预热，全部靠启动参数与环境变量，不改任何产品配置**：

| 目标 | 手段 | 值 |
|---|---|---|
| SQLite | `--localrag.database.path` | `.tmp/phase-5c-run/iso/db/localrag.db`（绝对路径） |
| 上传目录 | `--localrag.documents.storage-path` | `.tmp/phase-5c-run/iso/uploads` |
| JVM 临时 | `-Djava.io.tmpdir` | `.tmp/phase-5c-run/iso/jvm-tmp` |
| Python 临时 | `LOCALRAG_INTERNAL_TMP_DIR` | `.tmp/phase-5c-run/iso/py-tmp` |
| Java 端口 | 默认 8080（**已实测空闲**） | 不改 Vite 代理 |
| Ollama | **完全不动**（不启停、不改配置、不切模型） | 预热与生成都是对它的正常调用 |

**测试数据**：复用 5-B-1 的样本（`ok-small.txt` 含唯一标记词 `ZQ-MARK-5B1-A7X3`，`ok-two-pages.txt` 约 6 KB / 12 chunk），**只上传到隔离库**。

**真实问答必须满足的前置**（逐条可验证）：
1. Python `status=ok`、`embedding.loaded=true`
2. Java `ready=true`、`recovery_phase=COMPLETED`
3. 隔离库存在 N 个 READY 文档 + M 个 chunk，且 `/api/internal/health` 的 `index.document_count/chunk_count` 与之一致
4. Ollama `/api/ps` 出现 `qwen2.5:7b`（热启动场景）或明确为空（冷启动场景）

### Q11. 如何证明回答、引用、数据库消息和检索结果相互一致？

**五源交叉校验（每问一次就做一次）**：

| 源 | 断言 |
|---|---|
| ① 页面 DOM | 页面显示的 `answer` 文本 == 响应 JSON 的 `answer`；来源卡片数量 == `sources.length` |
| ② 网络响应 | `POST /api/chat` 200；`retrieval.hits == sources.length`；`refused` 与 `sources` 自洽（`refused=true` ⇒ `sources=[]`） |
| ③ `chat_messages`（隔离库只读直查） | 该 `conversation_id` 下新增 **2 行**（user + assistant），`user.content == 请求 question`、`assistant.content == 响应 answer`、`assistant.sources` 反序列化后与响应 `sources` **逐字段相等**（含 `null` 保持 `null`） |
| ④ `chunks`（隔离库） | `sources[i].chunkId` 在 `chunks` 表中**存在**；`sources[i].snippet` 是 `chunks.content` 的**子串**；`documentId/sourceFile/sourceType/pageNumber/chunkIndex/startOffset/endOffset` 与该 Chunk 行**逐字段相等** |
| ⑤ 索引状态 | `/api/index/status` 的 `document_count/chunk_count` 与隔离库 `READY` 文档数/Chunk 数一致 |

**反向验证（防"文本像对的但引用是编的"）**：
- 问一个知识库**明确没有**的问题 → 必须 `refused=true`、`sources=[]`、`answer` == 固定拒答文案；
- 让模型**不可能**得到正确引用：把来源 `snippet` 与 `chunks.content` 做子串比对（程序判定，不看模型措辞）；
- **不得**用 `answer` 正文里的 `[1]` 编号判定引用正确性（那是模型生成文本，可能错引）。

### Q12. 如何避免问答测试污染正式数据库和文档？

1. 全部业务写入指向 `.tmp/phase-5c-run/iso/`（Q10 的三个启动参数 + 一个环境变量）。
2. 实施前采集正式 `data/` 指纹与 `localrag.db` SHA（基线：`b3504987…` / `07CFC2B2…`），结束后逐字节复核。
3. 检查 `data/uploads` 仍不存在、无 `-wal/-shm/-journal`。
4. 检查隔离库**确实有行**（证明测的是隔离库，而不是"没测到"）。
5. **不打开正式库**（只读查询也走隔离库路径）。
6. Ollama 不入库，无污染风险；但预热/生成会占用其资源，需在报告中记录调用次数。

### Q13. 如何复用 5-B-0 / 5-B-1 已验证的后台作业、双身份和关停流程？

**原样复用，不重新发明**：

| 机制 | 复用方式 |
|---|---|
| 持久后台作业 | 三服务各一个 `pwsh run_in_background`；**作业 ID ≠ OS PID**，分别记录 |
| 保活循环 | `while ($true) { Start-Sleep 3; if (-not (Get-Process -Id $p.Id)) { break } }`（**禁用 `Wait-Process`**，本环境 Access denied） |
| 双身份四元组 | launcher / listener 各记 `PID/Name/Path/StartTime` → `evidence/*-identities.json` |
| 端口核查 | `netstat -ano` 列解析（**不用 `Get-NetTCPConnection`**） |
| 关停 | 身份复核 MATCH → `taskkill /PID /T /F`（预期 Access denied）→ `Stop-Process -Force` → 复核 `Exists=False` + 端口释放 |
| 残留判定 | `ORPHAN_UNVERIFIED` 计数，`>0` ⇒ `SHUTDOWN_COMPLETE=False` ⇒ 不得判 PASS |
| 就绪判定 | `/api/index/status` 的 `ready=true` + `recovery_phase=COMPLETED` 之后再发问答 |
| 隔离夹具经验 | 5-B-1 的 `delay_forwarder.py` 思路可复用（本阶段一般不需要） |

**新增（问答特有）**：
- 问答是**长耗时**调用，后台作业保活 + 前台观测的组合必须考虑"工具调用往返 > 请求耗时"（5-B-1 已踩过）；
- 需在实施时记录每次问答的**客户端耗时 vs 服务端耗时**，用于 Q8 的超时分析。

### Q14. 如何设计冷启动、热启动、多轮问答和异常路径验收？

按"矩阵 + 独立证据"设计，全部写在验收标准文档里（`PHASE-5C-ACCEPTANCE-CRITERIA.md` §4/§5）：

| 场景 | 构造方式 | 期望 | 证据 |
|---|---|---|---|
| 冷启动 | 确认 `/api/ps` 为空后发首问 | 记录**真实**结果（预期 502 或 504）；**不追求成功**，追求"如实记录" | 耗时、状态码、Python 日志、`/api/ps` 前后对比 |
| 冷启动后重试 | 紧接着再发同一问题 | 预期 200 成功（模型已驻留） | 同上 |
| 热启动 | 预热后同一问题 | 200，耗时显著更低 | 两轮耗时对比 |
| 多轮 | 同一 conversationId 连问 3 个不同问题 | 3 组 user+assistant = 6 行；顺序正确；每组各自独立的 200 | 隔离库行序 + 页面 |
| 空检索拒答 | 问知识库不存在的内容 | 200 + `refused=true` + `sources=[]` + 固定文案 | 响应 + 页面 |
| 空知识库 | 隔离库 0 文档时提问 | 200 + 拒答（需实测确认，不预设） | 响应 + 页面 |
| Ollama 不可达 | **不允许停 Ollama**（授权禁止启停服务）→ 改为**记录为未构造** | — | 如实标注 BLOCKED，不伪造 |
| Python 不可达 | 停隔离 Python 后提问 | 502 `INTERNAL_AI_UNAVAILABLE` | 响应 + 页面 |
| Java 不可达 | 停隔离 Java 后提问 | 前端网络/代理错误提示 | 页面 |
| 请求超时 | 需构造 >55 s 生成；不可控 → **记录为未构造** | — | 如实标注 |
| 模型返回异常 | 需让 Ollama 返回非法内容；不可控 → **未构造** | — | 如实标注 |
| 历史刷新恢复 | 提问后 F5 真重载 | 历史从 localStorage 的 conversationId 拉回并展示 | 页面 + 网络请求 |
| Java 重启后历史恢复 | 停 Java 再启动，重新打开页面 | 历史仍可回读（数据在隔离 SQLite） | 页面 + 库 |
| 参数异常 | 空问题 / 1001 字符 | 400 `VALIDATION_ERROR`，前端行内提示 | 响应 + 页面 |

**注**：Ollama 不可达、Python 生成超时、模型返回异常这三项因"不得启停服务、不得改 Ollama 配置"而**无法安全构造**，将在报告中如实标为 **NOT RUN / BLOCKED**，**不得用代码审阅代替运行期实测**。

---

## 三、分阶段实施步骤（批准后按序执行）

### 步骤 0：基线与备份（只读 + 本地备份）
1. 复核 5173/8080/8001 空闲、11434 在运行
2. 采集正式 `data/` 指纹 + `localrag.db` SHA
3. 把将被改动的文件备份到 `.tmp/phase-5c-run/backup/` 并记 SHA
4. 新建 `.tmp/phase-5c-run/iso/{db,uploads,jvm-tmp,py-tmp}`、`evidence/`、`logs/`
5. 记录 `frontend/src` 全量 SHA（证明只动了申报的文件）

**停止条件**：任一基线不一致 → 停手上报。

### 步骤 1：前端代码实施（不启服务）
1. 新建 `api/chat.js`、`composables/useChatSession.js`、`components/chat/ChatMessageItem.vue`
2. 重写 `views/ChatView.vue`
3. `npm run build`（需命令级提权）→ 必须 **exit 0**
4. 记录改动文件 SHA

**停止条件**：构建失败且本步骤内无法修复 → 停手上报。

### 步骤 2：隔离启动三服务
1. Python 8001（`LOCALRAG_INTERNAL_TMP_DIR` 指向 iso）
2. 健康检查：`status=ok`、`embedding.loaded=true`
3. Java 8080（三个隔离参数）→ 等 `ready=true`、`recovery_phase=COMPLETED`
4. Vite 5173
5. 记录双身份四元组

**停止条件**：`ready` 不通 → 按 5-B-0 诊断路径排查，**不得改用正式配置**。

### 步骤 3：准备隔离知识库
1. curl 上传 `ok-small.txt` + `ok-two-pages.txt` 到隔离库
2. 验证：隔离库 2 文档 READY、chunk 数 = 2 + 12 = 14；`/api/index/status` 一致
3. 记录基线（用于后续"多轮新增行数"断言）

### 步骤 4：冷启动实测（**先测冷，再测热**）
1. 确认 `/api/ps` 为空
2. 页面提一个能从样本回答的问题
3. 记录：耗时、HTTP 状态、页面表现、Python 日志中的错误、`/api/ps` 之后的状态
4. 同一问题立即重试一次 → 记录结果
5. 结论写入报告（**预期首问失败，不得掩盖**）

### 步骤 5：预热 + 热启动问答（核心）
1. 若步骤 4 未使模型驻留，则做一次极简预热（`num_predict=16`，直接打 11434，**不计入正式问答**）
2. 页面上问 3 个可从样本回答的问题
3. 每问做五源交叉校验（Q11）
4. 记录耗时分布

### 步骤 6：拒答与边界
1. 问知识库明确没有的内容 → 拒答 200
2. 空问题 / 超长问题 → 400 + 页面行内提示
3. 上传一份新文档后追加提问（验证索引即时生效）

### 步骤 7：异常路径
1. 停隔离 Python → 提问 → 502 `INTERNAL_AI_UNAVAILABLE` → 重启 Python 并等恢复
2. 停隔离 Java → 页面刷新 → 前端错误提示
3. Ollama 不可达 / 生成超时 / 模型返回异常 → **未构造，如实标注**

### 步骤 8：历史与恢复
1. F5 真重载 → 历史恢复
2. 停 Java → 重启 → 历史仍可回读
3. 新会话 → 不影响旧会话历史

### 步骤 9：关停与还原
1. 身份复核 → `taskkill`（预期拒绝）→ `Stop-Process -Force`
2. 端口释放、`ORPHAN_UNVERIFIED=0`
3. `vite.config.js` SHA = 基线（本阶段不应改动它）
4. 正式数据指纹/SHA 复核
5. 输出 `SHUTDOWN_COMPLETE`

### 步骤 10：报告
10 项结构（同 5-B-0/5-B-1），含逐文件 SHA 对比、五源证据、冷/热启动实测、未验证项。

---

## 四、预计修改文件清单（汇总）

| 类型 | 路径 | 目的 | 预估行数 |
|---|---|---|---|
| 新增 | `frontend/src/api/chat.js` | 问答接口 + 错误码文案映射 + 判定辅助 | ~200 |
| 新增 | `frontend/src/composables/useChatSession.js` | 会话状态机 + conversationId 持久化 + 发送/恢复 | ~180 |
| 新增 | `frontend/src/components/chat/ChatMessageItem.vue` | 消息气泡 + 来源卡片 + 降级提示 | ~150 |
| 重写 | `frontend/src/views/ChatView.vue` | 页面装配 + 三态 + 等待反馈 | ~300 |
| **后端** | **无** | — | **0** |

**受保护不动**：`http.js`、`system.js`、`documents.js`、`useReadiness.js`、`StatusBanner.vue`、`DocumentsView.vue`、`DocumentStatusTag.vue`、`App.vue`、`router/index.js`、`main.js`、`styles/index.css`、`vite.config.js`、`package.json`、`index.html`、全部 Java/Python 源码与配置、`data/**`、`.tmp/phase-5-b*`。

---

## 五、隔离验证方案（汇总）

| 维度 | 手段 | 验证 |
|---|---|---|
| 数据库 | `--localrag.database.path` | 隔离库有行；正式库 SHA 不变 |
| 文件 | `--localrag.documents.storage-path` | 文件在隔离目录；`data/uploads` 仍不存在 |
| JVM 临时 | `-Djava.io.tmpdir` | 目录有使用痕迹 |
| Python 临时 | `LOCALRAG_INTERNAL_TMP_DIR` | 目录有痕迹（用完即删） |
| 端口 | 8080 默认 | netstat + 双身份核对 |
| Vite | 不改配置 | SHA 全程 = `4C7B6E06…` |
| Ollama | 不改配置、不启停 | 只记录 `/api/ps` 变化与调用次数 |
| 正式数据 | 不动 | 指纹 + SHA 前后一致 |

---

## 六、回滚方案

| 场景 | 动作 | 验证 |
|---|---|---|
| 前端代码有问题 | 本项目**不是 git 仓库**，回滚完全依赖手动备份：从 `.tmp/phase-5c-run/backup/` 还原并按 SHA 校验 | 恢复后 SHA = 基线值 |
| 构建失败 | 删除新增文件 + 还原 `ChatView.vue` 原文 | `npm run build` 回到可构建状态 |
| 问答把隔离库写坏 | 直接删除 `.tmp/phase-5c-run/iso/` 重建（隔离库可随时重建，无保留价值） | — |
| 服务无法关停 | 身份已核验后 `Stop-Process -Force` | 端口释放 + `Exists=False` |
| 发现正式数据被改 | **立即停手**，不自行修复，保留证据并上报 | — |
| 中途放弃 | 关停三服务 + 还原备份 + 保留 `.tmp/phase-5c-run` 证据 | `SHUTDOWN_COMPLETE` |

**备份前置**：步骤 0 就把 `ChatView.vue`（将被重写）与 `package.json`、`vite.config.js` 复制进备份目录并记 SHA。

---

## 七、风险与边界

| 编号 | 风险 | 等级 | 缓解 |
|---|---|---|---|
| R0 | **Ollama 模型驻留被本机其他应用共享**：本轮 5 分钟内 `/api/ps` 由空变为 `qwen2.5:7b` 驻留（非本项目所为） | **高** | 每次问答前快照 `/api/ps`；把驻留状态当外部受观测条件而非前提；冷启动不可复现时如实判 NOT RUN/BLOCKED；**禁止**为了造冷启动而卸载模型或启停 Ollama |
| R1 | **冷启动 64 s > 55 s，若真冷则首问必然失败** | **高** | 按 Q8 方案：不改超时、不强行构造；真冷则记录 502 与重试结果，作为已知限制 |
| R2 | 前端默认 15 s 超时会误判问答失败 | 高 | `api/chat.js` 用 `timeout: 0` |
| R3 | 前端未回用 `conversationId` → 每次新会话、历史断裂 | 高 | `useChatSession` 强制 localStorage 读写 + 验收专项 |
| R4 | 4 种模型故障对外不可区分 | 中 | 提示措辞保守；诊断靠日志；报告中说明该限制 |
| R5 | Python 总耗时可能逼近 Java 60 s 边界 | 中 | 记录每次实测总耗时；慢场景如实标注 |
| R6 | Ollama 不可达/生成超时/模型异常**无法安全构造**（禁止启停服务） | 中 | 如实标 BLOCKED/NOT RUN，不用代码审阅冒充实测 |
| R7 | 问答耗时 > 工具调用往返，观测窗口可能错过 | 中 | 用页面内定时器/请求包装器采集，不依赖"事后立即 eval"（5-B-1 教训） |
| R8 | 共享浏览器被其他进程抢占（5-B-1 收尾已发生两次） | 中 | 关键步骤用原子脚本；必要时重复导航 |
| R9 | 把"模型返回文本看起来对"当成"引用正确" | **高（验收口径风险）** | 引用正确性只以 `sources` 与 `chunks` 的程序化比对判定 |
| R10 | 把"多轮"误解为"上下文连续" | 高（口径风险） | 清单 §4.5 + 验收标准明确写死 |
| R11 | 前端构建需要命令级提权（esbuild spawn） | 低（已知） | 提前声明 |
| R12 | 越界进入便携部署 / 改后端 | 中 | 明确不做清单 |

**边界声明**：
- 本计划不含任何后端改动；若实施中发现"必须改后端"，**停手上报，不自行扩权**。
- 本计划不承诺"冷启动首次成功"；承诺的是"如实测量并记录"。
- 本计划不承诺回答质量（模型生成质量属 PHASE 7 评估范畴），只承诺"引用与检索结果可追溯、可校验"。

---

## 八、批准实施时需要用户确认的四项

1. **是否授权一次 Ollama 极简预热调用**（真实 LLM 调用，`num_predict=16`，不计入正式问答）？不预热则首问大概率失败。
2. **是否需要"空闲后再次提问"**（验证 keep_alive 4 分钟卸载后的再次冷启动）？该项需要等待 4 分钟以上。
3. **是否运行后端回归测试**（Python `unittest` 约 10 s；Java `mvn test` 约 2–4 分钟）？不跑则报告标注"未回归"。
4. **冷启动与热启动的测试顺序**：本机 Ollama 驻留状态被其他应用共享（清单 §5.1a），因此**不能预设"先冷后热"**。建议实施时先连续快照 `/api/ps` 30 秒确认当前状态，再决定顺序；若全程序都处于驻留态，则冷启动项标 NOT RUN 并说明原因（**不接受**为了造冷启动而卸载模型或启停 Ollama）。
