# PHASE 3-C-4-5-A 开发报告：Java → Python 全量索引重建通信

- 项目：`D:\GraduationProject\LocalRAG`
- 历史阶段编号：**PHASE 3-C-4-5-A**
- 文档整理日期：2026-12-08
- 阶段结论：**PASS**
- 上级总报告：[PHASE 3 开发日志](./PHASE-3-DEVELOPMENT-LOG.md)
- 关联阶段：[B 阶段：启动恢复与业务就绪门闸](./PHASE-3-C-4-5-B-STARTUP-RECOVERY-AND-READINESS.md)

---

## 1. 阶段基本信息

| 项 | 内容 |
|---|---|
| 阶段编号 | PHASE 3-C-4-5-A |
| 阶段主题 | Java → Python 全量索引重建通信通道 |
| 实施时间 | 2026-12-08（会话实施） |
| 实施性质 | 生产代码新增（Java 侧），Python 生产代码零修改 |
| 阶段验收 | **PASS** |
| 自动化测试 | 31 项（本阶段新增） |

**背景定位**：PHASE 3 此前的 Java 后端只具备"单文档索引 upsert / 删除"能力，缺少"全量重建"通道。而 Python 内部服务的 FAISS / BM25 索引仅驻留内存（进程重启即清空），因此 Java 必须具备"从 SQLite 读取 READY 文档 → 组装重建请求 → 调用 Python 重建"的完整能力，才能支撑后续的启动恢复（B 阶段）。

---

## 2. 背景与问题

1. **索引不可持久**：`backend/internal_api/service.py` 中的 `InternalAIService` 把 `_chunks_by_document`、`_embedding_by_chunk`、`FaissVectorStore`、`BM25Retriever` 全部保存在进程内存，Python 进程重启后索引为空。
2. **缺少重建客户端**：Python 侧已有 `POST /internal/index/rebuild`（`app.py`，调用 `InternalAIService.rebuild()`），但 Java 的 `InternalAiClient` 只有 health / process / indexDocument / deleteIndexDocument 四个方法，**没有 rebuild 调用**。
3. **缺少数据打通**：SQLite `chunks` 表已保存 512 维 float32 小端向量的 BLOB（2048 字节/条），但没有任何 Java 代码把 BLOB 转成 Python 需要的 Base64 形态。
4. **状态数据混杂风险**：若重建请求按"全部文档"导出，会把 `FAILED / DELETING / PENDING` 文档的 Chunk 一并灌入索引，导致"已删除文档仍可被检索"。

---

## 3. 阶段目标

1. 核对并锁定 Python `POST /internal/index/rebuild` 的真实接口契约（字段名、类型、约束）。
2. 在 `InternalAiClient` 上新增 `rebuildIndex(...)`，沿用既有 HTTP 客户端、超时与异常映射，不重复建客户端。
3. 新增重建请求/响应 DTO，与 Python 侧 Pydantic 模型逐字段对齐。
4. 新增 Repository 查询能力：按状态取 READY 文档、按文档 ID 批量取 Chunk（避免 N+1）。
5. 新增 `IndexRebuildAssembler`：把 SQLite 数据无损转换为重建请求（embedding BLOB → Base64，不重算、不归一化）。
6. 覆盖 HTTP 错误、超时、连接异常、非法 JSON、字段缺失等失败路径。

**明确不在本阶段范围内**：启动恢复器、业务就绪门闸、状态查询接口、DELETING / PENDING 收敛——这些属 B / C 阶段。

---

## 4. 实施范围

| 类别 | 内容 |
|---|---|
| 新增生产代码 | `client/RebuildChunk`、`client/RebuildDocument`、`client/RebuildIndexRequest`、`client/RebuildIndexResponse`；`service/IndexRebuildAssembler`；`service/exception/IndexRebuildDataException` |
| 修改生产代码 | `client/InternalAiClient`（新增 `INDEX_REBUILD` 路径常量与 `rebuildIndex` 方法、`validateRebuildResponse`）；`repository/DocumentRepository`（`findByStatus`）；`repository/ChunkRepository`（`findByDocumentIds`） |
| 新增测试 | `InternalAiClientRebuildTest`（12 项）、`IndexRebuildAssemblerTest`（19 项） |
| 测试基础设施 | `support/MockPythonServer` 增加 `/internal/index/rebuild` 上下文与 `rebuildRequests` 计数；`support/PythonFixtures` 增加 `embeddingBytes()`、`rebuildResponseJson(...)` |
| 未修改 | Python 生产代码、`schema.sql`、`application.properties`、`pom.xml`、`data/localrag.db`、前端 |

