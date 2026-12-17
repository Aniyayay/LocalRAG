# PHASE 5-B-1 实施计划（实施前文档，未获批准不得执行）

- 项目：`D:\GraduationProject\LocalRAG`
- 依据：`PHASE-5-B1-READONLY-INVENTORY.md`（同目录）+ v5.1 / v5.1-B Rev.2 + PHASE 5-B-0 run2 验收报告
- 状态：**待批准**。本文档不代表任何代码已修改。
- 工作根（实施时）：`.tmp/phase-5-b1-run/`（新建，与 run1/run2 并列，互不影响）

---

## 一、阶段目标与边界

**目标**：把 Java 已有的文档管理能力接到前端页面上，实现"真实联调"，而不是"接口能返回 200"。

**范围内**：
1. 文档列表真实加载（`GET /api/documents`）
2. 文档上传（`POST /api/documents`，multipart）
3. 文档状态展示与刷新（`PENDING/READY/FAILED/DELETING/ACTIVE`）
4. 文档删除与前后端状态同步（`DELETE /api/documents/{id}`）
5. 页面加载 / 空 / 异常三态与操作反馈
6. 前端 ↔ Java 真实联调验证

**明确不做**：
- 不改 Java / Python 任何代码（后端能力已完整，见清单 §3、§4）
- 不做问答页（5-C）
- 不做分页 / 全文检索 / 文档预览 / 批量操作 / 拖拽排序
- 不做便携部署（PHASE 6）
- 不引入任何新依赖（前端不装 axios / 不做 vite 插件 / 不加 vitest，见 §7 说明）

---

## 二、必须回答的 12 个问题

### 问题 1：当前文档管理页面已经完成了什么，尚缺什么？

**已完成**：仅"路由 + 版面卡 + 服务级状态回显"。
- `DocumentsView.vue` 72 行：标题、说明文字、`el-empty` 占位、6 项 `el-descriptions`（服务状态/就绪/原因/最近检测/索引文档数/索引片段数）。
- `router/index.js:15-20` 已注册 `/documents`，`App.vue:56-66` 已有导航。

**尚缺（= 5-B-1 全部工作量）**：
| # | 缺失项 |
|---|---|
| 1 | `frontend/src/api/documents.js`（文档接口封装，**完全不存在**） |
| 2 | 文档列表表格（列：文件名/类型/大小/状态/Chunk 数/创建时间/操作） |
| 3 | 上传组件（选文件、类型与大小前端预校验、上传中反馈） |
| 4 | 文档状态标签（5 种状态的展示与颜色） |
| 5 | 删除确认与执行、删除后列表同步 |
| 6 | 加载 / 空 / 错误三态 |
| 7 | 刷新按钮与刷新后的数据一致性 |
| 8 | 错误码 → 用户可读文案的映射（14 种错误码） |
| 9 | 表格数据格式化（字节 → KB/MB、ISO 时间 → 本地时间） |
| 10 | 删除占位标签与占位空态（`DocumentsView.vue:20`、`:23`） |

### 问题 2：前端每项操作对应哪个 Java 接口？

| 前端操作 | 方法 + 路径 | 是否受就绪门闸 | 成功状态码 |
|---|---|---|---|
| 进入页面 / 点「刷新」 | `GET /api/documents` | **是**（未就绪 → 503） | 200 |
| 上传文件 | `POST /api/documents`（`multipart/form-data`，字段名 **`file`**） | **是** | **201** |
| 查看单条详情（可选，用于索引同步状态） | `GET /api/documents/{documentId}` | **是** | 200 |
| 删除文档 | `DELETE /api/documents/{documentId}` | **是** | 200 |
| 页面顶部就绪状态 | `GET /api/index/status`（已有 `useReadiness`） | 否（已放行） | 200 |

> **上传路径必须是 `/api/documents`**，不是 `/api/documents/upload`（`DocumentController.java:26,35`）。

### 问题 3：接口的真实请求和响应结构是什么？

**① `GET /api/documents` → 200 裸数组**

```json
[
  {
    "id": "6f1a…（32 位）",
    "fileName": "sample.txt",
    "fileType": "txt",
    "fileSize": 1024,
    "status": "READY",
    "chunkCount": 2,
    "createdAt": "2026-12-11T10:00:00.123Z",
    "updatedAt": "2026-12-11T10:00:05.456Z",
    "errorMessage": null
  }
]
```
排序：`ORDER BY created_at DESC, id`（`DocumentRepository.java:63-68`）→ **最新在前**。

**② `POST /api/documents`（201）**

请求：`multipart/form-data`，唯一必填字段 `file`。
```json
{
  "documentId": "6f1a…",
  "fileName": "sample.txt",
  "fileType": "txt",
  "fileSize": 1024,
  "status": "READY",
  "chunkCount": 2,
  "indexSynced": true,
  "indexWarning": null
}
```

**③ `GET /api/documents/{id}`（200）**

```json
{
  "id": "…", "fileName": "…", "fileType": "txt", "fileSize": 1024,
  "status": "READY", "chunkCount": 2,
  "createdAt": "…", "updatedAt": "…", "errorMessage": null,
  "indexSynced": true,
  "indexWarning": null
}
```
⚠️ `indexWarning` 承载的是**错误文本**（清单 §6-M3）。前端按"索引同步异常详情"展示。

