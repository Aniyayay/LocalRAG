# PHASE 4.6 开发日志——阶段收尾与总体开发记录

- 项目：`D:\GraduationProject\LocalRAG`
- 文档整理日期：2026-12-10
- 文档性质：**PHASE 4 总体收尾记录**（汇总 PHASE 4.1-A～4.5 的正式文档、实际源码与可复核证据；不新增实施内容）
- 覆盖范围：PHASE 4 全阶段（Java 问答业务 API → Python RAG 问答 → 真实模型生成 → 完整集成验证）
- 前置阶段：PHASE 1～3 已交付（PHASE 3 为 CONDITIONAL PASS，其 D-2-G 正常关闭验证 BLOCKED，不阻塞 PHASE 4）
- **PHASE 4 总体结论：核心问答链路完成，可进入 PHASE 5**（分阶段结论见 §4，**PHASE 4.3 保持 CONDITIONAL PASS**）
- **文档留存缺口如实披露**：PHASE 4.2 的全部实施报告未落盘（见 §6）

---

## 1. 基本信息

| 项 | 内容 |
|---|---|
| 主阶段 | PHASE 4：RAG 核心问答系统 |
| 子阶段 | 4.1-A（Java 问答业务骨架）、4.2（Python RAG 接口与真实联调）、4.3（检索链路验证与参数贯通）、4.4（上下文预算与生成参数）、4.5（完整集成与质量验证）、4.6（收尾） |
| 实施窗口 | 2026-12-09 ～ 2026-12-10 |
| 技术栈 | Vue 3 + Vite + Element Plus（PHASE 5）→ Java Spring Boot 3.5.16 / Java 21 → Python FastAPI（127.0.0.1:8001）→ Ollama `qwen2.5:7b`；BGE-small-zh-v1.5（CPU）+ FAISS + BM25 + RRF |
| 数据事实来源 | SQLite `data/localrag.db`（Java 唯一写入方）；Python 索引为可重建的内存数据 |
| 文档留存 | PHASE 4 目录现有 **20 份**文档；**PHASE 4.2 无任何落盘报告**（§6） |

---

## 2. PHASE 4 总体目标

PHASE 3 结束时，系统已具备"文档管理 + 可恢复索引"的能力，但**没有任何问答入口**：浏览器没有问答接口、`chat_messages` 表从 PHASE 1 建好后从未写入、Python 侧的 `RAGPipeline` 也尚未装配到内部服务。

PHASE 4 的目标是打通完整问答业务：

> 浏览器 → Java 问答 API（会话/校验/持久化）→ Python 内部 RAG（真实检索 + 上下文 + 生成）→ 本地 Ollama 模型 → 来源与回答返回 → 历史消息记录与回读

并满足三条工程约束：**Java 是唯一业务库写入方**、**PYTHON 索引可重建且不落业务库**、**接口契约先冻结再实现**。

---

## 3. 总体架构与业务链路

### 3.1 分层与职责

| 层 | 实际实现 | 职责 |
|---|---|---|
| 前端 | **未实现**（PHASE 5） | 上传、问答、历史展示 |
| Java 对外 API | `DocumentController` / `ChatController` / `HealthController` / `IndexStatusController` / `InternalAiController` | 对外唯一入口，参数校验、错误码映射、业务门闸 |
| Java 业务层 | `DocumentService`、`ChatService`、`IndexRebuildAssembler`、`StartupRecoveryService` | 编排、事务、持久化、启动恢复 |
| Java 数据层 | `DocumentRepository`、`ChunkRepository`、`ChatMessageRepository`（`insertPair` 单事务） | SQLite 唯一写入 |
| Java 通信层 | `InternalAiClient`（健康/处理/索引/重建/问答） | 本机 HTTP 调用 Python，异常分类与超时 |
| Python 内部服务 | `internal_api/{app,schemas,service,processing}.py` | 解析、切片、Embedding、索引版本管理、RAG 问答、错误语义 |
| Python 检索算法 | `vector_store`（FAISS）、`bm25_retriever`、`hybrid_retriever`（RRF k=60）、`chunking`、`embedding` | PHASE 2 交付，PHASE 4 **零算法改动** |
| 生成 | `rag_pipeline.OllamaChatClient` + 本地 Ollama | 上下文构建、Prompt、真实生成 |

