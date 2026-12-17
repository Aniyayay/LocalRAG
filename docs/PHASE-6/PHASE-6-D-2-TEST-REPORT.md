# PHASE 6-D-2 测试报告

> 阶段：PHASE 6-D-2
> 结论：**PASS（范围内）**
> Java：**352 项全部通过**（0 失败；1 项跳转为既有 `RealPythonIntegrationTest`，需真实 Python 服务）
> Python：**517 项全部通过**（确认 PHASE 6-D-1 未受影响）
> 编写时间：2026-12-14

---

## 1. 测试环境

| 项 | 值 |
| --- | --- |
| JDK | Oracle JDK **21.0.8**（`D:\develop\java-jdk21`，`JAVA_HOME` 已设置） |
| 构建 | Apache Maven **3.9.4**，离线模式 `mvn -o`（本地仓库已具备依赖） |
| Spring Boot | 3.5.16（未新增任何依赖） |
| 测试框架 | JUnit 5 + Spring Boot Test（`@SpringBootTest`/`@AutoConfigureMockMvc`）+ JDK `HttpServer` 桩 |
| Python | CPython 3.13.5（`.venv`），`python -m unittest discover -s tests` |
| 隔离 | 数据库/文档目录/配置文件均指向 `java-backend\.tmp\phase-6-d-2\<用例组>\<uuid>`，不触碰 `data\localrag.db` |

**离线原则**：Java 测试全部通过 `MockPythonServer` 与纯文件系统完成，
**不连接真实 Ollama、不启停任何服务、不调用 `/api/generate` `/api/chat` `/api/pull` `/api/delete`**。

---

## 2. Java 测试结果（总计 352 项）

### 2.1 基线对照

| 轮次 | 用例数 | 失败 | 跳过 | 结果 |
| --- | --- | --- | --- | --- |
| 实施前基线（本轮 S-0 实测） | **305** | 0 | 1 | BUILD SUCCESS（38.2 s） |
| 实施后（最终） | **352** | 0 | 1 | BUILD SUCCESS（36.0 s） |
| 新增 | **47** | — | — | 全部通过 |

### 2.2 新增用例分布

| 测试类 | 用例数 | 覆盖点 |
| --- | --- | --- |
| `service\OllamaConfigStoreTest` | **19** | 无文件/已有文件/损坏文件/非法字段/优先级/代理冲突/原子写入/写入失败/重启恢复/归一化 |
| `OllamaModelSwitchConsistencyTest` | **10** | 一致性 6 类场景 + 校验 + 状态联动 |
| `OllamaStatusAggregationTest` | **10** | Q&A READY 八条件逐项 + Application READY 解耦 |
| `OllamaStatusPythonDownTest` | **3** | Python 不可用、门闸放行、Java 健康不受影响 |
| `ApplicationReadyQaReadyDecouplingTest` | **1** | Python 健康 degraded（Ollama 不可达）时应用仍 READY |
| `client\InternalOllamaContractTest` | **4** | 用**真实 Python 响应样本**验证 DTO 映射 |

### 2.3 逐项覆盖授权测试清单

#### （1）配置测试

| 授权要求 | 用例 | 结果 |
| --- | --- | --- |
| 首次无配置文件 | `noConfigFileFallsBackToDefaults` | PASS |
| 已有配置文件读取 | `existingConfigFileIsRead` | PASS |
| 配置文件损坏 | `corruptConfigFileIsWarnedAndIgnored`（`\uZZZZ` 触发 `IllegalArgumentException`） | PASS |
| 字段非法（URL / 模型 / 代理） | `invalidUrlIsReportedAndFallsBack`、`invalidModelIsReportedAndFallsBack`、`invalidProxyModeIsReportedAndFallsBack` | PASS |
| 原子写入成功 | `persistModelCreatesFileAndPreservesOtherKeys`（另断言无 `.tmp` 残留）、`persistModelCreatesMissingParentDirectories` | PASS |
| 写入失败 | `persistModelFailsWhenParentIsAFile`（父路径被换成普通文件） | PASS |
| 重启后读取到持久化模型 | `restartedStoreSeesPersistedModel`（新建 store 实例读取同一文件） | PASS |
| 优先级（Spring > env > file） | `springPropertyBeatsEnvAndFile`、`envBeatsFile` | PASS |
| 代理 MODE/ENABLED 冲突 | `conflictingEnvProxyModeAndEnabledIsReported`、`conflictingSpringProxyIsReported`、`proxyEnabledAloneIsAccepted` | PASS |

#### （2）一致性测试

