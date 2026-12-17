# PHASE 3 开发日志：后端基础设施与可靠性

- 项目：`D:\GraduationProject\LocalRAG`
- 项目名称：《基于检索增强生成（RAG）的本地知识库智能问答系统设计与实现》
- 文档整理日期：2026-12-08
- 文档性质：PHASE 3 主阶段开发日志（总报告，索引 5 份小阶段报告）
- **PHASE 3 整体结论：CONDITIONAL PASS**

---

## 1. PHASE 3 基本信息

| 项 | 内容 |
|---|---|
| 主阶段 | PHASE 3：后端基础设施与可靠性 |
| 目标 | 让 Java 后端、Python 内部 AI 服务、SQLite 与索引系统正确协作，并具备可靠的启动恢复能力 |
| 实施时间 | 2026-12-06 ～ 2026-12-08（会话实施） |
| 涉及历史编号 | PHASE 3-A、PHASE 3-B（前置）、PHASE 3-C-4-5-A / B / C / D / D-2-G |
| 生产代码改动范围 | 仅 Java 后端（新增通信通道、启动恢复器、门闸、状态接口）；Python 生产代码零修改；数据库 Schema 零修改 |
| 整体验收 | **CONDITIONAL PASS**（详见 §15） |

**阶段沿革说明**：PHASE 3 最初编号跨度较大（含后端可靠性、问答、前端、部署等不同性质的工作）。经项目阶段体系调整后，PHASE 3 收敛为"后端基础设施与可靠性"，RAG 问答、前端、便携部署分别由 PHASE 4 / 5 / 6 承担；历史编号保持原样，不做重新编号。

---

## 2. 阶段目标与背景

### 2.1 背景

- PHASE 2 已完成文档解析、切片、BGE Embedding、FAISS + BM25 双路检索、RRF 融合与本地 Ollama 问答（Python 侧），并通过真实运行验证。
- 但 Python 侧的索引能力当时只在 Python 进程内存中；Java 主后端已具备文档上传/列表/删除与 SQLite 持久化，**尚未与索引建立"可恢复"的关系**：
  - Python 进程重启 → 索引清空，无任何机制重建；
  - 上传时索引同步失败只记录在进程内存，重启即丢失；
  - SQLite 中可能残留 `PENDING`（上传中断）/ `DELETING`（删除中断）文档，无人收敛；
  - 浏览器请求在"索引未就绪"时可能拿到空检索结果，形成"看似正常的错误"。

### 2.2 阶段目标

1. 建立 Java → Python 的**全量索引重建通信通道**（A）。
2. 实现**启动恢复器**：DELETING 续删、PENDING 收敛、READY 全量重建（B）。
3. 实现**业务就绪门闸**：恢复期间拦截业务请求，恢复失败不对外开放（B）。
4. 实现**状态可见性**：只读接口暴露就绪状态、恢复阶段与索引统计（C）。
5. 以**真实独立进程**验证恢复能力（D），并尝试补充**正常关闭**验证（D-2-G）。

**贯穿原则**：SQLite 是业务事实来源；FAISS / BM25 是可重建的运行时数据；Java 是唯一业务库写入方；Python 不写业务库；浏览器只访问 Java。

---

## 3. PHASE 3 整体架构

```
浏览器（PHASE 5 才实现）
   │  HTTP（/api/**）
   ▼
Java Spring Boot 主后端 :8080（测试/演练用 18080）
   ├─ Controller：DocumentController / HealthController / InternalAiController / IndexStatusController
   ├─ 业务层：DocumentService（上传、查询、删除）
   ├─ 恢复层：StartupRecoveryService + ReadinessState + 门闸拦截器（B）
   ├─ 组装层：IndexRebuildAssembler（A）
   ├─ 数据层：DocumentRepository / ChunkRepository（JdbcTemplate + SQLite）
   └─ 通信层：InternalAiClient（health / process / index / delete / rebuild / indexStatus）
   │  本机 HTTP
   ▼
Python FastAPI 内部 AI 服务 127.0.0.1:8001（不对外暴露）
   ├─ /internal/documents/process（解析 + 切片 + Embedding）
   ├─ /internal/index/documents（单文档 upsert / 删除）
   ├─ /internal/index/rebuild（全量重建，候选构建成功才整体替换）
   ├─ /internal/index/status（索引状态）
   └─ /internal/health
   │
   ├─ 内存索引：FAISS(IndexFlatIP) + BM25Okapi + Hybrid(RRF) + BGE-small-zh-v1.5
   └─ Ollama 本地模型（PHASE 4 问答链路使用）

SQLite（data/localrag.db 或隔离测试库）
   documents / chunks（含 2048 字节 embedding BLOB）/ chat_messages
```

