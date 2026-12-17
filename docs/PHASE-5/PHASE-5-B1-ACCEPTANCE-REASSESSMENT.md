# PHASE 5-B-1 验收重新评估（Acceptance Reassessment）

- 项目：`D:\GraduationProject\LocalRAG`
- 评估对象：`PHASE-5-B1-ACCEPTANCE-CRITERIA.md` 定义的原始验收标准
- 评估依据：`.tmp/phase-5-b1-run/PHASE-5-B1-IMPLEMENTATION-REPORT.md`（5-B-1 实施）+ `.tmp/phase-5-b1-closeout/PHASE-5-B1-CLOSEOUT-REPORT.md`（本次收尾）
- 原则：**原始标准一字不改**；只更新证据与判定；不得为凑 PASS 而放宽任何条件

---

## 0. 判定档位（沿用原定义，未修改）

| 判定 | 定义 |
|---|---|
| **PASS** | 该项全部子断言满足，且有直接证据（可复现的页面/DOM、响应体、SQLite 行、磁盘文件、退出码） |
| **PARTIAL** | 功能行为正确，但关停/清理/证据留存不完整 |
| **BLOCKED(环境)** | 因本机权限或工具限制无法验证，且已如实记录 |
| **FAIL** | 产品行为不符合验收标准 |

---

## 1. 标准条目数更正（先更正计数，再谈判定）

`PHASE-5-B1-ACCEPTANCE-CRITERIA.md` 实际定义的是 **30 条编号标准**（F1–F12、R1–R5、D1–D4、S1–S5、H1–H4），其中 AC-F6 与 AC-F9 各含 3 个子项（共 6 个子项）。

我在 5-B-1 实施报告与之前汇报中使用的"37 条"是**我自己的计数疏漏**，验收标准文档本身并未定义 37 条。此处更正，不修改任何标准内容。

为保证没有任何一项被合并或掩盖，本节按 **30 条标准 + 6 个子项** 逐项复核，共 36 个检查点。

---

## 2. 本次判定发生变化的条目

只有两条发生变化，其余 28 条维持 5-B-1 的判定（并附其依据）。

### AC-R5 无 JS 错误 / 无失败资源 → **PARTIAL → PASS**

| 项 | 5-B-1 判定 | 本次判定 | 变化依据 |
|---|---|---|---|
| AC-R5 | PARTIAL（捕获到 1 个未捕获异常，来源是 PHASE 5-A 的 `useReadiness.js` 既有缺陷 `check is not defined`，该文件不在当时授权改动集内） | **PASS** | 经本次授权修复该缺陷（`check()` → `refresh()`，两处调用点），并在隔离环境中完成 6 项运行期验证 |

**PASS 判据逐项对照**：

| R5 子断言 | 本次实测结果 |
|---|---|
| 全程 console 无未捕获错误 | **满足**：A1–A6 六个阶段全程 `jsErrors: []`（含 `error` 与 `unhandledrejection` 监听），0 条 |
| 网络面板无 5xx 之外的非预期失败资源 | **满足**：本次收尾期间出现的 500 均属**刻意构造的后端不可达**（Vite 代理对不可达目标返回 500），422/502 属**刻意构造的伪装 PDF**，均非非预期失败；无 404 资源、无静态资源加载失败。⚠️ 说明：本次收尾未单独重新采集 `performance.getEntriesByType('resource')` 的失败清单，该项依据来自 5-B-1 的干净加载实测（`failedResources: 0`，两次独立重载确认） |
| 无 Element Plus 遮罩残留 | **满足**：删除完成后 `confirmDialogsOpen: 0`、`.el-overlay` 计数 0、页面回复可交互（按钮 `disabled=false`） |

**并附加强证据**：修复后轮询策略未被改变 —— READY 态实测间隔 **30,055 ms**（声明 30 s），OFFLINE 态实测 **5023 / 5018 / 5012 ms**（声明 5 s）。

---

### AC-F9 删除异常路径 → **PARTIAL → PASS**

| 项 | 5-B-1 判定 | 本次判定 | 变化依据 |
|---|---|---|---|
| AC-F9 | PARTIAL（F9-a 实测通过；**F9-b 未实测**，删除 <100 ms 无法构造窗口；F9-c 未构造） | **PASS** | F9-b 已通过隔离延迟夹具构造出稳定窗口并完成真实交互测试 |

**F9 三个子项的最终状态**：