### 3.2 已实现的业务链路

```
① 文件上传（POST /api/documents）
     → Java 校验/存储 → 落盘 storage-path，写 documents(PENDING)
② Java 调用 Python /internal/documents/process
     → PDF/DOCX/TXT 解析 → 规范化文本 → 切片（chunk_size 默认 256 / overlap 48）
     → BGE Embedding（512 维、CPU）→ 返回 Chunk + Base64 向量
③ Java 单事务写 chunks 并置 READY → 调用 /internal/index/documents
     → Python 构建 FAISS + BM25 + HybridRetriever（同版本原子替换，索引在内存）
④ 问答（POST /api/chat）
     → Java 校验（question / conversationId / topK / candidateK）
     → Java 调用 /internal/rag/answer（不传 conversationId）
     → Python：问题向量化 → FAISS + BM25 各取 candidateK → RRF 融合 → 取 topK
     → 上下文预算筛选（首条超预算则拒答）→ Prompt 构建 → Ollama 真实生成
     → 返回 answer / refused / model / sources(十字段) / retrieval(top_k,candidate_k,hits)
⑤ Java 成对持久化 user/assistant（单事务），返回 9 字段结果（含 persisted/warning/saveError）
⑥ 历史回读（GET /api/chat/conversations/{id}/messages）
     → 按 id 升序，sources JSON 损坏降级为 []
```

失败路径（均由真实故障注入验证过一部分）：Python 未就绪 → 503；不可达 → 502 `INTERNAL_AI_UNAVAILABLE`；非 2xx → 502 + `upstreamStatus`；读取超时 → 504；参数非法 → 400；落库失败 → 200 + `persisted=false`。

---

## 4. PHASE 4.1-A～4.5 阶段成果

### 4.1 阶段结论一览（保持原始结论，未改写）

| 阶段 | 结论 | 依据 |
|---|---|---|
| PHASE 4.1-A | **PASS** | `PHASE-4.1-A-DEVELOPMENT-LOG.md` |
| PHASE 4.2 | **PASS** | 无独立落盘报告（§6），结论经 4.3/4.4/4.5 文档引用 |
| PHASE 4.3 | **CONDITIONAL PASS** | `PHASE-4.3-DEVELOPMENT-LOG.md:7/159/168` |
| PHASE 4.4 | **PASS** | `PHASE-4.4-DEVELOPMENT-LOG.md` |
| PHASE 4.5 | **PASS** | `PHASE-4.5-INTEGRATION-TEST-REPORT.md` |

### 4.2 PHASE 4.1-A——Java 问答业务骨架（PASS）

- **目标**：在不碰 Python 与数据库结构的前提下，建立 Java 侧"契约 → Client → 校验 → 编排 → HTTP 接口"的完整骨架。
- **核心实现**：S1 冻结契约（落盘 `PHASE-4.1-A-S1-API-CONTRACT-FREEZE.md`）；S2 三个 RAG DTO + `answerQuestion`；S3 `ChatRequestValidator` + `ChatValidationException` + 400 映射；S4 `ChatService` + `@Transactional insertPair` + 降级（`persisted/warning/saveError`）+ 历史查询；S5 `ChatController` 两端点；S6 收尾与文档。
- **测试证据**：Java 162 → **304**（+142：21/45/41/35）；Python 保持 **309**（本阶段未改 Python 代码）。
- **遗留**：真实 Python 联调未做（属 4.2）；S1 契约三项留白在 S4 前经用户确认后闭环。

### 4.3 PHASE 4.2——Python RAG 接口与真实联调（PASS，报告未落盘）