**关键边界**：
- SQLite 唯一写入方是 Java；Python 从不写业务库。
- FAISS / BM25 不落盘，由 Java 在启动恢复时依据 SQLite 的 READY 文档重建。

---

## 4. 阶段实施路线与历史编号映射

| 顺序 | 历史编号 | 主题 | 小阶段报告 |
|---|---|---|---|
| 1 | PHASE 3-C-4-5-A | Java → Python 全量索引重建通信 | [A 报告](./PHASE-3-C-4-5-A-INDEX-REBUILD-COMMUNICATION.md) |
| 2 | PHASE 3-C-4-5-B | 启动恢复器与业务就绪门闸 | [B 报告](./PHASE-3-C-4-5-B-STARTUP-RECOVERY-AND-READINESS.md) |
| 3 | PHASE 3-C-4-5-C | 失败隔离与状态可见性 | [C 报告](./PHASE-3-C-4-5-C-FAILURE-ISOLATION-AND-STATUS.md) |
| 4 | PHASE 3-C-4-5-D | 真实进程重启与启动恢复验证 | [D 报告](./PHASE-3-C-4-5-D-REAL-PROCESS-RECOVERY.md) |
| 5 | PHASE 3-C-4-5-D-2-G | 正常 JVM 关闭与重新启动补测 | [D-2-G 报告](./PHASE-3-C-4-5-D-2-G-NORMAL-SHUTDOWN-VERIFICATION.md) |

前置阶段历史文档（本阶段未修改）：
- [PHASE 3-A 环境核验与架构路线](./PHASE-3-A-ENVIRONMENT-AND-ARCHITECTURE.md)
- [PHASE 3-B Python 内部 AI 服务骨架](./PHASE-3-B-DEVELOPMENT-LOG.md)

> 说明：新编号体系（PHASE 3.1～3.5）仅用于项目路线图导航；**本日志与各小阶段报告均使用历史编号**，两者映射见 [`docs/PROJECT-ROADMAP-PHASE-1-7.md`](../PROJECT-ROADMAP-PHASE-1-7.md)。

---

## 5. 五个小阶段成果概览

### 5.1 A：索引重建通信（PASS）

- 新增重建 DTO（`RebuildChunk` / `RebuildDocument` / `RebuildIndexRequest` / `RebuildIndexResponse`）、`IndexRebuildAssembler`、`InternalAiClient.rebuildIndex()`、Repository 批量查询。
- embedding BLOB（2048 B，512 维 float32 小端）→ Base64 无损转换，字节级断言保护。
- 新增 31 项测试；并用生产 DTO 生成真实请求体，对真实 Python 服务验证（有数据 200 / 空集合 200）。

### 5.2 B：启动恢复与业务就绪门闸（PASS）

- `StartupRecoveryService`（`ApplicationRunner`）+ `ReadinessState` + `BusinessReadinessInterceptor/Config` + `ServiceNotReadyException`（503）。
- 五阶段恢复：关闭就绪 → DELETING 续删（复用 `DocumentService.delete`）→ PENDING 收敛 → READY 全量重建（含计数校验）→ 更新就绪状态。
- 新增 33 项测试；单条 DELETING 失败隔离；恢复失败保持未就绪；一次启动只重建一次。

### 5.3 C：失败隔离与状态可见性（PASS）