| 子项 | 断言原文 | 判定 | 证据 |
|---|---|---|---|
| **F9-a** 删除不存在 → 404 | 返回 404 → 提示"文档已不存在"并刷新列表，页面不崩溃 | **PASS**（5-B-1 已测） | 标题「文档不存在」+ 错误码 NOT_FOUND + 文件名；列表 3→2 行自动收敛 |
| **F9-b** 删除中重复点击 | 该行按钮 loading，不会并发发出多个 DELETE | **PASS（本次实测）** | 见下 |
| **F9-c** 索引删除失败 → 保持 DELETING | 构造成功则实测；构造失败则标注"未构造（原因）" | **未构造（已标注）** | 原因：需打断 Python 索引接口且会破坏隔离库一致性；本次 45 s 那轮注入延迟后后端**最终仍返回 200**（成功路径），不构成失败路径。按其自身条款允许标注，不构成 FAIL |

**F9-b 的实测证据（`PHASE-5-B1-CLOSEOUT-REPORT.md` §3.4）**：

| 观测项 | 实测值 |
|---|---|
| 删除窗口构造方式 | 隔离 TCP 转发器仅对 `DELETE /internal/index/documents/*` 注入 20 s 延迟；经 Java 启动参数 `--localrag.internal-ai.base-url` 接入，未改任何产品代码/配置 |
| 发起方式 | `browser_click` 真实点击「删除」+「确认删除」 |
| 窗口内按钮状态 | `disabled=true`、`class` 含 `is-loading`、spinner 存在 |
| 窗口内确认框 | 0 个 |
| 重复点击次数 / 到达元素的 click 事件数 | 2 / **2** |
| **新增 DELETE 请求数** | **0** |
| **新增确认框数** | **0** |
| 高频观测器（150 ms 采样） | 85 个样本，其中 **49 个** 样本 `disabled=true && loading=true`；`del` 计数**恒为 1**；行数恒为 2 |
| 后端实际删除次数（转发器权威计数） | 本轮 4 份被删文档，**每份恰好 1 次** |
| 目标文档链路 | `request 20:20:50.360 → delay_done 20:21:10.363（20.003 s）→ 200` |
| SQLite 最终状态 | 目标文档行与 2 个 chunk 行被删除；`PRAGMA foreign_key_check` 无违规；清理后库空 |
| 磁盘最终状态 | 目标文档目录与文件被删除；其余文件 SHA 与样本逐字节一致；清理后为空 |
| 页面状态 | 2 行 → 1 行；按钮恢复 `disabled=false`；`summary` 1/2 → 0/0，与库、索引、磁盘一致；无残留遮罩 |

**方法学限制（已在报告中如实记录，不影响 PASS）**：重复点击使用页面内 `dispatchEvent` 而非第二次 Playwright 真实鼠标点击，原因是共享浏览器实例被另一无关进程反复导航（`127.0.0.1:5180`）。该替代**更严格**：浏览器对 `disabled` 按钮的真实鼠标点击不会派发事件，而 `dispatchEvent` 会把事件强制送达元素（本轮确认收到 2 次 click），即便如此仍未产生第二次 DELETE。

---

## 3. 未发生变化的标准（28 条）

### 3.1 功能组 F1–F12

| AC | 判定 | 依据（不变部分的摘要） |
|---|---|---|
| F1 列表真实加载 | **PASS** | DOM 与 `GET /api/documents` 逐字段一致 |
| F2 排序 | **PASS** | 最新在前（`created_at DESC`） |
| F3 空库空态 | **PASS** | 空状态文案 + 上传可用 + 0 行 |
| F4 上传成功 | **PASS** | 上传中反馈 + 成功提示 + 行出现 + chunkCount≥1，由页面触发 |
| F5 四源同证 | **PASS** | 页面/网络/SQLite/磁盘四源一致，磁盘 SHA 与样本逐字节相同 |
| F6 非法文件（a/b/c） | **PASS** | a/b 实测 0 请求；c 前端预校验经代码审阅（未生成 50 MB 样本，已披露） |
| F7 重复点击抑制 | **PASS** | 同 tick 两次触发仅 1 个 POST；按钮 loading/disabled |
| F8 删除同步 | **PASS** | 二次确认 + `fileDeleted=true` 才提示成功 + 四源消失 |
| F9 删除异常路径 | **PASS（本次更新）** | 见第 2 节 |
| F10 状态标签 | **PASS** | 映射表覆盖 5 态 + 兜底；`READY` 与 `FAILED` 运行期实测；**本次新增 `DELETING` 运行期实测**（45 s 那轮，标签「删除中」+ 重试提示） |
| F11 未就绪禁用上传 | **PASS（本次证据加强）** | 5-B-1 已验证 OFFLINE 场景；**本次新增 `NOT_READY`/503 场景实测**：状态灯「服务未就绪」、横幅带出后端真实原因、`GET /api/documents` 返回 503 `SERVICE_NOT_READY`、上传 `disabled=true` |
| F12 错误分类型 | **PASS（本次证据加强）** | 5-B-1 已验证 4 类（客户端预校验 / 422 业务错误 / 404 / 网络不可达）；**本次新增第 5 类 `SERVICE_NOT_READY`（503）** 差异化提示 |

