# PHASE 6-D-2 实施报告（Java 配置持久化与 Ollama 状态聚合）

> 阶段：PHASE 6-D-2（正式实施）
> 结论：**PASS（范围内）**
> 测试：Java **352 项全部通过**（基线 305 + 新增 47，0 失败，1 跳过为既有 `RealPythonIntegrationTest`）；
> Python **517 项全部通过**（PHASE 6-D-1 成果未受影响）
> 编写时间：2026-12-14

---

## 1. 目标与实际完成范围

| 编号 | 授权要求 | 实现 | 状态 |
| --- | --- | --- | --- |
| D-2-1 | Java Ollama 配置持久化到 `<便携根>\config\localrag.properties`，Java 唯一写入者、原子写入、不写 SQLite | `service\OllamaConfigStore`（读写 + 校验 + 原子替换） | 完成 |
| D-2-2 | `PUT /api/ollama/model` → 调 Python `PUT /internal/ollama/model`，含 6 类一致性处理 | `service\OllamaModelSwitchService` + `controller\OllamaController` | 完成 |
| D-2-3 | `GET /api/ollama/status` 聚合 Python 两个接口，严格区分 8 项事实 | `service\OllamaStatusService` + `service\OllamaStatusSnapshot` | 完成 |
| D-2-4 | Application READY 与 Q&A READY 解耦 | 核查确认无耦合 + 新增回归测试 + 门闸放行 `/api/ollama/**` | 完成 |
| 四 | 代理配置优先级与 MODE/ENABLED 冲突显式处理 | `OllamaConfigStore.resolveProxy*` | 完成 |

**未包含**（属后续阶段，本轮未做）：前端页面与交互（6-D-3）、启动器注入环境变量与进程管理（6-D-4/6-D-5）、
便携包重新打包（6-D-4/6-E）、Launcher 状态文件读取与进程归属展示（6-D-4/6-D-5）。

---

## 2. 文件清单

### 2.1 新增主代码（19 个）

