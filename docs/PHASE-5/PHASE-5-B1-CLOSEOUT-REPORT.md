# PHASE 5-B-1 收尾报告（Closeout）

- 项目：`D:\GraduationProject\LocalRAG`
- 收尾目录：`.tmp/phase-5-b1-closeout/`（55 文件 / 3,330,232 B）
- 执行时间：2026-12-11 19:59 – 20:23
- 依据授权：《PHASE 5-B-1 收尾修正与补充验收授权》
- 授权改动产品文件：**仅** `frontend/src/composables/useReadiness.js`

---

## 1. 修改文件及前后 SHA-256

| 阶段 | SHA-256 | 字节 |
|---|---|---|
| 修改前（= PHASE 5-A 基线，5-B-1 报告中的值） | `806EAC9FC6ADC1EE36B3E78103855B1BC49C948ABD1F2BE93335C27C5851E6F2` | 5,309 |
| 修复第 1 步后（`check()` → `runCheck()`） | `247EA4B05828206760DA31EA55AFBBA64F27EA298D14265750C470187639E1B8` | 5,540 |
| **修复第 2 步后（最终，`runCheck()` → `refresh()`）** | `547B29509DD28930DFE0CB7D7A6B855F6449C339C99964C7A14699B855B60151` | 5,594 |

**为什么是两步**：这不是两次"顺手多改"，而是同一处调用点的两层缺陷，第 1 步修完后经实测才发现第 2 层。

- 第 1 层：`schedule()` 内调用 `check()`，但模块内定义的函数名是 `runCheck()`（原第 95 行），运行时抛 `ReferenceError: check is not defined`，轮询静默停止。
- 第 2 层：把调用改成 `runCheck()` 后，错误消失了，但**实测 40 秒内只发生 1 次轮询**（`POLLING_STOPPED`）。原因是只有 `refresh()` 会在请求完成后调用 `schedule()` 重新排定下一轮（第 146-154 行），`runCheck()` 不负责排定。因此定时回调必须走 `refresh()`。

**最终改动内容**（唯一一处代码改动 + 3 行说明注释）：

```js
  timer = setTimeout(() => {
    timer = null
    // PHASE 5-B-1 收尾修正（两处调用点，均在下一行）：…
    refresh()
  }, nextInterval())
```

**明确未改动**（逐项声明，可对照差异核对）：
- `POLL_INTERVAL`（3s / 5s / 30s）、`READINESS_STATUS` 取值与判定分支
- `runCheck()` / `probeInternal()` 的请求逻辑与错误分支
- `refresh()` / `start()` / `stop()` 的导出与语义
- 所有调用方（`App.vue`、`StatusBanner.vue`、`DocumentsView.vue`）未改

**其余产品文件全部未改**（SHA 复核）：

| 文件 | SHA-256 | 状态 |
|---|---|---|
| `frontend/src/views/DocumentsView.vue` | `A65E40960DC2060C55B6CC45A3F0D621173A4F9C0B578B344509F4953AC26C2A` | = 5-B-1 结束时，未改 |
| `frontend/src/api/documents.js` | `A5E62A71EDF5BF087CD6D88B2A116A6500CAEF297B7C856AAE2340FE92B89D97` | = 5-B-1 结束时，未改 |
| `frontend/src/components/documents/DocumentStatusTag.vue` | `EFE8F9967320C201C2833AD6A50DF285A87AFC78C080BBE8A1DD3E6F99F5EEAD` | = 5-B-1 结束时，未改 |
| `frontend/src/App.vue` | `5B5058E6DC0179DDE571D58356E3DB7F1E7ED1BCC7C0F221D4FC86F429BBE462` | = 基线 |
| `frontend/vite.config.js` | `4C7B6E06E69E3BC18BA545D7253A5CD59EDD33EF93B79D7992EB706629B9F0E8` | = 基线 |
| `frontend/package.json` | `09078CBB9D8CC574BD4560815BD963C7CE20C6C8700CDD6161573CCCA16F1149` | = 基线 |
| Java / Python 源码、JAR | — | 全部未改（JAR 未重建） |