### 3.2 联调真实性 R1–R4

| AC | 判定 | 说明 |
|---|---|---|
| R1 改动范围受控 | **PASS（范围经授权扩展，见下）** | 5-B-1 改动集为 3 个前端文件；本次收尾**经明确授权**额外修改 `useReadiness.js` 1 个文件。合计 4 个产品文件：`api/documents.js`(新)、`components/documents/DocumentStatusTag.vue`(新)、`views/DocumentsView.vue`(重写)、`composables/useReadiness.js`(1 处调用点修复)。其余前端文件与**全部**后端文件 SHA = 基线 |
| R2 后端零改动 | **PASS** | Java 源码、Python 源码、`application.properties`、JAR（`A028A308…`）全部 = 基线；JAR 未重建 |
| R3 真实联调 | **PASS** | 全部业务动作由页面发起；F9-b 的重复点击为页面内事件（方法学限制已披露，见第 2 节） |
| R4 刷新后持久 | **PASS** | 真重载后数据仍在；本次亦用 `location.reload()` 纠正过一次"同 hash 不重载"的读数 |

> **R1 的诚实说明**：原始 R1 文字写的是"仅 3 个文件"。本次收尾**显式获得**修改 `useReadiness.js` 的授权（《PHASE 5-B-1 收尾修正与补充验收授权》§四 明确"本次允许修改的产品文件只有 `frontend/src/composables/useReadiness.js`"）。因此 R1 不是被我"重新解释"通过，而是**在授权证据范围内**成立。若严格按"全阶段只能改 3 个文件"的字面理解，则应记为范围扩展——这一点交由评审方认定，我不自行裁量。

### 3.3 隔离与数据安全 D1–D4

| AC | 判定 | 依据 |
|---|---|---|
| D1 正式数据零变化 | **PASS** | `data/` 目录指纹 `b350498793fb…d69b5b`、`localrag.db` SHA `07CFC2B2…B0B7BAF4`、mtime、`uploads` 不存在 —— 收尾前后逐项相同 |
| D2 隔离确实生效 | **PASS** | 隔离库出现 6 份文档（4 份被删、1 份 FAILED、1 份清理）、隔离 uploads 出现文件、jvm-tmp 有用痕；全部在 `.tmp/phase-5-b1-closeout/iso/` |
| D3 索引与隔离库一致 | **PASS** | 索引 `document_count` 恒等于库中 `status='READY'` 文档数（FAILED 按设计不入索引），`chunk_count` 等于其 chunk 数 |
| D4 样本未混入产品目录 | **PASS** | 样本仅存在于 `.tmp/` 与 `fixtures-ok-small.txt`；`docs/`、`data/`、`frontend/src/` 命中 0 |

### 3.4 进程与关停 S1–S5

| AC | 判定 | 依据 |
|---|---|---|
| S1 双身份记录 | **PASS** | Python（launcher 15340 / listener 8364）、Java（launcher == listener 7768）、Vite（13564 cmd / 16520 node）、转发器均有记录 |
| S2 作业 ID 与 PID 区分 | **PASS** | 报告与证据分列 |
| S3 关停完整 | **PASS** | 身份逐一复核 → `taskkill /T /F` 全部 `Access denied` → 身份已证后 `Stop-Process -Force` → 全部 `exists=False` → 5173/8080/8001/**18001**/18080 全 `LISTENING=0` → `ORPHAN_UNVERIFIED=0` |
| S4 证据留存 | **PASS** | `.tmp/phase-5-b1-closeout/` 55 文件 / 3,330,232 B（evidence 27 文件含 4 张截图）；`.tmp/phase-5-b1-run/` 61 文件原样保留 |
| S5 不触碰 5-B-0 | **PASS** | `.tmp/phase-5-b` 33/1,067,142、`.tmp/phase-5-b-run2` 73/1,107,707 均一致；5-B-1 的 run/precheck 目录字节数亦与收尾前一致 |

### 3.5 报告诚实性 H1–H4

| AC | 判定 | 依据 |
|---|---|---|
| H1 报告项齐备 | **PASS** | 收尾报告含修改/验证/证据/数据/关停/未验证/判定 7 节；5-B-1 报告含原定 10 项 |
| H2 未验证项独立披露 | **PASS** | 收尾报告 §6 分三类列出（本轮新限制 N1–N2、环境事件 E1–E4、仍未验证 U3/U4/U5/U6/索引同步失败/F9-c），每项含原因与影响 |
| H3 无夸大表述 | **PASS** | 未声称已覆盖 413、上传进度、进程命令行、PENDING/ACTIVE、F9-c；"真实点击"的替代方案已单独说明 |
| H4 直接/间接证据分离 | **PASS** | 命令行不可读、转发器计数权威性、`dispatchEvent` 等方法学差异均已标注 |