- **目标**：Python 侧新增 `POST /internal/rag/answer`，并把 Java ↔ Python ↔ BGE ↔ Ollama 真实链路首次跑通。
- **核心实现**（可由现存源码复核）：4.2-B 将 `SourceCitation` 扩展为**十字段**（全部取自同一个 `result.chunk`）并新增 `LlmGenerationError`；4.2-C `InternalAIService.answer_question` + `IndexNotReadyError` + 55s 超时；4.2-D `/internal/rag/answer` 路由 + Pydantic 请求/响应 + 错误映射（422/502/503）；4.2-E 真实联调（3 文档 / 4 Chunk / 3 次真实问答）。
- **测试证据**：Python 309 → **373**（+64）；Java **305 run / 304 pass / 1 skipped**（新增默认禁用的 `RealPythonIntegrationTest`）。
- **十字段来源的验证覆盖**：4.2-D 测试覆盖补齐已验证 `Chunk → RAGPipeline → SourceCitation → RAGSourceResponse → HTTP` 全链（PDF/DOCX/TXT 三种格式的十字段均非 None）；4.2-E 与 4.5 又在真实服务链路上复核了来源字段。
- **遗留**：报告全部未落盘（§6）。

### 4.4 PHASE 4.3——检索链路验证与参数贯通（CONDITIONAL PASS）

- **目标**：验证 `topK`/`candidateK` 真实贯通、两路候选池、RRF 融合与单点截断、索引删除/更新后的检索行为。
- **核心实现**：**仅补测试，生产代码零修改**（`test_rag_retrieval_params.py` 新增 + 两个测试文件追加）。
- **测试证据**：Python 373 → **382**（+9）；Java **305 / 304 / 1 skipped**；S2 观测到候选集合变化（`{A,D,B}` → `{X,A,D}`，X 的 RRF 分数 `2/64`）。
- **CONDITIONAL PASS 原因**：真实参数联调**当时未执行**——**Ollama 服务被用户手动关闭**，`11434` 不可用，且阶段授权禁止重启 Ollama；`RealPythonIntegrationTest` 仅完成代码增强与编译，运行断言未验证。该结论**不得改写为 PASS**。
- **补测情况**：真实语料下的参数效果已于 **PHASE 4.5 的 I-05/I-06 完成**（`topK=2→2 条`、`topK=5→5 条`；`candidateK` 4 查询中 2 次观测到集合变化）。

### 4.5 PHASE 4.4——上下文预算、Prompt 防护与生成参数（PASS）

- **目标**：给上下文加长度保护、给资料加注入防护、给生成加长度上限。
- **核心实现**：`backend/rag_pipeline.py` 单文件——四类字符权重估算、动态 Token 预算（`num_ctx 4096` / `num_predict 512` / 安全余量 384 / 膨胀 1.25 只乘一次）、按 RRF 顺序整条选择、首条超预算拒答、`sources/messages/retrieval` 同源、Prompt 第 5 条注入防护、`options.num_predict=512`；`min_retrieval_score` 保持 `None`。
- **测试证据**：Python 382 → **403**（+21）；Java **305 / 304 / 1 skipped**。
- **遗留**：未做真实生成联调（留 4.5）；`retrieval.hits` 语义差异需文档注记。

### 4.6 PHASE 4.5——完整集成与质量验证（PASS）

- **目标**：真实服务下的端到端验证 + 4.3/4.4 遗留事项闭合。
- **核心实现**：**生产代码与测试代码零修改**，全部工作落在 `.tmp/phase-4-5/`（专用库/上传目录/样本/驱动脚本/日志/证据）。
- **测试证据**：Python **403/403**（无新增）；Java **305 / 304 / 1 skipped**；真实集成 I-00～I-13、I-15、I-16 PASS，**I-14 NOT RUN**（按授权不停止 Ollama）。
- **关键结果**：5 文档 / 40 Chunk 两侧一致；三格式真实问答命中（PDF `pageNumber=2`）；`topK` 严格截断；预算把 `topK=10` 截为 8 条；超预算拒答零 LLM 调用；真实模型未执行注入指令；`num_ctx` 实测 4096；`est/real = 1.539`；Python 不可用 → 502 `INTERNAL_AI_UNAVAILABLE`；重启 Java 触发恢复（`index_rebuilt=true`，文档与 Chunk 数复原）。
- **遗留**：见 §8。

---

## 5. 自动化测试与真实集成测试汇总

### 5.1 分阶段统计（各阶段独立口径，**不做跨阶段相加**）