**④ `DELETE /api/documents/{id}`（200）**

```json
{ "deleted": true, "fileDeleted": true, "message": "删除成功" }
```
`fileDeleted=false` 时 `message` 为"文档记录已删除，但本地文件清理失败，请人工检查"——**此时 HTTP 仍 200，前端必须按 `message`/`fileDeleted` 提示，不能一律弹"删除成功"**。

**⑤ 错误响应统一形如**

```json
{ "error": "PROCESSING_FAILED", "message": "文档未解析出任何内容，请检查文件" }
{ "error": "INTERNAL_AI_HTTP_ERROR", "upstreamStatus": 422, "message": "…" }
```

**前端不得依赖 `message` 的措辞做分支判断**（后端文案可能变化），必须用 `error` 码 + HTTP 状态码。

### 问题 4：上传文件如何从浏览器到 Java，再到 Python？

```
[浏览器]
  <input type=file> 选中文件
  FormData().append('file', file)
  fetch('/api/documents', { method:'POST', body: formData })
      ↓（同源 /api，Vite dev 代理；生产由静态托管转发）
[Vite dev server 127.0.0.1:5173]
  proxy '/api' → http://127.0.0.1:8080
      ↓
[Java Spring Boot 8080]
  MultipartFile file = @RequestParam("file")          DocumentController.java:35-39
  DocumentService.upload(file)                        DocumentService.java:83-150
    1) 空文件检查 → 400
    2) basename + 扩展名白名单 pdf/docx/txt → 400
    3) size ≤ 52,428,800 → 否则 413
    4) file.getBytes()（整文件入内存）
    5) documentId = UUID(去横线)
    6) DocumentStorage.save() → <storage-path>/<documentId>/<fileName>   (CREATE_NEW)
    7) INSERT documents(... status='PENDING')
    8) POST http://127.0.0.1:8001/internal/documents/process
         multipart: file=<已存盘文件>, document_id=<documentId>,
                    chunk_size=256, overlap=48                     InternalAiClient.java:65
      ↓
[Python FastAPI 8001]
  app.py:219-314
    - 空 document_id → 422；扩展名 → 400
    - _save_upload_to_temp()（LOCALRAG_INTERNAL_TMP_DIR 或 %TEMP%）  app.py:76-111
    - process_document() → parse_pdf/docx/txt + split_document(256/48/2000)
    - embedder.embed_chunks() → (n,512) float32，CLS + L2 归一化
    - 返回 {document_id, page_count, warnings, chunks[10 字段 + embedding_base64]}
    - finally: rmtree(工作目录)
      ↓
[Java 继续]
    9)  validateAndBuildChunks()：chunk_id 必须 == "<docId>:%05d"、index 连续、
        base64 → 2048 B、512 维有限值                        DocumentService.java:152-220
        失败 → markFailed + 422 PROCESSING_FAILED
    10) @Transactional saveChunksAndMarkReady()：insertAll(chunks) + status='READY'
    11) POST http://127.0.0.1:8001/internal/index/documents
          {document_id, chunks:[...]}                        InternalAiClient.java:82
      ↓
[Python 8001]
  service.py:239-291 upsert_document
    - 两阶段：候选 corpus → 新 FAISS(IndexFlatIP) + BM25(k1=1.5,b=0.75) + Hybrid(RRF k=60)
    - 全部成功后 _swap_index_version() 原子替换；失败保留旧索引
      ↓
[Java 返回]
    12) 索引同步失败 → 不回滚，indexSynced=false + indexWarning，仍返回 201
    13) 成功 → 201 UploadResult
      ↓
[浏览器] 收到 201 → 刷新列表 → 新文档出现在首位（created_at DESC）
```

**关键事实**：
- 全链路**同步**，浏览器在 Python 处理 + 索引构建全部完成后才收到响应。
- 文件被"上传两次"（浏览器→Java，Java→Python），Java 侧有一份磁盘副本。
- 峰值内存：`byte[50MB]` + chunk JSON（含 base64 向量，2000 chunk ≈ 5.5 MB）。
- **`chunk_size` / `overlap` 前端不可调**（Java 未暴露，用 Python 默认 256/48），5-B-1 不引入该能力。

### 问题 5：文档处理状态如何从数据库反映到页面？

| 数据库 `documents.status` | 语义 | 页面展示 | 可从哪触发 |
|---|---|---|---|
| `PENDING` | 已接收未处理完 | 灰色「处理中」+ 删除按钮禁用 | 极少见：并发查询 / 崩溃残留 |
| `READY` | 已入库可用 | 绿色「就绪」+ Chunk 数 | 上传成功 |
| `FAILED` | 处理失败 | 红色「失败」+ `errorMessage` 悬浮/tooltip | Python 报错、校验失败、超时 |
| `DELETING` | 删除未完成 | 橙色「删除中/未完成」+ 允许重试删除 | 删除时 Python 非 404 报错 |
| `ACTIVE` | 遗留值 | 按 `READY` 同义展示（兜底） | 旧数据 |
| 未知值 | — | 原样显示状态字符串（不猜测） | 兜底 |