---

## 5. 核心设计与技术方案

### 5.1 接口契约（以 Python 实现为唯一依据）

| 层级 | Java 类型 | Python 模型（`backend/internal_api/schemas.py`） | 约束 |
|---|---|---|---|
| 根 | `RebuildIndexRequest.documents` | `IndexRebuildRequest.documents: list[IndexDocumentRequest]` | `extra="forbid"`，仅 1 个字段 |
| 文档 | `RebuildDocument.documentId → "document_id"`、`chunks` | `IndexDocumentRequest` | `extra="forbid"`，仅 2 个字段 |
| Chunk | `RebuildChunk`：`chunk_id / chunk_index / text / source_file / source_type / page_number / start_offset / end_offset / metadata / embedding_base64` | `ChunkPayload`（`extra="ignore"`） | `page_number≥1`、`start_offset/end_offset≥0`、`chunk_index≥0`、`embedding_base64` 非空 |
| 响应 | `RebuildIndexResponse.documentCount / chunkCount / index` | `{"document_count", "chunk_count", "index": index_status()}` | index 复用既有 `IndexStatus` DTO |

**关键取舍**：不复用 `ProcessedChunk`（它带 `document_id`），而是新增只含契约内 10 字段的 `RebuildChunk`，避免请求体出现契约外字段。

### 5.2 数据转换：BLOB → Base64（无损）

- SQLite `chunks.embedding` 为 **512 维 float32 小端、固定 2048 字节**（`EmbeddingCodec.DIMENSION=512`、`BYTE_LENGTH=2048`）。
- 校验顺序：`null` → 长度必须等于 2048 → `EmbeddingCodec.decode(blob)` 逐分量校验有限性（NaN/Infinity 直接失败）。
- 转换：`Base64.getEncoder().encodeToString(blob)`（标准字母表 + padding，与 Python `base64.b64decode(validate=True)` 兼容）。
- **不改变数值**：`decode` 的返回值仅用于有限性判定，不回写；Base64 直接由原始字节编码。

### 5.3 Repository 查询设计（避免 N+1）

- `DocumentRepository.findByStatus(status)`：`WHERE status = ? ORDER BY created_at, id`，输出顺序稳定。
- `ChunkRepository.findByDocumentIds(Collection<String>)`：单条 `IN (...)` 批量查询，`ORDER BY document_id, chunk_index`；空集合短路返回 `List.of()`，不生成非法 SQL `IN ()`。
- 组装时文档按 `(created_at, id)`、Chunk 按 `chunk_index` 排序，保证请求可复现。

### 5.4 Assembler 的四类防御校验

1. 文档状态必须是 `READY`（防御性二次校验）；
2. 文档 id 不重复；
3. `chunk_id` 全局不重复，且必须以 `<documentId>:` 为前缀；
4. Chunk 必须属于本集合内的 READY 文档；`text` 不得为 null；`metadata` 必须能解析为 JSON 对象。

失败统一抛 `IndexRebuildDataException`（区分"数据不合法"与"通信失败"），不做静默跳过。

### 5.5 异常分层

| 场景 | 异常类型 |
|---|---|
| HTTP 非 2xx | `InternalAiHttpException`（带状态码） |
| 响应体为空 / 非 JSON / 缺少 `document_count`、`chunk_count`、`index` 或 index 六子字段 | `InternalAiInvalidResponseException` |
| 连接拒绝 / 读超时 / 连接超时 | `InternalAiConnectionException` / `InternalAiReadTimeoutException` / `InternalAiConnectTimeoutException`（沿用 `InternalAiExceptionMapper`） |
| 本地数据不合法 | `IndexRebuildDataException` |

---

## 6. 关键实现与文件清单

