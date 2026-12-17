# PHASE 5-B-1 集成测试报告：文档管理页真实联调与收尾补测

- 项目：**LocalRAG 本地知识库智能问答系统**（`D:\GraduationProject\LocalRAG`）
- 阶段编号：**PHASE 5-B-1**
- **文档性质：历史补录 / 回顾性重建**（测试执行于 2026-12-11 19:15–20:30；本报告整理于 2026-12-11）
- 所依据的原始材料：
  - 【历史】`.tmp/phase-5-b1-run/`（61 文件 / 2,681,630 B，含 8 张截图）
  - 【历史】`.tmp/phase-5-b1-closeout/`（57 文件 / 3,366,100 B，含 4 张截图）
  - 【历史】`.tmp/phase-5-b1-precheck/PHASE-5-B1-ACCEPTANCE-CRITERIA.md`（30 项标准，**冻结原件**）
  - 【历史】`.tmp/phase-5-b1-run/PHASE-5-B1-IMPLEMENTATION-REPORT.md`
  - 【历史】`.tmp/phase-5-b1-closeout/PHASE-5-B1-ACCEPTANCE-REASSESSMENT.md`
- **可以确认的事实**：30 项标准最终全部 PASS；Python 403/403；Java 305 run / 304 passed / 1 skipped；正式数据 SHA 未变；`ORPHAN_UNVERIFIED=0`
- **无法恢复的历史信息**：逐条工具调用的时间戳序列、部分中间态 DOM 快照
- **证据边界声明**：本报告汇总自上述两份已存在的原始文档+证据，**不重新执行任何测试**；本章断言条目的证据分级与"复原/不臆造路径"规则见 **§4.0**

> **说明**：本阶段**已具备**独立的实施报告与验收复核文档，本测试报告只承担"测试维度"的独立成册，不重复它们的实施叙述与逐项验收判定。

---

## 1. 测试目标

在 PHASE 5-B-0 已打通的通道之上，验证「文档管理页面」与真实 Java 后端之间的**端到端业务正确性**，即：

1. 页面能真实加载后端数据（非 mock）；
2. 上传/删除等写操作真实落库落盘且页面同步；
3. 后端数据能在**页面 DOM、网络响应、SQLite、磁盘文件**四处相互印证（四源同证）；
4. 异常路径（非法文件、404、服务不可达）有可读且分类正确的反馈；
5. 测试过程**不污染**正式数据库与正式上传目录。

---

## 2. 测试环境

| 项 | 值 |
|---|---|
| Java | JDK 21.0.8 + `localrag-backend-0.1.0.jar`（未重建） |
| Python | `.venv` 3.13.5；BGE-small-zh-v1.5（CPU） |
| 前端 | Vite 5.4.21 dev server（5173） |
| 端口 | Java **8080**（与产品默认一致）；Python 8001；Vite 5173 |
| 隔离库（run） | `.tmp/phase-5-b1-run/db/localrag.db` |
| 隔离库（closeout） | `.tmp/phase-5-b1-closeout/iso/db/localrag.db` |
| 延迟夹具（closeout） | `.tmp/phase-5-b1-closeout/tools/delay_forwarder.py`（仅对删除注入延迟） |
| 浏览器 | Playwright 驱动 Chromium |
| 测试样本 | `ok-small.txt`（829 B，含唯一标记 `ZQ-MARK-5B1-A7X3`）、`ok-two-pages.txt`（5,993 B）、`bad-ext.md`（68 B）、`empty.txt`（0 B）、`fake.pdf`（76 B，伪 PDF） |

---

## 3. 测试范围与分组

| 组 | 覆盖 | 依据标准 |
|---|---|---|
| **A. 回归基线** | Python unittest、Java Maven、前端构建 | 前置门禁 |
| **B. 页面功能** | 结构、空态、单轮上传、排序、非法文件、刷新、删除、重复提交 | AC-CF1～F12 |
| **C. 四源一致性** | 页面 DOM / 网络响应 / SQLite / 磁盘文件 | AC-CF5、AC-CD2 |
| **D. 异常路径** | 422 业务错误、404 不存在、Python 不可达、Java 不可达、服务未就绪 | AC-CF12、AC-CE1 |
| **E. 隔离与关停** | 正式数据零变化、双身份、端口释放、配置回滚 | AC-CD1、AC-CP3 |
| **F. 收尾补测** | 未就绪轮询修复、删除中重复点击（F9-b） | 收尾授权 |

