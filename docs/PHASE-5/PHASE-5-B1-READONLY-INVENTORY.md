# PHASE 5-B-1 只读现状核查清单（READONLY INVENTORY）

- 项目：`D:\GraduationProject\LocalRAG`
- 核查性质：**只读**（未修改任何产品源码/测试/配置/依赖/数据库）
- 核查时间：2026-12-11
- 本轮授权：仅只读核查 + 计划编制，**不构成 5-B-1 实施授权**
- 证据基线：`.tmp/phase-5-b1-precheck/baseline-fingerprint.txt`

## 0. 证据标记约定

| 标记 | 含义 |
|---|---|
| 【现存文件复核】 | 本轮直接读取当前磁盘文件所得，可复现 |
| 【历史文档引用】 | 来自已归档的阶段报告，本轮未重新执行 |
| 【推测】 | 推理结论，无直接证据，不作为验收依据 |
| 【未验证】 | 本环境无法证明（如权限受限），不得当作已通过 |

---

## 1. 结论摘要

**一句话结论：PHASE 5-B 的后端能力已完整存在并通过既有测试，前端「文档管理」页面完成度为 0%（纯占位）；5-B-1 的工作量几乎全部集中在前端，且不需要修改任何 Java / Python 代码。**

| 层 | 文档管理能力 | 完成度 | 依据 |
|---|---|---|---|
| Java 后端 | 列表 / 详情 / 上传 / 删除 四个接口均已实现 | **100%**（代码层面） | `DocumentController` 四个映射齐备 |
| Python 内部服务 | process / index / delete / rebuild 齐备 | **100%** | `app.py` 七条路由 |
| 前端 API 封装 | 仅封装了 3 个系统/状态接口，**没有任何文档接口封装** | **0%** | `frontend/src/api/` 只有 `http.js`、`system.js` |
| 前端页面 | `DocumentsView.vue` 是 72 行占位页（含 `el-empty` 提示"将在 PHASE 5-B 实现"） | **0%** | 见 §2.1 |
| 前端上传/删除交互 | 完全不存在 | **0%** | 全仓检索无 `FormData`、无 `/api/documents` 调用 |

**因此 5-B-1 的实质是「把已有的后端能力接到前端页面上」**，而不是补齐后端功能。

---

## 2. 前端现状（`frontend/src/`，10 个源文件）

### 2.1 文件清单与职责【现存文件复核】

| 文件 | 字节 | 职责 | 与 5-B-1 的关系 |
|---|---|---|---|
| `main.js` | 576 | 挂载 Vue + Router + Element Plus 整包 + zh-cn locale | 无需改（`ElMessage`/`ElMessageBox` 已随整包可用） |
| `App.vue` | 5,598 | 外壳：顶栏 / 导航 / 状态灯 / StatusBanner / router-view / 页脚 | 可选改（页脚文案，见 §6-M11） |
| `router/index.js` | 1,213 | hash 路由：`/` → `/documents`，`/chat`，兜底重定向 | 无需改 |
| `api/http.js` | 7,747 | 最小 fetch 封装：超时 / 中断 / 五类失败区分 / 错误体保留 | **需复用**；超时默认值需覆盖（§6-M1） |
| `api/system.js` | 3,340 | 3 个只读系统接口 + snake_case 归一化 | 无需改 |
| `composables/useReadiness.js` | 5,309 | 就绪状态机 + 轮询（3s/5s/30s） | 只复用（提供"是否允许上传"的依据） |
| `components/common/StatusBanner.vue` | 3,040 | 未就绪/离线横幅 | 无需改 |
| `views/DocumentsView.vue` | 2,071 | **占位页**：标题 + `el-empty` + `el-descriptions` 回显就绪状态 | **本轮主要改造对象** |
| `views/ChatView.vue` | 1,894 | 占位页（5-C） | 不动 |
| `styles/index.css` | 1,050 | reset + 底色 + 3 个工具类（`.text-ellipsis` / `.text-muted` / `.mt-8` / `.mt-16`） | 无需改 |

