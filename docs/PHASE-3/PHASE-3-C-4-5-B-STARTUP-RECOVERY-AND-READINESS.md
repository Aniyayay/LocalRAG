# PHASE 3-C-4-5-B 开发报告：启动恢复器与业务就绪门闸

- 项目：`D:\GraduationProject\LocalRAG`
- 历史阶段编号：**PHASE 3-C-4-5-B**
- 文档整理日期：2026-12-08
- 阶段结论：**PASS**
- 上级总报告：[PHASE 3 开发日志](./PHASE-3-DEVELOPMENT-LOG.md)
- 前置阶段：[A 阶段：索引重建通信](./PHASE-3-C-4-5-A-INDEX-REBUILD-COMMUNICATION.md)
- 后续阶段：[C 阶段：失败隔离与状态可见性](./PHASE-3-C-4-5-C-FAILURE-ISOLATION-AND-STATUS.md)

---

## 1. 阶段基本信息

| 项 | 内容 |
|---|---|
| 阶段编号 | PHASE 3-C-4-5-B |
| 阶段主题 | 启动恢复器与业务就绪门闸 |
| 实施时间 | 2026-12-08（会话实施） |
| 实施性质 | 生产代码新增（Java 侧），Python 生产代码零修改 |
| 阶段验收 | **PASS** |
| 自动化测试 | 33 项（本阶段新增） |

**阶段背景**：A 阶段打通了"Java → Python 全量重建"通道，但没有任何调用者。Python 索引驻留内存，Java 重启后若不主动重建，系统会以"数据库有文档、索引为空"的状态对外服务，检索静默失效；同时 SQLite 中可能残留上电异常退出产生的 `PENDING` / `DELETING` 文档。

---

## 2. 背景与问题

1. **启动无恢复**：`LocalRagApplication` 全仓无 `ApplicationRunner` / `CommandLineRunner` / `ApplicationReadyEvent` 等启动钩子，Java 启动后不会触发重建。
2. **状态残留无收敛**：`PENDING`（上传中断）与 `DELETING`（删除中断）文档会长期停留；`DocumentService.delete()` 对 `PENDING` 直接返回 409，导致"卡死不可删"。
3. **索引降级不可见也不可恢复**：上传时若 `indexDocument` 失败，`IndexSyncState` 只记录在进程内存，重启即丢失，索引同步状态无法恢复。
4. **恢复期并发风险**：`ApplicationRunner` 执行时 Tomcat 已可接受请求，若不拦截，恢复期的全量重建会与用户的上传 / 删除并发竞争。

---

## 3. 阶段目标

1. 提供启动恢复器：DELETING 续删 → PENDING 收敛 → READY 全量重建 → 更新就绪状态。
2. 提供业务就绪门闸：恢复期间拒绝依赖索引的业务请求，返回稳定错误语义。
3. 失败不伪装成功：恢复失败保持未就绪；单条 DELETING 失败不影响其他文档，且不得把部分失败报告为完全成功。
4. 一次启动只执行一次恢复（重复触发不重复重建）。
5. 不修改数据库 Schema、Python 生产代码与上传 / 删除业务语义。

---

## 4. 实施范围

| 类别 | 内容 |
|---|---|
| 新增生产代码 | `service/ReadinessState`、`service/exception/ServiceNotReadyException`、`service/StartupRecoveryService`、`config/BusinessReadinessInterceptor`、`config/BusinessReadinessConfig` |
| 修改生产代码 | `controller/DocumentExceptionHandler`（新增 `ServiceNotReadyException → 503 SERVICE_NOT_READY` 映射） |
| 新增测试 | `StartupRecoveryServiceTest`（16 项，真实 SQLite + 临时文档目录 + Mock Python）、`StartupRecoveryUnitTest`（10 项，Mockito）、`BusinessReadinessGateTest`（7 项，完整上下文 + MockMvc） |
| 测试基础设施 | `support/MockPythonServer` 增加 rebuild 请求计数；`DocumentUploadPythonDownTest` 增加一处就绪状态基线（见 §9） |
| 未修改 | `schema.sql`、`application.properties`、`pom.xml`、Python 生产代码、前端、真实数据库 |

---

## 5. 核心设计与技术方案

### 5.1 就绪状态模型 `ReadinessState`

进程内状态（不落库）：

| 字段 | 含义 |
|---|---|
| `ready` | 业务是否可处理依赖索引的请求 |
| `degraded` | 是否"可用但存在已记录的非阻断问题" |
| `reason` | 未就绪 / 降级原因 |
| `updatedAt` | 最近一次状态变更时间 |

对外状态映射（C 阶段状态接口沿用）：`ready=false → NOT_READY`；`ready=true && degraded → DEGRADED`；否则 `READY`。