- 新增 `GET /api/index/status`（`IndexStatusController` / `IndexStatusService` / `IndexStatusSnapshot`），暴露 READY / DEGRADED / NOT_READY、恢复阶段、最近一次恢复明细、Python 索引统计。
- Python 不可用时：接口仍 200、`index_available=false`、统计为 `null`、**不改** Java 就绪状态。
- 门闸放行清单追加 `/api/index/status`；完整 Spring Boot 上下文验证门闸生效。
- 新增 32 项测试。

### 5.4 D：真实进程重启与恢复验证（CONDITIONAL PASS）

- 隔离环境 + 真实 Java JVM（4 个不同 PID）+ 真实 Python 进程（3 次启动），D-1 / D-2 / D-3（成功路径）/ D-4 / D-5 场景 **56/56 断言通过**（第 2 批次）。
- 真实库 `data/localrag.db` 校验和前后一致；隔离库前后一致。
- 条件：DELETING 失败 → DEGRADED 真实进程分支未测试（NOT TESTED，仅 Mock 覆盖）。

### 5.5 D-2-G：正常关闭补测（BLOCKED）

- 复用隔离环境，第一个 JVM 启动恢复通过（12 项断言）。
- 6 类关闭通道探测：`jcmd` attach 被拒、`CTRL_BREAK` 仅线程转储、控制台注入失败、`taskkill`（含/不含 `/F`）均 `Access denied`、仅 `TerminateProcess` 可用（无 shutdown hook）。
- **未以强制终止替代正常关闭**；未产出第二个 JVM 启动证据；结论 BLOCKED。

---

## 6. 核心技术设计与数据流

### 6.1 上传链路（PHASE 3 之前已存在，本阶段未改语义）

```
POST /api/documents（multipart）
 → DocumentStorage.save（落盘）
 → documents.insert（PENDING）
 → Python /internal/documents/process（解析 + 切片 + Embedding）
 → documents.saveChunksAndMarkReady（事务：写 chunks + 置 READY）
 → Python /internal/index/documents（索引 upsert）
   ├─ 成功：IndexSyncState.recordSuccess
   └─ 失败：IndexSyncState.recordFailure（不回滚业务数据，标记降级）
```

### 6.2 启动恢复数据流（B 阶段核心）

```
Java 启动
 → StartupRecoveryService.run（ApplicationRunner，一次）
 → readiness.markNotReady（门闸关闭）
 → ② DELETING：DocumentService.delete（索引 → DB → 文件）
 → ③ PENDING：updateStatus(FAILED, 原因)
 → ④ READY：IndexRebuildAssembler.buildReadyRequest
              → InternalAiClient.rebuildIndex（一次全量）
              → 校验 document_count / chunk_count / index 状态
 → ⑤ 判定：全部成功 → READY；仅 DELETING 失败 → DEGRADED；索引/PENDING 失败 → NOT_READY
```

### 6.3 状态查询数据流（C 阶段）

```
GET /api/index/status（门闸放行）
 → IndexStatusService.snapshot
    ├─ ReadinessState（业务三态、原因、更新时间）
    ├─ StartupRecoveryService.currentPhase()/lastReport()（阶段 + 恢复明细）
    └─ InternalAiClient.indexStatus() → Python /internal/index/status
        └─ 失败：index_available=false + index_error，统计为 null
```

---

## 7. Java / Python 职责边界

| 能力 | Java | Python |
|---|---|---|
| 文档上传接收、文件存储 | ✔ | — |
| 文档解析 / 切片 / Embedding | — | ✔ |
| SQLite 业务数据读写 | ✔（唯一写入方） | ✘（不访问业务库） |
| FAISS / BM25 / RRF 检索与索引 | 调用方 | ✔ |
| 索引重建编排（读 READY + 组装 + 触发） | ✔ | 执行重建 |
| 启动恢复（DELETING / PENDING / READY） | ✔ | 提供重建与删除接口 |
| 业务就绪门闸、状态接口 | ✔ | 提供索引状态 |
| 暴露给浏览器 | ✔（唯一入口） | ✘（仅本机内部接口） |

---

## 8. 启动恢复与业务就绪机制