### 2.2 `DocumentsView.vue` 现状（72 行，完整读取）

- `DocumentsView.vue:1-11` `script setup`：只 `useReadiness()` 拿 state，**没有任何接口调用**。
- `DocumentsView.vue:20` 有硬编码标签：`<el-tag type="info" effect="plain">PHASE 5-B 实现</el-tag>`。
- `DocumentsView.vue:23` `<el-empty description="文档管理界面将在 PHASE 5-B 实现" />`。
- `DocumentsView.vue:25-36` 用 `el-descriptions` 回显 `state.status` / `ready` / `reason` / `lastCheckedAt` / `index.documentCount` / `index.chunkCount`。

**判定：无列表、无上传、无删除、无搜索、无分页、无状态标签、无空/错/载入三态。占位页不算"已实现"，也不得在 5-B-1 验收时混算。**

### 2.3 API 封装现状

`frontend/src/api/` 只有两个文件，**均与文档管理无关**：

```
sysendpoints:
  GET /api/health           → getHealth()          超时 8000
  GET /api/index/status     → getIndexStatus()     超时 8000
  GET /api/internal/health  → getInternalHealth()  超时 8000
```

`http.js` 关键能力（5-B-1 可直接依赖，无需重写）：

| 位置 | 能力 | 说明 |
|---|---|---|
| `http.js:22` | `DEFAULT_TIMEOUT = 15000` | **上传必须显式覆盖**（见 §6-M1） |
| `http.js:25-31` | `ERROR_KIND` 五类 | `network` / `timeout` / `aborted` / `http` / `parse` |
| `http.js:34-72` | `ApiError` | 携带 `kind/status/code/upstreamStatus/data/path/cause` |
| `http.js:147-152` | `form: FormData` 分支 | **不设置 `Content-Type`**，交给浏览器补 boundary → 上传可直接用 |
| `http.js:204-222` | 非 2xx 解析 | 提取后端 `error` 码、`upstreamStatus`、`message` |
| `http.js:224` | 204 → `null` | 删除接口若返回 204 需注意（当前删除返回 200 JSON） |
| `http.js:238-243` | `http.get/post/del` | **没有 `put`，也不需要** |

**`http.js` 没有的能力（必须在计划中正面处理）**：
1. **无上传进度事件**（`fetch` 无 `onprogress`）→ 只能做"不确定进度 + 已耗时"提示，或改用 `XMLHttpRequest`。
2. **不自动重试**（有意设计，`http.js:13-15`）→ 重试必须由页面显式提供按钮。

### 2.4 上传组件现状

**不存在**。全仓无 `el-upload`、无 `accept`、无文件大小前端校验。当前文件类型与大小限制**只存在于后端**：

| 限制 | 值 | 位置 |
|---|---|---|
| 允许扩展名 | `pdf` / `docx` / `txt`（小写化后比较） | `DocumentService.java:54`、`:88-92` |
| 单文件大小 | 52,428,800 B（50 MB） | `application.properties:9`、`DocumentService.java:93-97` |
| Spring multipart 上限 | file 50 MB / request 55 MB | `application.properties:11-12` |
| Python 单文件上限 | 50 MB（`LOCALRAG_INTERNAL_MAX_UPLOAD_BYTES` 可覆盖） | `app.py:60`、`:64-73` |
| 单文档 Chunk 上限 | 2000 | `application.properties:10`、`app.py:61`、`processing.py:25` |

### 2.5 文档状态展示 / 列表刷新 / 删除交互现状

**三者均不存在**。页面唯一"状态"是 `useReadiness` 提供的**服务级**状态（`READY`/`NOT_READY`/`OFFLINE`/`DEGRADED`），与**文档级**状态（`PENDING`/`READY`/`FAILED`/`DELETING`/`ACTIVE`）无关，二者不可互相替代。

### 2.6 代理配置与端口关系【现存文件复核】

`frontend/vite.config.js:26-32`：