| 阶段 | Python 全量 | Java 回归 | 真实服务集成 | 说明 |
|---|---|---|---|---|
| 4.1-A | **309 / 309 OK** | **304 / 304** | 无 | Java 162→304（+142）；Python 代码未改动 |
| 4.2 | **373 / 373 OK** | **305 run / 304 pass / 1 skipped** | **已执行**：4.2-E 真实链路（3 文档 / 4 Chunk / 3 问答） | Python 309→373（+64）；Java 305 中的 1 项为默认禁用的真实联调类 |
| 4.3 | **382 / 382 OK** | **305 run / 304 pass / 1 skipped** | **NOT RUN**（真实参数联调当时未执行） | Python +9；生产代码零修改 |
| 4.4 | **403 / 403 OK** | **305 run / 304 pass / 1 skipped** | 无（离线 + 桩） | Python +21 |
| 4.5 | **403 / 403 OK** | **305 run / 304 pass / 1 skipped** | **已执行**：I-00～I-13、I-15、I-16 PASS；I-14 NOT RUN | **Python 未新增测试**，403 是对既有用例集的重复回归 |

### 5.2 口径说明（避免误读）

1. **不可相加**：309 / 373 / 382 / 403 是同一测试集的**不同时点快照**（4.1-A 与 4.5 都跑过 403 之外的全量），不存在"PHASE 4 共 X 个测试"的合法加总。
2. **Java 305 的含义**：305 = 既有 304 + 1 个默认禁用的真实联调类（4.2-E 引入）。默认回归恒为"304 通过 + 1 跳过"，并非新增 305 项。
3. **区分三类证据**：①自动化回归（Python/Java）；②真实服务集成（4.2-E、4.5 的 I 系列）；③未执行项（4.3 真实参数联调 NOT RUN、4.5 的 I-14 NOT RUN）。
4. **与前置核查描述的差异**：前置核查任务书曾写"4.1-A：Python 373/373"，正式文档为 **309/309**（373 在 4.2 结束时才达到）。本日志以正式文档为准。

---

## 6. PHASE 4.2 历史文档缺失与证据追溯

### 6.1 事实

- **PHASE 4.2-A～4.2-E 的原始实施报告均未落盘**：`docs/PHASE-4/` 中不存在任何 4.2 专属文档（已按文件名与内容双向核对）。
- 当前阶段结论为 **PASS**，但**缺少独立的落盘报告**作为直接出处。
- 本日志为**回顾性整理**，**不是**当时生成的原始实施报告；本轮也**未新增**独立的 PHASE 4.2 回顾报告（按授权禁止）。

### 6.2 可从现存文件独立复核的部分

| 可复核项 | 现存依据 |
|---|---|
| 4.2-B 的三个 RAG DTO 存在 | `java-backend/src/main/java/com/localrag/client/RagAnswerRequest.java`、`RagAnswerResponse.java`、`RagSource.java` |
| 4.2-C 的服务层问答装配存在 | `backend/internal_api/service.py`（`answer_question`、`IndexNotReadyError`、LLM 工厂注入（默认 OllamaChatClient）） |
| 4.2-D 的路由与 Schema 存在 | `backend/internal_api/app.py:361`（`@app.post("/internal/rag/answer")`）、`schemas.py`（`RAGAnswerRequest/Response/Source/Retrieval`） |
| 4.2-B 的十字段与异常分类存在 | `backend/rag_pipeline.py`（`SourceCitation` 十字段、`LlmGenerationError`、`SNIPPET_MAX_CHARS=120`） |
| 4.2-E 的真实联调证据（部分） | `.tmp/phase-4-2-e/`（15 文件 / 229,845 B）：`results/integration-final.json`、`C-empty-refusal.json`、`verify-camelcase.json`、`samples/`、`uploads/`、`logs/`、专用库 |
| 4.2-E 的联调测试类存在 | `java-backend/src/test/java/com/localrag/RealPythonIntegrationTest.java`（默认禁用） |
| 4.2-E 的关键测量值 | 被后续文档引用：冷启动约 64 s（`4.5-PRECHECK` §1.3）、`CONTEXT 4096`（4.2-E `ollama ps`，被 4.5 沿用）、`8080` 曾被第三方占用（`4.5-PRECHECK` §1.3） |
| 4.2 对 4.3 的继承关系 | `PHASE-4.3-DEVELOPMENT-LOG.md:13/96/110`（引用 4.2 真实联调与 4.2 交付哈希一致性） |