---

## 4. 测试用例与结果

### 4.0 历史测试证据边界与复原说明（读本章前必读）

**本章的性质**：§4.1～§4.6 的表格是**依据历史实施报告与留存证据文件整理的"断言条目清单"**，其"实际"列记录的是当时页面上取到的读数。它**不是**一次自动化测试套件的执行输出，**不代表**存在 35 个可独立重跑的自动化测试用例，也**不代表**发生过"一次自动化测试运行"——真实交互由 Playwright 驱动浏览器逐步执行，断言结果由当次采集的 JSON / 截图 / 终端输出承载。

**四类证据分级**（本报告逐行标注的证据来源强度）：

| 等级 | 含义 | 本报告中的典型承载形式 |
|---|---|---|
| **E1 独立证据文件** | 存在可打开、可校验的具体文件 | `evidence/dom-assertions.json`（逐用例 DOM 断言与网络响应）、`evidence/screenshots/*.png`、`evidence/four-source-final.json`、`evidence/regression-tests.txt`、`evidence/shutdown-report.txt` |
| **E2 文档承载** | 无独立证据文件，结论仅由同期实施报告 / 验收复核文档的表格与叙述承载 | E 组的目录指纹、双身份记录、配置回滚 SHA；F 组轮询间隔读数 |
| **E3 环境输出** | 结论来自当时终端输出（命令 stdout）的现场读数，未落盘为独立证据文件 | 端口 `LISTENING=0`、进程 `Exists=False`、`ORPHAN_UNVERIFIED=0` 的即时判定 |
| **E4 不可确认** | 无任何可追溯材料，本报告**不予采用** | —— |

**复原规则**：凡证据列为"——"且无独立文件可指向的条目，一律写作"依据历史实施报告复原，无独立证据文件指针"；凡存在真实文件者写**真实相对路径**（相对 `.tmp/phase-5-b1-run/`），**不猜测、不臆造路径**。§7 的 N-1～N-7 属"未覆盖"，不属"不可确认"，两者不得混同。

**路径基准**：本表证据路径均相对 `.tmp/phase-5-b1-run/`，截图位于其 `evidence/screenshots/` 子目录。

### 4.1 A 组：回归基线

| 编号 | 用例 | 预期 | 实际 | 判定 |
|---|---|---|---|---|
| TC-A1 | Python unittest | 全通过 | `Ran 403 tests … OK`（10.0 s），exit 0 | **PASS** |
| TC-A2 | Java Maven | 全通过/按环境跳过 | surefire 31 份报告：tests **305** / passed **304** / failures 0 / errors 0 / skipped **1**（`RealPythonIntegrationTest` 按 `LOCALRAG_ENV` 门控跳过），exit 0 | **PASS** |
| TC-A3 | 前端构建 | exit 0 | `vite build` exit 0；`DocumentsView-*.js` 9.82 kB → 收尾后 10.08 kB | **PASS** |

> **注**：`skipped=1` 是**按设计跳过**（真实 Python 集成类默认不启用），不是失败。

### 4.2 B 组：页面功能（run 阶段，浏览器真实交互）