```js
proxy: { '/api': { target: 'http://127.0.0.1:8080', changeOrigin: false, ws: false } }
```

- dev server：`127.0.0.1:5173`，`strictPort: true`；`build.outDir = dist`。
- 浏览器只访问同源 `/api/*`，**不直连 8001**（Python 端口仅 Java 调用）。
- **代理未配置 `timeout`**（Node `http-proxy` 无默认超时）→ 上传大文件时前端能否等到 60 s 以上，取决于 Java 侧超时与浏览器侧 `fetch` 超时，而不是代理。
- ⚠️ 5-B-0 run2 曾临时把 target 改为 18080 做隔离验证，**已回滚**，当前 SHA = 基线 `4C7B6E06…B9F0E8`【现存文件复核】。

### 2.7 硬编码 / 模拟数据 / 未完成逻辑

| 类型 | 位置 | 内容 | 处置建议 |
|---|---|---|---|
| 硬编码文案 | `DocumentsView.vue:20` | `PHASE 5-B 实现` 标签 | 5-B-1 实施时删除 |
| 占位空态 | `DocumentsView.vue:23` | `el-empty` "将在 PHASE 5-B 实现" | 5-B-1 实施时删除 |
| 硬编码端口文案 | `App.vue:85-86` | 页脚 "经 Vite 代理转发到 Java 8080" | 观察项，非本轮重点（§6-M11） |
| 硬编码端口文案 | `useReadiness.js:124`、`:130`、`:135` | 错误原因里写死 `127.0.0.1:8080` | 同上 |
| 模拟数据 | — | **全仓无 mock 数据、无假接口** | 无需处置 |
| 未完成逻辑 | 全页面 | 上传/列表/删除/状态刷新全部未实现 | 5-B-1 主体工作 |

**明确结论：当前前端没有任何"看起来能用其实造假"的部分——它是诚实的占位页。**

---

## 3. Java 后端现状

### 3.1 路由与实现位置【现存文件复核】

| 方法 | 路径 | 位置 | 返回 |
|---|---|---|---|
| `POST` | `/api/documents` | `DocumentController.java:35-39` | **201** + `UploadResult` |
| `GET` | `/api/documents` | `DocumentController.java:41-44` | 200 + `DocumentSummary[]`（**裸数组**） |
| `GET` | `/api/documents/{documentId}` | `DocumentController.java:46-49` | 200 + `DocumentDetail` |
| `DELETE` | `/api/documents/{documentId}` | `DocumentController.java:51-54` | 200 + `DeleteResult` |

> 注意：`@RequestMapping("/api/documents")` + `@PostMapping`（无子路径）→ 上传路径就是 `/api/documents` 本身，**不是** `/api/documents/upload`。

### 3.2 响应结构（逐字段，来自 record 定义）

`DocumentService.java:349-359` **`UploadResult`**（201）：
```
documentId    String   文档主键（32 位无横线 UUID）
fileName      String   原始文件名（已 sanitize，仅取 basename）
fileType      String   小写扩展名 pdf|docx|txt
fileSize      long     字节
status        String   固定 "READY"（成功路径）
chunkCount    int      Chunk 数量
indexSynced   boolean  索引是否同步成功
indexWarning  String   可空；索引同步失败时的提示文案
```

`DocumentService.java:361-372` **`DocumentSummary`**（列表元素）：
```
id, fileName, fileType, fileSize, status, chunkCount, createdAt, updatedAt, errorMessage
```
⚠️ **无 `indexSynced` / `indexWarning`** → 列表页看不到索引同步降级（§6-M2）。

`DocumentService.java:374-387` **`DocumentDetail`**（详情）：
```
id, fileName, fileType, fileSize, status, chunkCount,
createdAt, updatedAt, errorMessage, indexSynced (Boolean), indexWarning (String)
```
⚠️ `indexWarning` 实际承载的是 `IndexSyncState.Entry.error()`（**错误文本**），字段名与语义不符（§6-M3）。