| 文件 | 职责 |
|---|---|
| `java-backend/src/main/java/com/localrag/client/RebuildChunk.java` | 单 Chunk 请求载荷（10 字段，不含 `document_id`） |
| `.../client/RebuildDocument.java` | 文档层级载荷（`document_id` + `chunks`） |
| `.../client/RebuildIndexRequest.java` | 请求根（`documents`） |
| `.../client/RebuildIndexResponse.java` | 响应（`document_count` / `chunk_count` / `index`） |
| `.../client/InternalAiClient.java` | 新增 `rebuildIndex(...)` + `validateRebuildResponse(...)`；未改动既有 4 个方法 |
| `.../repository/DocumentRepository.java` | 新增 `findByStatus(String)` |
| `.../repository/ChunkRepository.java` | 新增 `findByDocumentIds(Collection<String>)`，新增 `Collection` / `Collections` 导入 |
| `.../service/IndexRebuildAssembler.java` | READY 文档 + Chunk 组装请求；embedding 转换；四类校验 |
| `.../service/exception/IndexRebuildDataException.java` | 数据不合法异常 |
| `java-backend/src/test/java/com/localrag/client/InternalAiClientRebuildTest.java` | 客户端 12 项测试 |
| `java-backend/src/test/java/com/localrag/IndexRebuildAssemblerTest.java` | 组装 19 项测试（真实 SQLite + 临时文档目录 + Mock Python） |
| `.../test/java/com/localrag/support/MockPythonServer.java` | 新增 rebuild 上下文与 `rebuildRequests` 计数 |
| `.../test/java/com/localrag/support/PythonFixtures.java` | 新增 `embeddingBytes()`、`rebuildResponseJson(...)` |

---

## 7. 测试方案与验证结果

**命令**：

```powershell
mvn -B "-Dmaven.repo.local=D:\GraduationProject\LocalRAG\.tmp\m2-3c1" -f java-backend\pom.xml test
```

**结果**：本阶段新增 **31 项**（12 + 19），加上既有 66 项，合计 **97 项全部通过**（当时基线）。后续 B/C 阶段累计至 162 项。

**关键场景覆盖**

| 要求 | 测试方法 |
|---|---|
| 仅 READY 文档进入请求 | `onlyReadyDocumentsAreAssembled`（FAILED / DELETING / PENDING / ACTIVE 各插 1 个文档 + Chunk） |
| 多文档多 Chunk 组装与排序 | `multipleDocumentsAndChunksAreAssembledWithOrdering`（3 + 2 个 Chunk，乱序插入后按 `chunk_index` 升序） |
| embedding 无损转换 | `embeddingBlobIsLosslesslyEncodedToBase64`（Base64 往返后字节完全相等，解码 float 向量一致） |
| 空 READY 集合 | `emptyReadySetProducesEmptyDocumentList`、`rebuildEmptyDocumentListIsSentAsEmptyArray`、`emptyRequestIsAcceptedByPythonContract` |
| 非法数据显式失败 | `wrongEmbeddingLengthFails`、`nullEmbeddingFails`、`nonFiniteEmbeddingFails`、`metadataWithInvalidJsonFails`、`chunkIdPrefixMismatchFails`、`duplicateChunkIdInAssemblyFails`、`chunkOfForeignDocumentFails`、`nonReadyDocumentPassedToAssembleFails` |
| HTTP 4xx / 5xx | `rebuildHttp422SurfacesStatus`、`rebuildHttp500SurfacesStatus`、`pythonRejectionIsSurfacedAsHttpException` |
| 网络 / 超时 / 响应异常 | `rebuildConnectionRefusedThrows`、`rebuildReadTimeoutThrows`、`rebuildInvalidJsonThrows`、`rebuildEmptyBodyThrows`、`rebuildResponseMissingIndexThrows`、`rebuildResponseMissingNestedIndexFieldThrows` |
| 契约字段精确一致 | `rebuildRequestUsesExactPythonContractFieldNames`、`endToEndRequestMatchesPythonContractAndParsesResponse`（根 / 文档 / Chunk 三层字段集合精确相等） |

### 真实 Python 服务端到端探针（非 Mock）

- 使用生产 DTO 序列化出请求体：`.tmp/phase-3-c-4-5-a/rebuild-request.json`（3,004 字节），顶层字段 `["documents"]`、文档字段 `["document_id","chunks"]`、Chunk 字段为契约内 10 个，`embedding_base64` 长度 2,732。
- 对该文件 POST 给真实 Python 服务（`127.0.0.1:8001`）：**HTTP 200**，`{"document_count":1,"chunk_count":1,"index":{...faiss_ready:true,bm25_ready:true,index_built:true...}}`；随后 `{"documents": []}` 空集合重建同样 **HTTP 200**。
- 探针结束后已停止 Python 进程，端口释放；未产生持久数据。

---

## 8. 测试证据索引

| 证据 | 路径 | 说明 |
|---|---|---|
| A 阶段探针脚本 | `.tmp/phase-3-c-4-5-a/ProbeRebuildJson.java` | 用生产 DTO 生成请求 JSON（1,683 B） |
| 编译产物 | `.tmp/phase-3-c-4-5-a/ProbeRebuildJson.class`、`cp.txt` | 依赖 classpath（7,646 B） |
| 真实请求体 | `.tmp/phase-3-c-4-5-a/rebuild-request.json` | 3,004 B，字段与契约一致 |
| Python 侧日志 | `.tmp/phase-3-c-4-5-a/python.log` | 2,780 B，记录 `POST /internal/index/rebuild 200` |
| Java 测试报告 | `java-backend/target/surefire-reports/` | 含 `InternalAiClientRebuildTest`、`IndexRebuildAssemblerTest` 的 12 / 19 项结果 |