### 5.2 业务就绪门闸

- **实现位置**：`BusinessReadinessInterceptor implements HandlerInterceptor`（Spring MVC 拦截器层），由 `BusinessReadinessConfig implements WebMvcConfigurer` 注册。
- **拦截范围**：`/api/**`；**放行**：`/api/health`（Java 自身健康）、`/api/internal/health`（内部 AI 服务状态）。
- **未就绪响应**：抛 `ServiceNotReadyException` → 统一出口返回 `HTTP 503` + `{"error":"SERVICE_NOT_READY","message":"<原因>"}`。
- **选型理由**：所有业务入口都经过同一 DispatcherServlet，拦截器一处实现即可覆盖现有与后续接口，无需在每个 Controller 复制判断，也不必重构 Controller / Service 层。

### 5.3 启动恢复器 `StartupRecoveryService`

- **执行入口**：`implements ApplicationRunner`（Spring Boot 3.5.16）；`AtomicBoolean executed` 保证一次启动只执行一次。
- **固定五阶段**：

```
① readiness.markNotReady("启动恢复进行中")     ← 门闸立即关闭
② DELETING 逐条幂等续删（复用 DocumentService.delete）
③ PENDING 收敛为 FAILED（写入 error_message 原因）
④ READY 全量重建（IndexRebuildAssembler + InternalAiClient.rebuildIndex）
⑤ 复核计数并更新就绪状态
```

**DELETING 续删**：直接复用 `DocumentService.delete(id)`，顺序天然为 **Python 索引 → 数据库行（级联 Chunk）→ 本地文件**；`deleted=false`（索引本不存在）与 `DocumentNotFoundException`（记录已不在）均视为幂等成功；单条失败写入 `deletingFailures` 并继续处理其余文档，该文档保留 DELETING 状态、Chunk 与文件。

**PENDING 收敛**：`updateStatus(id, FAILED, PENDING_FAILED_REASON, now)`，原因写入既有 `documents.error_message`（**未改 Schema**）：`启动恢复：应用启动时该文档仍处于 PENDING（上次处理未完成），已收敛为 FAILED，可删除后重新上传`。只有影响行数 = 1 才算收敛成功。

**READY 重建与计数校验**：重建响应必须满足 `document_count` / `chunk_count` / `index.chunk_count` 与本地预期逐项相等，`faiss_ready` / `bm25_ready` 必须等于 `chunkCount > 0`，`index_built` 必须为 true；任一不符即判失败。

**就绪状态判定**：

| 情况 | 结果 |
|---|---|
| 索引重建失败 / 计数不一致 / 数据组装失败 | `markNotReady(...)`（门闸关闭） |
| PENDING 收敛失败 | `markNotReady(...)` |
| 仅 DELETING 续删失败（索引本身正确） | `markDegraded(...)`（门闸打开但标记降级） |
| 全部成功 | `markReady()`（reason = "启动恢复完成"） |

### 5.4 `@ConditionalOnBean(ReadinessState.class)` 的说明

`@WebMvcTest` 切片测试只装配 MVC 组件，不装配 `@Component` 的 `ReadinessState`；若无条件注册拦截器，`HealthControllerTest` / `InternalAiControllerTest` 的上下文会启动失败。该条件让门闸只在完整应用上下文中生效——生产环境 `ReadinessState` 恒存在，门闸恒生效；切片测试不受影响。

---

## 6. 关键实现与文件清单

| 文件 | 职责 |
|---|---|
| `.../service/ReadinessState.java` | 就绪 / 降级 / 原因 / 更新时间，四种状态写入方法 |
| `.../service/exception/ServiceNotReadyException.java` | 未就绪异常 |
| `.../config/BusinessReadinessInterceptor.java` | `preHandle` 判定，未就绪抛异常 |
| `.../config/BusinessReadinessConfig.java` | 注册拦截器（`/api/**` + 放行清单 + `@ConditionalOnBean`） |
| `.../service/StartupRecoveryService.java` | 五阶段恢复、`RecoveryReport` 结果快照、`AtomicBoolean` 守卫 |
| `.../controller/DocumentExceptionHandler.java` | 新增 `ServiceNotReadyException → 503` |
| `java-backend/src/test/java/com/localrag/StartupRecoveryServiceTest.java` | 16 项集成测试（真实 SQLite + 临时文档目录 + Mock Python） |
| `.../StartupRecoveryUnitTest.java` | 10 项 Mockito 测试（失败隔离、更新失败、Python 不可用、组装异常、计数不一致、重复触发） |
| `.../BusinessReadinessGateTest.java` | 7 项门闸测试（503 语义、健康放行、就绪后可用、降级可用、失败保持关闭） |
| `.../support/MockPythonServer.java` | 新增 `rebuildRequests` 计数 |
| `.../DocumentUploadPythonDownTest.java` | 唯一必要的既有测试适配（见 §9） |