`DocumentService.java:389-391` **`DeleteResult`**：
```
deleted       boolean  固定 true
fileDeleted   boolean  本地文件是否删除成功
message       String   "删除成功" | "文档记录已删除，但本地文件清理失败，请人工检查"
```

### 3.3 状态模型（`model/DocumentStatus.java:12-16`）

```
PENDING  已接收、处理中
READY    业务数据已入库
ACTIVE   PHASE 3-C-2 遗留取值，保留兼容
FAILED   处理失败（error_message 有值）
DELETING 删除中
```

**关键语义（决定前端如何展示）**：
- 上传接口是**同步**的：`DocumentService.java:83-150` 在同一个 HTTP 请求内完成"存盘 → INSERT PENDING → 调 Python → 写 Chunk 并置 READY → 同步索引"。**浏览器只有在全部完成后才收到 201**。
- 因此 `PENDING` 在正常前端流程里**几乎不可见**；它只在两种场景出现：① 另一个标签页在处理中查询；② 进程崩溃留下残留行（由 `StartupRecoveryService` 在下次启动收敛）。
- 前端仍必须**能显示** `PENDING`，否则崩溃残留行会显示成空白/未定义。

### 3.4 错误码与 HTTP 状态映射

`DocumentExceptionHandler.java`：

| HTTP | `error` | 触发点 | 行号 |
|---|---|---|---|
| 404 | `NOT_FOUND` | 详情/删除时文档不存在 | `:29-32` |
| 400 | `VALIDATION_ERROR` | 文件空、扩展名不支持、文件名非法 | `:34-37` |
| 413 | `PAYLOAD_TOO_LARGE` | 超过 `max-file-size-bytes` | `:39-42`、`:44-47`（multipart 超限） |
| 409 | `CONFLICT` | 删除 PENDING 文档（"文档正在处理中，请稍后再试"） | `:49-52` |
| **422** | `PROCESSING_FAILED` | Python 未解析出内容 / Chunk 超限 / 校验失败 | `:54-57` |
| 500 | `FILE_STORAGE_ERROR` | 存盘失败（消息被统一改写，不含本机路径） | `:59-63` |
| 500 | `DATABASE_ERROR` | `DataAccessException` | `:65-69` |
| 503 | `SERVICE_NOT_READY` | 业务门闸拦截（启动恢复未完成/失败） | `:77-80` |
| 400 | `VALIDATION_ERROR` | 问答参数不合法（5-C 用） | `:88-91` |

`InternalAiExceptionHandler.java`：

| HTTP | `error` | 附加字段 | 行号 |
|---|---|---|---|
| 502 | `INTERNAL_AI_UNAVAILABLE` | — | `:24-27` |
| 504 | `INTERNAL_AI_CONNECT_TIMEOUT` | — | `:29-32` |
| 504 | `INTERNAL_AI_READ_TIMEOUT` | — | `:34-37` |
| 502 | `INTERNAL_AI_HTTP_ERROR` | **`upstreamStatus`**（如 422/500/503） | `:39-46` |
| 502 | `INTERNAL_AI_INVALID_RESPONSE` | — | `:48-51` |

⚠️ **易错点：`PROCESSING_FAILED` 是 422 而不是 500。** 前端不能把 422 当成"前端自身请求格式错误"。

### 3.5 业务就绪门闸（决定"上传按钮何时可用"）

`BusinessReadinessConfig.java:34-38`：拦截 `/api/**`，放行 `/api/health`、`/api/internal/health`、`/api/index/status`。

→ **`/api/documents` 全系列（含 GET 列表）在 `ready=false` 期间一律 503 `SERVICE_NOT_READY`。**
→ 前端必须把 503 解释为"服务恢复中/恢复失败"，而不是"请求写错了"。

### 3.6 文件落盘与数据库状态变更

**上传流程（`DocumentService.java:83-150`）**：

