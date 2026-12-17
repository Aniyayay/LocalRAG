# PHASE 5-B-1 实施报告（文档管理页 + 真实后端联调）

- 项目：`D:\GraduationProject\LocalRAG`
- 工作根：`.tmp/phase-5-b1-run/`（60 文件 / 2,665,711 B）
- 执行时间：2026-12-11 19:15 – 19:38
- 依据：`PHASE-5-B1-READONLY-INVENTORY.md` / `PHASE-5-B1-IMPLEMENTATION-PLAN.md` / `PHASE-5-B1-ACCEPTANCE-CRITERIA.md`
- **最终判定：PARTIAL**（F 组功能 11/12 PASS、1 项 PARTIAL；R 组 4/5 PASS、1 项 PARTIAL；D/S/H 全 PASS）

---

## 1. 修改文件及修改前后 SHA-256

### 新增（2 个）

| 文件 | 字节 | SHA-256 |
|---|---|---|
| `frontend/src/api/documents.js` | 9,806 | `A5E62A71EDF5BF087CD6D88B2A116A6500CAEF297B7C856AAE2340FE92B89D97` |
| `frontend/src/components/documents/DocumentStatusTag.vue` | 1,461 | `EFE8F9967320C201C2833AD6A50DF285A87AFC78C080BBE8A1DD3E6F99F5EEAD` |

### 重写（1 个）

| 文件 | 修改前 SHA-256 | 修改后 SHA-256 | 字节变化 |
|---|---|---|---|
| `frontend/src/views/DocumentsView.vue` | `93538E73EFFF2600E1FA369E226B58CFC5037E0F154BBA9890E20385A2076AED` | `A65E40960DC2060C55B6CC45A3F0D621173A4F9C0B578B344509F4953AC26C2A` | 2,071 → 13,763 |

### 基线内其余文件全部未变（逐项复核）

`http.js` `AE6858AD…` ｜ `system.js` `C1F3B746…` ｜ `useReadiness.js` `806EAC9F…` ｜ `App.vue` `5B5058E6…` ｜ `vite.config.js` `4C7B6E06…` ｜ `package.json` `09078CBB…` ｜ `ChatView.vue` `081692F9…` ｜ `router/index.js` `A737F9E2…` ｜ `main.js` `7C534058…` ｜ JAR `A028A308…`

**后端零改动**（Java 源码、Python 源码、`application.properties`、JAR 全部等于基线）。

### 预期副产物（非源码）
`frontend/dist/` 由授权的 `npm run build` 重新生成：7 文件 / 1,460,540 B（基线 7 / 1,448,456 B）。

### 备份
`backup/` 内 3 个原始文件副本，SHA 与基线逐一相同。

---

## 2. 后端回归测试结果

| 套件 | 命令 | 结果 |
|---|---|---|
| Python unittest | `.venv\Scripts\python.exe -m unittest discover -s tests` | **403 tests OK**，exit 0，10.051 s（= 基线 403） |
| Java Maven | `mvn -q test` | **exit 0**，31 个 surefire 报告：tests 305 / passed 304 / failures 0 / errors 0 / skipped 1（= 基线 305，`RealPythonIntegrationTest` 按环境变量跳过） |

**隔离条件确认（测试前）**：13/13 个 `@SpringBootTest` 类均有 `@DynamicPropertySource` 覆盖 `localrag.database.path`；`tests/` 与 `java-backend/src/test` 内无 `data/localrag` 引用；`java-backend/data/uploads` 为预先存在的空目录，本轮未写入文件。

---

## 3. 前端构建结果

| 阶段 | 命令 | 结果 |
|---|---|---|
| 首次构建 | `npm run build` | exit 0，1622 modules，`DocumentsView-*.js` 9.82 kB |
| 最终构建 | `npm run build` | exit 0，4.12 s，`DocumentsView-*.js` 10.08 kB，`DocumentsView-*.css` 1.60 kB |