**映射链路**：`documents.status` → `DocumentService.list()` 原样透传（`DocumentService.java:227-236`）→ JSON `status` 字符串 → 前端映射表。

**刷新机制（必须明确，不许暗示自动）**：
- 页面提供 **显式「刷新」按钮**；
- 上传成功、删除成功后 **自动重新拉取一次列表**；
- **不实现后台定时轮询**（会与服务级 `useReadiness` 的 3/5/30 s 轮询叠加，且文档状态在同步模型下不会自行变化）；
- 页面展示「最后刷新时间」，避免用户误以为数据实时。

### 问题 6：删除操作如何保证前后端状态一致？

删除是**最需要谨慎**的操作，因为后端存在"部分成功"状态。计划的处理：

```
用户点「删除」
  → 确认对话框（显示文件名，二次确认）
  → DELETE /api/documents/{id}（timeout 30000）
      ├─ 200 + fileDeleted=true  → 提示"删除成功" → 刷新列表 → 该行消失
      ├─ 200 + fileDeleted=false → 提示 warning："记录已删除，本地文件清理失败"（原样转述 message）→ 刷新列表
      ├─ 404  → 提示"文档已不存在" → 刷新列表（幂等收敛）
      ├─ 409  → 提示"文档正在处理中，请稍后再试" → 刷新列表（状态应为 PENDING）
      ├─ 502/504（INTERNAL_AI_*）→ 提示"索引删除失败，文档保留为'删除中'，可稍后重试"
      │        → 刷新列表（该行应显示 DELETING）→ 行内保留「重试删除」按钮
      └─ 503  → 提示"服务恢复中，暂不可删除" → 不刷新，禁用操作
```

**一致性保证手段（可验证，不是口头承诺）**：
1. **不做乐观更新**：删除成功/失败后一律以服务端返回的列表为准，前端不先行移除行。这消除了"界面已删、库里还在"的假象。
2. **幂等重试**：`DELETING` 行允许再次删除；后端路径可达（`DocumentService.java:264` 只拦 `PENDING`，`DELETING` 会重新走一遍并在 Python 返回 404 时容忍）。
3. **验收时用 DB 直查**证明"页面消失 ⟺ SQLite 行消失 ⟺ 磁盘文件消失 ⟺ Python 索引 chunk 数减少"，四者同证（见验收标准 AC-D4）。

### 问题 7：上传失败、处理失败、超时、重复操作如何处理？

| 场景 | 后端实际返回 | 前端处理 |
|---|---|---|
| 未选文件 | 不发请求 | 按钮禁用 / 提示"请选择文件" |
| 扩展名不支持 | 400 `VALIDATION_ERROR` | 上传前**前端先拦**（`accept=".pdf,.docx,.txt"` + 扩展名校验），若仍被后端拦则提示后端 message |
| 空文件 | 400 `VALIDATION_ERROR` | 前端先拦（`file.size === 0`） |
| 超过 50 MB | 413 `PAYLOAD_TOO_LARGE`（或 Spring multipart 413） | 前端先拦（`> 52428800`）；若仍触发，提示"文件超过 50 MB" |
| 解析失败 / 无内容 / Chunk 超限 | 422 `PROCESSING_FAILED` | 提示后端 message（如"文档未解析出任何内容，请检查文件"），并提示该文档已进入列表且状态为「失败」 |
| Python 不可用 | 502 `INTERNAL_AI_UNAVAILABLE` | 提示"内部 AI 服务不可用"，并提供跳转/提示查看顶部状态横幅 |
| Python 上游业务错误 | 502 `INTERNAL_AI_HTTP_ERROR` + `upstreamStatus` | 提示 message，附 `upstreamStatus` 便于排查 |
| Python 处理超时 | 504 `INTERNAL_AI_READ_TIMEOUT` | 提示"处理超时（后端 60 秒上限）"；**并明确告知：文档可能已被标记为失败，请刷新列表确认** |
| 索引同步失败 | **201** + `indexSynced=false` + `indexWarning` | 提示 success + warning 双段："文档已入库，但索引同步失败，可通过索引重建恢复" |
| 服务未就绪 | 503 `SERVICE_NOT_READY` | 提示"服务恢复中"；**禁用上传按钮**（依据 `useReadiness` 的 `ready`） |
| 网络错误 / 连接被拒 | 无响应 | 提示"无法连接后端服务"，建议检查服务 |
| 前端超时 | `timeout` | **上传必须传 `timeout: 0`**，从根上避免（§6-M1） |
| **重复操作（连点上传）** | 会重复创建文档 | 上传期间 `uploading=true` → 按钮 `loading` + `disabled`，选择器禁用；**同一文件不自动去重**（后端本就允许同名文档，UI 不造假） |
| 重复删除（连点） | 第二次多半 404 | 删除中 `deletingId` → 该行按钮 loading，其他行仍可用 |
| 页面提交中离开 | 请求仍在跑 | `http.js` 支持 `AbortSignal`，但**上传不主动 abort**（中断客户端不会取消后端处理），仅在组件卸载时停止后续 UI 更新 |

### 问题 8：是否存在前端与后端接口契约不一致？

