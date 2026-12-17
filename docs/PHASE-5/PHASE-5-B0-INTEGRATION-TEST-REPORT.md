# PHASE 5-B-0 集成测试报告：隔离启动与三层链路验证

- 项目：**LocalRAG 本地知识库智能问答系统**（`D:\GraduationProject\LocalRAG`）
- 阶段编号：**PHASE 5-B-0**
- **文档性质：历史补录 / 回顾性重建**（测试执行于 2026-12-11 18:52–19:00；本报告整理于 2026-12-11）
- 所依据材料：【历史】`.tmp/phase-5-b-run2/evidence/`（70 文件）、`.tmp/phase-5-b/`（run1 对照）、`.tmp/phase-5-b-run2/logs/`；【会话摘要】原阶段会话交付报告
- **可以确认的事实**：全部断言均有对应证据文件仍在盘；run2 判定 PASS
- **无法恢复的历史信息**：逐条工具调用的时间戳序列、浏览器控制台的完整网络瀑布
- **证据边界声明**：本报告**不是**逐条用例的机器日志重放，而是依据现存 JSON/TXT/PNG 证据重建的断言表；凡证据文件不足以支撑的字段，均标注【不可确认】

---

## 1. 测试目标

证明在**完全隔离**的环境中，三服务（Python / Java / Vite）按序启动后：

1. L1：浏览器侧请求能经 Vite 代理正确到达 Java，且与直连结果**逐字节一致**；
2. L2：Java 业务接口在**空库**条件下返回符合设计的就绪语义；
3. L3：真实浏览器页面在**无报错**状态下呈现就绪状态；
4. 数据：正式 `data/` 与正式数据库**零变化**；
5. 关停：三服务完整停止、端口释放、临时配置回滚、无身份不明的残留。

**不测试**：文档上传/删除（属 5-B-1）、问答（属 5-C）。

---

## 2. 测试环境

| 项 | 值 |
|---|---|
| 操作系统 | Windows（沙箱：DSH `workspace-write`，文件策略受限） |
| Java | JDK 21.0.8；`localrag-backend-0.1.0.jar`（36,496,172 B，未重建） |
| Python | `.venv` 3.13.5；BGE-small-zh-v1.5（CPU）；FastAPI/Uvicorn |
| Ollama | 0.40.21（运行中，**本阶段未启停、未改配置**） |
| Node / Vite | Vite 5.4.21，dev server 5173 |
| Java 端口 | **18080**（备用端口，8080 在 5-A 时曾被第三方占用） |
| Python 端口 | 8001 |
| 临时库 | `.tmp/phase-5-b-run2/db/localrag.db`（40,960 B，0 文档） |
| 浏览器 | Playwright 驱动 Chromium（`browser_*` 工具链） |

---

## 3. 测试范围

| 层 | 覆盖 | 不覆盖 |
|---|---|---|
| L1 | 代理转发一致性、API 路径、非 API 路径（SPA 回退） | 大文件上传、长连接、超时 |
| L2 | `/api/health`、`/api/index/status` | `/api/documents` 的写操作、`/api/chat` |
| L3 | 页面标题、状态灯、横幅、页面内 `/api/*` 状态、失败资源、JS 错误、截图 | 交互操作（上传/删除/提问） |
| 数据 | 正式数据指纹、DB SHA/mtime、旁路文件、uploads | 隔离库内业务写入（本阶段无业务写入） |
| 关停 | 双身份核验、端口释放、配置回滚、作业回收 | 正常优雅关闭（PHASE 3-C-4-5-D-2-G 已判 BLOCKED，与本阶段无关） |

---

## 4. 测试方法

| 方法 | 说明 |
|---|---|
| 持久后台作业承载服务 | 三服务各由一个后台作业保活，作业 ID 与 OS PID 分别记录 |
| 双身份四元组核验 | 每服务记录 launcher/listener 的 `PID/Name/Path/StartTime`；仅在 MATCH 时允许终止 |
| 端口核查 | `netstat -ano` 列解析（`Get-NetTCPConnection` 在本环境不可靠，未采用） |
| 代理一致性比对 | 同一路径分别经 5173 代理与直连 8080/18080 获取响应，比对状态码/Content-Type/字节数/SHA-256 |
| 浏览器端断言 | 通过页面上下文读取 DOM 文本、`performance` 资源、`console` 错误，并截图留证 |
| 数据零变化 | 实施前后各采集一次目录指纹与 DB SHA/mtime，逐项比对 |
| 关停核验 | 关停前后各一次四元组快照 + 端口快照 + 配置 SHA |

