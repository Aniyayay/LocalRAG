# PHASE 3-C-4-5-C 开发报告：失败隔离与状态可见性

- 项目：`D:\GraduationProject\LocalRAG`
- 历史阶段编号：**PHASE 3-C-4-5-C**
- 文档整理日期：2026-12-08
- 阶段结论：**PASS**
- 上级总报告：[PHASE 3 开发日志](./PHASE-3-DEVELOPMENT-LOG.md)
- 前置阶段：[B 阶段：启动恢复与业务就绪门闸](./PHASE-3-C-4-5-B-STARTUP-RECOVERY-AND-READINESS.md)
- 后续阶段：[D 阶段：真实进程重启与恢复验证](./PHASE-3-C-4-5-D-REAL-PROCESS-RECOVERY.md)

---

## 1. 阶段基本信息

| 项 | 内容 |
|---|---|
| 阶段编号 | PHASE 3-C-4-5-C |
| 阶段主题 | 失败隔离与状态可见性（`GET /api/index/status`） |
| 实施时间 | 2026-12-08（会话实施） |
| 实施性质 | 生产代码新增（Java 侧）+ B 阶段组件的最小观测扩展；Python 生产代码零修改 |
| 阶段验收 | **PASS** |
| 自动化测试 | 32 项（本阶段新增） |

**阶段背景**：B 阶段完成启动恢复与门闸后，`ReadinessState` 与 `RecoveryReport` 只存在于进程内存与日志中，用户无法通过 API 判断"当前索引是否正常、上次恢复为什么失败、降级原因是什么"。C 阶段的唯一目标就是把这两类状态以只读接口暴露出来，同时验证门闸在**完整生产上下文**中确实生效。

---

## 2. 背景与问题

1. **状态无出口**：`ReadinessState.ready/degraded/reason` 与 `RecoveryReport` 只能从 Java 日志观察。
2. **Python 索引状态不可查**：Python 已有 `GET /internal/index/status`，但 Java 侧没有任何调用与暴露。
3. **恢复明细丢失**：`StartupRecoveryService.recover()` 返回 `RecoveryReport` 却未留存，调用方拿不到"上一次恢复了什么"。
4. **验收证据缺上下文级验证**：B 阶段门闸主要靠完整上下文测试与切片测试间接覆盖，缺少"生产装配是否真的注册拦截器"的显式断言。

---

## 3. 阶段目标

1. 新增只读接口 `GET /api/index/status`，统一提供业务就绪状态、恢复阶段、最近一次恢复明细、Python 索引统计。
2. 明确三态语义：`READY` / `DEGRADED` / `NOT_READY`，且**业务状态以 Java `ReadinessState` 为准**，不由 Python 的 `index_built` 推断。
3. Python 不可用时：接口仍可访问、`index_available=false`、统计字段为 `null`（不伪造零值），且**不修改** Java 就绪状态。
4. 该接口在业务未就绪时仍可访问（门闸放行），其余 `/api/**` 继续受控。
5. 在完整 Spring Boot 上下文中证明"生产装配 + 门闸行为"。

**明确不在本阶段范围内**：手动触发重建、手动重试删除、修改文档状态、修改 `ReadinessState` / `RecoveryReport`、后台任务、任何写库操作。

---

## 4. 实施范围

| 类别 | 内容 |
|---|---|
| 新增生产代码 | `service/IndexStatusSnapshot`（响应 DTO，含嵌套 `RecoveryDetail`）、`service/IndexStatusService`（只读组装）、`controller/IndexStatusController`（`GET /api/index/status`） |
| 修改生产代码 | `client/InternalAiClient`（新增 `INDEX_STATUS_PATH` + `indexStatus()` + `validateIndexStatus()`）；`service/StartupRecoveryService`（新增 `RecoveryPhase` 阶段跟踪、`currentPhase()`、`lastReport()`，`RecoveryReport` 增加 `success` / `finishedAt` 两个字段）；`config/BusinessReadinessConfig`（放行清单追加 `/api/index/status`） |
| 新增测试 | `IndexStatusApiTest`（12 项）、`IndexStatusServiceTest`（11 项）、`InternalAiClientIndexStatusTest`（8 项）、`IndexStatusPythonUnavailableTest`（1 项） |
| 测试基础设施 | `support/MockPythonServer` 增加 `/internal/index/status` 上下文与 `indexStatusQueries` 计数；`support/PythonFixtures` 增加 `indexStatusJson(...)` |
| 未修改 | `schema.sql`、`application.properties`、`pom.xml`、Python 生产代码、前端、真实数据库；**B 阶段恢复算法（五阶段顺序与判定条件）未变** |