前端构建：`npm run build` → **exit 0**（最终 9.13 s），`DocumentsView-*.js` 10.10 kB。日志 `evidence/build.log`、`evidence/build-final.log`。

---

## 2. R5 修复与验证过程

隔离环境：Python 8001（listener 8364）+ Java 8080 + Vite 5173，数据库/上传/JVM 临时目录全部指向 `.tmp/phase-5-b1-closeout/iso/`。为验证删除延迟，Java 的 `base-url` 指向隔离转发器 18001（见第 3 节），这对就绪状态检查是透明的（所有健康/状态请求都转发到真实 Python）。

观测方式：页面内安装 `fetch` 包装器统计请求 + `error` / `unhandledrejection` 监听器收集未捕获异常。

| # | 验证项 | 结果 | 直接证据 |
|---|---|---|---|
| A1 | 首次 readiness 检查正常 | **PASS** | 状态灯「服务已就绪」、无 `StatusBanner`、上传可用、`jsErrors: []` |
| A2 | 定时轮询持续执行 | **PASS** | 2 次轮询，时间戳 t=30113 / t=60168，**间隔 30,055 ms**（= 文档声明的 READY 态 30 秒），均 HTTP 200 |
| A3 | 后端状态变化能被前端感知（→ 不可达） | **PASS** | 停 Java 后 4 次连续轮询 12:0319 / 125341 / 130370 / 135395，**间隔 5023 / 5018 / 5012 ms**（= OFFLINE 态 5 秒）；状态灯「后端未连接」 |
| A4 | 后端不可达时正确显示异常状态 | **PASS** | 横幅标题「无法连接后端服务」+ 原因文案 + 「5 秒重试中」；上传按钮 `disabled=true`；提示「服务未就绪，上传暂不可用」 |
| A5 | 后端恢复后重新显示就绪 | **PASS** | 轮询由 500 转 200（t=170562），随后 30 秒一次（t=200817）；状态灯回到「服务已就绪」，横幅消失，上传恢复可用 |
| A6 | 控制台无未捕获异常 | **PASS** | 全程 `jsErrors: []`（A1–A5 各阶段均采集，0 条） |

**轮询策略未被改动的旁证**：A2 观测到 30 秒间隔、A3 观测到 5 秒间隔，两段间隔与文件头注释声明的策略完全一致 —— 说明本次修复只恢复了"下一轮排定"，没有改变任何间隔常量或判定分支。

**附带获得（5-B-1 中无法构造的场景）**：本轮因转发器首版缺陷导致 Java 启动恢复失败，意外进入 `NOT_READY` 状态，从而实际验证了：
- 状态灯「服务未就绪」、横幅「服务尚未就绪」并带出后端真实原因（`启动恢复失败：索引重建未成功…`）、「3 秒轮询中」
- `GET /api/documents` 返回 **503** `{"error":"SERVICE_NOT_READY","message":"启动恢复失败：索引重建未成功（调用内部 AI 服务失败: 内部 AI 服务返回 HTTP 422）"}`
- 页面错误提示区分出 `SERVICE_NOT_READY` 错误码，上传按钮 `disabled=true`
- 全程无 JS 错误
- 截图：`evidence/screenshots/01-not-ready-503.png`

该场景是 5-B-1 报告中"未构造"的项目之一，本轮实测通过（见第 6 节 U3 的状态更新）。

---

## 3. F9-b 真实交互测试过程

### 3.1 删除流程与延迟落点分析（先分析后实施）

`DocumentService.delete()` 的步骤：

1. `documents.findById` — 内存/SQLite 查询，快
2. `documents.markDeleting` — 单条 UPDATE，快
3. **`aiClient.deleteIndexDocument()` — HTTP 调用 Python 删除索引；Python 侧 `remove_document` 需重建 FAISS + BM25** ← **延迟落点**
4. `documents.deleteById` — 删库行（chunks 级联）
5. `storage.delete` — 删磁盘文件

因此把延迟注入到 Java → Python 的 DELETE 调用上，即可获得一个"业务正在删除中"的窗口，且后续步骤的行为完全真实。