1. `:84-86` 空文件 → 400
2. `:87-92` basename + 扩展名白名单 → 400
3. `:93-97` 大小上限 → 413
4. `:98-103` `file.getBytes()` **整文件读入内存**
5. `:105` 生成 `documentId = UUID 去横线`
6. `:106` `DocumentStorage.save()` → `data/uploads/<documentId>/<fileName>`（`DocumentStorage.java:47-69`，`CREATE_NEW`）
7. `:107-117` INSERT `documents` 行，状态 `PENDING`；**若 INSERT 失败则回删文件**（不留孤儿）
8. `:119-125` 调 Python `processDocument`；失败 → `markFailed` → 抛 `InternalAiException` → 502/504
9. `:127` `validateAndBuildChunks` 逐条校验（`chunk_id` 必须等于 `<docId>:%05d`、`chunk_index` 必须连续、`embedding_base64` 必须解出 2048 B、数值必须有限）→ 任一失败 → `markFailed` + 422 `PROCESSING_FAILED`
10. `:128-133` 事务内 `insertAll(chunks)` + 置 `READY`；失败 → `markFailed` + 抛
11. `:135-147` 调 Python `indexDocument`；**失败不回滚**，只 `IndexSyncState.recordFailure`，返回 `indexSynced=false` + `indexWarning`
12. `:148-149` 返回 201 `UploadResult`

**删除流程（`DocumentService.java:261-291`）**：

1. 不存在 → 404
2. `PENDING` → 409 CONFLICT
3. 置 `DELETING`
4. 调 Python 删索引；**404 视为已删（容忍）**，其他非 2xx → 抛 → 502，**此时文档停在 `DELETING`，记录与文件都保留**
5. 删 DB 行（chunks 靠外键 `ON DELETE CASCADE`）
6. 删文件；失败只改 `message`，仍返回 200 且 `deleted=true`

**异常恢复**：`StartupRecoveryService` 启动时把 `DELETING` 收敛、把 `PENDING` 收敛，并从 SQLite 全量重建 Python 索引（5-B-0 已实测 `recovery_phase=COMPLETED`）。

### 3.7 Java ↔ Python 调用关系

| Java 方法 | Python 路径 | 行号 |
|---|---|---|
| `health()` | `GET /internal/health` | `InternalAiClient.java:33` |
| `indexStatus()` | `GET /internal/index/status` | `:34`、`:116` |
| `processDocument()` | `POST /internal/documents/process` | `:35`、`:65` |
| `indexDocument()` | `POST /internal/index/documents` | `:36`、`:82` |
| `deleteIndexDocument()` | `DELETE /internal/index/documents/{document_id}` | `:97` |
| `rebuildIndex()` | `POST /internal/index/rebuild` | `:37`、`:137` |
| `answerQuestion()` | `POST /internal/rag/answer` | `:38`、`:169`（5-C） |

超时配置：`connect-timeout=2s`、`read-timeout=60s`（`application.properties:6-7`）。

### 3.8 既有测试覆盖（本轮未执行，仅清点）

与文档管理直接相关的测试文件（共 7 个）：

| 文件 | 覆盖点 |
|---|---|
| `DocumentUploadIntegrationTest.java` | txt/pdf/docx 成功、扩展名拒绝、空文件、Python 报错置 FAILED、非法 Embedding、空 Chunk、坏 chunkId、**索引同步失败仍 READY + indexSynced=false** |
| `DocumentQueryDeleteIntegrationTest.java` | 列表不泄露敏感信息、详情 + 404、删除只删目标、**Python 删除失败保留 DELETING 与文件** |
| `DocumentServiceFailureTest.java` | 服务层失败分支 |
| `DocumentUploadLimitTest.java` | 大小/Chunk 上限 |
| `DocumentUploadPythonDownTest.java` | Python 不可用 |
| `IndexStatusApiTest.java` / `IndexStatusServiceTest.java` | 状态接口 |
| `RealPythonIntegrationTest.java` | 真实 Python（`LOCALRAG_REAL_PYTHON=true` 才跑，默认跳过） |