首次构建在 workspace-write 沙箱下失败于 `spawn EPERM`（esbuild 需管道 stdio 子进程），按沙箱规则就地提权 `danger-full-access` 后成功。构建日志：`evidence/build.log`、`evidence/build-final.log`。

---

## 4. 真实页面联调结果

三服务以持久后台作业启动，双身份核验：

| 服务 | 作业 ID | launcher | listener | 关系 |
|---|---|---|---|---|
| Python 8001 | `pwsh-9` | 9300 `.venv\Scripts\python.exe` | 4636 `Anaconda3\python.exe` | venv 启动器转交（不同 PID 属正常） |
| Java 8080 | `pwsh-10` → `pwsh-12` | 2476 → 12620 | 同 launcher | launcher == listener |
| Vite 5173 | `pwsh-11` | 15036 `cmd.exe`（npm 包装） | 9456 `node.exe` | 不同 PID（npm → node） |

**联调用例结果（全部由页面交互发起）**

| # | 用例 | 结果 | 关键证据 |
|---|---|---|---|
| 4.1 | 页面打开 | PASS | 标题正确、状态灯「服务已就绪」、无横幅、失败资源 0 |
| 4.2 | 空库空态 | PASS | 「知识库中暂无文档，请上传 PDF / DOCX / TXT 文件」 |
| 4.3 | 上传 ok-small.txt | PASS | 上传中文案「已耗时 0 秒」+ 按钮「处理中…」；POST **201** chunkCount 2；toast「上传成功：ok-small.txt，共 2 个片段」 |
| 4.4 | 上传 ok-two-pages.txt + 排序 | PASS | POST 201 chunkCount 12；列表最新在前；汇总条「索引文档 2 索引片段 14」 |
| 4.5 | 非法扩展名 `.md` | PASS | **0 个请求发出**，warning「不支持的文档格式（.md），仅支持 pdf / docx / txt」，行数不变 |
| 4.6 | 空文件 | PASS | 0 个请求，warning「文件内容为空：empty.txt」 |
| 4.7 | 点击刷新 | PASS | 最后刷新时间更新、数据不变 |
| 4.8 | 删除（确认框→确认） | PASS | 确认框含文件名；DELETE 200 `{deleted:true,fileDeleted:true}`；toast「删除成功」；行消失 |
| 4.8b | 取消删除 | PASS | 确认框关闭、**0 个 DELETE 请求**、行数不变 |
| 4.9 | 删除不存在（404） | PASS | 标题「文档不存在」+ 错误码 NOT_FOUND + 文件名；列表自动 3→2 行；页面不崩 |
| 4.9b | 并发重复触发 | PASS | 同一 tick 两次 change → **仅 1 个 POST** |
| 4.10 | 整页刷新（真重载） | PASS | 重载后 fetch 包装器消失、数据仍在（2 行）、失败资源 0 |
| 异常A | 伪装 PDF → 422 | PASS | 502 `INTERNAL_AI_HTTP_ERROR` / upstreamStatus 422；弹窗标题「内部 AI 服务返回错误」；列表自动新增「失败」行 |
| 异常B | 后端不可达 | PASS | 弹窗「无法连接后端服务」；横幅「无法连接后端服务」；状态灯「后端未连接」；**上传按钮 disabled + 提示「服务未就绪，上传暂不可用」** |

**交互方式声明**：除「选择文件」的系统对话框无法自动化外，刷新/删除/确认/取消均为真实点击；文件上传走页面自身的 `change → 校验 → FormData → fetch` 链路，文件字节与 fixtures 完全一致；未用 curl/Invoke-RestMethod 替代页面请求。

---

## 5. 37 条验收标准逐项结果

### F 组（功能）