| 编号 | 用例 | 预期 | 实际 | 判定 | 证据文件（E1） |
|---|---|---|---|---|---|
| TC-B1 | 页面打开 | 标题正确、状态灯就绪、无横幅 | `文档管理 - 本地知识库智能问答系统`；「服务已就绪」；`banner_visible=false`；失败资源 0 | **PASS** | `evidence/dom-assertions.json`（case 4.1）；`evidence/screenshots/01-empty.png` |
| TC-B2 | 空库空态 | 显示空状态文案 + 上传可用 | 「知识库中暂无文档，请上传 PDF / DOCX / TXT 文件」；0 行 | **PASS** | `evidence/dom-assertions.json`（case 4.2）；`01-empty.png` 同 TC-B1 |
| TC-B3 | 页面上传 ok-small.txt | 201、行出现、状态就绪、Chunk≥1 | POST **201**；`chunkCount=2`；`indexSynced=true`；toast「上传成功：ok-small.txt，共 2 个片段」；行显示 `829 B / 就绪 / 2` | **PASS** | `evidence/dom-assertions.json`（case 4.3）；`evidence/screenshots/02-uploading.png`、`03-uploaded-first.png` |
| TC-B4 | 上传第二个文件 + 排序 | 最新在前 | POST 201，`chunkCount=12`；列表 2 行，新文件在首位；汇总「索引文档 2 索引片段 14」 | **PASS** | `evidence/dom-assertions.json`（case 4.4） |
| TC-B5 | 非法扩展名 `.md` | 被拒，行数不变 | **0 个请求发出**；warning「不支持的文档格式（.md），仅支持 pdf / docx / txt」；行数仍 2 | **PASS** | `evidence/dom-assertions.json`（case 4.5） |
| TC-B6 | 空文件 | 被拒，行数不变 | **0 个请求**；warning「文件内容为空：empty.txt」 | **PASS** | `evidence/dom-assertions.json`（case 4.6） |
| TC-B7 | 点击刷新 | 时间更新、数据不变 | 「最后一次刷新」时间更新；行数不变 | **PASS** | `evidence/dom-assertions.json`（case 4.7） |
| TC-B8 | 删除（含二次确认） | 确认框 → 200 → 行消失 | 确认框含文件名与不可恢复提示；DELETE 200 `{deleted:true,fileDeleted:true}`；toast「删除成功」；2 行 → 1 行 | **PASS** | `evidence/dom-assertions.json`（case 4.8）；`evidence/screenshots/04-delete-confirm.png` |
| TC-B9 | 取消删除 | 无请求、行数不变 | 确认框关闭；**0 个 DELETE**；行数不变 | **PASS** | `evidence/dom-assertions.json`（case 4.8b） |
| TC-B10 | 删除不存在（404） | 提示「文档不存在」+ 刷新 | 标题「文档不存在」+ 错误码 `NOT_FOUND` + 文件名；列表 3 行 → 2 行自动收敛；页面不崩溃 | **PASS** | `evidence/dom-assertions.json`（case 4.9）；`evidence/screenshots/06-not-found-404.png` |
| TC-B11 | 并发重复触发 | 仅 1 次请求 | 同一 tick 派发 2 次 change → **仅 1 个 POST** | **PASS** | `evidence/dom-assertions.json`（case 4.9b） |
| TC-B12 | 整页真重载 | 数据仍来自后端 | `fetch` 包装器消失（确认真重载）；2 行仍在；失败资源 0 | **PASS** | `evidence/dom-assertions.json`（case 4.10）；`evidence/screenshots/07-final-list.png` |
| TC-B13 | 伪装 PDF（`.pdf` 内容为纯文本） | 422 业务错误、列表新增「失败」行 | POST **502** + `upstreamStatus=422` + `INTERNAL_AI_HTTP_ERROR`；弹窗「内部 AI 服务返回错误」；列表新增「失败 / 0 片段」行 | **PASS** | `evidence/dom-assertions.json`（异常A）；`evidence/screenshots/05-processing-failed.png` |
| TC-B14 | 后端不可达（停 Java） | 明确网络类错误 | 弹窗与横幅「无法连接后端服务」；错误码 `PROXY_ERROR`；状态灯「后端未连接」；**上传按钮 disabled** | **PASS** | `evidence/dom-assertions.json`（异常B）；`evidence/screenshots/08-backend-down.png` |

### 4.3 C 组：四源一致性（run 阶段，同一时刻采集）

| 源 | 实测 |
|---|---|
| ① 页面 DOM | 2 行：`fake.pdf 失败 0`、`ok-two-pages.txt 就绪 12`；汇总「索引文档 1 / 索引片段 12」 |
| ② 网络响应 | POST 201 ×3（有效上传）、DELETE 200 与 404、GET 200 |
| ③ SQLite（隔离库只读） | `documents` 2 行（READY 1 / FAILED 1）；`chunks` 12 行；`PRAGMA foreign_key_check` 无违规 |
| ④ 磁盘（隔离 uploads） | 2 文件；`ok-two-pages.txt` SHA `3415BE1F71A927187E58A3C79DDB344F03173D91C738025E60C0ABF96F3C7F56` **与样本逐字节相同** |
| ⑤ Python 索引 | `document_count=1`、`chunk_count=12`、`faiss_ready=true`、`bm25_ready=true` |

| 判定 | **PASS**（页面 == 库；磁盘 SHA == 样本；索引计数 == READY 文档及其 Chunk；FAILED 不入索引符合设计） |
|---|---|

### 4.4 D 组：异常路径