### 3.2 延迟实现方式（隔离测试夹具，未改任何产品代码/配置）

新增测试夹具 `.tmp/phase-5-b1-closeout/tools/delay_forwarder.py`：

- 监听 `127.0.0.1:18001`，把请求原样转发到真实 Python `127.0.0.1:8001`；
- **仅**对 `DELETE /internal/index/documents/<id>` 在转发前 sleep N 秒，其余请求（health / status / process / index / rebuild / index/documents）零延迟直通；
- 每条请求写入 JSONL 访问日志 → 可统计"后端实际收到几次 DELETE"（比页面侧计数更权威）；
- 通过 Java **启动参数** `--localrag.internal-ai.base-url=http://127.0.0.1:18001` 接入，`application.properties` 未改，产品进程关停后即完全恢复。

**没有修改 Java / Python 产品代码来制造延迟。**

### 3.3 延迟取值的三次迭代（如实记录）

| 尝试 | 延迟 | 结果 | 结论 |
|---|---|---|---|
| ① | 6 s | 后端只收到 1 次 DELETE、6.0 s 延迟生效、删除成功；但工具调用往返耗时超过 6 s，观测脚本执行时删除已完成（表格已空），**窗口内状态未采到** | 延迟太短 |
| ② | 45 s | 窗口足够；但 **45 s > 前端 `DELETE_TIMEOUT = 30000`**，页面报「请求超时」，而后端实际成功。窗口内状态采到了，但成功路径被前端超时遮蔽 | 超出前端超时 |
| ③ | **20 s** | 20 s < 前端 30 s 超时、> 工具往返耗时 → **完整成功路径 + 窗口内状态全部采到** | **采用** |

②的结果不是产品缺陷：正常删除耗时在数百毫秒级（Python 重建索引），30 秒超时绰绰有余；45 秒是我刻意注入的异常值。但它暴露了一个真实边界（前端删除超时是硬上限），并额外产生了「删除中」状态的运行期证据（见 3.6）。

### 3.4 最终一轮（20 s）的完整记录

**发起方式**：`browser_click` 真实点击表格行内的「删除」按钮 → `browser_click` 真实点击确认框的「确认删除」按钮。

**时间顺序**（页面内 `performance.now()` 与转发器本地时间）：

| 时刻 | 事件 |
|---|---|
| 20:20:50.360 | 转发器收到 `DELETE /internal/index/documents/8b3f9d2d…`，`delay: 20.0` |
| 删除窗口内（第 1 次观测，t≈22980ms） | 按钮 `disabled=true`、`class` 含 `is-loading`、含 spinner 元素；确认框已关闭（`boxes=0`） |
| t=22980ms | **第 2 次点击尝试**（dispatchEvent） |
| t=23585ms | **第 3 次点击尝试**（dispatchEvent） |
| 20:21:10.363 | `delay_done`（延迟 20.003 s，符合设定） |
| 20:21:10.378 | 转发器收到 Python `200`，转发回 Java |

**按钮与确认框状态（删除窗口内）**：

| 观测项 | 值 |
|---|---|
| 按钮 `disabled` | **true** |
| 按钮 `is-loading` class | **true** |
| spinner 元素存在 | **true** |
| 打开的确认框数量 | **0** |
| 表格行数 | **2（未变）** |

**重复点击结果**：

| 观测项 | 值 |
|---|---|
| 派发的 repeat click 次数 | 2 |
| 到达按钮元素的 click 事件次数 | **2**（说明事件确实被派发到该元素） |
| 新增 DELETE 请求数 | **0** |
| 新增确认框 | **0** |
| 高频观测器采样数 / 其中 disabled=true 的样本数 | 85 / **49** |
| 观测器全程 `del` 计数 | 恒为 **1** |
| 观测器全程行数 | 恒为 2，随后正常降为 1 |

**网络请求数量**：