**结论：后端文档管理的行为已被测试固化，5-B-1 不需要、也不应该改后端来"迁就"前端。**

---

## 4. Python 内部服务（只读）

### 4.1 路由（`app.py`）

| 方法 | 路径 | 行号 | 说明 |
|---|---|---|---|
| GET | `/internal/health` | `:209` | 服务/索引/模型/Ollama |
| GET | `/internal/index/status` | `:214` | 文档数、Chunk 数、索引构建、模型加载 |
| POST | `/internal/documents/process` | `:219` | 解析 + 切片 + Embedding，返回 Base64 向量 |
| POST | `/internal/index/documents` | `:316` | 单文档 upsert（幂等） |
| DELETE | `/internal/index/documents/{document_id}` | `:332` | 单文档删除（幂等） |
| POST | `/internal/index/rebuild` | `:342` | 全量重建（空集合→空索引） |
| POST | `/internal/rag/answer` | `:361` | 问答（5-C） |

### 4.2 process 接口契约（`app.py:219-314`）

请求：`multipart/form-data`
- `file`：必填 `UploadFile`（实际由 Java 把已存盘文件再上传一次）
- `document_id`：必填 form 字段
- `chunk_size`：可选，默认 256
- `overlap`：可选，默认 48

响应 200：
```json
{ "document_id": "...", "page_count": 3, "warnings": [], "chunks": [ { ...10 字段 + embedding_base64 } ] }
```
每个 chunk（`app.py:291-305`）：`chunk_id / document_id / chunk_index / text / source_file / source_type / page_number / start_offset / end_offset / metadata / embedding_base64`（Base64 of 512×float32 = 2048 B → 约 2732 字符）。

各分支状态码（`app.py`）：空 `document_id` → 422；不支持的扩展名 → 400；解析类错误 → 422；解析 500；`ValueError`（含 `ChunkLimitExceeded`）→ 422；Chunk 超 2000 → 413（**该路径已不可达，仅安全网**，见关键记忆）；空 chunks → 200 但 `chunks: []`；Embedding 未就绪 → 503。

### 4.3 处理流程

`processing.py:40-61` `process_document`：按扩展名分派 `parse_pdf` / `parse_docx` / `parse_txt` → `split_document(chunk_size=256, overlap=48, max_chunks=2000)`。**解析与切片逻辑本轮不涉及，5-B-1 不改动。**

### 4.4 索引构建与失败语义（`service.py`）

- `upsert_document`（`:239-291`）：**两阶段**——先构造候选 corpus + 新 FAISS/BM25/Hybrid，全部成功后 `_swap_index_version` 原子替换；任一步失败保留旧索引。**不重算 Embedding**（复用 Java 传来的 Base64）。会重建**全量** FAISS+BM25（不是真正意义上的增量，但对调用方透明）。
- `remove_document`（`:293-309`）：同上，幂等，不存在时也返回成功结构。
- `rebuild`（`:311-...`）：全量，空集合可建空索引。
- `index_status()`（`:368`）：`faiss_ready = chunk_count > 0`（5-B-0 已核实：空库时 `faiss_ready=false` 属**预期**）。

⚠️ **Python 无持久化**：索引只存在内存，服务重启即丢失，必须由 Java 启动恢复重建。**这意味着 5-B-1 的隔离测试不能让正式的 Python 索引被临时数据污染**——但由于 Python 索引本就是"从 SQLite 重建的可重建数据"，隔离的关键在 **SQLite 与 uploads 目录**，不在 Python（见 §5）。

### 4.5 超时与重试

- **Python 侧无重试**，异常直接映射为 HTTP 状态码。
- Java 侧 `read-timeout=60s`：**单次 process 若超过 60 s，Java 抛 `InternalAiReadTimeoutException` → 504**，而 Python 仍在跑（结果被丢弃），文档被标 `FAILED`。
- 【历史文档引用】Ollama 冷启动约 64 s，与 5-C 相关；本轮 process 不涉及 Ollama。

---

## 5. 数据职责边界（决定隔离测试怎么做）

