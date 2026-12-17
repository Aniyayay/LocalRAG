# PHASE 6-D-2 实施步骤记录

> 阶段：PHASE 6-D-2（正式实施）
> 用途：按**实际执行顺序**记录每一步动作、判定依据与中间结果；包含失败、返工与自我纠错。
> 原则：未真实执行的事项不写入；被推翻的中间结论明确标注。

---

## 0. 总览

| 序号 | 步骤 | 结果 |
| --- | --- | --- |
| S-0 | 只读核查：读 4 篇 6-D 文档 + Java 配置/客户端/异常/测试约定 + Python 接口契约 | 完成 |
| S-1 | 核查发现登记（与准备文档的差异、既有测试约束） | 完成 |
| S-2 | 设计：配置优先级、代理冲突、一致性流程、QA READY 判定、启动对齐 | 完成 |
| S-3 | Java 基线测试（离线） | **305 项 OK / 1 跳过** |
| S-4 | 新增 6 个领域异常 + 配置属性 + 配置仓库 + 设置快照 | 完成 |
| S-5 | 新增 4 个 Python 侧 DTO + `InternalAiClient` 3 个方法 | 完成 |
| S-6 | 新增状态快照 / 状态服务 / 切换服务 / 启动对齐服务 | 完成 |
| S-7 | 新增 Controller + 异常处理器 + 门闸放行 | 完成 |
| S-8 | 主代码编译（`mvn -o compile`） | 通过 |
| S-9 | 扩展 `MockPythonServer`（纯增量）+ 测试编译 | 通过 |
| S-10 | 新增 6 个测试类（47 用例）并逐个跑通 | 通过（含 3 次返工，见 S-11/S-12/S-13） |
| S-11 | 返工 F-1：`Properties.store` 转义 → 改扁平写入 | 已修正 |
| S-12 | 返工 F-3：回滚时误判"文件回滚失败" → 按生效配置判定 | 已修正 |
| S-13 | mock 保真度：不可达时 `models` 应为 null | 已修正 |
| S-14 | Java 全量回归 + Python 全量回归 | 352 OK / 517 OK |
| S-15 | 真实响应形状契约测试（用 6-D-1 真实采样 + 本次真实不可达采样） | 4 项 PASS |
| S-16 | 交付度量与报告 | 完成 |

---

## S-0 只读核查（实施前）

### 已读文档

- `docs\PHASE-6\PHASE-6-D-IMPLEMENTATION-PREPARATION.md`
- `docs\PHASE-6\PHASE-6-D-1-IMPLEMENTATION-REPORT.md`
- `docs\PHASE-6\PHASE-6-D-1-TEST-REPORT.md`
- `docs\PHASE-6\PHASE-6-D-1-STEP-RECORDS.md`

### 已读代码（Java）

| 关注点 | 结论 |
| --- | --- |
| 配置加载方式 | Spring `application.properties` + 命令行 `--localrag.*`；`@ConfigurationPropertiesScan` 已启用，新增 record 自动绑定 |
| 数据源 | `DatabaseConfig`（HikariCP，最大 1 连接，`busy_timeout=5000`） |
| 内部 AI 客户端 | `InternalAiClient`：`RestClient` + 先取 String 再 Jackson 解析；`translate()` 把非 2xx 映射为 `InternalAiHttpException`（**保留上游状态码**） |
| 异常出口 | `InternalAiExceptionHandler`（502/504）、`DocumentExceptionHandler`（400/404/409/413/422/503）、`ChatController` 薄壳 |
| 就绪判定 | `ReadinessState` 仅由 `StartupRecoveryService`（`ApplicationRunner`）驱动；`/api/index/status` 读它 |
| Python `health.status` 用途 | 全仓库仅 `InternalAiController` 透传展示，**不参与就绪判定** |
| 门闸 | `BusinessReadinessConfig` 拦截 `/api/**`，放行 3 个只读状态路径 |
| 测试约定 | `@SpringBootTest` + `@AutoConfigureMockMvc` + 静态 `MockPythonServer` + `@DynamicPropertySource` 指向 `.tmp/...`；`@WebMvcTest` 切片会加载 `@RestControllerAdvice` |

### 已读代码（Python，仅核对契约，未修改）