**当前不存在代码级不一致（前端还没调用这些接口）**，但存在 **6 处会立刻踩坑的隐性不一致**，全部在前端侧消化：

| 编号 | 不一致 | 后果（若不管） | 计划处置 |
|---|---|---|---|
| **C1** | `http.js` 默认超时 15 s ≪ 后端 60 s 读超时 | 上传大文件时前端先判超时，用户以为失败，实际后端写成功 → **数据"幽灵创建"** | 上传显式 `timeout: 0` |
| **C2** | 上传成功是 **201** 而非 200 | 若用 `status === 200` 判断会误判失败 | 依赖 `response.ok`（`http.js:204`），不硬编码 200 |
| **C3** | 列表无 `indexSynced` | 列表无法显示索引降级 | 列表中不承诺该列；需要时用详情接口；索引整体状态展示从 `/api/index/status` 取 |
| **C4** | `DocumentDetail.indexWarning` = 错误文本 | 前端当"警告"轻描淡写会误导 | 按"索引同步异常"展示 |
| **C5** | `PROCESSING_FAILED` = **422** | 前端若按 422→"请求格式错误"会给出错误提示 | 一律按 `error` 码分派 |
| **C6** | 删除返回 200 但 `fileDeleted=false` | 若只判 200 会误报"删除成功" | 必须读 `fileDeleted` + `message` |

**另需记录的既有契约事实（非不一致，但影响 UI）**：
- `status` 含遗留值 `ACTIVE`；
- 列表排序为 `created_at DESC`（最新在前），无分页；
- 同名文件允许重复存在（各自独立 `documentId`）。

**结论：无需修改任何 Java / Python 代码来"对齐契约"。**

### 问题 9：是否需要修改源码？逐文件列出修改理由

**总体：只改前端，共 2 个新增 + 3 个修改 + 0 个后端改动。**

#### 新增文件

| # | 文件 | 目的 | 预估行数 |
|---|---|---|---|
| N1 | `frontend/src/api/documents.js` | 文档接口封装：`listDocuments` / `uploadDocument` / `getDocument` / `deleteDocument` + `DOCUMENT_STATUS` 常量 + `describeDocumentError()` 错误码→中文文案映射（14 种码）。**理由**：现有 `api/` 只有系统接口；把接口与错误映射集中，页面不写裸路径与魔法字符串 | ~170 |
| N2 | `frontend/src/components/documents/DocumentStatusTag.vue` | 状态标签组件（5 状态 + 兜底），颜色/文案集中一处。**理由**：状态映射要在列表与详情复用，避免两处漂移 | ~60 |

#### 修改文件

| # | 文件 | 修改内容 | 理由 | 风险 |
|---|---|---|---|---|
| M1 | `frontend/src/views/DocumentsView.vue` | **整体重写**（保留外层 `page-card` 视觉）：工具栏（刷新 / 上传 / 最后刷新时间）+ 上传区（`el-upload` 手动模式或原生 input + 说明文字）+ 列表（`el-table`）+ 三态（`v-loading` / `el-empty` / `el-alert` 错误）+ 删除确认 + 分页关闭（数据量小，显式声明） | 5-B-1 主体交付物 | 中（页面复杂度上升） |
| M2 | `frontend/src/views/DocumentsView.vue` 内状态联动 | 上传按钮 `disabled = !readiness.ready \|\| uploading`；503 时显示"服务恢复中" | 服务未就绪时后端必 503，提前禁用可避免无效请求 | 低 |
| M3 | `frontend/src/App.vue` | **仅在用户另行批准时**修正页脚 "Java 8080" 文案；默认**不改** | 属 §6-M11 观察项，且与 5-B-1 功能无关 | 极低 |

> **M1/M2 是同一个文件**（重写时一并实现），实际"修改文件数"= **1 个前端页面文件**。

#### 明确不改（并说明原因）

| 文件 | 不修改原因 |
|---|---|
| `frontend/src/api/http.js` | fetch 封装已覆盖超时/中断/错误体/FormData，能力足够；上传超时在 `documents.js` 里覆盖即可，不必动公共层 |
| `frontend/src/api/system.js` | 系统接口与文档无关 |
| `frontend/src/composables/useReadiness.js` | 只读复用其 `state.ready`；文案中的 "8080" 属 M11 观察项 |
| `frontend/vite.config.js` | 代理 target 8080 正确，5-B-1 正式联调就用 8080，**不需要临时改端口**（这是 5-B-0 隔离验证的做法，不是产品配置） |
| `frontend/package.json` | 不新增依赖 |
| 所有 `java-backend/**` | 后端能力完整（§3），改后端只会扩大风险面 |
| 所有 `backend/**` | Python 侧无需改动 |
| `application.properties` | 端口/超时/上限均为正式产品配置，不改 |

**预计新增/修改代码量：约 400~500 行前端代码，0 行后端代码。**

### 问题 10：如何设计隔离测试，避免污染正式数据库和用户数据？

**核心原则：隔离靠"启动参数"，不靠"事后清理"。** 绝不先写正式库再删。

**隔离组合（三个独立开关）**：