| 数据 | 位置 | 谁写 | 5-B-1 是否会被污染 |
|---|---|---|---|
| 文档元数据 + Chunk + 向量 | SQLite `data/localrag.db` | Java | **会**（上传/删除直接写行）→ **必须隔离** |
| 原始文件 | `data/uploads/<docId>/<file>` | Java（`DocumentStorage` 构造时即 `createDirectories`） | **会** → **必须隔离** |
| 检索索引 | Python 进程内存 | Python | 不落盘；但若 Java 连的是**正式** Python，会覆盖其内存索引 |
| Python 临时文件 | `LOCALRAG_INTERNAL_TMP_DIR` 或 `%TEMP%`（`app.py:82`） | Python | 会写临时目录，用完 `rmtree` |

**当前正式数据基线**【现存文件复核】：
- `data/` 只含 1 个文件：`localrag.db`（40,960 B，`2026-12-07 12:17:54`）
- `data_fingerprint_sha256 = b350498793fb8a3e9d814c60f5d82db4331c63100a0083185510063493d69b5b`
- `data_localrag_db_sha256 = 07CFC2B2172631244C6E05B0CF6C3062B77ACC54E9374E05C6A141C3B0B7BAF4`
- `data/uploads` **不存在**（因为正式服务尚未以默认配置启动过；`DocumentStorage` 构造时会创建它）

---

## 6. 已知问题清单（5-B-1 必须正面处理）

| 编号 | 问题 | 证据 | 严重度 | 处置方 |
|---|---|---|---|---|
| **M1** | **前端默认超时 15 s 短于上传所需时间**：`http.js:22` `DEFAULT_TIMEOUT=15000`，而 Java 调 Python 的读超时是 60 s。真实文档（尤其 PDF/DOCX 需解析 + BGE 推理）很容易超过 15 s → 前端先判 `timeout`，但后端仍在跑并最终写入 READY | `http.js:22` vs `application.properties:7` | **高** | 前端：上传显式传 `timeout: 0`（或 ≥ 180000） |
| **M2** | 列表接口无 `indexSynced`，索引同步降级在列表不可见 | `DocumentService.java:361-372` vs `:374-387` | 中 | 前端：需要时调详情接口；或在列表只显示"已降级"提示走 `/api/index/status` |
| **M3** | `DocumentDetail.indexWarning` 实际是**错误文本**（`sync.error()`），字段名与语义不符 | `DocumentService.java:255-257` | 低 | 前端按"错误详情"展示，不按"警告"展示；不改后端 |
| **M4** | 状态含遗留值 `ACTIVE` | `DocumentStatus.java:14` | 低 | 前端映射表必须兜底 `ACTIVE` |
| **M5** | 删除 `PENDING` 文档返回 409 | `DocumentService.java:264-266` | 中 | 前端：409 提示"文档正在处理中"，禁用删除按钮 |
| **M6** | `ready=false` 时 `GET /api/documents` 也 503（不只是写操作） | `BusinessReadinessConfig.java:34-38` | 中 | 前端：503 显示"服务恢复中"，不要显示成"加载失败" |
| **M7** | `PROCESSING_FAILED` 用 **422** | `DocumentExceptionHandler.java:54-57` | 中 | 前端错误文案必须按 `error` 码而非状态码分派 |
| **M8** | 列表无分页、无搜索、无排序参数 | `DocumentController.java:41-44` | 低 | 5-B-1 阶段前端本地筛选即可，不声称"支持分页" |
| **M9** | `list()` 对每个文档额外查一次 `COUNT(*)`（N+1），连接池 `maximumPoolSize=1` | `DocumentService.java:224-239`、`DocumentRepository.java:63-68` | 低 | 文档量小可接受；在报告里如实记录，不改后端 |
| **M10** | 同名文件可重复上传（每次新 `documentId`，各自独立目录），无去重 | `DocumentService.java:105-106`、`DocumentStorage.java:56-63` | 低 | 产品行为，前端不承诺去重；如需提示在 UI 说明 |
| **M11** | 页脚/错误文案写死 `Java 8080` | `App.vue:86`、`useReadiness.js:124/130/135` | 低（观察项） | 5-B-1 不改（避免超范围）；若用户批准可一并修正 |
| **M12** | 上传无进度事件（fetch 限制） | `http.js:132-236` | 中 | 前端用"不确定进度条 + 已耗时"并**明确说明无百分比**；不伪造进度 |
| **M13** | 删除索引失败后文档停在 `DELETING`，需重试或重启恢复 | `DocumentService.java:273-278` | 中 | 前端：`DELETING` 状态显示"删除未完成，可重试"，允许再次删除（重试路径可达） |
| **M14** | Java 把整个文件读入内存（`file.getBytes()`），50 MB 上限 | `DocumentService.java:98-103` | 低 | 记录即可，不改 |