- **状态模型**：`ReadinessState{ready, degraded, reason, updatedAt}`；对外 `READY / DEGRADED / NOT_READY`。
- **门闸**：MVC 拦截器拦 `/api/**`，放行 `/api/health`、`/api/internal/health`、`/api/index/status`；未就绪统一 `503 SERVICE_NOT_READY`。
- **恢复策略**（固定五阶段，不可跳步）：见 §6.2。
- **幂等**：`run()` 由 `AtomicBoolean` 守卫，一次启动只执行一次；DELETING 续删与 PENDING 收敛均为条件更新，可重复执行。
- **失败语义**：索引重建失败 / PENDING 收敛失败 → 未就绪；仅 DELETING 失败 → 降级（索引已排除这些文档，正确性不受影响）；不自动重试、无后台线程，下次启动重试。

---

## 9. 索引状态可观测机制

`GET /api/index/status` 字段分区：

| 分区 | 字段 | 来源 |
|---|---|---|
| 业务状态 | `status / ready / degraded / reason / updated_at` | `ReadinessState` |
| 恢复过程 | `recovery_phase` | `StartupRecoveryService.currentPhase()` |
| 恢复结果 | `last_recovery_success / last_recovery_at / last_recovery{...}` | 最近一次 `RecoveryReport` |
| Python 索引 | `index_available / index_error / document_count / chunk_count / faiss_ready / bm25_ready / index_built / embedding_loaded` | Python `/internal/index/status` |

要点：接口恒返回 200（查询成功 ≠ 系统就绪）；Python 不可用时统计为 `null` 而非 0；业务状态只由 Java 决定。

---

## 10. 真实进程恢复验证

| 场景 | 关键动作 | 结论 |
|---|---|---|
| D-1 | 全新 Python（空索引）+ 预置 DELETING 索引 → 启动 JVM#1（PID 18124） | READY；`ready_documents=1, ready_chunks=3`；DELETING 续删 1；PENDING 收敛 1 |
| D-2 | `taskkill /F /T` 终止 JVM#1 → 重启 Python → 启动 JVM#2（PID 10740） | READY；索引重建 1 文档 / 3 Chunk，无重复；DB 未被重建修改 |
| D-3 | DELETING 文档（DB 行 + 2 Chunk + 文件 + 预置索引） | 索引条目清除、DB 行与 Chunk 删除、文件删除、详情 404（**成功路径通过**） |
| D-4 | PENDING 文档 | 收敛为 FAILED（写明原因），未进入索引 |
| D-5 | 停止 Python → 启动 JVM#3（PID 13204） | NOT_READY、`index_available=false`、统计 `null`、业务 503；Python 恢复后 JVM#4（PID 3992）→ READY |

**未取得的分支**：DELETING 失败 → DEGRADED（真实进程）**NOT TESTED**，仅 Mock 覆盖。
**未取得的能力**：正常（优雅）关闭（D-2-G BLOCKED）。

---

## 11. 测试结果总览

| 项目 | 结果 | 说明 |
|---|---:|---|
| A 阶段 | 31 项 | PASS（12 客户端 + 19 组装） |
| B 阶段 | 33 项 | PASS（16 集成 + 10 Mockito + 7 门闸） |
| C 阶段 | 32 项 | PASS（12 API + 11 Service + 8 客户端 + 1 Python 不可用） |
| Java 总测试 | **162/162** | 历史基线；阶段收尾只读读取 22 份 Surefire 文本报告，用例合计 162，0 失败/错误（最新报告 2026-12-08 13:26:45） |
| Python 测试 | **309 项** | 历史会话记录（PHASE 3-C-4-4-PYFIX）；**本轮未重新核验**（未找到留存的测试输出文件） |
| D 阶段真实进程验证 | **56/56** | 第 2 批次完整验证（`reports-2/02-restart-scenarios.json`） |
| D-2-G 正常关闭补测 | **12 通过 / 1 失败** | 结论 BLOCKED；`result.json` 记录 13 条断言；主脚本共 29 处 `check(...)` 调用（失败即停止，故只落盘 13 条） |