| 编号 | 用例 | 实际 | 判定 |
|---|---|---|---|
| TC-D1 | 422 业务错误（伪装 PDF） | 502 + `upstreamStatus=422`，页面差异化提示 | **PASS** |
| TC-D2 | 404 不存在 | `NOT_FOUND` + 自动收敛 | **PASS** |
| TC-D3 | Python 不可达（停隔离 Python） | 502 `INTERNAL_AI_UNAVAILABLE`；页面提示清晰；**不误报成功** | **PASS** |
| TC-D4 | Java 不可达 | `PROXY_ERROR` + 状态灯「后端未连接」+ 上传禁用 | **PASS** |
| TC-D5 | 服务未就绪（`NOT_READY` + `/api/documents` 503） | 见 4.6 / 收尾阶段实测 | **PASS（收尾阶段）** |

### 4.5 E 组：隔离与关停

| 编号 | 用例 | 实际 | 判定 |
|---|---|---|---|
| TC-E1 | 正式数据零变化 | 目录指纹 `b350498793fb…d69b5b`、DB SHA `07CFC2B2…B0B7BAF4`、mtime 不变、`uploads` 不存在、无旁路文件 | **PASS** |
| TC-E2 | 隔离确实生效 | 隔离库有业务行、隔离 uploads 有文件 | **PASS** |
| TC-E3 | 双身份记录 | python（launcher≠listener）、java（相等）、vite（cmd≠node） | **PASS** |
| TC-E4 | 关停完整 | `taskkill` 全被拒 → `Stop-Process -Force`（身份已核验）→ 全部 `Exists=False`、三端口 `LISTENING=0`、`ORPHAN_UNVERIFIED=0` | **PASS** |
| TC-E5 | 配置回滚 | `vite.config.js` SHA = 基线；`package.json` 未改 | **PASS** |

### 4.6 F 组：收尾补测（closeout 阶段）

| 编号 | 用例 | 预期 | 实际 | 判定 |
|---|---|---|---|---|
| TC-F1 | 首次 readiness 检查 | 状态就绪、无横幅、上传可用 | 「服务已就绪」、无横幅、0 JS 错误 | **PASS** |
| TC-F2 | 定时轮询持续 | READY 态 30 s 一次 | 2 次轮询，t=30113 / 60168，**间隔 30,055 ms** | **PASS** |
| TC-F3 | 后端不可达感知 | OFFLINE 态 5 s 一次 | 4 次轮询间隔 **5023 / 5018 / 5012 ms**；状态灯「后端未连接」；上传禁用 | **PASS** |
| TC-F4 | 后端恢复感知 | 回到 READY | 500 → 200；随后 30 秒一次；状态灯回「服务已就绪」 | **PASS** |
| TC-F5 | 无未捕获异常 | `jsErrors=[]` | 全程 0 条 | **PASS** |
| TC-F6 | `NOT_READY` / 503 场景 | 状态灯「服务未就绪」、横幅带后端原因、上传禁用、错误码 `SERVICE_NOT_READY` | 全部符合；截图 `01-not-ready-503.png` | **PASS** |
| TC-F7 | **删除中重复点击（F9-b）** | 重复点击不产生第二个 DELETE | 20 s 延迟夹具构造窗口：按钮 `disabled=true` + `is-loading`；派发 2 次 click 均到达元素；**新增 DELETE = 0**、确认框 = 0；观测器 85 样本 / 49 个 disabled、`del` 恒为 1；后端按文档统计**每份恰好 1 次** | **PASS**（含方法学限制，见 §6） |

---

## 5. 测试结果汇总

| 组 | 断言条目数 | PASS | FAIL | PARTIAL | NOT RUN |
|---|---:|---:|---:|---:|---:|
| A 回归基线 | 3 | 3 | 0 | 0 | 0 |
| B 页面功能 | 14 | 14 | 0 | 0 | 0 |
| C 四源一致性 | 1（含 5 源） | 1 | 0 | 0 | 0 |
| D 异常路径 | 5 | 5 | 0 | 0 | 0 |
| E 隔离与关停 | 5 | 5 | 0 | 0 | 0 |
| F 收尾补测 | 7 | 7 | 0 | 0 | 0 |
| **合计** | **35** | **35** | **0** | **0** | **0** |