| 契约 | 实际 |
| --- | --- |
| `GET /internal/ollama/status` | `{config{baseUrl,model,useProxy,proxyMode,proxySource,valid,errors,warnings}, state, reachable, version, proxyMode, selectedModel, selectedModelInstalled, models[]|null, modelCount|null, reason, errorKind, checkedAt}` |
| `GET /internal/ollama/precheck` | `{qaReady, checks[{name,ok,detail,...}], reason, model, showSupported, note, config, checkedAt}` |
| `PUT /internal/ollama/model` | 请求 `{model}`；成功 `{model, previousModel, appliedAt, persisted:false, verified{tags,show}}`；失败 422/409/503/502 + `{detail,error}` |

---

## S-1 核查发现（与准备文档的差异，先报告再实施）

| # | 发现 | 影响 | 处理 |
| --- | --- | --- | --- |
| A-1 | 准备文档 §5.3.1 写 `POST /internal/ollama/model`，但 6-D-1 实际实现是 **`PUT`**（其任务明确规定 PUT） | 若按准备文档写 POST 会 405 | **以实际代码为准**用 PUT；在本报告与实施报告中登记该差异 |
| A-2 | 准备文档 §5.3.2 的 `/api/ollama/status` 含 `lifecycle{ownedStatus,pid,managedByLauncher}`（读启动器 `launcher-state.json`） | 属启动器职责 | **本轮不实现**（授权 D-2-3 未要求进程归属）；登记为 6-D-4/6-D-5 对接项 |
| A-3 | 准备文档 §5.2 提到配置键 `localrag.launcher.state-path` | 同上 | 未实现，登记 |
| A-4 | 既有测试用三参数替身替换 `OllamaChatClient`、用 `patch(urlopen)` 拦截；`@WebMvcTest` 会加载所有 `@RestControllerAdvice` | 新增 advice 必须无依赖，否则切片测试失败 | 新增 `OllamaExceptionHandler` **无构造依赖**；未改任何既有客户端签名 |
| A-5 | `application.properties` 若给 `localrag.ollama.*` 设默认值，会让 Spring 属性层永远有值，压住配置文件里的用户选择 | 会让"D-2-1 持久化"失效 | **不添加这些默认键**，默认值放在 `OllamaConfigStore` 常量里 |

**没有需要超出授权范围修改的文件**，因此继续实施。

---

## S-2 设计要点（决策与理由）