**统计口径说明**：
- 162 是 PHASE 3 的 **Java 总测试基线**（66 基线 + A 31 + B 33 + C 32），**不是** C 阶段单独数量。
- 各阶段测试数量**不可简单相加**当作"独立测试总数"：阶段测试与全量回归存在重叠（每次 `mvn test` 都会运行全部用例）。
- Python 309 与 D 阶段 56 分别来自不同验证体系（Python 单元/集成测试、真实进程演练），同样不可与 Java 用例相加。

---

## 12. 遗留问题与技术局限

| 编号 | 遗留问题 | 分类 | 影响 |
|---|---|---|---|
| L1 | D-2-G 正常关闭验证 **BLOCKED**：沙箱无法送达优雅关闭请求，仅 `TerminateProcess` 可用 | 验证缺口 | 无法证明"正常关闭 → 重启 → 恢复"路径；已明确不以强制终止替代 |
| L2 | DELETING 删除失败 → DEGRADED **NOT TESTED**（真实进程），仅 Mock 覆盖 | 验证缺口 | 该降级分支的真实行为未在真实进程确认 |
| L3 | Python 索引驻留内存，进程重启后必须全量重建 | 设计局限 | 恢复耗时随 Chunk 数增长；无索引落盘 |
| L4 | Python 服务端口固定 `127.0.0.1:8001` | 配置局限 | 端口冲突时需用户侧处理；演练须独占该端口 |
| L5 | 最近一次恢复记录仅内存、无历史、无鉴权/限流 | 状态接口局限 | 重启后丢失；暴露到局域网需额外保护 |
| L6 | 删除后空目录残留（`DocumentStorage.delete` 只删文件） | 低风险遗留 | 磁盘残留空目录 |
| L7 | 恢复为同步执行、无进度上报；未做并发压测 | 工程局限 | 大库启动到可用的间隔变长 |
| L8 | PHASE 3 未整理正式开发日志（本文件即补齐） | 过程遗留 | 已在本任务补足 |

---

## 13. 个人项目级工程取舍

1. **不引入索引落盘 / 版本文件**：内存索引 + 启动全量重建，避免"陈旧索引文件"这类更难排查的问题；代价是重启必须重建。
2. **不引入消息队列 / 后台任务 / 定时重试**：失败记录后由下次启动重试，保持系统简单、可解释。
3. **门闸集中在 MVC 拦截器**：一处实现覆盖全部业务入口，避免在 Controller 里散落状态判断。
4. **状态接口恒返回 200 + 明确字段**：把"查询是否成功"与"系统是否就绪"分离，避免用 HTTP 码混淆语义。
5. **不做手动重建 / 手动重试接口**：恢复只发生在启动时，减少可被误用的危险入口。
6. **不做企业级审计式验证**：优先保证可运行、可验证、可解释；对低成本收益的理论性审计明确克制。
7. **不为测试修改生产代码**：D-2-G 未通过时，选择如实标记 BLOCKED，而不是新增 Actuator `shutdown` 端点去"造"一个正常关闭能力。

---

## 14. 对 PHASE 4 的技术依赖

PHASE 4（RAG 核心问答系统）在本阶段成果之上开展，依赖关系如下：

| PHASE 4 需要的能力 | 由 PHASE 3 提供的支撑 |
|---|---|
| 问答前判断"索引是否可用" | `GET /api/index/status`（C）+ 门闸 503 语义（B） |
| 检索请求链路可用 | Python 索引已在启动时按 SQLite READY 文档重建（A + B） |
| 异常处理：Python 不可用 / 模型不可用 | 状态接口的 `index_available` / `index_error` 语义（C）；`InternalAiException` 分层（A 沿用） |
| 联调时的进程管理 | D 阶段已证明"强制终止 + 下次启动恢复"可用；**不得声称做过优雅停机验证** |
| 数据一致性 | SQLite 为唯一事实来源、索引可重建（B/D 验证） |

**D-2-G BLOCKED 不阻塞 PHASE 4**（已在项目路线图中确认）。

---

## 15. 最终验收结论