### 6.3 仅能追溯到会话历史的部分

- 4.2-A 前置核查报告的完整内容（架构核查、装配方案、决策清单）；
- 4.2-B/C/D/E 各阶段的**报告正文**（文件清单与理由、测试方法数、问题与修复过程）；
- Python 309 → 373 的**逐阶段增量拆分**（+15/+19/+29/+1）；
- 4.2-D 阶段"驱动脚本字段名写错导致 15 项误报"等过程性记录。

### 6.4 处理立场

不对缺失内容做补造；不把回顾性整理伪装成原始报告。若后续论文需要逐份引用 PHASE 4.2 报告，应**单独授权**后以"依据会话实施记录整理"的标注形式补录（本轮按授权不执行）。

---

## 7. PHASE 4 核心功能完成清单

| 能力 | 验证方式 | 证据 |
|---|---|---|
| Java 问答 API `POST /api/chat`（9 字段） | **真实运行** | 4.5 I-01/I-04（真实 Ollama 生成） |
| Java 历史接口（id 升序、sources 降级） | **真实运行** | 4.5 I-07（sources 与 POST 响应逐字段相等） |
| Python 内部 RAG API | **真实运行** | 4.2-E + 4.5 I-04 |
| PDF/DOCX/TXT 解析 + 十字段来源（PDF 真实页码） | **真实运行** | 4.5 I-04（`pageNumber=2`） |
| FAISS + BM25 + RRF（k=60） | **真实语料** | 4.3（合成）+ 4.5 I-05/I-06（真实） |
| `topK`/`candidateK` 贯通（`candidate_k ≥ top_k`） | **真实语料** | 4.5 I-05（2/5 条）+ I-06（候选集合变化） |
| 上下文 Token 预算 + 超预算拒答（零 LLM） | **真实运行** | 4.5 I-08/I-09 |
| Prompt 注入防护 | **真实模型** | 4.5 I-10 |
| Ollama 真实生成 | **真实运行** | 4.2-E、4.5 I-04（`qwen2.5:7b`） |
| 历史持久化（成对单事务）+ 降级 | **自动化 + 真实运行** | 4.1-A S4（真实 SQLite 回滚）+ 4.5 I-07 |
| Java/Python 故障处理（502/503/504/400） | **真实故障注入（部分）** | 4.5 I-15（Python 不可用 502）、I-08c（过长问题 422→502）；Ollama 故障仅桩级（I-14 NOT RUN） |
| Java 启动恢复（索引重建） | **真实重启** | 4.5 I-16（`index_rebuilt=true`，5 文档/40 Chunk 复原） |
| 文档管理 API（上传/列表/详情/删除） | **真实运行** | 4.5 I-02（5 次 201 + READY） |
| **前端界面** | — | **未实现（PHASE 5）** |

---

## 8. 遗留问题与局限

### 8.1 不影响 PHASE 4 通过的已知局限

| 编号 | 事项 | 说明 |
|---|---|---|
| L-1 | `candidateK` 扩大不保证每次改变最终 top-k 集合 | 4.5 中 4 查询仅 2 次变化；属真实检索语义，不是参数失效 |
| L-2 | Token 估算为启发式 | 单次样本 `est/real = 1.539`（3271/2126），仅证"未低估"，**不能泛化**到所有内容 |
| L-3 | `num_ctx=4096` 依赖 Ollama 默认值 | 4.5 实测确认 `CONTEXT 4096`，但未在请求中显式固定 |
| L-4 | payload 路径无独立长度校验 | `_payload_chunks()` / `ChunkPayload` 无 `max_length`；由上下文预算+超预算拒答兜底 |
| L-5 | 未做并发与压力测试 | 全部单请求串行 |
| L-6 | `min_retrieval_score` 仍为 `None` | 低分阈值拒答未启用、未校准 |
| L-7 | `retrieval.hits` 语义差异 | 预算截断时表示"入选来源数"，与 4.1-A 契约 §4.4 原文有差异；契约未改 |
| L-8 | Java 启动恢复依赖 Java 重启触发 | Python 单独重启后索引为空且不会自动恢复（4.5 I-16 已证实：Java 侧得 `502 + upstreamStatus=503`） |