---

## 7. 关键源码位置索引（供实施时定位）

```
frontend/src/views/DocumentsView.vue:1-72        占位页（整体重写）
frontend/src/api/http.js:132-243                 request / http.get|post|del（复用）
frontend/src/api/system.js:16-35                 系统接口（复用）
frontend/src/composables/useReadiness.js:24-36    状态常量与轮询间隔（复用）
frontend/src/App.vue:77-80                        router-view 挂载点
frontend/vite.config.js:26-32                     代理（不改）

java-backend/.../controller/DocumentController.java:35-54       四端点
java-backend/.../controller/DocumentExceptionHandler.java:29-91  文档错误码
java-backend/.../controller/InternalAiExceptionHandler.java:24-51 内部 AI 错误码
java-backend/.../service/DocumentService.java:83-150             上传主流程
java-backend/.../service/DocumentService.java:152-220            Chunk 校验
java-backend/.../service/DocumentService.java:224-291            列表/详情/删除
java-backend/.../model/DocumentStatus.java:12-16                 状态取值
java-backend/src/main/resources/application.properties:1-13      端口/超时/上限
java-backend/.../config/BusinessReadinessConfig.java:34-38        就绪门闸

backend/internal_api/app.py:219-314               process
backend/internal_api/app.py:316-340               index upsert / delete
backend/internal_api/service.py:239-309           upsert / remove
```

---

## 8. 本轮核查的操作边界与自检

**已执行（全部只读）**：
- 读取 `frontend/src/` 全部 10 个源文件 + `index.html` + `package.json` + `vite.config.js`
- 读取 Java 侧 `DocumentController` / `DocumentExceptionHandler` / `InternalAiExceptionHandler` / `DocumentService` / `DocumentStatus` / `DocumentRepository` / `DocumentStorage` / `DocumentStorageProperties` / `BusinessReadinessConfig` / `BusinessReadinessInterceptor` / `IndexStatusController` / `application.properties`
- 读取 Python 侧 `app.py`（键段）/ `schemas.py` / `processing.py` / `service.py`（索引段）
- 目录清点 `data/`、`frontend/`、`.tmp/`、`docs/PHASE-5/`
- 采集基线指纹并写入 `.tmp/phase-5-b1-precheck/baseline-fingerprint.txt`

**未执行（严格遵守授权）**：
- 未启动/停止任何服务
- 未调用任何真实上传 / 删除 / 问答接口
- 未修改任何产品源码、测试、配置、依赖、数据库
- 未修改 Vite 配置（`SHA` 仍是基线 `4C7B6E06…`）
- 未触碰 `.tmp/phase-5-b`（run1）与 `.tmp/phase-5-b-run2`（run2）的任何文件
- 未重建 JAR（`jar_sha256 = A028A308…` 仅记录，未变）

**本轮已知限制**：
- 无法读取进程命令行/父子关系（环境限制），因此"某端口上的进程是不是本项目"只能靠双身份四元组 + 响应内容判定（沿用 5-B-0 方法）。
- 未运行任何测试（只读授权），测试数量与通过率沿用历史记录【历史文档引用】。