| 阶段 | 历史编号 | 结论 |
|---|---|---|
| 索引重建通信 | PHASE 3-C-4-5-A | **PASS** |
| 启动恢复与门闸 | PHASE 3-C-4-5-B | **PASS** |
| 失败隔离与状态可见性 | PHASE 3-C-4-5-C | **PASS** |
| 真实进程重启验证 | PHASE 3-C-4-5-D | **CONDITIONAL PASS** |
| 正常关闭补测 | PHASE 3-C-4-5-D-2-G | **BLOCKED** |
| **PHASE 3 整体** | — | **CONDITIONAL PASS** |

**结论说明**：
- PHASE 3 的主要后端基础设施与恢复机制**已经具备进入 PHASE 4 的条件**：索引通信、启动恢复、门闸、状态可见性、真实进程重启恢复均有测试与证据支撑。
- 但**不能升级为 PASS**：存在两项已记录的验证缺口（L1 正常关闭 BLOCKED、L2 DELETING 失败降级未真实验证），以及若干技术局限（L3～L7）。
- 上述缺口不阻塞 PHASE 4，但必须在论文与答辩材料中如实呈现为"已验证 / 有限验证 / 未验证"三类状态，不得混同。

---

## 16. 相关文档和证据索引

### 16.1 文档

| 文档 | 路径 |
|---|---|
| 本报告 | `docs/PHASE-3/PHASE-3-DEVELOPMENT-LOG.md` |
| A 阶段 | `docs/PHASE-3/PHASE-3-C-4-5-A-INDEX-REBUILD-COMMUNICATION.md` |
| B 阶段 | `docs/PHASE-3/PHASE-3-C-4-5-B-STARTUP-RECOVERY-AND-READINESS.md` |
| C 阶段 | `docs/PHASE-3/PHASE-3-C-4-5-C-FAILURE-ISOLATION-AND-STATUS.md` |
| D 阶段 | `docs/PHASE-3/PHASE-3-C-4-5-D-REAL-PROCESS-RECOVERY.md` |
| D-2-G 阶段 | `docs/PHASE-3/PHASE-3-C-4-5-D-2-G-NORMAL-SHUTDOWN-VERIFICATION.md` |
| 前置：环境与架构 | `docs/PHASE-3/PHASE-3-A-ENVIRONMENT-AND-ARCHITECTURE.md` |
| 前置：Python 服务骨架 | `docs/PHASE-3/PHASE-3-B-DEVELOPMENT-LOG.md` |
| 项目整体路线图 | `docs/PROJECT-ROADMAP-PHASE-1-7.md` |

### 16.2 运行证据（`.tmp/`，只读引用，未清理）

| 证据 | 路径 |
|---|---|
| A 阶段探针与真实请求体 | `.tmp/phase-3-c-4-5-a/`（5 个文件：`rebuild-request.json`、`ProbeRebuildJson.java/.class`、`cp.txt`、`python.log`） |
| D 阶段隔离环境与断言 | `.tmp/phase-3-c-4-5-d/reports-2/02-restart-scenarios.json`（35,653 B，56 项）、`01-db-baseline.json` |
| D 阶段进程日志 | `.tmp/phase-3-c-4-5-d/logs-2/java-1..4.log`、`python-1..3.log` |
| D 阶段隔离数据 | `.tmp/phase-3-c-4-5-d/db-2/`、`documents-2/`、`python-tmp-2/`、`scripts/` |
| D-2-G 证据 | `.tmp/phase-3-c-4-5-d/normal-shutdown/`（41 个文件，含 `blocked-analysis.json`、`result.json`、`probe/`、`attempt-1-blocked/`） |
| Java 测试报告 | `java-backend/target/surefire-reports/`（22 份，合计 162 项，0 失败） |
| Python 侧历史优化证据 | `.tmp/phase-3-c-4-4-pyfix/`（chunking 性能修复的基准与不变量证据） |

> 说明：所有被引用的 `.tmp/` 路径在本次文档整理时均已只读确认存在；本阶段文档整理**未重跑测试、未启动服务、未修改任何证据**。对无法重新核验的历史数字（如 Python 309 项），已在 §11 明确标注其来源与核验状态。