### 8.2 PHASE 5 前端工作

- 前端工程**尚不存在**（仓库无 `package.json`/`vite.config`），需从零建立（Vue 3 + Vite + Element Plus）；
- 需处理：上传与处理状态、文档列表/详情/删除、问答与来源展示、历史消息、`persisted=false` 提示、502/503/504 错误、首次 Ollama 加载等待、索引未就绪状态；
- 建议在契约文档补一句"Java 对外来源字段为 camelCase"（现文档 §4.3 用 snake_case 描述 Python 侧）。

### 8.3 PHASE 6 便携部署工作

- Windows 便携目录、Java/Python 启动管理、双击入口、健康检查、完整业务回归、部署说明；
- 冷启动实测 64 s（4.2-E）/ 8.2 s（4.5，模型页缓存热），部署脚本需处理"先预热、后可用"的时序。

### 8.4 可延后优化（非必需）

- 依据实测偏差（1.54）反向校准 `CONTEXT_INFLATION`（当前 1.25 更保守）；
- 显式固定 `num_ctx`；payload 长度校验；历史分页；并发/压力测试。

### 8.5 需要单独授权的事项

| 编号 | 事项 |
|---|---|
| A-1 | 4.5 的 **I-14**（停止 Ollama 验证真实 502 路径）——按 D-5 排除，需受控窗口授权 |
| A-2 | `retrieval.hits` 语义注记写入契约文档（4.5 D-9 已确认本轮不改） |
| A-3 | PHASE 4.2 报告的补录（当前仅能追溯会话历史，见 §6） |

> 以上均**不构成 PHASE 4 未通过项**；除 PHASE 5 本职需求外，其余列为可选项，不设为必做任务。

---

## 9. PHASE 5 交接清单

### 9.1 已就绪的 Java 接口（源码核实）

| 用途 | 方法 | 路径 |
|---|---|---|
| 上传 | POST | `/api/documents`（multipart，201） |
| 文档列表 | GET | `/api/documents` |
| 文档详情 | GET | `/api/documents/{documentId}` |
| 删除文档 | DELETE | `/api/documents/{documentId}` |
| 问答 | POST | `/api/chat` |
| 历史消息 | GET | `/api/chat/conversations/{conversationId}/messages` |
| 健康检查 | GET | `/api/health` |
| 索引/就绪状态 | GET | `/api/index/status`（未就绪也可访问） |
| 内部 AI 健康 | GET | `/api/internal/health` |

### 9.2 前端需处理的交互与状态

1. **上传**：multipart 上传，处理中/成功（含 `chunkCount`、`indexSynced`）/失败（400/413/422）；
2. **文档管理**：列表（含 `status` 与 `errorMessage`）、详情、删除（幂等）；
3. **问答**：请求 `question` + 可选 `conversationId/topK/candidateK`；展示 `answer`、`sources`（file/type/page/snippet/score）、`refused`；
4. **历史**：按会话加载消息，`sources=[]` 时正常展示；
5. **`persisted=false`**：必须提示"回答已生成但未保存"，并展示 `warning`/`saveError`；
6. **错误**：400 校验、502 上游（含 `upstreamStatus=422` 表"问题过长"）、503 未就绪、504 超时，均需可读提示；
7. **首次 Ollama 加载**：首问可能显著变慢（冷启动数十秒），需 loading/超时提示；
8. **索引未就绪**：`/api/index/status` 显示 `ready=false` 时应阻断业务操作并提示恢复中。

技术方向保持 **Vue 3 + Vite + Element Plus**；本阶段**不修改后端接口**、不开始 PHASE 5。

---

## 10. PHASE 4 最终结论