| 目标 | 参数 | 建议值 |
|---|---|---|
| SQLite | `-Dlocalrag.database.path=...` | `.tmp/phase-5-b1-run/db/localrag.db`（**相对进程工作目录**，故用绝对路径） |
| 上传目录 | `-Dlocalrag.documents.storage-path=...` | `.tmp/phase-5-b1-run/uploads` |
| JVM 临时目录 | `-Djava.io.tmpdir=...` | `.tmp/phase-5-b1-run/jvm-tmp` |
| Python 临时目录 | 环境变量 `LOCALRAG_INTERNAL_TMP_DIR` | `.tmp/phase-5-b1-run/py-tmp` |
| Java 端口 | `-Dserver.port=18080` | 避开正式 8080（可选，推荐用于并行安全） |
| Vite | dev server 5173 | **不修改配置文件**；若需改代理目标则用一次性临时改动并回滚（5-B-0 已验证手法） |

**推荐方案（优先，零配置文件改动）**：
- 三服务均以**持久后台作业**启动（见问题 11）；
- Java 端口保持 **8080**（Vite 代理无需改动）→ **但必须先确认 8080 空闲**，否则改用 18080 + 临时改代理 1 行 + 回滚；
- 数据全部指向 `.tmp/phase-5-b1-run/`；
- 这样"没有一行产品配置被改"，隔离完全由启动参数实现。

**测试文件设计（隔离数据的来源）**：
在 `.tmp/phase-5-b1-run/fixtures/` 生成 4 个一次性样本（**不放入 `docs/`、不进 git、不覆盖任何正式文件**）：
| 样本 | 内容 | 用途 |
|---|---|---|
| `ok-small.txt` | 约 300 字中文，含唯一标记词 `ZQ-MARK-5B1-<随机>` | 上传成功 + 索引可检索性验证 |
| `ok-two-pages.txt` | 约 1200 字（预期 ≥3 chunk） | 验证 chunk 数 > 1、`/api/index/status` 计数增长 |
| `bad-ext.md` | 任意内容 | 前端/后端扩展名拒绝 |
| `empty.txt` | 0 字节 | 空文件拒绝 |
> 50 MB 超限样本**不生成**（生成大文件耗磁盘且无必要），改为在报告中说明该分支由既有测试 `DocumentUploadLimitTest` 覆盖 + 前端预校验拦截。

**污染防护（可验证）**：
1. 实施前采集 `data/` 指纹（已采集：`b350498793fb…`）与 `data/localrag.db` SHA（`07CFC2B2…`）。
2. 实施/验收结束后**重新采集**，要求逐字节一致。
3. 检查 `data/uploads` **仍不存在**。
4. 检查 `data/` 下无 `-wal` / `-shm` / `-journal` 旁路文件。
5. 检查临时库的 `documents` / `chunks` 行数 **> 0**（证明隔离库确实被使用，而不是"没测到"）。

### 问题 11：如何复用 PHASE 5-B-0 已验证的持久后台作业及双身份启动方式？

**原样复用 v5.1-B 的机制，不重新发明**：

| 机制 | 复用方式 |
|---|---|
| 持久后台作业 | 三服务各用一个 `pwsh run_in_background` 作业承载，作业 ID 与 OS PID **严格区分**并分别记录 |
| 保活循环 | `while ($true) { Start-Sleep 3; if (-not (Get-Process -Id $p.Id -ErrorAction SilentlyContinue)) { break } }`（**不得用 `Wait-Process`**，本环境 Access denied） |
| 双身份四元组 | 每个服务记录 launcher 与 listener 的 `PID / Name / Path / StartTime`，写入 `evidence/*-launcher-identity.json` 与 `*-listener-identity.json` |
| 端口核查 | `netstat -ano` 列解析（**不用 `Get-NetTCPConnection`**，本环境不可靠） |
| 关停 | 先重核身份 `MATCH` → 尝试 `taskkill /PID /T /F` → 若 `Access denied` 则用 `Stop-Process -Force` → 复核 `Exists=False` + 端口释放 |
| 残留判定 | `ORPHAN_UNVERIFIED` 计数；`>0` 则 `SHUTDOWN_COMPLETE=False`，绝不判 PASS |
| 就绪判定 | `/api/system/readiness` 等就绪、`recovery_phase=COMPLETED` 后再开始上传测试 |

**新增（5-B-1 特有）**：
- 浏览器侧验证用 `browser_*` 工具（5-B-0 已验证可用）；
- 上传动作通过**页面真实交互**触发（选择文件 → 点上传），而不是直接 `curl`/`Invoke-RestMethod`——这是"真实联调"与"接口探测"的分界线。

### 问题 12：如何验证前端页面真实联调，而不是仅证明接口能够返回？

**采用"四源同证"，任何一项不满足即不判 PASS**：