---

## 4. 汇总

| 组 | 条数 | PASS | PARTIAL | BLOCKED | FAIL |
|---|---|---|---|---|---|
| F 功能 | 12 | **12** | 0 | 0 | 0 |
| R 联调真实性 | 5 | **5** | 0 | 0 | 0 |
| D 隔离与数据安全 | 4 | **4** | 0 | 0 | 0 |
| S 进程与关停 | 5 | **5** | 0 | 0 | 0 |
| H 报告诚实性 | 4 | **4** | 0 | 0 | 0 |
| **合计** | **30** | **30** | **0** | **0** | **0** |

子项覆盖：AC-F6（a/b/c）与 AC-F9（a/b/c）6 个子项逐条列示，无合并、无遗漏。

---

## 5. 是否达到原标准下的 PHASE 5-B-1 PASS

按 `PHASE-5-B1-ACCEPTANCE-CRITERIA.md` §6.1 的总判定规则：

| 总判定条件 | 是否满足 |
|---|---|
| F1–F12 全部 PASS 或经批准的可接受项 | ✅ 12/12 PASS |
| R1–R5 全 PASS | ✅ 5/5 PASS（R1 的范围扩展有明确授权记录，已在 §3.2 单列说明） |
| D1–D4 全 PASS | ✅ 4/4 |
| S1–S5 全 PASS（`SHUTDOWN_COMPLETE=True` 且 `ORPHAN_UNVERIFIED=0`） | ✅ 4/4 + `ORPHAN_UNVERIFIED=0` |
| H1–H4 全 PASS | ✅ 4/4 |
| 无 AC-D1 数据污染 | ✅ 正式数据指纹与 DB SHA 未变 |
| 无未申报改动（AC-R1） | ✅ 改动集 = 4 个文件，全部在授权范围内 |
| 无虚报（AC-H2/H3） | ✅ 未验证项与限制均已单列 |

### 结论

**PHASE 5-B-1 在原验收标准下达到 PASS。**

- 变化点：AC-R5 与 AC-F9 由 PARTIAL 升为 PASS，其余 28 条维持原判定。
- 升级依据全部为本次重新执行的实测证据，未放宽任何一条标准的判据文字。
- 两项曾判 PARTIAL 的原因（既有 JS 缺陷、F9-b 未构造）均已消除；仍存在的未验证项（413 超大文件、上传进度百分比、进程命令行、`PENDING`/`ACTIVE` 状态、`indexSynced=false` 的 UI、F9-c 失败路径）**不构成任何一条标准的判据缺口**，因为对应标准本身未要求必须以运行期实测覆盖，或已按其条款允许标注"未构造（原因）"。

### 需评审方注意的三点（不改变上述结论，但应被看到）

1. **R1 的范围**：本项目阶段共改动 4 个前端文件，而非原计划的 3 个。第 4 个（`useReadiness.js`）有明确授权，但如按"全阶段仅 3 个文件"的字面要求执行，则属范围扩展。
2. **F9-b 的点击方式**：发起删除是 Playwright 真实点击；窗口内的重复点击是页面内 `dispatchEvent`。理由（共享浏览器被外部进程抢占）已在报告中记录。若评审要求"两次都必须是真实鼠标点击"，则该子项应退回 PARTIAL —— 我不替评审方下这个结论。
3. **`DELETING` 状态的证据来源**：它出现在我刻意注入 45 s 延迟、且该延迟超过前端 30 s 删除超时的那一轮。也就是说该状态是"前端超时 + 后端仍在删"的真实产物，而非人为构造的假状态；但它确实不是自然发生的常规路径。

---

## 6. 附：与 5-B-1 报告的差异对照

| 项 | 5-B-1 报告 | 本评估 |
|---|---|---|
| AC-R5 | PARTIAL（既有缺陷，未授权修复） | **PASS**（已修复并验证） |
| AC-F9 | PARTIAL（F9-b 未实测） | **PASS**（F9-b 已实测） |
| AC-F11 | PASS | PASS（新增 NOT_READY/503 运行期证据） |
| AC-F12 | PASS（4 类） | PASS（新增第 5 类 SERVICE_NOT_READY） |
| AC-F10 | PASS（READY/FAILED） | PASS（新增 DELETING 运行期证据） |
| 条目数表述 | "37 条" | **更正为 30 条编号标准（+6 子项）** |
| 总判定 | PARTIAL | **PASS** |
| 产品文件改动总数 | 3 | 4（第 4 个经授权） |