---

## 5. 核心设计与技术方案

### 5.1 三态语义

| `ReadinessState` | 对外 `status` |
|---|---|
| `ready=true, degraded=false` | `READY` |
| `ready=true, degraded=true` | `DEGRADED` |
| `ready=false` | `NOT_READY` |

接口**始终返回 HTTP 200**：200 只代表"状态查询本身成功"，不代表业务已就绪；业务是否可用看 `status` / `ready` 字段。

### 5.2 响应字段与来源

| 字段 | 来源 | 说明 |
|---|---|---|
| `status` / `ready` / `degraded` / `reason` / `updated_at` | `ReadinessState` | 业务状态的唯一权威来源 |
| `recovery_phase` | `StartupRecoveryService.currentPhase()` | 真实执行进度 |
| `last_recovery_success` / `last_recovery_at` | 最近一次 `RecoveryReport.success / finishedAt` | 未执行过恢复时为 `null` |
| `index_available` / `index_error` | Python 状态查询是否成功 | 失败时 `false` + 异常摘要 |
| `document_count` / `chunk_count` / `faiss_ready` / `bm25_ready` / `index_built` / `embedding_loaded` | Python `GET /internal/index/status` 真实返回 | 不可用时一律 `null`，绝不填 0 |
| `last_recovery.*` | 最近一次 `RecoveryReport` | 含 `ready_documents`、`ready_chunks`、`deleting_succeeded/failed`（含失败清单）、`pending_succeeded/failed`（含失败清单）、`index_rebuilt`、`rebuild_error`、`reason`、`finished_at` |

### 5.3 恢复阶段（`RecoveryPhase`）

```
NOT_STARTED → RECOVERING_DELETING → RECOVERING_PENDING → REBUILDING_INDEX → VERIFYING
            → COMPLETED（indexOk && pendingOk） / FAILED（否则）
```

阶段在**进入该步骤时**赋值，`COMPLETED` 只在索引重建成功且 PENDING 全部收敛后才设置，不提前报告。

### 5.4 Python 状态查询与故障隔离

- `InternalAiClient.indexStatus()` 复用既有 `RestClient` 与 `getJson()` 管道，返回既有 `IndexStatus` DTO（与新接口契约一致：`document_count / chunk_count / faiss_ready / bm25_ready / index_built / embedding_loaded`）。
- 新增 `validateIndexStatus()`：六个字段任一为 `null` 即抛 `InternalAiInvalidResponseException`，避免把结构不完整的响应当成真实状态。
- `IndexStatusService.snapshot()` 捕获所有 `RuntimeException` → `index_available=false` + `index_error`，**不抛给 HTTP 层、不改 `ReadinessState`**。

### 5.5 门闸放行

`BusinessReadinessConfig` 的放行清单由 `{/api/health, /api/internal/health}` 扩展为 `{/api/health, /api/internal/health, /api/index/status}`；其余 `/api/**` 仍受控。

---

## 6. 关键实现与文件清单

| 文件 | 职责 |
|---|---|
| `.../service/IndexStatusSnapshot.java` | 响应 DTO（17 个顶层字段 + 嵌套 `RecoveryDetail` 13 字段），snake_case 映射 |
| `.../service/IndexStatusService.java` | 只读组装：`readiness` + `recoveryService.lastReport()/currentPhase()` + `aiClient.indexStatus()` |
| `.../controller/IndexStatusController.java` | `@GetMapping("/index/status")` |
| `.../client/InternalAiClient.java` | 新增 `INDEX_STATUS_PATH`、`indexStatus()`、`validateIndexStatus()`（既有方法未改动） |
| `.../service/StartupRecoveryService.java` | 新增 `RecoveryPhase` 枚举、`currentPhase()`、`lastReport()`；`RecoveryReport` 增加 `success` / `finishedAt` |
| `.../config/BusinessReadinessConfig.java` | 放行 `/api/index/status` |
| `java-backend/src/test/java/com/localrag/IndexStatusApiTest.java` | 12 项（完整上下文 + MockMvc） |
| `.../IndexStatusServiceTest.java` | 11 项（Mockito，状态映射与失败隔离） |
| `.../client/InternalAiClientIndexStatusTest.java` | 8 项（成功解析 + 5 类失败） |
| `.../IndexStatusPythonUnavailableTest.java` | 1 项（Python 连接拒绝的完整上下文验证） |
| `.../support/MockPythonServer.java`、`PythonFixtures.java` | 测试桩扩展 |