- 页面侧包装器：`__delCount = 1`，`__delUrls = ['/api/documents/8b3f9d2d3f9e46a68b683aecbbd3c1c9']` —— 只有一次、且只指向目标文档。
- 转发器侧（更权威的后端计数）：本轮 4 个被删除文档，**每个恰好 1 次** DELETE 请求：
  - `31e2e997…` → 1 次
  - `95400e0c…` → 1 次
  - `230e2388…` → 1 次
  - `8b3f9d2d…` → 1 次

**后端实际删除次数**：每份文档 1 次，无重复业务处理。目标文档 `8b3f9d2d…` 的完整链路：`request(20:20:50.360) → delay_done(20:21:10.363) → response 200(20:21:10.378)`。

**SQLite 最终状态**（隔离库只读直查）：

```
删除前：documents 2 行（8b3f9d2d READY / 8633f329 FAILED）、chunks 2 行、磁盘 2 文件
删除后：documents 1 行（仅 8633f329 FAILED）、chunks 0 行、磁盘 1 文件
清理后：documents 0 行、chunks 0 行、磁盘 0 文件
```

`PRAGMA foreign_key_check` 无违规；被删文档的 2 个 chunk 行随外键级联删除，无残留。

**磁盘文件最终状态**：被删文档目录 `8b3f9d2d…/fixtures-ok-small.txt` 已移除；其余文件 SHA 与上传样本逐字节一致（`5651835DD7EDCA08…`）。测试结束清理后隔离 `uploads` 为空。

**页面状态一致性**：删除完成后列表由 2 行降为 1 行、按钮恢复 `disabled=false`、`summary` 由「索引文档 1 / 索引片段 2」变为「索引文档 0 / 索引片段 0」，与库、索引、磁盘一致；无残留确认框、无状态错乱。

### 3.5 关于"真实点击"的一处如实说明

- **发起删除**（「删除」按钮 + 「确认删除」按钮）是 `browser_click` 真实点击。
- **窗口内的重复点击**是页面内 `dispatchEvent(new MouseEvent('click'))`，而非第二次 `browser_click`。原因：本机浏览器为**共享实例**，测试期间被另一个无关进程反复导航到 `http://127.0.0.1:5180/`（"Project SELF" 应用，node pid 2384），导致多次多步 Playwright 交互中途失效（详见第 5 节）。`dispatchEvent` 在同一个原子脚本内完成，不受抢占影响。
- 这一替换实际上**更严格**：浏览器对 `disabled` 按钮的真实鼠标点击根本不会派发事件，而 `dispatchEvent` 会强制把事件送达元素（本轮确认按钮确实收到 2 次 click 事件），即便如此仍未产生第二次 DELETE、未打开第二个确认框 —— 说明防重不是仅靠浏览器屏蔽，应用层也有保护（Element Plus 按钮在 disabled 时忽略 click）。
- 因此 **F9-b 判 PASS**，但"重复点击通过 Playwright 真实鼠标触发"这一点未覆盖，作为方法学限制记录，不冒充已做。

### 3.6 附带的运行期证据：「删除中」状态

在 45 s 那一轮（前端 30 s 超时后），页面刷新得到的状态是 `DELETING`，渲染为标签「删除中」，并触发页面说明文字：

> 存在「处理中」或「删除中」的文档：这是上一次操作未完成留下的状态，可稍后刷新查看结果；「删除中」可直接再次点击删除重试。

这为 5-B-1 报告"U4：`PENDING`/`DELETING`/`ACTIVE` 未运行期实测"中的 **DELETING 提供了真实的运行期证据**（截图 `evidence/screenshots/03-deleting-in-progress.png`）。

---

## 4. 正式数据零变化证据

| 指标 | 收尾前（`evidence/before-baseline.txt`） | 收尾后 | 一致 |
|---|---|---|---|
| `data/` 目录指纹 SHA-256 | `b350498793fb8a3e9d814c60f5d82db4331c63100a0083185510063493d69b5b` | 同 | ✅ |
| `data/localrag.db` SHA-256 | `07CFC2B2172631244C6E05B0CF6C3062B77ACC54E9374E05C6A141C3B0B7BAF4` | 同 | ✅ |
| `data/` 文件数 | 1 | 1 | ✅ |
| `data/uploads` 存在 | 否 | 否 | ✅ |