| 路径（相对 `java-backend\src\main\java\com\localrag\`） | 字节 | 行数 | SHA-256 |
| --- | --- | --- | --- |
| `config\OllamaConfigProperties.java` | 1,255 | 24 | `D71A6DEA49CE375E5395752888883202F53082ABA5A84520D71961BEA3B6A560` |
| `service\OllamaSettings.java` | 2,062 | 50 | `A6AAF70DE36652F28A533357F0D9AB6B16231E6D27EF6B874EC4603CD9243946` |
| `service\OllamaConfigStore.java` | 20,191 | 439 | `48499805DEDE0D1BF3E5A576F6C71A900A433F7C0C78A0A1102C6F12A3AA070D` |
| `service\OllamaStatusSnapshot.java` | 6,037 | 122 | `F865D80A841B94AD7280B3A37C1FD5C8FA641ADB0AD98C15C393FDE9C01ED2A5` |
| `service\OllamaStatusService.java` | 11,201 | 240 | `9CF49F73D744888D5ABCBF5C865E13579146C2DCB4558EA06A05E537F9CFC7DB` |
| `service\OllamaModelSwitchService.java` | 15,267 | 310 | `445932A9665122941293AA2BC64AC85A80736690ECC6F36137AF6C3271D6104C` |
| `service\OllamaModelSyncService.java` | 7,310 | 170 | `8E0A49A3C4F2780FF22467AD10F00A7F201C673494A9B50626A14753EF9220D1` |
| `client\InternalOllamaStatus.java` | 3,031 | 56 | `5BA4DB64B30C9CD797BCC422D95FAFFA6014D10CA1B47D0B65D51B26AEEC1194` |
| `client\InternalOllamaPrecheck.java` | 1,687 | 38 | `AEB1531ACF3D143991E6A8FD491F92EB54E1829942809FEA430EA5B372493D0A` |
| `client\OllamaModelSwitchRequest.java` | 388 | 13 | `7C71F941AC9E172A7C72C403845F33CFACF0236E65A2A193550C4A6B4F71C51B` |
| `client\InternalOllamaModelSwitchResult.java` | 874 | 19 | `A6B03B88879DED60B6F5CC3BEBAF7F59DEF8184257E8A5D0D76813260CACFFC3` |
| `controller\OllamaController.java` | 2,748 | 56 | `1C359301D2F3B891B39E5CB093A570F551205115CA656FF836ED2A104C142568` |
| `controller\OllamaExceptionHandler.java` | 4,035 | 81 | `5F8E70E36864B470F1A1DF6DE50D781AB2058F419969F8DA3659B0A3210F527A` |
| `service\exception\OllamaModelValidationException.java` | 340 | 12 | `EF3D32417CA3E1F6E4B81CBAD671D119CDF474C9520398E5C286B35A36B53E05` |
| `service\exception\OllamaModelNotFoundException.java` | 368 | 12 | `7A4D9B3A96F24E963C0F64637B732B86203FD6D36458BD3FD690825686787D05` |
| `service\exception\OllamaUnavailableException.java` | 542 | 16 | `18B3E3735C7C43BAD89C8B324B91FC8E5C09F65E11EB5CF855C09D955AE21E25` |
| `service\exception\OllamaSwitchBusyException.java` | 391 | 12 | `4247158733209E7DF1B283B98038D9E7829F3F0ADC2DB464E286000EC9538A41` |
| `service\exception\OllamaPersistenceException.java` | 695 | 19 | `E1CD4A4AEF9A23A5D604F2D9C05FD09E70B89F9642362A5FA7CC0DE44893F509` |
| `service\exception\OllamaConsistencyException.java` | 622 | 18 | `2C598034415ACAEDF31D43267D408EFBDAD7D28596D0C9C9F842E6C33043CD45` |

### 2.2 修改的主代码（2 个）

| 路径 | 改动前 | 改动后 | 变化 |
| --- | --- | --- | --- |
| `client\InternalAiClient.java` | 15,054 B / 344 行<br>（改动前 SHA-256 **未记录**） | 19,765 B / 418 行<br>`F4C416621A24152B73445DE0A0BE4C92321A3D619EAFA190315D6BC07DECC7CC` | +4,711 B / +74 行 |
| `config\BusinessReadinessConfig.java` | 1,786 B / 39 行<br>（改动前 SHA-256 **未记录**） | 2,260 B / 43 行<br>`5D1E9C147692EDB7C658A76E51C81A917895C146D65AC154ED2741374F4609D5` | +474 B / +4 行 |

> **如实说明**：这两个文件在改动前只记录了字节数与行数（审计清单建立时用的是目录清单的字节数 + 阅读时的行数），
> **没有记录改动前的 SHA-256**。为避免"事后编造"，此处留空并说明原因；改动内容是完全可审计的（见 §2.4 差异摘要）。
> 后续阶段会在动手前统一记录完整 SHA。

### 2.3 测试代码（新增 6 个 / 修改 1 个）

| 路径（相对 `java-backend\src\test\java\com\localrag\`） | 字节 | 行数 | SHA-256 |
| --- | --- | --- | --- |
| `service\OllamaConfigStoreTest.java`（新增） | 12,385 | 269 | `687ABBBD76DDC35FD90874718F883AE223D2842503E6ECC92D7F7F4415593F81` |
| `OllamaModelSwitchConsistencyTest.java`（新增） | 14,199 | 322 | `D23936FC6CA36D8888442142F5520A187CB9ED752568B0E36978B289BA5149BF` |
| `OllamaStatusAggregationTest.java`（新增） | 11,757 | 267 | `18D55EB994DE6771E7FDF3BF78967FF2DA2322764AC2059062B6A7FBA250B146` |
| `OllamaStatusPythonDownTest.java`（新增） | 4,504 | 101 | `51FBFBDCF173A566BB423FE86EB49EEFDFB6617C5DD4EE0F86A9B8B05B31BE3C` |
| `ApplicationReadyQaReadyDecouplingTest.java`（新增） | 4,965 | 109 | `7791DED95BB46C1DB5CF770C893748B43265DBA8C0070FE084644B205771779C` |
| `client\InternalOllamaContractTest.java`（新增） | 6,785 | 125 | `00308D2CEE033635CAE82B67009CBCEC40563D1D7F282B20C7DFBB0B79A36505` |
| `support\MockPythonServer.java`（修改） | 10,286 B / 216 行（前）<br>→ 20,431 B / 398 行 | — | `DE9E6651DFDECAB6175BA8FEA87CCC90239061F5098B067FE2C566378B03701C` |

`MockPythonServer` 的改动是**纯增量**：新增 3 个 context（`/internal/ollama/status`、`/internal/ollama/precheck`、
`/internal/ollama/model`）、可配置的 `/internal/health` 响应体，以及相应字段与 `reset()`；
既有 6 个 context 的行为与字段未改（既有 305 项测试全通过即为证据）。

### 2.4 两处主代码改动的内容摘要

**`BusinessReadinessConfig`（+4 行，唯一逻辑改动）**：放行路径由
`/api/health`、`/api/internal/health`、`/api/index/status` 增加 `/api/ollama/**`。

**`InternalAiClient`（+74 行，纯新增）**：新增 3 个路径常量与 3 个方法
（`ollamaStatus()`、`ollamaPrecheck()`、`switchOllamaModel(model)`）+ 3 个响应结构校验方法；
**未修改任何既有方法的签名、行为或错误映射**。

### 2.5 未修改确认（关键既有产物）

| 文件 | SHA-256（前 16 位） | 说明 |
| --- | --- | --- |
| `backend\internal_api\service.py` | `D40556BF82B535C1` | 6-D-1 成果，未改 |
| `backend\ollama_client.py` | `805D261B83A04A1E` | 6-D-1 成果，未改 |
| `backend\ollama_config.py` | `2FF603203F9898D7` | 6-D-1 成果，未改 |
| `frontend\index.html` | `8A4B62323A53BFF2` | 未改 |
| `frontend\src\views\ChatView.vue` | `1442D5FD29B7CDAE` | 未改 |
| `LocalRAG-Portable\app\launcher\localrag.ps1` | `D87AEFBE273A337D` | 未改（6-C 交付物） |
| `LocalRAG-Portable\start.bat` / `stop.bat` | `FFE3864AFA6C4AA7` / `BBE1A07A9833DFBE` | 未改 |
| `java-backend\pom.xml` | `12AF32ED4BDC2DF1` | 未改（未新增依赖） |
| `application.properties` | `135992A53BD54148` | 未改（**未加默认键**，见 §4.2 原因） |
| `schema.sql` | `17AD25DA3FF4E816` | 未改（无迁移、无新表/字段） |
| `data\localrag.db` | `5F68915ECBECBF1B`（1,060,864 B） | 未改、未访问 |
| `java-backend\target\localrag-backend-0.1.0.jar` | `C18CDC69B298E679` | **未重新打包**（仍是 12-13 16:56 的 6-B-3 产物） |

> 按修改时间筛查（阈值 2026-12-14 12:50）：`backend\`、`frontend\src\`、`LocalRAG-Portable\`、`tests\`
> **零命中**——本轮只动了 `java-backend\src` 下的 Java 源码与测试。

---

## 3. 接口与配置变化

### 3.1 新增对外接口（`/api` 层）

| 方法 | 路径 | 成功 | 失败映射 |
| --- | --- | --- | --- |
| GET | `/api/ollama/status` | 200（恒 200，故障通过字段表达） | — |
| PUT | `/api/ollama/model` | 200 + 一致性证据 | 400 `VALIDATION_ERROR` / 409 `SWITCH_BUSY` / 422 `MODEL_NOT_INSTALLED` / 503 `OLLAMA_UNAVAILABLE` / 500 `CONFIG_PERSIST_FAILED`（已回滚）/ 500 `CONSISTENCY_BROKEN`（回滚失败） |

`GET /api/ollama/status` 响应结构（camelCase；字段均为只读事实）：

```json
{
  "config": {"baseUrl","model","proxyMode","proxySource","baseUrlSource","modelSource",
             "configPath","fileExists","valid","errors":[],"warnings":[]},
  "connection": {"pythonAvailable","reachable","state","version","reason","errorKind"},
  "models": {"listAvailable","count","installed":["qwen2.5:7b","deepseek-r1:7b"],"configuredModelExists"},
  "qa": {"ready","showOk","showSupported","reason","runtimeModel","runtimeMatchesConfig",
         "checks":[{"name","ok","detail"}],"note"},
  "consistency": {"configuredModel","runtimeModel","consistent","syncState","syncError",
                  "switchPending","consistencyBroken","consistencyError"},
  "checkedAt": "2026-12-14T05:22:23Z"
}
```

`PUT /api/ollama/model` 成功响应（一致性证据，缺少任何一项都不返回 200）：

```json
{"model":"deepseek-r1:7b","previousModel":"qwen2.5:7b",
 "runtimeModel":"deepseek-r1:7b","runtimeObservedBy":"status",
 "persistedModel":"deepseek-r1:7b","persisted":true,"verified":true,
 "configPath":"<EXAMPLE_ROOT>\\LocalRAG-Portable\\config\\localrag.properties","warnings":[]}
```

### 3.2 调用 Python 的内部接口（复用 6-D-1，未改动 Python）

| Java 调用 | Python 路径 | 用途 |
| --- | --- | --- |
| `InternalAiClient.ollamaStatus()` | `GET /internal/ollama/status` | 连接/版本/模型列表/运行时模型 |
| `InternalAiClient.ollamaPrecheck()` | `GET /internal/ollama/precheck` | 四项预检查（含 show） |
| `InternalAiClient.switchOllamaModel()` | `PUT /internal/ollama/model` | 运行时模型切换 |

上游 422/409/503/502 会被 `InternalAiClient` 保留为 `InternalAiHttpException`（含状态码），
由 `OllamaModelSwitchService` 翻译为领域异常，再经 `OllamaExceptionHandler` 映射为对外状态码。

### 3.3 配置文件（本阶段新增的持久化产物）

路径：`<user.dir>\config\localrag.properties`（可用 `localrag.config.path` 覆盖；便携版 `user.dir` = 便携根，
因此即 `<便携根>\config\localrag.properties`）。

```
# LocalRAG config (PHASE 6-D-2). Ollama model choice is persisted here.
# 本文件由 LocalRAG 后端写入；启动器只读；请勿在应用运行时手工改模型键。
localrag.ollama.base-url=http://127.0.0.1:11434
localrag.ollama.model=qwen2.5:7b
localrag.ollama.proxy-mode=system
```

- **扁平 `key=value` 写入**（不使用 `Properties.store`）：因为 `store` 会把值里的冒号转义成 `\:`
  （`model=qwen2.5\:7b`），而该文件还要被启动器（6-D-4，PowerShell）逐行读取，转义会让简单解析器读错值。
  读取仍用 `Properties.load`（兼容转义与非转义输入）。见测试报告 F-1。
- **原子写入**：同目录临时文件 → `ATOMIC_MOVE`；不支持时退化为 `REPLACE_EXISTING`；`finally` 删除临时文件。
- **保留其他键**：写入前读取既有文件（含用户手工添加的键），只覆盖模型键。
- **不落库**：不写 SQLite、不加表/字段、无迁移。

### 3.4 配置优先级（逐字段独立）

```
Spring 属性/命令行（localrag.ollama.*）  >  环境变量（LOCALRAG_OLLAMA_*）  >  配置文件  >  内置默认值
```

- 环境变量高于配置文件，是与 PHASE 6-D-1（Python 侧环境变量优先）保持一致的结果；
  实际运行中启动器会"读配置文件 → 注入同名环境变量"，两者不会冲突。
- **没有**在 `application.properties` 里给 `localrag.ollama.*` 设默认值：否则 Spring 属性层永远有值，
  会把配置文件里的用户选择永久压住（这是本阶段刻意避免的设计陷阱）。

### 3.5 代理配置

| 来源（同层） | 键 | 取值 |
| --- | --- | --- |
| Spring | `localrag.ollama.proxy-mode` / `localrag.ollama.proxy-enabled` | `system|direct` / `true|false` |
| 环境变量 | `LOCALRAG_OLLAMA_PROXY_MODE` / `LOCALRAG_OLLAMA_PROXY_ENABLED` | 同上 |
| 配置文件 | `localrag.ollama.proxy-mode` | `system|direct` |

规则：

1. 默认 `system`（沿用系统代理）；`direct` 表示直连。
2. 同一层同时给出 MODE 与 ENABLED 且**互相矛盾** → 记为 `errors`（"自相矛盾"），生效值回退默认
   `system`，**不静默选择其中一个**；状态接口的 `config.valid=false` + `errors` 明文可见。
3. 非法取值（如 `maybe`）→ 同样记为 `errors` 并回退默认。
4. 本阶段**不修改系统代理**，也不把代理模式下发给 Python（Python 在 6-D-1 已按环境变量决定；
   环境变量注入属 6-D-4）。

---

## 4. 模型配置一致性处理流程（D-2-2）

### 4.1 完整流程（实现即 `OllamaModelSwitchService.switchTo`）

```
PUT /api/ollama/model {model}
 ① 校验模型名（非空 / 无空白 / ≤200）
      失败 → 400 VALIDATION_ERROR（不取锁、不调 Python）
 ② 取进程内公平锁，最多等 30s
      等待超时 → 409 SWITCH_BUSY（排队而不是并发交错）
 ③ 快照：previousModel = 生效配置模型；尽力读取 Python 运行时模型（失败不阻断）
 ④ 调 Python PUT /internal/ollama/model
      失败 → 不写配置；422→MODEL_NOT_INSTALLED / 409→SWITCH_BUSY / 503→OLLAMA_UNAVAILABLE / 其他→OLLAMA_UNAVAILABLE
              （Python 侧保证运行时模型保持旧值）
 ⑤ 原子持久化（临时文件 + ATOMIC_MOVE，保留其他键）
 ⑥ 持久化失败 → 回滚（运行时 + 配置文件，见 4.2）
 ⑦ 双重核验（缺一不可，否则进入回滚）
      a. 重新从磁盘读取 → 必须等于目标模型
      b. 独立查询 Python 状态 → 必须等于目标模型（状态不可用时退回 Python 切换响应自述，
         并在响应里用 runtimeObservedBy 标明证据来源）
 ⑧ 返回 200 + 证据（model / previousModel / runtimeModel / runtimeObservedBy /
      persistedModel / persisted / verified / configPath）
     成功后清除"一致性异常"标记
```

### 4.2 回滚逻辑（`rollbackTo`）

1. **运行时回滚**：再调 Python 切回旧模型（独立 try/catch，失败不影响下一步）。
2. **配置文件回滚**：先看"当前生效配置模型"是否已经是旧模型；
   - 已经是 → **不写**（失败发生在写入之前，文件根本没被改过，此时强行写反而会被同一个故障再挡一次）；
   - 不是 → 写回旧模型，再重新解析确认。
3. 两项都成功 → `OllamaPersistenceException(rolledBack=true)` → 500 `CONFIG_PERSIST_FAILED`，
   消息明确"已回滚到旧模型"。
4. 任一项失败 → `consistencyBroken=true` + 记录原因 → `OllamaConsistencyException` → 500 `CONSISTENCY_BROKEN`，
   此后 `GET /api/ollama/status` 的 `qa.ready` 恒为 false 且 `qa.reason` 给出"无法恢复一致"。

### 4.3 六类场景覆盖情况

| # | 场景 | 处理 | 测试 |
| --- | --- | --- | --- |
| 1 | Python 成功 + 持久化成功 | 双重核验后 200 | `pythonSuccessAndPersistSuccess` |
| 2 | Python 失败 | 不写配置、运行时保持旧值，映射 422/409/503 | `pythonFailureLeavesConfigUntouched` 等 3 项 |
| 3 | Python 成功但持久化失败 | 回滚运行时与文件，500 + `rolledBack=true` | `persistFailureRollsBackRuntime` |
| 4 | 回滚后状态 | 回滚成功 → 一致（旧模型）；回滚失败 → `CONSISTENCY_BROKEN` | 同上 + `rollbackFailureReportsConsistencyBrokenAndBlocksQaReady` |
| 5 | 回滚也失败 | 明确报告不一致，且 Q&A READY 被阻止 | 同上 |
| 6 | 并发修改 | 单把锁串行化；结束后运行时 == 持久化 | `concurrentSwitchesKeepRuntimeAndPersistedInSync` |

**不引入**事务框架/消息队列/分布式一致性：本流程只涉及"一个进程内模型 + 一个本地文件"，
单锁 + 事后核验即可闭环。

### 4.4 启动时的模型对齐（`OllamaModelSyncService`）

**问题**：Python 的模型来自环境变量/内置默认值，而用户选择持久化在配置文件；不处理则重启后
Python 回到默认模型，出现"配置是 A、实际用 B"的静默不一致。

**做法**（`ApplicationRunner`，`@Order(10)`，**绝不抛异常**）：

1. `配置模型 == Python 启动默认模型`（环境变量或 `qwen2.5:7b`）→ **完全跳过，零 HTTP 请求**；状态记 `SKIPPED`。
2. 否则查 Python 运行时模型：已等于配置模型 → `ALIGNED`；否则调切换接口（必要时持久化仅由 PUT 负责，
   这里只对齐运行时，不改文件 → 文件本来就是对的）→ 再查一次确认 → `ALIGNED`。
3. Ollama 不可用等失败 → 记 `FAILED` + 原因，**不影响应用启动**，只让 Q&A READY 为 false
   （状态里体现为"运行时模型与配置模型不一致"或同步失败原因）。

> 由于现有 Spring 测试都没有配置文件（且环境变量未设置），第 1 条恒成立 → 既有测试**零额外 HTTP 请求**、
> 无行为变化（305 项基线全通过即为证据）。

---

## 5. Application READY 与 Q&A READY 的判定逻辑（D-2-4）

### 5.1 核查结论（现状 + 证据）

| 检查点 | 现状 | 证据 |
| --- | --- | --- |
| `ReadinessState` 由谁驱动 | **只**由 `StartupRecoveryService` 的启动恢复驱动 | `StartupRecoveryService.java:100/117/122/126`（markNotReady/markDegraded/markReady） |
| 是否使用 Python `health.status` 作为启动判据 | **否** | 全仓库 `\.health\(\)` 只有 `InternalAiController:31` 一处（仅透传展示） |
| `/api/index/status` 的 `ready` 来源 | `ReadinessState.isReady()` | `IndexStatusService.snapshot()` |
| Java 启动是否依赖 Ollama | **否** | 启动恢复只调 Python 的 rebuild/index-status；无 Ollama 相关调用 |

**结论：现有逻辑本来就没有耦合**，本阶段无需修改就绪判定；仅新增回归测试把这一性质固定下来。

### 5.2 Q&A READY 判定（`OllamaStatusService.firstBlockingReason`，按排查顺序）

| 序 | 条件 | 不满足时的 `qa.reason` |
| --- | --- | --- |
| 1 | 本地配置合法 | "Ollama 配置非法：…" |
| 2 | 无未恢复的一致性异常 | "运行时与持久化配置无法恢复一致：…" |
| 3 | Python 内部服务可用 | "内部 AI 服务不可用：…" |
| 4 | Ollama 可连接（`reachable=true`） | Python 给出的原因（不可达/超时/代理等） |
| 5 | 模型列表读取成功（`models != null`） | "模型列表读取失败：…" |
| 6 | 配置模型存在于列表 | "已连接，但配置的模型 X 不在已安装列表中（本应用不会自动下载模型）" |
| 7 | 运行时模型 == 配置模型 | "运行时模型（A）与配置模型（B）不一致" |
| 8 | `/api/show` 预检查通过（`qaReady` 且 `show` 项 ok） | Python 预检查原因 / "/api/show 预检查未通过" |

**`/api/tags` 成功不会被当成 Q&A READY**：第 6–8 条分别覆盖"模型存在""运行时一致""show 通过"，
且有专门用例 `tagsSuccessAloneIsNotQaReady`、`showFailureIsNotQaReady`。

### 5.3 门闸与边界

- `/api/ollama/**` 加入就绪门闸**放行**列表：状态查询在"启动恢复中/失败"时仍需可观察；
  模型切换不触碰业务数据。该放行**不改变** `ReadinessState` 的任何判定。
- `GET /api/ollama/status` **恒返回 200**（Python 或 Ollama 不可用都通过字段说明），
  与 `/api/index/status` 的"状态查询本身恒 200"约定一致。

### 5.4 成本提示（已知限制，见 §8）

一次 `/api/ollama/status` 会触发 2 次 Java→Python 调用，Python 侧合计最多 5 次 Ollama 只读请求
（status: version+tags；precheck: version+tags+show）。前端（6-D-3）轮询间隔应 ≥10 s，
必要时后续再加短缓存——本阶段**不引入缓存**以保持语义简单。

---

## 6. 与 PHASE 6-D-1 的一致性 / 差异

| 项 | 6-D-1 实现 | 6-D-2 用法 | 是否一致 |
| --- | --- | --- | --- |
| Python 状态路径 | `GET /internal/ollama/status` | 同名调用 | 一致 |
| Python 预检查路径 | `GET /internal/ollama/precheck` | 同名调用 | 一致 |
| Python 切换方式 | **`PUT`** `/internal/ollama/model`（6-D-1 任务指定 PUT） | Java 用 `PUT` | 一致（准备文档 §5.3.1 曾写 `POST`，以实际代码为准） |
| 状态三态 | `UNKNOWN/UNREACHABLE/REACHABLE` | 原样透传到 `connection.state` | 一致 |
| `models=null` vs `[]` | 读取失败 vs 成功但为空 | 映射为 `listAvailable=false` vs `count=0` | 一致 |
| 环境变量命名 | `LOCALRAG_OLLAMA_BASE_URL/_MODEL/_PROXY_MODE/_PROXY_ENABLED`（禁用 `*_proxy` 结尾） | Java 侧同名；配置键用 `localrag.ollama.*` | 一致 |

**与准备文档的两处差异（如实报告）**：

1. 准备文档 §5.3.2 的 `GET /api/ollama/status` 含 `lifecycle{ownedStatus, pid, managedByLauncher}`
   （读启动器 `launcher-state.json`）。**本轮未实现**——授权范围（D-2-3）只要求"连接/版本/模型/QA 就绪"，
   进程归属属启动器职责（6-D-4/6-D-5）。当前 `OllamaStatusService` 不读任何启动器状态文件。
2. 准备文档 §5.2 的配置键曾含 `localrag.launcher.state-path`；同上原因未实现。

两项均记录为 6-D-4/6-D-5 的对接项，不影响本阶段判定。

---

## 7. 对既有功能的影响（回归证据）

| 既有能力 | 影响 | 证据 |
| --- | --- | --- |
| 文档管理（上传/列表/详情/删除） | 无改动 | 既有 `DocumentUploadIntegrationTest` 等全通过 |
| 问答（`POST /api/chat`） | 无改动 | `ChatApiIntegrationTest`/`ChatServiceTest` 全通过 |
| 业务就绪门闸 | 仅新增放行路径 `/api/ollama/**` | `BusinessReadinessGateTest` 全通过；新增 `ollamaEndpointsBypassBusinessReadinessGate` |
| `/api/health`、`/api/index/status`、`/api/internal/health` | 无改动 | `HealthControllerTest`、`IndexStatusApiTest`、`InternalAiControllerTest` 全通过 |
| 错误映射 | 新增 `OllamaExceptionHandler`，不改既有映射 | 既有 `*ExceptionMappingTest` 全通过 |
| Python 服务 | 未改动 | Python 517 项全通过 |

---

## 8. 未测试项目、已知限制与后续依赖

| # | 项 | 说明 | 归属 |
| --- | --- | --- | --- |
| L-1 | 便携包中的 jar **未重新打包** | `target/*.jar` 仍是 6-B-3 产物（`C18CDC69…`），**不含本阶段代码**；便携应用目前还没有 `/api/ollama/*` | 6-D-4 / 6-E 重新打包 |
| L-2 | 与真实 Ollama 的**端到端**联调未做 | 实施期间 Ollama 由外部停止（详见测试报告 §5）；本轮用"6-D-1 真实采集的契约样本 + mock"验证映射 | 6-D-4 验收（可只读复验） |
| L-3 | 状态接口无缓存 | 每次调用触发 2 次 Java→Python、最多 5 次 Ollama 只读请求 | 6-D-3 决定轮询间隔 |
| L-4 | 地址（base-url）改动未提供接口 | 授权范围只要求模型持久化；地址变更需重启，本轮不接受 `baseUrl` 字段（`extra` 未显式禁止，但服务层忽略） | 如需要，另立小步 |
| L-5 | 启动同步只对齐运行时模型，不校验 `base-url` | Python 的地址来自启动环境变量，Java 无法在不重启的情况下改它 | 6-D-4 注入 |
| L-6 | `consistencyBroken` 标记只在"下一次成功切换"时清除 | 没有自动修复循环（刻意：不做隐式写入） | 可接受，文档化 |
| L-7 | 前端表现未知 | 本阶段禁止改前端；6-D-3 才消费这两个接口 | 6-D-3 |
| L-8 | 配置文件并发写 | 单进程 + 单锁；多进程同时写同一文件不在本阶段范围（便携版是单实例） | 记录 |

---

## 9. 验收建议

1. 本阶段范围内的四项（D-2-1…D-2-4）+ 代理约束：**建议判 PASS**，依据见报告 §1/§4/§5 与测试报告。
2. 建议在授权 6-D-3 之前，先决定 L-3（状态接口轮询策略）与 6-D-4 的重新打包时机（L-1）。
3. 若要求"真实 Ollama 端到端"，需要 Ollama 重新可用（当前已停止，本阶段不允许启动）。