| AC | 结果 | 说明 |
|---|---|---|
| F1 列表真实加载 | **PASS** | DOM 与 `GET /api/documents` 响应逐字段一致 |
| F2 排序 | **PASS** | 最新在前（`created_at DESC`） |
| F3 空库空态 | **PASS** | 空状态文案 + 上传可用 + 0 行 |
| F4 上传成功 | **PASS** | 上传中反馈 + 成功提示 + 行出现 + chunkCount≥1，且由页面触发 |
| F5 四源同证 | **PASS** | 见第 6 节 |
| F6 非法文件（a/b/c） | **PASS** | a/b 实测 0 请求；c 前端预校验经代码审阅（未生成 50 MB 样本，已披露） |
| F7 重复点击抑制 | **PASS** | 同 tick 两次触发仅 1 个 POST；按钮 loading/disabled |
| F8 删除同步 | **PASS** | 确认框 + `fileDeleted=true` 才提示成功 + 四源消失 |
| **F9 删除异常路径** | **PARTIAL** | F9-a（404）实测 PASS；**F9-b（删除中重复点击）未实测**；F9-c 未构造 |
| F10 状态标签 | **PASS** | 映射表覆盖 5 态 + 兜底；`READY` 与 `FAILED` 双双实测 |
| F11 未就绪禁用上传 | **PASS** | 构造实测：后端停止 → `ready=false` → 按钮 disabled + 提示 |
| F12 错误分类型 | **PASS** | 4 类差异化实测：客户端预校验 / 422 业务错误 / 404 / 网络不可达 |

### R 组（联调真实性）

| AC | 结果 | 说明 |
|---|---|---|
| R1 改动范围受控 | **PASS** | 仅 3 个前端文件（2 新增 1 重写） |
| R2 后端零改动 | **PASS** | Java/Python/配置/JAR SHA 全等于基线 |
| R3 真实联调 | **PASS** | 全部动作由页面发起，网络日志可对账 |
| R4 刷新后持久 | **PASS** | 真重载后数据仍在 |
| **R5 无 JS 错误 / 无失败资源** | **PARTIAL** | 干净加载 0 错误、失败资源 0；但长会话捕获到 **1 个未捕获异常，源自既有 5-A 缺陷**（见第 9 节） |

### D 组（隔离与数据安全）

| AC | 结果 | 说明 |
|---|---|---|
| D1 正式数据零变化 | **PASS** | 目录指纹、DB SHA、mtime 全等基线；`uploads` 不存在；无 WAL/SHM/journal |
| D2 隔离确实生效 | **PASS** | 隔离库 2 行、隔离 uploads 2 文件、jvm-tmp 4 项、py-tmp 有痕迹 |
| D3 Python 索引与隔离库一致 | **PASS** | 索引 1 文档 / 12 片段 == 库中 READY 文档 1 / 其次级 Chunk 12（FAILED 按设计不入索引） |
| D4 样本未混入产品目录 | **PASS** | `docs/`、`data/`、`frontend/src/` 命中 0 |

### S 组（进程与关停）

| AC | 结果 | 说明 |
|---|---|---|
| S1 双身份记录 | **PASS** | python/vite 的 identities.json 齐全；Java launcher==listener |
| S2 作业 ID 与 PID 区分 | **PASS** | 报告与证据分列，未混用 |
| S3 关停完整 | **PASS** | 身份复核 → `taskkill /T /F` 被拒（Access denied）→ 身份证实后 `Stop-Process -Force`；4 进程 exists=False；5173/8080/8001/18080 全部 LISTENING=0；`ORPHAN_UNVERIFIED=0` |
| S4 证据留存 | **PASS** | evidence 34 文件（含 8 截图） |
| S5 不触碰 5-B-0 | **PASS** | run1 33/1,067,142；run2 73/1,107,707，均一致 |

### H 组（诚实性）

| AC | 结果 |
|---|---|
| H1 报告 10 项齐备 | **PASS** |
| H2 未验证项独立披露 | **PASS**（见第 9 节） |
| H3 无夸大表述 | **PASS** |
| H4 直接/间接证据分离 | **PASS** |

---

## 6. 四源交叉验证证据

同一时刻四处读数（`evidence/four-source-final.json` + `dom-assertions.json`）：