---

## 5. 测试用例与结果

### 5.1 服务健康组（前置门禁）

| 编号 | 用例 | 预期 | 实际 | 判定 | 证据 |
|---|---|---|---|---|---|
| TC-01 | Python 内部服务健康 | `status=ok`、Embedding 已加载、Ollama 可达 | `status=ok` / `embedding.loaded=true` / `ollama.reachable=true` / `version=0.40.21` | **PASS** | `evidence/python-health.json` |
| TC-02 | Python 跨工具调用存活 | 多次工具调用后 8001 仍监听 | `KEEPALIVE_OK=True`；launcher 28056 / listener 18812 均存活 | **PASS** | `evidence/keepalive-python.json`、`jobs.txt` |
| TC-03 | Java 绑定 18080 | `LISTENING` 且 pid == launcher | `LISTENING pid=16928`，launcher 16928，四元组 MATCH | **PASS** | `evidence/java-*-identity.json`、`netstat-18080-post-run2.txt` |
| TC-04 | Vite 监听 5173 | `LISTENING` | `LISTENING pid=5940`（node） | **PASS** | `evidence/vite-*-identity.json`、`netstat-5173-post-run2.txt` |

### 5.2 L1：Vite 代理转发组

| 编号 | 用例 | 预期 | 实际 | 判定 | 证据 |
|---|---|---|---|---|---|
| TC-05 | 代理 `/api/health` 与直连一致 | 状态码、类型、字节数、SHA 全同 | 两者均 `200` / `application/json` / `62 B` / SHA `83C9051F6312FA06D8384E1D532A1A6FAE2B636D476FC650294C78924E44DAD1`；`BODY_SHA_EQUAL=True` | **PASS** | `evidence/http-compare.txt`、`proxy-health.*`、`direct-health.*` |
| TC-06 | 代理 `/api/index/status` | 200 + JSON | `200` / `application/json` | **PASS** | `evidence/proxy-index-status.*` |
| TC-07 | 非 API 路径回退到 SPA | 200 + `text/html` | `200` / `text/html` / 837 B | **PASS** | `evidence/spa-fallback.*` |

> **TC-05 是本阶段最强的单条证据**：代理与直连的响应体 SHA-256 完全相同，排除"代理返回了别的东西"的可能。

### 5.3 L2：Java 业务接口组

| 编号 | 用例 | 预期 | 实际 | 判定 | 证据 |
|---|---|---|---|---|---|
| TC-08 | `/api/health` 为本项目 | `service=localrag-backend` | `{"service":"localrag-backend","status":"ok","version":"0.1.0"}` | **PASS** | `evidence/java-health.json` |
| TC-09 | 空库启动恢复完成 | `ready=true`、`recovery_phase=COMPLETED` | `status=READY` / `ready=true` / `degraded=false` / `recovery_phase=COMPLETED` | **PASS** | `evidence/java-index-status.json` |
| TC-10 | 空库索引语义正确 | `document_count=0`、`chunk_count=0`、`faiss_ready=false`、`bm25_ready=false`、**`index_built=true`** | 全部符合（空库时 faiss/bm25 未就绪属设计语义） | **PASS** | 同上 |
| TC-11 | `/api/documents` 空数组 | `[]` | `[]`（0 条） | **PASS** | `evidence/documents.json` |
| TC-12 | 启动恢复日志 | 记录重建 0 文档 / 0 Chunk | `启动恢复完成：DELETING 续删 0 个、PENDING 收敛 0 个、重建索引 0 个文档 / 0 个 Chunk` | **PASS** | `logs/java.out.log` |

### 5.4 L3：浏览器端到端组

| 编号 | 用例 | 预期 | 实际 | 判定 | 证据 |
|---|---|---|---|---|---|
| TC-13 | 页面标题正确 | `文档管理 - 本地知识库智能问答系统` | 一致 | **PASS** | `evidence/l3-evidence.json` |
| TC-14 | 状态灯显示就绪 | 「服务已就绪」 | 一致 | **PASS** | 同上 |
| TC-15 | 就绪时不渲染横幅 | `banner_visible=false` | false | **PASS** | 同上 |
| TC-16 | 页面内 API 均 200 | `/api/index/status`、`/api/internal/health` 均 200 | 均 200 | **PASS** | 同上 |
| TC-17 | 无失败资源 | `failed_resources=0` | 0 | **PASS** | 同上 |
| TC-18 | 无 JS 错误 | `js_errors=0` | 0 | **PASS** | 同上 |
| TC-19 | 无 Vite 错误遮罩 | `vite_error_overlay=false` | false | **PASS** | 同上 |
| TC-20 | 索引计数为 0 | `0 / 0` | `0 / 0` | **PASS** | 同上 |
| TC-21 | 截图留证 | 存在且可核对 | `5b0-ready.png` 47,641 B，SHA `C76E2A698863EB7E4EBB28B1F87433E1ECE80405343CE6E410876DE5F0FBB8AF` | **PASS** | `evidence/screenshots/5b0-ready.png` |