> 与验收标准的对应关系：30 项标准（AC-CF1～F12、R1～R5、D1～D4、S1～S5、H1～H4）最终**全部 PASS**；本表所列 **35 个断言条目**是按这 30 项验收标准重排的检验点，**不代表 35 个独立自动化测试用例，也不代表发生过一次自动化测试运行**（证据性质见 §4.0），**不是**验收标准的替代。

---

## 6. 方法学限制（必须保留）

| # | 限制 | 说明 |
|---|---|---|
| M-1 | **F9-b 的重复点击不是第二次真实鼠标点击** | 因共享浏览器实例被另一无关进程反复导航（`127.0.0.1:5180`），多步 Playwright 交互中途失效；改用页面内 `dispatchEvent` 在原子脚本内完成。该替代**更严格**：浏览器对 `disabled` 按钮的真实点击不派发事件，而 `dispatchEvent` 会强制送达（本轮确认收到 2 次 click），即便如此仍未产生第二次 DELETE |
| M-2 | 删除延迟由**隔离测试夹具**注入 | `delay_forwarder.py` 仅对 `DELETE /internal/index/documents/*` 注入 20 s 延迟，经 Java 启动参数 `--localrag.internal-ai.base-url` 接入；**未改任何产品代码/配置** |
| M-3 | 延迟取值经三次迭代 | 6 s（窗口内未采到）→ 45 s（超过前端 `DELETE_TIMEOUT=30000`，页面报超时而后端成功）→ **20 s（采用）** |
| M-4 | 未验证项 | 413 超大文件、上传进度百分比、进程命令行/父子树、`PENDING`/`ACTIVE` 状态、`indexSynced=false` 的 UI、F9-c 失败路径 |
| M-5 | 既有缺陷的发现与修复 | `useReadiness.js` 定时回调调用了不存在的 `check()`（实为 `runCheck()`），且仅改函数名后仍只轮询一次；最终改为 `refresh()`。修复经授权，SHA `806EAC9F…` → `247EA4B0…` → `547B2950…` |

---

## 7. 未覆盖范围

| 编号 | 未覆盖 | 原因 |
|---|---|---|
| N-1 | 413（>50 MB）真实上传 | 未生成 50 MB 样本；前端预校验 + 后端 `DocumentUploadLimitTest` 已覆盖 |
| N-2 | 上传进度百分比 | `fetch` 无进度事件；页面如实显示"已耗时" |
| N-3 | 进程命令行 / 父子树 | 环境 Access denied |
| N-4 | `PENDING` / `ACTIVE` 状态渲染 | 同步上传模型下 `PENDING` 几乎不可见；库中无 `ACTIVE` 数据 |
| N-5 | `indexSynced=false` 的 UI | 需打断 Python 索引接口 |
| N-6 | F9-c（索引删除失败 → 保持 DELETING） | 20 s 延迟轮后端最终仍返回 200（成功路径），不构成失败路径 |
| N-7 | `indexWarning` 字段的 UI 呈现 | 同上（未构造异常见） |

---

## 8. 最终测试结论

**PHASE 5-B-1 集成测试：PASS**（35 个断言条目全部 PASS，依据 30 项验收标准重排；**不代表 35 个独立自动化测试用例，也不代表一次自动化测试运行**，证据性质见 §4.0；对应 30 项验收标准全部 PASS）

- 前端 3 个文件新增/重写、1 个文件（`useReadiness.js`）经授权修复调用点；后端 **0 行改动**；
- 页面功能 14 项、四源一致性、异常路径 5 项、隔离关停 5 项全部通过；
- 收尾阶段补齐了 `NOT_READY`/503 场景与 F9-b 重复点击，使原 2 项 PARTIAL 全部消除；
- 正式数据零变化，`ORPHAN_UNVERIFIED=0`。

**同时必须声明**：M-1 的方法学限制（`dispatchEvent` 而非真实鼠标）与 N-1～N-7 的未覆盖范围**不得省略**；若评审要求"两次都必须是真实鼠标点击"，F9-b 应退回 PARTIAL —— 本报告不替评审方下此结论。

---

## 9. 文件完整性记录

| 项 | 值 |
|---|---|
| 相对路径 | `docs/PHASE-5/PHASE-5-B1-INTEGRATION-TEST-REPORT.md` |
| 操作类型 | **新建（历史补录）** |
| 字节数 / 行数 / SHA-256 | 见《PHASE-5-DOCUMENT-INVENTORY-AND-CLOSEOUT》§3 |