| 源 | 读数 |
|---|---|
| ① 页面 DOM | 2 行：`fake.pdf 失败 0`、`ok-two-pages.txt 就绪 12`；汇总「索引文档 1 / 索引片段 12」 |
| ② 网络响应 | `POST /api/documents` 201 ×3（有效上传）、`DELETE` 200 与 404、`GET` 200 |
| ③ SQLite（只读直查隔离库） | `documents` 2 行（READY 1 / FAILED 1）、`chunks` 12 行、`PRAGMA foreign_key_check` 无违规 |
| ④ 磁盘（隔离 uploads） | 2 文件；`ok-two-pages.txt` SHA-256 `3415BE1F…C7F56` **与 fixtures 逐字节相同** |
| ⑤ Python 索引 | `document_count=1`、`chunk_count=12`、`faiss_ready=true`、`bm25_ready=true` |

**一致性结论**：页面行数与字段 == SQLite；磁盘文件 SHA == 上传样本；索引计数 == READY 文档数与其 Chunk 数（FAILED 不入索引，符合设计）。

**附加恢复验证**：Java 重启后日志「启动恢复完成：重建索引 1 个文档 / 12 个 Chunk」，`/api/index/status` 恢复为 `document_count=1 / chunk_count=12 / faiss_ready=true / bm25_ready=true / index_built=true`。

**自纠披露**：首次采集中我的取证脚本在同一游标上嵌套查询，导致外层结果集被重置（只读到第一行），一度得出"库中只剩 1 行"的错误读数。经 `PRAGMA foreign_key_check` 为空 + Java `/api/documents` 返回 2 行交叉排除数据问题后，改为先 `fetchall()` 再统计并重采，结论如上。该错误属**采集脚本缺陷**，非产品/数据问题。

---

## 7. 正式数据零变化证据

`evidence/step0-baseline.txt`（实施前）与 `evidence/final-verification.txt`（实施后）：

| 指标 | 实施前 | 实施后 | 一致 |
|---|---|---|---|
| `data/` 目录指纹 SHA-256 | `b350498793fb…d69b5b` | `b350498793fb…d69b5b` | ✅ |
| `data/localrag.db` SHA-256 | `07CFC2B2…B0B7BAF4` | `07CFC2B2…B0B7BAF4` | ✅ |
| `data/localrag.db` mtime | `2026-12-07T12:17:54.6315451+08:00` | 同 | ✅ |
| `data/` 文件数 | 1 | 1 | ✅ |
| `data/uploads` 存在 | 否 | 否 | ✅ |
| WAL/SHM/journal | 无 | 无 | ✅ |

---

## 8. 进程启动与关停证据

- 启动顺序：Python(8001) → 健康 `status=ok / embedding.loaded=true / ollama.reachable=true` → Java(8080) → `Tomcat started on port 8080`、`ready=true`、`recovery_phase=COMPLETED` → Vite(5173) → 代理 `/api/health` 200 JSON 与直连一致。
- 隔离参数（全部为启动参数，未改任何产品配置）：`-Dlocalrag.database.path`、`-Dlocalrag.documents.storage-path`、`-Djava.io.tmpdir`、`LOCALRAG_INTERNAL_TMP_DIR`。
- `vite.config.js` 全程 SHA = `4C7B6E06…`（**未修改代理配置**）。
- 关停（`evidence/shutdown-report.txt`）：身份四元组复核 MATCH → `taskkill /PID /T /F` 两个均返回 `ERROR: Access denied` → 按 v5.1 受限兜底 `Stop-Process -Force` → launcher/listener 全部 `exists=False` → 5173/8080/8001/18080 `LISTENING=0` → `ORPHAN_UNVERIFIED=0`。
- 后台作业：`pwsh-9/10/11/12` 均自然结束，无待杀作业。

---

## 9. 未验证事项及其对结论的影响