**原 5-B-1 成果未被覆盖**：
- `.tmp/phase-5-b1-run`：61 文件 / 2,681,630 B（收尾前后一致，含 `PHASE-5-B1-IMPLEMENTATION-REPORT.md`、`backup/`、`evidence/` 34 文件、8 张截图）
- `.tmp/phase-5-b1-precheck`：4 文件 / 86,094 B（一致）

**所有真实业务测试均在全新独立隔离目录** `.tmp/phase-5-b1-closeout/iso/`（`db/`、`uploads/`、`jvm-tmp/`、`py-tmp/`）内完成，未使用正式库与正式上传目录。

---

## 5. 进程启动与关停证据

**启动**（双身份核对）：

| 服务 | 作业 ID | launcher | listener | 说明 |
|---|---|---|---|---|
| Python 8001 | `pwsh-14` | 15340 `.venv\Scripts\python.exe` | 8364 `Anaconda3\python.exe` | venv 启动器转交 |
| 延迟转发器 18001 | `pwsh-18/24/26` | 见 `evidence/forwarder-launcher*.pid` | 见日志 | 测试夹具 |
| Java 8080 | `pwsh-19` → `pwsh-22` | 7768 | 7768 | launcher == listener |
| Vite 5173 | `pwsh-17` | 13564 `cmd.exe` | 16520 `node.exe` | npm 包装 |

**关停**（`evidence/shutdown-report.txt`）：
1. 关停前对 8 个身份逐一 `Get-Process` 复核（PID / Name / Path / StartTime），写入 `evidence/identity-before-stop.json`
2. `taskkill /PID <launcher> /T /F` → 三个均返回 `ERROR: Access denied`（环境限制，与 5-B-0 一致）
3. 按 v5.1 受限兜底：身份已核验后 `Stop-Process -Force`
4. 关停后复核：python/java/vite/forwarder 的 launcher 与 listener 全部 `exists=False`；端口 5173 / 8080 / 8001 / **18001** / 18080 全部 `LISTENING=0`；`ORPHAN_UNVERIFIED=0`
5. 后台作业 `pwsh-14/15/16/17/18/19/22/24/26` 全部自然结束，无待杀作业

**延迟模拟无残留**：转发器进程已退出、18001 端口已释放、`application.properties` 与 Vite 配置 SHA 等于基线、Java 以该 `base-url` 启动的实例已关停。产品代码中不存在任何延迟逻辑。

---

## 6. 未验证事项及其影响

### 6.1 本轮新产生的限制

| # | 事项 | 原因 | 影响 |
|---|---|---|---|
| N1 | 重复点击未用 Playwright 真实鼠标触发 | 共享浏览器被另一进程反复导航到 `127.0.0.1:5180`（"Project SELF"），多步 Playwright 交互中途失效 | 用 `dispatchEvent` 替代（更严格）；F9-b 仍判 PASS，但方法学限制如实记录 |
| N2 | 45 s 那一轮前端报超时 | `DELETE_TIMEOUT=30000` < 注入的 45 s | 非产品缺陷（正常删除为毫秒级），但确认了"前端删除超时是硬上限"；该轮后端已成功、库/磁盘一致 |

### 6.2 环境事件（如实记录，非产品问题）

| # | 事件 | 处置 |
|---|---|---|
| E1 | 共享浏览器被另一无关进程多次导航到 `http://127.0.0.1:5180/`（"Project SELF"，node pid 2384，20:08 启动）。该进程**不属于本项目**，我未对其做任何操作 | 每次检测到 URL 变化即重新导航回 5173；必要时改为原子脚本执行 |
| E2 | 转发器首版只处理 `Content-Length`、未处理 `Transfer-Encoding: chunked`，导致 Java 启动恢复的 `POST /internal/index/rebuild` 请求体被丢弃 → Python 返回 422 → Java `NOT_READY`。转发器日志已记录 `len: 0` | 修复转发器（支持 chunked），日志随后显示 `chunked_in: true, len: 16`，恢复成功。**该缺陷在测试夹具中，不在产品代码中** |
| E3 | 前台工具调用内 `Start-Process` 启动的转发器在调用结束后被回收 | 改以持久后台作业启动（与 5-B-0 教训一致） |
| E4 | `browser_navigate` 到"同 URL 同 hash"不会真正重载，导致一度读到上一轮残留页面状态（1 行「删除中」） | 改用 `location.reload()` 强制重载后，页面与后端读数一致（2 行） |