1. **核心问答链路已完成**：上传 → 解析切片 → BGE 向量化 → FAISS/BM25/RRF → 上下文预算 → Ollama 生成 → 来源返回 → 历史持久化与回读；该链路已通过真实服务集成验证；自动化测试、真实服务验证和未执行项目分别见 §5、§7 及各阶段记录。
2. **真实服务集成验证已完成**（PHASE 4.2-E 与 4.5 两轮）：含三格式问答、参数效果、预算与拒答、注入防护、故障处理与启动恢复。
3. **自动化回归通过**：Java 304/304（4.1-A）→ 305 run / 304 pass / 1 skipped（4.2 起恒定）；Python 309 → 373 → 382 → 403（4.4）并在 4.5 复跑 403/403。
4. **已知局限均已记录**（§8），共 8 项，其中 7 项属于不影响通过的技术边界，1 项属于测试覆盖边界，另有 3 项需单独授权处理。
5. **文档留存缺口已明确披露**：PHASE 4.2 无落盘报告（§6），未隐藏、未夸大文档完整性；PHASE 4.3 的 CONDITIONAL PASS 未被改写。
6. **可以进入下一主阶段**：后端接口、契约、错误码、测试基线均已就绪，PHASE 5 可直接开始前端开发。

---

## 11. 相关文档和证据索引

### 11.1 PHASE 4 落盘文档（共 20 份，`docs/PHASE-4/`）

| 类别 | 文件 |
|---|---|
| 4.1-A 契约 | `PHASE-4.1-A-S1-API-CONTRACT-FREEZE.md` |
| 4.1-A 小阶段日志 | `PHASE-4.1-A-S1`～`S6-DEVELOPMENT-LOG.md`（6 份） |
| 4.1-A 实施报告 | `PHASE-4.1-A-S4-CHAT-SERVICE-IMPLEMENTATION-REPORT.md` |
| 4.1-A 总体日志 | `PHASE-4.1-A-DEVELOPMENT-LOG.md` |
| 4.3 日志 | `PHASE-4.3-DEVELOPMENT-LOG.md` |
| 4.4 方案（含历史版本） | `PHASE-4.4-PRECHECK-AND-IMPLEMENTATION-PLAN.md` + `-v1/v2/v3/v4-ORIGINAL.md`（5 份） |
| 4.4 日志 | `PHASE-4.4-DEVELOPMENT-LOG.md` |
| 4.5 方案/报告/日志 | `PHASE-4.5-PRECHECK-AND-IMPLEMENTATION-PLAN.md`、`PHASE-4.5-INTEGRATION-TEST-REPORT.md`、`PHASE-4.5-DEVELOPMENT-LOG.md` |
| 本日志 | `PHASE-4.6-DEVELOPMENT-LOG.md` |

### 11.2 未落盘文档（如实标记，不列虚构路径）

| 缺失文档 | 现状 |
|---|---|
| `PHASE-4.2-A-PRECHECK`（架构核查与方案） | 仅会话记录 |
| `PHASE-4.2-B/C/D/E-IMPLEMENTATION-REPORT`（4 份） | 仅会话记录 |
| `PHASE-4.1-A-S1/S2/S3/S5-IMPLEMENTATION-REPORT` | 仅会话记录（内容已并入对应小阶段日志） |
| `PHASE-4.3-IMPLEMENTATION-REPORT`、`PHASE-4.4-IMPLEMENTATION-REPORT` | 仅会话记录（内容已并入对应开发日志） |

### 11.3 关键证据目录（`.tmp/`，只读引用，未清理）

| 目录 | 内容 |
|---|---|
| `.tmp/phase-4-2-e/`（15 文件 / 229,845 B） | 4.2-E 真实联调：`results/integration-final.json`、`C-empty-refusal.json`、`verify-camelcase.json`、样本、上传文件、日志、专用库 |
| `.tmp/phase-4-5/`（22 文件 / 627,295 B） | 4.5 集成验证：5 份样本、驱动脚本、5 份日志、`results/integration-core-part2.json`、`integration-part3.json`、专用库（5 文档/40 Chunk/44 消息/22 会话） |
| `.tmp/phase-4-3/` | 4.3 期间的 Python 全量与 Java 回归日志 |

### 11.4 上游阶段文档

- `docs/PHASE-2/`（解析/切片/Embedding/FAISS/BM25/RRF/Pipeline 原始实现说明）
- `docs/PHASE-3/`（Java↔Python 协作、启动恢复、就绪门闸；PHASE 3 主结论 CONDITIONAL PASS）
- `docs/PROJECT-ROADMAP-PHASE-1-7.md`（阶段体系与 PHASE 5 规划）