| 决策 | 选择 | 理由 |
| --- | --- | --- |
| 配置读取位置 | 新建 `service\OllamaConfigStore`（唯一读写入口） | 单一职责；便于单元测试（纯文件系统） |
| Spring 侧绑定 | 新建 `config\OllamaConfigProperties`（全字段可空） | 表达"仅显式覆盖"，不污染默认值 |
| 优先级 | Spring > env > file > default | env 高于 file 与 6-D-1（Python）保持一致；启动器会"读文件→注入 env"，不会冲突 |
| 配置文件位置 | `localrag.config.path`，缺省 `${user.dir}/config/localrag.properties` | 便携版 `user.dir` = 便携根（启动器设置工作目录）→ 正好是 `<便携根>\config\` |
| 文件写入格式 | 扁平 `key=value`（自实现），读取用 `Properties.load` | `Properties.store` 会把 `:` 转义成 `\:`，启动器（PowerShell）逐行解析会读错（F-1） |
| 原子性 | 临时文件 + `ATOMIC_MOVE`，退化 `REPLACE_EXISTING` | 与 `state.json` 同策略 |
| 一致性互斥 | `ReentrantLock(fair)` + `tryLock(30s)` | 无需事务/队列；等待超时返回 409，绝不并发交错 |
| 成功判定 | **双重核验**（磁盘 + 独立状态查询）后才 200 | 满足"不允许返回成功却没有证据" |
| 回滚判定 | 以"当前生效配置模型"为准，而非无条件写文件 | 修复 F-3 |
| 启动对齐 | `ApplicationRunner` + `@Order(10)`，异常只记录 | Runner 抛异常会导致启动失败，而 Ollama 不可用不得阻断启动 |
| 快速跳过的条件 | `配置模型 == Python 启动默认模型（env 或内置）` | 让绝大多数启动与全部既有测试**零额外 HTTP** |
| QA READY | 服务层按 8 条顺序判定，第一条不满足即原因 | 满足"严格区分 8 项事实"，避免 tags 成功即 READY |
| 门闸 | 放行 `/api/ollama/**` | 恢复中/失败时也要能观察；切换不碰业务数据 |

---

## S-3 Java 基线

```
mvn -o -B test  →  Tests run: 305, Failures: 0, Errors: 0, Skipped: 1  →  BUILD SUCCESS（38.2 s）
```

（离线模式可用：`~/.m2` 已具备全部依赖与插件。）

---

## S-4 配置层实现

- 6 个领域异常（`service\exception\Ollama*Exception`）：Validation / ModelNotFound / Unavailable /
  SwitchBusy / Persistence（带 `rolledBack`）/ Consistency。
- `config\OllamaConfigProperties`：`baseUrl / model / proxyMode / proxyEnabled`（全可空）。
- `service\OllamaSettings`：生效值 + 来源 + errors + warnings + 配置路径 + 文件存在标志。
- `service\OllamaConfigStore`：`resolve()` / `persistModel()` / `readPersistedModel()` +
  `normalizeBaseUrl/normalizeModel/normalizeProxyMode/normalizeProxyEnabled`（包内可见，供单测）。

代理冲突检测：同一层 **同时**给出 MODE 与 ENABLED 且矛盾 → 记 error + 回退默认 `system`（不静默选一个）。

---

## S-5 客户端层实现

- 4 个 DTO：`InternalOllamaStatus`（含嵌套 `OllamaConfigView`/`OllamaModelInfo`）、`InternalOllamaPrecheck`
  （含嵌套 `PrecheckItem`）、`OllamaModelSwitchRequest`、`InternalOllamaModelSwitchResult`。
  全部 `@JsonIgnoreProperties(ignoreUnknown = true)` —— 与既有 DTO 风格一致，容忍 Python 侧新增字段。
- `InternalAiClient` +3 常量 +3 方法 +3 校验方法，**未改任何既有方法**。

---

## S-6 服务层实现

- `OllamaStatusSnapshot`（5 个区块的响应 record）。
- `OllamaModelSwitchService`（一致性流程，见实施报告 §4）。
- `OllamaModelSyncService`（启动对齐，`ApplicationRunner`，绝不抛异常）。
- `OllamaStatusService`（聚合 + `firstBlockingReason` 8 条判定；失败隔离：Python 不可用仍 200）。

---

## S-7 接口层与门闸

- `OllamaController`：`GET /api/ollama/status`、`PUT /api/ollama/model`（薄壳，`@RequestBody(required=false)`）。
- `OllamaExceptionHandler`：6 个 handler → 400/409/422/503/500/500，**无构造依赖**（A-4）。
- `BusinessReadinessConfig`：放行路径追加 `/api/ollama/**`。

---

## S-8 主代码编译

```
mvn -o -B -q compile  →  exit 0
```

---

## S-9 扩展 MockPythonServer（纯增量）

新增 3 个 context、可配置 `/internal/health` 响应体、Ollama 相关字段与 `reset()` 复位、
按模型的切换策略（`ModelSwitchPolicy`），以及两个 JSON 构造器。

**既有 6 个 context 与字段未改**；`reset()` 只追加新字段复位（原有复位语句保持原样）。

随后 `mvn -o -B -q test-compile` → exit 0。

---

## S-10 ~ S-13 测试编写与三轮返工

### 首轮 `OllamaConfigStoreTest`（19 项）：2 项失败

| # | 现象 | 定位 | 处理 |
| --- | --- | --- | --- |
| F-2 | `noConfigFileFallsBackToDefaults` 断言路径失败：期望相对、实得绝对 | `resolve()` 有意返回绝对路径 | 改测试（`toAbsolutePath().normalize()`） |
| F-1 | `persistModelCreatesFileAndPreservesOtherKeys` 断言 `model=deepseek-r1:7b` 失败 | 实测生成的文件是 `model=deepseek-r1\:7b`：`Properties.store` 转义冒号 | **改实现**：自实现扁平写入；并删掉不再使用的 `Writer` 导入 |

修正后 19 项全通过。

### 首轮 `OllamaModelSwitchConsistencyTest`（10 项）：1 项失败

| # | 现象 | 定位 | 处理 |
| --- | --- | --- | --- |
| F-3 | `persistFailureRollsBackRuntime` 期望 `CONFIG_PERSIST_FAILED`，实得 `CONSISTENCY_BROKEN` | 回滚无条件下写文件；当"持久化失败"本身是目录不可写导致时，文件回滚必然也失败 → 被误判为不可恢复 | **改实现**：回滚前先看"当前生效配置模型"；已是旧模型则不写，写入后再解析确认 |

修正后 10 项全通过。

### 首轮 `OllamaStatusAggregationTest`（10 项）：1 项失败

| # | 现象 | 定位 | 处理 |
| --- | --- | --- | --- |
| mock 保真度 | `unreachableOllama...` 断言 `models.listAvailable=false`，实得 true | mock 在"不可达"时仍拼出 models 数组；真实 Python 不可达时根本不查 `/api/tags`（`models=null`） | **改 mock**：`!reachable || tagsFailed` → `models=null` |

修正后 10 项全通过。

### 其余测试类

`OllamaStatusPythonDownTest`（3）、`ApplicationReadyQaReadyDecouplingTest`（1）首轮即通过。

---

## S-14 全量回归

| 套件 | 结果 |
| --- | --- |
| Java `mvn -o -B test` | **352 项，0 失败，1 跳过**，BUILD SUCCESS（36.0 s） |
| Python `unittest discover` | **517 项 OK**（14.3 s） |

Java 计数核对：305（基线）+ 19 + 10 + 10 + 3 + 1 + 4（契约）= **352** ✓

---

## S-15 真实响应形状契约验证 + 环境变更（如实记录）

### S-15.1 采集时发现 Ollama 已被停止

用 PHASE 6-D-1 的只读脚本重新采集真实响应时得到：

```
status.state = UNREACHABLE | version = None | modelCount = None
precheck.qaReady = False | showSupported = None
reason = "Ollama 请求超时（/api/version）：timed out" | errorKind = timeout
```

核对：`Get-Process ollama*` → **0 个进程**；11434 **未监听**；`/api/version` 连接失败。

**本阶段未执行任何会停止 Ollama 的命令**（本轮命令仅限文件读写、`mvn`、`py_compile`、`unittest`、
只读 HTTP 探测字）。停止触发者无法从本机确定 → 如实记录为"外部停止，触发者未知"。

### S-15.2 因此改为双样本契约测试

1. **REACHABLE 真实样本**：取自 PHASE 6-D-1 对真实 Ollama 0.40.21 的采集（3 个模型、version 0.40.21、
   4 项预检查全 true），原文嵌入 `InternalOllamaContractTest`。
2. **UNREACHABLE 真实样本**：本轮实测（`models=null`、`errorKind=timeout`），同样原文嵌入。

结果：`InternalOllamaContractTest` 4 项 PASS —— 证明 Java DTO 能读懂真实响应的字段名/可空性。

---

## S-16 交付度量

见《PHASE-6-D-2-IMPLEMENTATION-REPORT.md》§2（19 个新增主代码 + 2 个修改主代码 + 6 个新增测试 + 1 个修改测试，
逐文件给出字节数、行数、SHA-256）。

---

## 17. 自我纠错清单

| # | 问题 | 说明 |
| --- | --- | --- |
| 1 | 改动前 SHA 未记录 | `InternalAiClient.java`、`BusinessReadinessConfig.java`、`MockPythonServer.java` 在改动前只记了字节/行数，**没有记 SHA**；已在实施报告 §2.2 明确标注"未记录"，不做任何事后推算 |
| 2 | 报告初稿笔误 | 测试报告初稿把 `OllamaStatusPythonDownTest` 写成 `helpers\...`、把 `restartedStoreSeesPersistedModel` 写错名；复核后已改正 |
| 3 | 首轮设计缺陷 | 回滚逻辑（F-3）与文件写入格式（F-1）都是**实现层真实缺陷**，由测试暴露并修正，不是放宽断言 |
| 4 | mock 保真度 | 状态 JSON 在不可达时未置 `models=null`，与真实实现不符，已修正 |

---

## 18. 未执行 / 未验证（与本轮边界一致）

| 项 | 说明 |
| --- | --- |
| 未修改 | Vue 前端、BAT/PS 启动器、SQLite 结构与数据、`pom.xml`、`application.properties`、Python 源码 |
| 未执行 | 数据库迁移；模型下载/删除/拉取；调用真实生成接口；启动或停止 Ollama/Java/Python/Vite 服务 |
| 未打包 | `target\localrag-backend-0.1.0.jar` 仍为 6-B-3 产物（`C18CDC69…`），**不含本阶段代码**；重新打包属 6-D-4/6-E |
| 未验证 | 真实 Ollama 端到端、Java↔真实 Python 端到端、前端消费、启动器注入环境变量后的行为（见测试报告 §6） |