---

## 7. 测试方案与验证结果

**命令**：

```powershell
mvn -B "-Dmaven.repo.local=D:\GraduationProject\LocalRAG\.tmp\m2-3c1" -f java-backend\pom.xml test
```

**结果**：本阶段新增 **33 项**，累计 **130 项全部通过**（97 + 33），BUILD SUCCESS。后续 C 阶段累计至 162 项。

**关键场景覆盖（对应任务要求 A–E）**

| 要求 | 测试方法 |
|---|---|
| READY 重建 / 多文档 / 空集合 | `readyDocumentsAreRebuiltOnRecovery`、`recoveryReportListsDocumentsForDiagnostics`、`emptyReadySetRebuildsEmptyIndex` |
| FAILED / PENDING / DELETING 不进索引 | `failedDocumentIsExcludedFromRebuild`、`pendingDocumentIsConvergedToFailedAndExcluded`、`deletingDocumentIsContinuationDeletedAndExcluded` |
| PENDING → FAILED 且写明原因 | `pendingDocumentIsConvergedToFailedAndExcluded`（校验 `error_message`） |
| 收敛后可由现有删除接口删除 | `convergedFailedDocumentCanBeDeletedThroughExistingApi`（真实 `DELETE /api/documents/{id}`） |
| PENDING 更新失败不假装成功 | `pendingUpdateFailureKeepsNotReady`、`pendingDatabaseExceptionKeepsNotReady` |
| DELETING 续删（索引 → DB → 文件） | `deletingDocumentIsContinuationDeletedAndExcluded` |
| DELETING 失败保留行与文件、进入降级 | `deletingFailureKeepsRowAndFileAndMarksDegraded` |
| DELETING 索引不存在时幂等 | `deletingWhenIndexAlreadyAbsentIsIdempotent`、`alreadyDeletedDocumentIsTreatedAsSuccess` |
| 单条 DELETING 失败不阻断其他 | `deletingFailureDoesNotStopOtherDocuments`（Mockito，verify 两条均被调用） |
| 未就绪时业务被拦（检索/上传/删除） | `notReadyBlocksDocumentEndpoints`、`notReadyBlocksUpload` |
| 健康检查放行 | `healthEndpointsRemainReachableWhileNotReady`、`staticAssetsAndHealthAreNotAffectedByRecovery` |
| 就绪 / 降级后业务可用 | `businessEndpointsAvailableAfterRecoverySucceeds`、`degradedStateStillAllowsBusiness` |
| 恢复失败保持关闭 | `failedRecoveryKeepsGateClosed`、`rebuildFailureKeepsNotReady`、`countMismatchKeepsNotReady` |
| Python 不可用不报成功 | `pythonUnavailableKeepsNotReady` |
| 组装异常不发起重建 | `invalidEmbeddingKeepsNotReadyWithoutRebuild`（并断言 rebuild 请求数 = 0） |
| 一次启动只重建一次 | `repeatedRunDoesNotTriggerSecondRebuild`、`duplicateRunTriggersSingleRebuild` |
| 成功态统计一致 | `readyDocumentsAreRebuiltOnRecovery`、`successfulRecoveryMarksReadyWithSummary` |

**测试隔离**：全部使用独立临时 SQLite（`java-backend/.tmp/phase-3-c-4-5-b/{test-db,test-db-gate}`）与临时文档目录，Python 侧统一 `MockPythonServer`（JDK HttpServer）；未连接真实 Python、未触碰真实数据库与文档目录。

---

## 8. 测试证据索引

| 证据 | 路径 | 说明 |
|---|---|---|
| Java 测试报告 | `java-backend/target/surefire-reports/` | 含 `StartupRecoveryServiceTest`（16）、`StartupRecoveryUnitTest`（10）、`BusinessReadinessGateTest`（7） |
| 测试临时库（隔离） | `java-backend/.tmp/phase-3-c-4-5-b/test-db/`、`test-db-gate/` | 测试运行自动创建，未清理（遵循不清理原则） |
| 测试临时文档 | `java-backend/.tmp/phase-3-c-4-5-b/test-docs/` | 同上 |

> 说明：B 阶段为全自动测试验证，未单独保留运行日志文件；测试结果以 Surefire 报告与本阶段会话实施记录为准（本阶段文档整理时未重跑）。

---

## 9. 设计理由与技术取舍