| 授权要求 | 用例 | 结果 |
| --- | --- | --- |
| Python 成功 + 持久化成功 | `pythonSuccessAndPersistSuccess`（断言 `verified=true`、文件内容、只调用一次 Python） | PASS |
| Python 失败 | `pythonFailureLeavesConfigUntouched`（422）、`pythonUnavailableMapsTo503`、`pythonBusyMapsTo409` | PASS |
| 持久化失败 | `persistFailureRollsBackRuntime` | PASS |
| Python 成功但持久化失败后的回滚 | 同上：断言 Python 收到 `[新模型, 旧模型]`，运行时回到旧模型 | PASS |
| 回滚失败 | `rollbackFailureReportsConsistencyBrokenAndBlocksQaReady` | PASS |
| 并发模型修改 | `concurrentSwitchesKeepRuntimeAndPersistedInSync`（2 线程同时切换，结束后运行时==持久化，且两次请求都被串行执行） | PASS |
| 异常时不得误报成功 | 所有失败用例均断言非 2xx；400/409/422/503/500 分别对应明确错误码；成功用例必须有 `verified=true` 双重证据 | PASS |

#### （3）状态聚合测试

| 授权要求 | 用例 | 结果 |
| --- | --- | --- |
| Ollama 不可连接 | `unreachableOllamaIsReportedAndQaReadyIsFalse` | PASS |
| tags 读取失败 | `tagsFailureIsDistinctFromEmptyList`（`listAvailable=false`、`count=null`、`installed=null`） | PASS |
| 模型列表为空 | `emptyModelListIsNotQaReady`（`listAvailable=true`、`count=0`） | PASS |
| 配置模型不存在 | `configuredModelMissingIsNotQaReady` | PASS |
| show 失败 | `showFailureIsNotQaReady`、`tagsSuccessAloneIsNotQaReady`（showSupported=false） | PASS |
| 完整预检查通过 | `fullPrecheckPasses`（8 项字段断言，`qa.ready=true`） | PASS |
| Application READY 但 Q&A 不 READY | `applicationStaysReadyWhileQaIsNotReady`（`/api/index/status.ready=true` + `qa.ready=false` 同测） | PASS |
| Ollama 不可用时文档管理健康 | 同上（`/api/documents` 200、`/api/health` 200） | PASS |
| 运行时与配置不一致 | `runtimeModelMismatchIsNotQaReady` | PASS |
| 配置非法 | `invalidConfigIsReportedAndBlocksQaReady` | PASS |

#### （4）解耦与门闸

| 用例 | 断言 | 结果 |
| --- | --- | --- |
| `degradedPythonHealthIsPassedThroughButDoesNotAffectApplicationReadiness` | `/api/internal/health` 透传 `status=degraded`、`ollama.reachable=false`；同时 `/api/index/status.ready=true`、`/api/health.status=ok`、`/api/documents` 200、`qa.ready=false` | PASS |
| `ollamaEndpointsBypassBusinessReadinessGate` | Python 不可用 → 恢复失败 → `/api/documents` **503 SERVICE_NOT_READY**，而 `/api/ollama/status` **200** | PASS |
| `javaHealthStaysOkEvenWhenPythonIsDown` | `/api/health` 200 `status=ok` | PASS |
| `ollamaStatusStillAnswersWhenPythonIsDown` | `pythonAvailable=false`、`state=UNKNOWN`、`qa.reason` 含"内部 AI 服务不可用" | PASS |

#### （5）契约测试（真实样本）

`client\InternalOllamaContractTest` 使用 **PHASE 6-D-1 对真实 Ollama 0.40.21 采集的原始响应**
（未改写）验证 Java DTO 映射：

| 用例 | 样本来源 | 结果 |
| --- | --- | --- |
| `parsesRealReachableStatus` | 真实 REACHABLE（3 个模型，version 0.40.21） | PASS |
| `parsesRealUnreachableStatusWithNullModels` | 真实 UNREACHABLE（`models=null`、`errorKind=timeout`） | PASS |
| `parsesRealPrecheckResponse` | 真实预检查通过（4 项 checks、`showSupported=true`） | PASS |
| `parsesModelSwitchResult` | 按 Python 契约构造 | PASS |

---

## 3. Python 回归

```
Ran 517 tests in 14.291s
OK
```

与 PHASE 6-D-1 结束时完全一致（517 项，含 113 项 6-D-1 新增）。
本轮**未修改任何 Python 文件**（按修改时间筛查零命中），因此该结果只用于确认"没有被动过"。

---

## 4. 失败与修正记录（本轮共 3 处，全部为真实缺陷/设计问题）

| # | 现象 | 定位 | 处理 |
| --- | --- | --- | --- |
| F-1 | `persistModelCreatesFileAndPreservesOtherKeys` 断言文件含 `localrag.ollama.model=deepseek-r1:7b` 失败：实际文件是 `model=deepseek-r1\:7b` | `java.util.Properties.store` 会把值中的 `:` 转义为 `\:`；而该文件还要被启动器（PowerShell）逐行解析，转义会导致读错值 | **改实现**：放弃 `Properties.store`，改为写扁平 `key=value`（键排序、拒含换行的值），读取仍用 `Properties.load` |
| F-2 | `noConfigFileFallsBackToDefaults` 断言 `configPath` 等于相对路径失败 | `resolve()` 有意返回绝对路径（供排障与跨进程读取） | **改测试**：断言 `configPath.toAbsolutePath().normalize()` |
| F-3 | `persistFailureRollsBackRuntime` 期望 `CONFIG_PERSIST_FAILED`，实得 `CONSISTENCY_BROKEN` | 回滚实现无条件下写配置文件，而"持久化失败"场景下配置文件目录本身不可写 → 文件回滚也失败 → 被误判成"一致性无法恢复" | **改实现**：回滚前先看"当前生效配置模型"，已经是旧模型就不再写文件（失败发生在写入之前，文件根本没被改过）；写入后再重新解析确认 |