| 证据源 | 具体做法 | 能证明什么 |
|---|---|---|
| ① 浏览器 DOM | `browser_get_text`/`browser_eval` 读表格行文本，断言出现上传文件名、状态"就绪"、Chunk 数 | 页面**显示**了真实数据 |
| ② 网络响应体 | `browser_eval` 拦截/记录 `fetch` 结果，或直接 `fetch('/api/documents')` 取 JSON | 页面拿到的**是后端真实响应**，不是硬编码 |
| ③ SQLite 直查 | Node 或 Python 只读打开隔离库，`SELECT file_name,status FROM documents` | 数据**真的落库** |
| ④ 磁盘文件 | 枚举隔离 uploads 目录，确认 `<docId>/<fileName>` 存在且字节数一致 | 文件**真的落盘** |
| ⑤（附加）Python 索引 | `/api/index/status` 的 `chunk_count` 从 0 变为 N；或详情接口 `chunkCount` | 索引**真的构建** |

**反向验证（防"假通过"）**：
- 用一个**故意非法**的文件（`bad-ext.md`）走页面，必须出现明确错误提示且列表**不新增行**；
- 删除后再查 ①②③④：行消失、文件消失、DB 行消失、chunk_count 回落；
- 页面刷新（F5）后数据仍在 → 证明数据来自后端而非内存残留。

**必须明确记录的"不证明"**：
- 页面 200 不证明业务成功（要看 `fileDeleted` / `indexSynced` / 状态字符串）；
- 接口 `curl` 成功不证明页面联调成功（页面可能根本没调用）；
- 截图不证明数据真实（可能是缓存），必须配合 ③④。

---

## 三、分步实施方案（批准后按序执行）

### 步骤 0：环境与基线复核（只读，无风险）
1. 确认 5173 / 8080 / 8001 / 18080 端口占用情况；
2. 复核 `data/` 指纹与 `localrag.db` SHA = 基线；
3. 复核 `vite.config.js` SHA = `4C7B6E06…`；
4. 确认 `.tmp/phase-5-b1-run/` 不存在（若存在则改名保留，不复用）；
5. 记录 `frontend/node_modules` 与 `.venv` 存在。
**产出**：`evidence/step0-baseline.json`。**停止条件**：任一基线不一致 → 停手上报。

### 步骤 1：前端代码实施（不启服务）
1. 新建 `frontend/src/api/documents.js`；
2. 新建 `frontend/src/components/documents/DocumentStatusTag.vue`；
3. 重写 `frontend/src/views/DocumentsView.vue`；
4. `node --check` 无法覆盖 `.vue`，改用**构建验证**：`npm run build`（需命令级提权，因 esbuild 需 spawn）→ 成功则生成 `dist`；**若构建失败，先修到通过再继续**；
5. 记录所有改动文件的 SHA-256（前后对比，证明只动了这 3 个文件）。
**停止条件**：构建失败且无法在本步骤内修复 → 停手上报，不得带着构建失败进入联调。

### 步骤 2：隔离环境启动三项服务（复用 5-B-0 手法）
1. Python：`LOCALRAG_INTERNAL_TMP_DIR=.tmp/phase-5-b1-run/py-tmp` 启动 8001（后台作业 + 保活）；
2. 健康检查：`status=ok`、`embedding.loaded=true`；
3. Java：`-Dlocalrag.database.path` / `-Dlocalrag.documents.storage-path` / `-Djava.io.tmpdir` 指向 `.tmp/phase-5-b1-run/`，端口 8080（若被占用则 18080 + 临时代理改动）；
4. 等待 `ready=true` / `recovery_phase=COMPLETED`；
5. 记录双身份四元组。
**停止条件**：`ready` 不通 → 按 5-B-0 的诊断路径排查，**不得改用正式配置**。

### 步骤 3：前端 dev server 启动
1. `npm run dev`（后台作业）；
2. 确认 5173 监听；
3. 确认代理 `/api/health` 返回本项目 JSON（`service=localrag-backend`）。
**停止条件**：代理指向非本项目后端（如返回 HTML/404）→ 停手排查。

### 步骤 4：页面真实联调（核心）
| 子步骤 | 操作 | 断言 |
|---|---|---|
| 4.1 | 打开 `http://127.0.0.1:5173/#/documents` | 标题正确、状态灯「服务已就绪」、无 StatusBanner |
| 4.2 | 空库首屏 | 显示空状态（`el-empty` 样式文案），表格 0 行 |
| 4.3 | 通过**页面**上传 `ok-small.txt` | 出现上传中反馈；结束后列表出现该行，状态「就绪」，Chunk 数 ≥1 |
| 4.4 | 上传 `ok-two-pages.txt` | 列表 2 行，Chunk 数 >1，最新文件在**首位**（排序验证） |
| 4.5 | 上传 `bad-ext.md`（若 `accept` 拦住则改用伪造手段确认前端拦截生效） | 明确错误提示；列表仍 2 行 |
| 4.6 | 上传 `empty.txt` | 明确错误提示；列表仍 2 行 |
| 4.7 | 点「刷新」 | 最后刷新时间更新，数据不变 |
| 4.8 | 删除第 2 个文档 | 确认框 → 成功提示 → 该行消失 → 剩 1 行 |
| 4.9 | 删除不存在（构造：先删再刷新后再点） | 收敛为 404 提示 + 列表刷新，不崩 |
| 4.10 | F5 刷新页面 | 剩余 1 行仍在（证明来自后端） |
**每步截图**（`evidence/screenshots/`）+ DOM 文本断言记录。