### 5.5 数据保护组

| 编号 | 用例 | 预期 | 实际 | 判定 | 证据 |
|---|---|---|---|---|---|
| TC-22 | 正式数据目录指纹不变 | SHA MATCH | `4A163287BB8D77BC4CD197AC32DBDB6BC290E1B05139DD94E6EE189D7641F33F` == 基线 | **PASS** | `evidence/data-compare-final.json` |
| TC-23 | 正式数据行级差异为 0 | `DATA_LINE_DIFF_COUNT=0` | 0 | **PASS** | 同上 |
| TC-24 | 正式库 SHA / mtime 不变 | 均 MATCH | SHA `07CFC2B2…B0B7BAF4`；mtime `2026-12-07T12:17:54.6315451+08:00` | **PASS** | 同上 |
| TC-25 | 无 SQLite 旁路文件 | 无 `-wal/-shm/-journal` | `SIDECAR_FILES_PRESENT=false` | **PASS** | 同上 |
| TC-26 | `data/uploads` 仍不存在 | true | `UPLOADS_STILL_ABSENT=true` | **PASS** | 同上 |
| TC-27 | 临时库为隔离库且表结构正确 | 只读连接成功、4 张表、行数全 0 | `TABLES=chat_messages,chunks,documents,sqlite_sequence`；`ROW_COUNTS={"documents":0,"chunks":0,"chat_messages":0}`；`ALL_ZERO=True`；`READONLY_OK=True` | **PASS** | `evidence/sqlite-check.txt`、`temp-db-rows.json` |
| TC-28 | JVM 临时目录生效 | `jvm-tmp` 有使用痕迹 | 4 项子项 | **PASS** | 目录枚举 |

### 5.6 关停组

| 编号 | 用例 | 预期 | 实际 | 判定 | 证据 |
|---|---|---|---|---|---|
| TC-29 | 关停前身份复核 | 四元组 MATCH | 三服务 launcher/listener 均 `IDENTITY_BEFORE=MATCH` | **PASS** | `evidence/stop-verified.txt` |
| TC-30 | 终止方式记录 | `taskkill` 结果如实记录 | 三次 `taskkill /T /F` 全部 `ERROR: Access denied` → 受限回退 `Stop-Process -Force` | **PASS**（已如实记录） | 同上 |
| TC-31 | 进程全部退出 | 全部 `Exists=False` | vite 5940/5940、java 16928/16928、python 28056/18812 全部 False | **PASS** | `evidence/identity-after-stop.txt` |
| TC-32 | 端口全部释放 | 5173 / 18080 / 8001 均 `LISTENING=0` | 全部 0，`TCP=False` | **PASS** | `evidence/shutdown-report.txt` |
| TC-33 | 无身份不明残留 | `ORPHAN_UNVERIFIED=0` | 0 | **PASS** | 同上 |
| TC-34 | 临时配置回滚 | SHA == 基线 + `node --check`=0 | `4C7B6E06…B9F0E8` MATCH；`NODE_CHECK_EXIT=0`；`ROLLBACK_SUCCESS=True` | **PASS** | `evidence/vite-config-restore.txt` |
| TC-35 | 作业回收正确 | 作业自然结束、`job_kill` 未用于终止进程 | `pwsh-3/4/5` 均 `already finished`；`job_kill` 仅记录性调用 | **PASS** | `evidence/job-kill.txt`、`jobs.txt` |
| TC-36 | 总关停标志 | `SHUTDOWN_COMPLETE=True` | True | **PASS** | `evidence/shutdown-report.txt` |
| TC-37 | 证据目录保留 | run1/run2 均未被删除 | run1 33 文件 / 1,067,142 B；run2 73 文件 / 1,107,707 B | **PASS** | `evidence/run1-integrity.txt` |

---

## 6. 测试结果汇总