三处都不是"为让测试变绿而放宽断言"，而是**暴露并修正了真实实现缺陷**（F-1 影响跨语言可读性，
F-3 会把可恢复场景误报成不可恢复）。

另有 1 处 mock 保真度修正（非产品缺陷）：`MockPythonServer` 的状态 JSON 在"不可达"时仍返回
`models` 数组，与真实 Python（不可达时根本不查 `/api/tags`、`models=null`）不符 →
改为不可达/`ollamaTagsFailed` 时 `models=null`，使 `unreachableOllamaIsReportedAndQaReadyIsFalse` 的断言与真实行为一致。

---

## 5. 真实环境状态（重要，如实报告）

### 5.1 Ollama 在实施期间被**外部**停止

| 时间点 | 观测 |
| --- | --- |
| 本轮开始（13:0x） | `ollama` PID 24180（14:31:59）+ `ollama app` PID 30916；11434 LISTENING；`/api/version` 200 `0.40.21` |
| 本轮结束（13:2x） | **ollama 进程数 = 0**；11434 未监听；`/api/version` 连接失败 |

**本阶段执行的命令**只有：文件读写、`mvn -o test`/`compile`、`py_compile`、`python -m unittest`、
以及只读 HTTP 探测。**没有任何命令启动或停止 Ollama**，也没有对 Ollama 进程发送信号。
停止原因（用户手动关闭 / 系统回收）无法从本机日志确定，故如实标注为"外部停止，触发者未知"。

### 5.2 因此本阶段的"真实联调"是这样完成的

| 联调 | 做法 | 结果 |
| --- | --- | --- |
| 真实响应形状 → Java DTO | 使用 PHASE 6-D-1 对真实 Ollama 0.40.21 采集的 REACHABLE / precheck 原始响应（未改写）做契约测试 | **PASS**（4 项） |
| 真实"不可达"形状 | 本轮重新采集（Ollama 已停止）得到真实 UNREACHABLE 响应，用于同组契约测试 | **PASS** |
| 真实 Python→Java 端到端 | **未执行**：需要同时启动 Python 服务与 Java 服务，属"启停服务"，本轮保守未做（见 §6 N-2） | NOT TESTED |

### 5.3 允许的只读调用记录

对 Ollama 的仅有的 HTTP 调用为 `GET /api/version`、`GET /api/tags`、`POST /api/show`（PHASE 6-D-1 采集契约样本时），
以及本轮的一次 `GET /api/version`（确认已停止）。
**未调用** `/api/generate`、`/api/chat`、`/api/pull`、`/api/delete`；**未下载/删除任何模型**。

---

## 6. 未测试项目（如实声明）

| # | 项 | 原因 | 归属 |
| --- | --- | --- | --- |
| N-1 | 真实 Ollama 下的状态聚合与模型切换 | Ollama 被外部停止；本阶段不允许启动 | 6-D-4 验收（只读复验） |
| N-2 | Java↔真实 Python 服务的端到端（启动两个进程） | 保守解释"不得启停服务"，本轮不改动运行态 | 6-D-4 或授权后单独执行 |
| N-3 | 便携包（重新打包的 jar）中的行为 | 本轮未重新打包（`target` jar 仍是 6-B-3 产物） | 6-D-4 / 6-E |
| N-4 | 前端消费这两个接口 | 授权禁止改前端 | 6-D-3 |
| N-5 | 启动器注入环境变量后的一致性（Java 读 env 分支） | 启动器属 6-D-4；本轮仅用单元测试的注入 env 覆盖该分支 | 6-D-4 |
| N-6 | 多进程并发写同一配置文件 | 便携版单实例，不在范围 | — |
| N-7 | 真实磁盘故障（只读卷、权限拒绝） | 用"父路径是普通文件"模拟写入失败 | 记录 |
| N-8 | `Post /api/ollama/model` 的超大数据/异常 JSON 体 | 属通用 MVC 行为，已由 `{}`/空体/空白名覆盖主要路径 | 记录 |

---

## 7. 复现方式

```powershell
cd D:\GraduationProject\LocalRAG\java-backend

# 全量（352 项，需要 ~36 s）
mvn -o -B test

# 仅本阶段新增（47 项）
mvn -o -B -Dtest='OllamaConfigStoreTest,OllamaModelSwitchConsistencyTest,OllamaStatusAggregationTest,OllamaStatusPythonDownTest,ApplicationReadyQaReadyDecouplingTest,InternalOllamaContractTest' test

# Python 回归（517 项）
cd D:\GraduationProject\LocalRAG
.venv\Scripts\python.exe -m unittest discover -s tests
```