### 步骤 5：四源交叉验证
1. SQLite 只读直查（隔离库）：`documents` 行数 = 1、`chunks` 行数 = N、状态 = `READY`；
2. 磁盘：`.tmp/phase-5-b1-run/uploads/<docId>/ok-small.txt` 存在且字节数一致；
3. `/api/index/status`：`document_count=1`、`chunk_count=N`；
4. 浏览器 DOM：与上述一致。
**停止条件**：任一源不一致 → 不判 PASS，记录差异。

### 步骤 6：异常路径验证（不破坏数据）
| 场景 | 手法 | 断言 |
|---|---|---|
| Python 不可用 | 关停 Python 后点上传 | 502 `INTERNAL_AI_UNAVAILABLE`，页面提示清晰，不误报成功 |
| 服务未就绪 503 | 极难在同步模型中构造（需要 Java 未 ready）；改为**只读验证**：读取页面禁用逻辑 + 记录未构造该场景 | 若不构造，**不得声称已验证 503 路径** |
| 索引同步失败 | 同上，不构造（需打断 Python 索引接口） | 若未构造，**不得声称已验证 `indexSynced=false` 的 UI** |

> 诚实原则：**能构造的验证，不能构造的明确写"未验证 + 原因"**，绝不假装覆盖。

### 步骤 7：关停与还原
1. 按 v5.1-B Rev.2 B1：身份复核 `MATCH` → `taskkill` → 失败则 `Stop-Process -Force`；
2. 复核三端口释放、`ORPHAN_UNVERIFIED=0`；
3. 若曾临时改过 `vite.config.js` → 还原并校验 SHA = 基线 + `node --check`；
4. 复核 `data/` 指纹与 `localrag.db` SHA = 基线；`data/uploads` 仍不存在；
5. 保留 `.tmp/phase-5-b1-run/` 全部证据，**不删除**；
6. 输出 `SHUTDOWN_COMPLETE`。

### 步骤 8：报告
输出 10 项交付报告（同 5-B-0 结构），含逐文件改动 SHA 对比、四源证据、未验证项清单。

---

## 四、预计修改文件清单（汇总）

| 类型 | 路径 | 目的 | 预计行数 |
|---|---|---|---|
| 新增 | `frontend/src/api/documents.js` | 文档接口 + 状态常量 + 错误码文案映射 | ~170 |
| 新增 | `frontend/src/components/documents/DocumentStatusTag.vue` | 状态标签（复用） | ~60 |
| 重写 | `frontend/src/views/DocumentsView.vue` | 列表 / 上传 / 删除 / 三态 / 刷新 | ~300 |
| 可能改（需另行批准） | `frontend/src/App.vue` | 页脚端口文案（M11 观察项） | ~2 |
| **后端** | **无** | — | **0** |

**受保护不动**：`http.js`、`system.js`、`useReadiness.js`、`StatusBanner.vue`、`ChatView.vue`、`router/index.js`、`main.js`、`vite.config.js`、`package.json`、全部 Java/Python 源码与配置、`data/**`、`.tmp/phase-5-b`、`.tmp/phase-5-b-run2`。

---

## 五、测试方案

### 5.1 既有测试（只回归，不新增后端测试）
| 命令 | 期望 |
|---|---|
| `.venv\Scripts\python.exe -m unittest discover -s tests` | 403 passed（基线） |
| `mvn -q test`（java-backend） | 304 passed + 1 skipped（基线：305 `@Test`） |
| `npm run build` | 退出码 0，`dist` 生成 |

> 若本轮**未改后端**，跑后端测试的作用是"证明没被误改"，属可选但推荐的证据。**若用户不允许跑（耗时/资源），必须在报告中标注为"未回归"**，不得声称通过。

### 5.2 前端验证方式（无单测框架，采用构建 + 浏览器实测）
**为什么不引入 vitest**：项目当前无前端测试栈，引入会新增依赖与配置（超出"不新增依赖"的自我约束），且 5-B-1 的核心风险在"真实联调"而非"纯函数"。→ **以浏览器端到端实测为主，函数级逻辑靠代码审阅 + 构建 + 实测三方兜底**。若用户要求补单测，需另行批准新增 devDependency。

### 5.3 手工/浏览器用例（= 步骤 4 的 10 个子步骤）
见 §三 步骤 4 表，每项含操作、断言、截图。

### 5.4 证据留存格式
```
.tmp/phase-5-b1-run/
  evidence/
    step0-baseline.json
    identities-*.json
    netstat-*.txt
    build.log
    dom-assertions.json          # 每步的 DOM 文本快照 + 断言结果
    network-log.json             # 页面实际发出的 /api 请求与响应摘要
    sqlite-rows.json             # 隔离库直查结果
    disk-files.json              # 隔离 uploads 枚举
    index-status.json            # /api/index/status 前后对比
    screenshots/*.png
    data-fingerprint-after.txt   # 正式数据零变化证明
    shutdown-report.txt
  db/localrag.db
  uploads/
  py-tmp/
  jvm-tmp/
  fixtures/
  logs/
```

---

## 六、隔离验证方案（汇总）