| 分组 | 用例数 | PASS | FAIL | PARTIAL | NOT RUN |
|---|---:|---:|---:|---:|---:|
| 服务健康（TC-01～04） | 4 | 4 | 0 | 0 | 0 |
| L1 代理（TC-05～07） | 3 | 3 | 0 | 0 | 0 |
| L2 Java 接口（TC-08～12） | 5 | 5 | 0 | 0 | 0 |
| L3 浏览器（TC-13～21） | 9 | 9 | 0 | 0 | 0 |
| 数据保护（TC-22～28） | 7 | 7 | 0 | 0 | 0 |
| 关停（TC-29～37） | 9 | 9 | 0 | 0 | 0 |
| **合计** | **37** | **37** | **0** | **0** | **0** |

### 与 run1 的关系

| 批次 | 结果 | 说明 |
|---|---|---|
| **run1** | **FAIL** | 37 项中的 L2/L3 与关停项因 Python 提前退出而无法完成；根因为**前台调用内启动导致子进程被回收**（进程管理错误，非产品缺陷）。证据 33 文件原样保留 |
| **run2** | **PASS** | 改用持久后台作业 + 双身份后全部 37 项通过 |

> **不得把 run1 的失败从历史中删除，也不得把 run2 的 PASS 说成"一次成功"。**

---

## 7. 关键断言（本阶段最具证明力的 5 条）

| # | 断言 | 为什么关键 |
|---|---|---|
| A-1 | proxy 与 direct 响应 **SHA-256 完全相同**（`83C9051F…44DAD1`） | 排除"代理返回了别的服务"；这是"通道打通"的最强单点证据 |
| A-2 | 空库下 `index_built=true` 而 `faiss_ready=false` | 证明"空库"被正确当作"已建索引但无内容"，而非"未就绪" |
| A-3 | 正式库 SHA + mtime + 旁路文件 + uploads **四项同时不变** | 证明隔离生效且正式数据未被触碰 |
| A-4 | 关停后 `ORPHAN_UNVERIFIED=0` 且三端口 `LISTENING=0` | 证明没有留下身份不明的残留 |
| A-5 | `vite.config.js` 恢复后 SHA == 基线 + `node --check`=0 | 证明临时改动被彻底回滚 |

---

## 8. 未覆盖范围（NOT RUN / 不可确认）

| 编号 | 未覆盖项 | 原因 | 影响 |
|---|---|---|---|
| N-1 | 文档上传 / 删除 / 列表的真实业务写入 | 属 5-B-1 范围 | 本阶段不涉及 |
| N-2 | `/api/chat` 问答链路 | 属 5-C 范围 | 同上 |
| N-3 | 隔离数据库连接路径的**直接**证明 | 命令行不可读（`Get-CimInstance` Access denied）→ `direct_proof_obtained=false` | 仅间接证据链，**不得表述为直接证明** |
| N-4 | 进程父子树结构 | `TreeIntrospection=UNAVAILABLE` | 同上 |
| N-5 | 磁盘剩余空间 | 沙箱 WMI 返回空 | 未评估 |
| N-6 | `spring.servlet.multipart.location` 实效 | 无上传 → 无证据 | 留待 5-B-1 |
| N-7 | Ollama 冷启动对该链路的影响 | 本阶段未发真实问答 | 留待 5-C（已知 64 s 风险） |

---

## 9. 最终测试结论

**PHASE 5-B-0 集成测试：PASS**（37/37）

- 三层链路（L1 代理 / L2 Java 接口 / L3 浏览器）全部通过，其中 L1 以**响应体 SHA 逐字节一致**为最强制约；
- 数据保护 7 项全部通过，正式数据零变化；
- 关停 9 项全部通过，`SHUTDOWN_COMPLETE=True`、`ORPHAN_UNVERIFIED=0`、配置完整回滚；
- run1 的 FAIL 被完整保留并解释根因，run2 的 PASS 建立在明确的方案修正之上。

**同时必须声明**：本报告依据现存证据重建，N-1～N-7 未覆盖；其中 N-3、N-4 属环境限制下的**不可确认**，任何"已直接证明"的表述均属越界。

---

## 10. 文件完整性记录

| 项 | 值 |
|---|---|
| 相对路径 | `docs/PHASE-5/PHASE-5-B0-INTEGRATION-TEST-REPORT.md` |
| 操作类型 | **新建（历史补录）** |
| 字节数 / 行数 / SHA-256 | 见《PHASE-5-DOCUMENT-INVENTORY-AND-CLOSEOUT》§3 |