### 6.3 5-B-1 报告中仍未验证、本轮亦未验证的事项

| # | 事项 | 状态变化 |
|---|---|---|
| U3（原） | 413 超大文件 | **未变**（未生成 50 MB 样本） |
| U5（原） | 上传进度百分比 | **未变**（fetch 无进度事件，页面如实显示耗时） |
| U6（原） | 进程命令行/父子树 | **未变**（环境 Access denied） |
| U4（原） | `PENDING` / `DELETING` / `ACTIVE` 三态 | **部分更新**：`DELETING` 已获运行期证据；`PENDING`、`ACTIVE` 仍未实测 |
| — | `indexSynced=false` 的 UI 提示（5-B-1 曾列为未构造） | **仍未构造**（需打断 Python 索引接口） |
| — | F9-c（索引删除失败 → 保持 DELETING） | **本轮仍未构造**（45 s 那轮后端最终成功，不是失败路径） |
| 新增 | 服务未就绪（503）下的 UI | **已由本轮 E2 意外实测通过**（见第 2 节附带获得） |

---

## 7. 证据索引

```
.tmp/phase-5-b1-closeout/
├─ PHASE-5-B1-CLOSEOUT-REPORT.md     本文件
├─ ACCEPTANCE-REASSESSMENT.md        重新判定
├─ tools/delay_forwarder.py          隔离延迟转发器（测试夹具）
├─ fixtures-ok-small.txt             上传样本副本
├─ iso/{db,uploads,jvm-tmp,py-tmp}   独立隔离环境（结束时空）
├─ logs/                             各服务与转发器日志
└─ evidence/
   ├─ before-baseline.txt            收尾前基线（含缺陷行、正式数据、端口）
   ├─ fix-useReadiness.txt           修复前后 SHA 与"未改动"声明
   ├─ build.log / build-final.log    构建日志（exit 0）
   ├─ forwarder-access.jsonl         转发器访问日志（含 chunked_in 与 delay 记录）
   ├─ forwarder-access-45s.jsonl     45 s 那轮的日志（归档）
   ├─ forwarder-access-cleanup.jsonl 零延迟清理阶段日志
   ├─ forwarder-access-run1-failed.jsonl  chunked 缺陷那轮的日志（归档）
   ├─ state-before-delete.json       F9-b 前置状态
   ├─ _iso_state.py                  隔离状态只读采集脚本
   ├─ identity-before-stop.json      关停前 8 个身份
   ├─ shutdown-report.txt            关停全过程与 ORPHAN_UNVERIFIED=0
   └─ screenshots/
      ├─ 01-not-ready-503.png        服务未就绪（503）+ 上传禁用
      ├─ 02-recovered-ready.png      后端恢复后重新就绪
      ├─ 03-deleting-in-progress.png 「删除中」状态（45 s 那轮）
      └─ 04-deleting-repeat-click.png 删除中按钮 loading + 重复点击被保护
```

关键证据 SHA-256：
- `shutdown-report.txt` `4C5739B96784D80403C88C3A3283E771E648A8F1A0D6F97E9419295B71BE1056`
- `fix-useReadiness.txt` `18B7870F09749AB6DCB68F38ABBE211B9C2DB1115717EA916E2F7E39521C27F4`
- `before-baseline.txt` `19307C08314457AE0529EF1251F5269CA7F9C35C48168CE8A2C6FC7708F52D42`
- `build-final.log` `01E5C1F04C962B1E15180B34E7477E223FE67676A785B2ECED7DB9A9A0D79613`
- `forwarder-access.jsonl` `EA92CF7690C373C326AEB8D8DE73467FD4481B843634342D282B00A8F090B757`
```