| 决策 | 理由 | 代价 |
|---|---|---|
| 复用 `DocumentService.delete()` 做 DELETING 续删 | 避免复制一套删除逻辑产生行为分叉；删除顺序（索引 → DB → 文件）与业务删除完全一致 | 需要接受其 `PENDING` 抛 409 的既有约束（恢复器只处理 DELETING，不受影响） |
| 用 `ApplicationRunner` | 上下文已就绪、`InternalAiClient` 与 Repository 可用；实现简单、可测试 | Tomcat 已绑定端口，故必须配门闸（已实现） |
| 门闸放在 MVC 拦截器 | 一处覆盖全部 `/api/**`；不重构 Controller/Service | 需要 `@ConditionalOnBean` 兼容 `@WebMvcTest` 切片测试 |
| DELETING 失败仅降级不关闭服务 | DELETING 文档已被排除在索引之外，索引正确性不受影响；若因此永久关闭服务，用户将无法通过 API 查看或重试删除 | 属于策略细化，需在阶段报告中显式声明（已声明） |
| PENDING 收敛写 `error_message` 而非新增字段 | 不修改 Schema 即可保留原因 | 原因占用既有错误信息字段 |
| 不自动重试、无后台线程 | 个人项目级取舍：失败原因记录后由下次启动重试 | 单次启动内失败不恢复 |
| `DocumentUploadPythonDownTest` 增加 `readiness.markReady()` | 该用例原本验证"上传时 Python 不可达 → 502 + FAILED + 保留文件"；新门闸下启动恢复失败会先返回 503，使原验证目标不可达。置为就绪后模拟"启动时 Python 可用、之后不可用"的真实场景 | 属最小必要测试适配，未削弱生产逻辑 |

---

## 10. 局限性与遗留问题

1. **DELETING 失败 → DEGRADED 分支当时仅有 Mock 覆盖**：B 阶段用 `MockPythonServer` 构造；真实独立进程验证留待 D 阶段，D 阶段亦未构造该失败场景（详见 [D 阶段报告](./PHASE-3-C-4-5-D-REAL-PROCESS-RECOVERY.md) 与总报告 §12）。
2. **状态不可见**：`ReadinessState` 与 `RecoveryReport` 仅在内存与日志中，前端/运维无法查询——由 C 阶段补足。
3. **恢复为同步执行**：大库（数千 Chunk）会拉长"Java 启动完成 → 业务可用"的间隔，当前无进度上报。
4. **删除后空目录残留**：`DocumentStorage.delete` 只删文件不删目录（D 阶段实测确认），属低风险遗留。
5. **无并发压测**：恢复期并发上传/删除的行为由门闸保证（503），但未做真实并发压测。

---

## 11. 阶段验收结论

**PASS**

依据：

1. 五阶段恢复按序实现，DELETING 复用业务删除（未复制逻辑），PENDING 收敛写既有字段，READY 重建复用 A 阶段能力。
2. 门闸集中在 MVC 拦截器，未就绪统一 `503 SERVICE_NOT_READY`，健康检查放行，恢复失败保持关闭、成功后开放、DELETING 残留降级可用。
3. 失败语义明确：Python 不可用 / 数据异常 / 计数不一致 → 未就绪；单条 DELETING 失败 → 隔离 + 降级 + 下次重试；无自动重试、无后台线程、无索引落盘。
4. 33 项新增测试全部通过，累计 130 项无回归；全部使用隔离临时数据。
5. 未触碰 Schema、Python 生产代码、前端与真实数据库；未新增索引状态接口（留给 C 阶段）。

---

## 12. 对后续阶段的影响

- **C 阶段**依赖本阶段的 `ReadinessState` 与 `RecoveryReport`：C 阶段在其上新增 `GET /api/index/status`，并把 `/api/index/status` 追加进门闸放行清单。
- **D 阶段**在真实 Java JVM 进程中验证本阶段的恢复器：D-1 的日志即 `启动恢复：DELETING 文档 xxx 续删完成` → `启动恢复：PENDING 文档 xxx 已收敛为 FAILED` → `启动恢复完成：DELETING 续删 1 个、PENDING 收敛 1 个、重建索引 1 个文档 / 3 个 Chunk`。
- **PHASE 4**：问答链路必须在"索引已就绪"时才能工作，本阶段的门闸与恢复器是 PHASE 4 的运行时前提。

---

## 相关文档

- [PHASE 3 开发日志（总报告）](./PHASE-3-DEVELOPMENT-LOG.md)
- [A 阶段：索引重建通信](./PHASE-3-C-4-5-A-INDEX-REBUILD-COMMUNICATION.md)
- [C 阶段：失败隔离与状态可见性](./PHASE-3-C-4-5-C-FAILURE-ISOLATION-AND-STATUS.md)
- [D 阶段：真实进程重启与恢复验证](./PHASE-3-C-4-5-D-REAL-PROCESS-RECOVERY.md)