| 维度 | 隔离手段 | 验证方式 |
|---|---|---|
| 数据库 | `-Dlocalrag.database.path` → `.tmp/phase-5-b1-run/db/localrag.db` | 隔离库有行；正式库 SHA 不变 |
| 上传文件 | `-Dlocalrag.documents.storage-path` → `.tmp/phase-5-b1-run/uploads` | 文件出现在隔离目录；`data/uploads` 仍不存在 |
| JVM 临时 | `-Djava.io.tmpdir` | 目录内有文件生成 |
| Python 临时 | `LOCALRAG_INTERNAL_TMP_DIR` | 目录内有临时工作目录（用完即删） |
| 端口 | 8080（若冲突改 18080） | netstat 双身份核对 |
| Vite | 不改配置（8080 直连） | `vite.config.js` SHA 全程 = 基线 |
| 正式数据 | 不动 | `data/` 指纹 + DB SHA 前后一致 |

---

## 七、回滚方案

| 场景 | 回滚动作 | 验证 |
|---|---|---|
| 前端代码有问题 | **本项目不是 git 仓库**（`.git` 不存在，`git status` 不适用）→ **回滚完全依赖手动备份**：实施第一步把 3 个目标文件复制到 `.tmp/phase-5-b1-run/backup/` 并记录 SHA，回滚时按 SHA 校验还原 | 恢复后 SHA = 基线记录值 |
| 构建失败 | 删除新增文件 + 恢复 `DocumentsView.vue` 原文 | `npm run build` 回到基线可构建状态 |
| 临时改过 `vite.config.js` | 覆盖回 `.bak` | SHA = `4C7B6E06…` + `node --check` = 0 |
| 服务无法关停 | `Stop-Process -Force`（身份已核验） | 端口释放 + `Exists=False` |
| 发现污染了正式数据 | **立即停手**，不自行修复正式库；保留证据并上报 | — |
| 中途放弃 | 关停三服务 + 还原配置文件 + 保留 `.tmp/phase-5-b1-run` 证据 | `SHUTDOWN_COMPLETE` |

**备份前置**：实施第一步就把 `DocumentsView.vue`、`App.vue`、`vite.config.js` 复制进 `.tmp/phase-5-b1-run/backup/` 并记 SHA。

> ⚠️ 已确认（本轮只读核查）：**本项目不是 git 仓库**（`D:\GraduationProject\LocalRAG\.git` 不存在，项目根也无 `.gitignore`），因此**没有版本控制可依赖**——回滚必须靠上面这份手动备份，且备份必须在改代码之前完成。这一点写入验收标准 AC-R1。

---

## 八、风险与边界

| 编号 | 风险 | 等级 | 缓解 |
|---|---|---|---|
| R1 | 真实上传可能超出 Java 60 s 读超时（大 PDF/DOCX + CPU BGE） | 中 | 用小于 2 KB 的样本；报告中说明大文件未覆盖 |
| R2 | 8080 可能被其他进程占用 | 低（已核查） | 本轮实测 5173/8080/8001/18080 **全部空闲**，可直接用 8080，**无需修改 Vite 代理配置**；实施时再复核一次 |
| R3 | 前端构建需命令级提权（esbuild spawn 受限） | 中 | 提前声明需 `sandbox_permissions`；失败则如实报 BLOCKED |
| R4 | 沙箱禁止 `taskkill /T` | 已知 | 复用 `Stop-Process -Force` 兜底（5-B-0 已验证） |
| R5 | 无法读取进程命令行 → 不能直接证明"监听 8080 的就是本项目" | 已知 | 双身份四元组 + 响应内容双重判定，如实标注为间接证据 |
| R6 | 浏览器工具可能受网络/驱动限制 | 低 | 5-B-0 已验证 `browser_*` 可用 |
| R7 | `el-upload` 与 Element Plus 版本兼容细节 | 低 | 已有 element-plus 2.14.9 整包；若 `el-upload` 手动模式行为异常，退回原生 `<input type=file>` + 按钮（不引入依赖） |
| R8 | 错误码文案与实际不符 | 低 | 文案以"可读 + 保留原始 code"为原则，报告附映射表供复核 |
| R9 | 验收把"页面能打开"当"功能完成" | **高（流程风险）** | 验收标准强制四源同证 + 反向验证（见验收文档） |
| R10 | 越界进入 5-C | 中 | 明确 ChatView 不动、`/api/chat` 不调用 |

**边界声明**：
- 本计划不含任何后端改动；若实施中发现"必须改后端"，**停手上报，不自行扩权**。
- 本计划不含便携部署、不含问答、不含性能优化。
- 本计划不承诺"生产级"，只承诺"在本机隔离环境可复现地真实联调成功"。

---

## 九、批准后需要用户确认的三个前置项

1. **是否需要跑后端回归测试**（`mvn test` 约数分钟 + Python `unittest` 约 2 s）——不跑则报告中标注"未回归"。
2. **是否允许修正 `App.vue` 页脚 "Java 8080" 文案**（M11，超出 5-B-1 功能范围，默认不改）。
3. **Java 端口**：本轮已实测 5173/8080/8001/18080 全部空闲 → 默认用 **8080，不修改 `vite.config.js`**。仅当实施时 8080 被抢占，才需要批准"临时改 1 行代理 + 结束回滚"（5-B-0 已用过该手法）。