| # | 未验证项 | 原因 | 替代证据 | 对结论的影响 |
|---|---|---|---|---|
| U1 | **F9-b 删除中重复点击** | 删除请求 <100 ms 完成，无法稳定构造"删除中"窗口 | 代码审阅：`deletingId` 驱动按钮 `loading` + `disabled` | **AC-F9 降为 PARTIAL** |
| U2 | F9-c 索引删除失败 → `DELETING` 态 | 需打断 Python 索引接口且会污染隔离库一致性 | 后端既有测试 `DocumentQueryDeleteIntegrationTest` 已固化该行为 | 已披露，不单独降级 |
| U3 | 413 超大文件（>50 MB） | 未生成 50 MB 样本 | 前端 `validateFileBeforeUpload` 大小校验经代码审阅；后端由 `DocumentUploadLimitTest` 覆盖 | 已披露 |
| U4 | `PENDING` / `DELETING` / `ACTIVE` 三态展示 | 同步上传模型下 `PENDING` 几乎不可见；`DELETING` 属 U2；库中无 `ACTIVE` 数据 | 映射表覆盖 5 态 + 未知值兜底，代码审阅 | 已披露（F10 按其自身 PASS 条件判 PASS） |
| U5 | 上传进度百分比 | `fetch` 无上传进度事件 | 页面以"已耗时 N 秒"如实展示并明示无百分比 | 不构成缺陷，属能力缺失披露 |
| U6 | 进程命令行 / 父子树 | 环境 `Get-CimInstance Win32_Process` Access denied | 双身份四元组 + 响应内容双重判定 | 属间接证据，已标注 |
| U7 | **`useReadiness.js` 定时轮询缺陷** | 该文件属 5-A 交付物，SHA=基线，**不在本轮授权改动集**，按"不得修复无关历史问题"只报告 | — | **AC-R5 降为 PARTIAL** |

### U7 详情（既有缺陷，非本轮引入）

```
Uncaught ReferenceError: check is not defined
位置：frontend/src/composables/useReadiness.js:69
现状：function schedule() { ... setTimeout(() => { timer = null; check() }, ...) }
      但同文件定义的函数名是 runCheck()（第 95 行），不存在 check()
后果：任何一次就绪状态刷新后，下一次定时轮询抛错并静默停止；
      顶栏状态灯 / StatusBanner / 上传禁用判断不再自动更新，直到用户手动触发
归属：PHASE 5-A 交付物，SHA=806EAC9F…（= 基线，本轮未修改）
修复建议（需另行授权）：第 69 行 check() → runCheck()
```

---

## 10. 最终判定

| 组 | 结果 |
|---|---|
| F 功能（12） | 11 PASS + **1 PARTIAL（F9）** |
| R 联调（5） | 4 PASS + **1 PARTIAL（R5）** |
| D 隔离数据（4） | 4 PASS |
| S 进程关停（5） | 5 PASS |
| H 报告诚实性（4） | 4 PASS |

### 总判定：**PARTIAL**

**理由（依预先批准的标准，不得上调）**：
1. AC-R5 要求"全程无未捕获异常"。长会话中确实出现了 1 个未捕获异常，其来源是 **PHASE 5-A 的 `useReadiness.js` 既有缺陷**，该文件不在本轮授权改动集内，按"不得自行修复与本阶段无关的历史问题"我只报告不修复。因此 R5 无法判 PASS。
2. AC-F9 的 PASS 条件要求 F9-a 与 F9-b 均实测；F9-b 因删除过快未能构造，故 F9 只能判 PARTIAL。

**功能层面的实际结论**：文档管理的 6 项阶段目标（列表真实加载、上传、状态展示与刷新、删除及状态同步、三态与操作反馈、前后端真实联调）**全部达成并有四源交叉证据**；未达项集中在"极端异常窗口的验证覆盖"而非功能缺失。

**要转为 PASS 需要**：
- 授权修改 `frontend/src/composables/useReadiness.js` 第 69 行（`check` → `runCheck`），并重跑 R5；
- 构造一次慢删除（如需）以实测 F9-b，可通过临时将 Python 置为不可用使删除耗时约 2 秒实现。