> 说明：上述路径在本次文档整理时已只读确认存在；A 阶段测试结果来自当时的 `mvn test` 运行，本阶段未重跑。

---

## 9. 设计理由与技术取舍

| 决策 | 理由 | 代价 |
|---|---|---|
| 新增独立 `RebuildChunk` 而非复用 `ProcessedChunk` | Python 文档层级 `extra="forbid"`；保持请求体只含契约内字段，避免依赖 `extra="ignore"` 的宽容性 | 多 1 个 DTO |
| 用 `IN (...)` 批量查 Chunk | 避免按文档逐个查询的 N+1，文档数增长时线性可扩展 | 需要自行拼接占位符（已用 `Collections.nCopies` 且空集合短路） |
| 保留无 Chunk 的 READY 文档 | 使"数据库 READY 数"与"索引文档数"可对照，便于后续阶段发现不一致 | 请求中可能出现 `chunks: []` |
| embedding 只做字节 → Base64 | 索引与向量是"已生成的运行时数据"，重算会引入新的数值不确定性 | 依赖 SQLite 中 BLOB 的合法性校验 |
| 失败抛 `IndexRebuildDataException` | 明确区分"数据问题"与"通信问题"，便于上层（B 阶段恢复器）记录原因 | 新增 1 个异常类型 |
| 不自动重试 | 个人项目级取舍：重试策略应由恢复器按启动周期决定，HTTP 层保持简单 | 单次调用失败即返回错误 |

---

## 10. 局限性与遗留问题

1. **请求体为全量 JSON**：每 Chunk 约 2.9 KB（Base64 + 文本），2,000 Chunk 的单文档约 6 MB。当前规模可用，未做分批或压缩。
2. **不做增量重建**：全量重建语义由 Python 侧保证（先全量校验、再整体替换），Java 侧只负责导出与调用。
3. **无重试**：`rebuildIndex` 失败即抛异常，重试由后续阶段的恢复器按启动周期决定。
4. **索引仍不落盘**：Python 索引驻留内存属既定设计，重建是唯一恢复手段。
5. **性能未做专项测试**：本阶段只验证正确性与契约一致性，未测大库重建耗时（D 阶段实测 1 文档 / 3 Chunk 场景 < 1 s）。

---

## 11. 阶段验收结论

**PASS**

依据：

1. Java 侧 rebuild 调用链完整（DTO → Client → Repository → Assembler），字段与 Python 契约逐层一致，并经**真实 Python 服务**端到端验证（200 / 空集合 200）。
2. 错误区分完整（HTTP 非 2xx、连接拒绝、读超时、非法 JSON、空响应、缺字段），均有测试。
3. embedding 转换为字节级无损，并有断言保护，无静默修正。
4. 31 项新增测试通过，既有 66 项零回归。
5. 未修改 Python 生产代码、数据库 Schema、真实数据库与前端。

---

## 12. 对后续阶段的影响

- **B 阶段（启动恢复器）依赖本阶段**：`StartupRecoveryService` 直接复用 `IndexRebuildAssembler.buildReadyRequest()` 与 `InternalAiClient.rebuildIndex()`，本阶段的"只取 READY"与"计数校验"成为恢复器阶段 4 的基础。
- **D 阶段（真实进程验证）依赖本阶段**：真实 Java JVM 启动后能完成全量重建，正是本通道在真实进程中的验证。
- **对 PHASE 4（RAG 问答）的影响**：问答链路需要检索能力，而检索前提是"索引已按数据库 READY 文档重建"，本阶段提供的能力是问答可用的前置条件之一。

---

## 相关文档

- [PHASE 3 开发日志（总报告）](./PHASE-3-DEVELOPMENT-LOG.md)
- [B 阶段：启动恢复与业务就绪门闸](./PHASE-3-C-4-5-B-STARTUP-RECOVERY-AND-READINESS.md)
- [PHASE 3-A 环境核验与架构路线](./PHASE-3-A-ENVIRONMENT-AND-ARCHITECTURE.md)
- [PHASE 3-B Python 内部 AI 服务骨架](./PHASE-3-B-DEVELOPMENT-LOG.md)