---

## 7. 测试方案与验证结果

**命令**：

```powershell
mvn -B "-Dmaven.repo.local=D:\GraduationProject\LocalRAG\.tmp\m2-3c1" -f java-backend\pom.xml test
```

**结果**：本阶段新增 **32 项**，累计 **162 项全部通过**，BUILD SUCCESS。

> **统计口径说明（重要）**：`162/162` 是 **PHASE 3 的 Java 总测试基线**（66 基线 + A 31 + B 33 + C 32），**不是 C 阶段单独的测试数量**；C 阶段自身新增为 32 项。

**关键场景覆盖**

| 要求 | 测试方法 |
|---|---|
| 路由存在 / READY 快照 | `statusEndpointReturnsReadySnapshotWithPythonStatistics` |
| 三态 | 同上（READY）、`degradedStateAllowsBusinessEndpoints`（DEGRADED）、`statusEndpointReportsNotReadyWithoutFakingSuccess`（NOT_READY） |
| 不返回虚假统计 | `pythonStatusFailureIsIsolatedFromJavaState`（统计为 `null`，状态仍真实） |
| 未就绪时状态接口可访问、业务 503、健康接口可用 | `statusEndpointReachableWhileNotReadyAndBusinessBlocked`、`pythonDownKeepsBusinessClosedButStatusVisible` |
| Python 五类失败隔离 | `httpErrorSurfacesStatus`、`connectionRefusedIsWrapped`、`readTimeoutIsWrapped`、`invalidJsonIsRejected`、`missingFieldsAreRejected`；接口层 `pythonStatusFailureIsIsolatedFromJavaState`、`invalidJsonFromPythonIsIsolated` |
| Python 失败不改 Java 状态 | `pythonFailureDoesNotMutateReadinessState` |
| 恢复明细展示 | `degradedRecoveryShowsDeletingFailures`（DEGRADED + `deleting_failed=1`）、`rebuildFailureShowsFailedPhaseAndReason`（phase=FAILED、`index_rebuilt=false`、`rebuild_error`）、`countMismatchShowsInconsistencyReason``（"不一致"）、`pendingFailureShowsPendingStatistics` |
| 阶段与真实执行一致 | `productionContextWiresReadinessStateAndGate`（启动后 phase=COMPLETED）、`rebuildFailureShowsFailedPhaseAndReason`（失败后 phase=FAILED） |
| 生产装配 + 门闸生效 | `productionContextWiresReadinessStateAndGate`：`ReadinessState` bean 可获取、`BusinessReadinessConfig` bean 存在；配套行为断言见上两行 |

**生产门闸验证（完整 `@SpringBootTest` 上下文，非切片测试）**

| 验证点 | 结果 |
|---|---|
| `ReadinessState` 生产装配 | 通过（`applicationContext.getBean(ReadinessState.class)`） |
| `BusinessReadinessConfig` 注册 | 通过（`getBeansOfType(...)` 非空） |
| NOT_READY 时普通业务接口 | **503** + `SERVICE_NOT_READY` |
| NOT_READY 时 `/api/index/status` | **200** 状态快照 |
| NOT_READY 时 `/api/health`、`/api/internal/health` | 可访问（不被门闸拦截） |
| READY / DEGRADED 时普通业务接口 | 200（放行） |

---

## 8. 测试证据索引

| 证据 | 路径 | 说明 |
|---|---|---|
| Java 测试报告 | `java-backend/target/surefire-reports/` | 22 份文本报告，合计 162 项，0 失败/错误；最新报告时间 2026-12-08 13:26:45 |
| 测试临时库（隔离） | `java-backend/.tmp/phase-3-c-4-5-c/{test-db,test-db-down}` | 测试运行自动创建，未清理 |
| 测试临时文档 | `java-backend/.tmp/phase-3-c-4-5-c/test-docs/` | 同上 |

> 说明：C 阶段为全自动测试验证；测试数量与结果以 Surefire 报告与会话实施记录为准（本次文档整理未重跑）。

---

## 9. 设计理由与技术取舍

| 决策 | 理由 | 代价 |
|---|---|---|
| 状态接口始终返回 200 | 查询本身成功与被查询系统就绪是两件事，混用状态码会让"观察失败原因"变成不可能 | 调用方必须读 `status` 字段而非只看 HTTP 码 |
| 业务状态只认 `ReadinessState` | 避免用 Python 的 `index_built` 推断整个系统就绪（Python 索引正常不代表 Java 启动恢复已完成） | 需要在 Java 侧维护状态机（B 阶段已建） |
| Python 统计不可用时返回 `null` 而非 0 | 0 是"真实空索引"的有效值，伪造会掩盖"Python 不可达" | 前端需要处理 `null` |
| 每次查询实时请求 Python | 状态必须反映当前真实索引，避免缓存陈旧 | 增加一次内部 HTTP 往返 |
| 扩展 `RecoveryReport` 增加 `success` / `finishedAt` | 让"本次恢复是否全部成功"可被外部判读（含 DELETING 清理结果），不把部分失败包装成完全成功 | 记录字段增加，B 阶段测试不受影响 |
| 阶段跟踪放在 `StartupRecoveryService` 内部 | 阶段必须与真实执行点一致，放在外部观测会失真 | 需要在该类内新增 `volatile` 字段 |

---

## 10. 局限性与遗留问题

1. **最近一次恢复记录仅存内存**：进程重启即丢失，只保留最近一次，无历史恢复记录。
2. **每次状态查询都会请求 Python**：无缓存，频繁轮询会带来额外内部请求（当前开销可忽略）。
3. **无鉴权与限流**：接口在当前"本地个人应用"定位下未加保护；若将来暴露到局域网需评估。
4. **`status` 与 `index_*` 可能短暂不一致**：恢复失败（`reason` 指向重建失败）后若 Python 已恢复可达，`index_*` 仍显示真实统计，两者语义不同（历史失败原因 vs 当前可达性）。
5. **阶段为瞬时值**：恢复完成后固定为 `COMPLETED` / `FAILED`，不反映"完成时长"，需结合 `last_recovery_at` 判读。

---

## 11. 阶段验收结论

**PASS**

依据：

1. `GET /api/index/status` 已实现，三态严格由 `ReadinessState` 映射，阶段与恢复明细来自真实执行结果，索引统计来自 Python 真实查询。
2. 未就绪时状态接口仍返回 200 快照、业务仍 503、健康检查仍可用；READY / DEGRADED 下业务正常放行（完整上下文验证）。
3. Python 五类失败被隔离，接口可访问性不受影响，且不篡改 Java 就绪状态；不可用时统计为 `null`。
4. 生产装配与门闸生效有显式断言，不依赖"因为它是 `@Component` 所以必然生效"的文字说明。
5. 32 项新增测试通过，累计 162 项零回归；未触碰 Schema、Python、前端与真实数据；未新增手动恢复/重试接口。

---

## 12. 对后续阶段的影响

- **D 阶段**直接使用本接口作为真实进程验证的观测手段：D-1 断言 `status=READY / document_count=1 / chunk_count=3`，D-5 断言 `NOT_READY / index_available=false / document_count=null / 业务 503`。
- **PHASE 4（问答链路）**可复用本接口做联调观测：问答前的"索引是否就绪"判断、异常排查都依赖该接口。
- **PHASE 5（前端）**可直接消费该接口展示索引状态与服务状态（前端尚未实现，属规划）。

---

## 相关文档

- [PHASE 3 开发日志（总报告）](./PHASE-3-DEVELOPMENT-LOG.md)
- [B 阶段：启动恢复与业务就绪门闸](./PHASE-3-C-4-5-B-STARTUP-RECOVERY-AND-READINESS.md)
- [D 阶段：真实进程重启与恢复验证](./PHASE-3-C-4-5-D-REAL-PROCESS-RECOVERY.md)
