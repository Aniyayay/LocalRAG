# PHASE 5-B-0 实施报告：隔离启动与基础环境联调

- 项目：**LocalRAG 本地知识库智能问答系统**（`D:\GraduationProject\LocalRAG`）
- 阶段编号：**PHASE 5-B-0**（PHASE 5-B 的第一个执行批次）
- **文档性质：历史补录 / 回顾性重建**
- 整理日期：**2026-12-11**
- 所依据的原始材料：
  - 【历史】`.tmp/phase-5-b/`（run1，33 文件 / 1,067,142 B）
  - 【历史】`.tmp/phase-5-b-run2/`（run2，73 文件 / 1,107,707 B）
  - 【历史】`docs/PHASE-5/PHASE-5-B-PRECHECK.md`（阶段级前置核查，28,426 B）
  - 【会话摘要】原阶段两次执行的会话交付报告（当时未落盘）
  - 【今日复核】源码、配置、证据文件的静态事实
- **可以确认的事实**：两批次全部证据文件仍在盘且未被修改；run1 判定 FAIL、run2 判定 PASS；正式数据未发生变化；关停后无残留进程
- **无法恢复的历史信息**：run1 与 run2 逐条工具调用的完整控制台输出；原阶段报告原文的论证措辞
- **本文件不是 2026-12-11 当时形成的原始记录**，而是依据上述材料在 2026-12-11 重建的历史补录件

> **证据标记**：【历史】=原始日志/JSON/截图直接支持；【今日复核】=本次只读重新确认；【会话摘要】=仅能从此前对话确认；【不可确认】=现存材料不足。

---

## 1. 阶段目标

在 PHASE 5-A 已建立前端工程骨架与代理通道的基础上，验证「**Python 内部 AI 服务 + Java Spring Boot + Vite 开发服务器**」三服务能否在**完全隔离的环境**中按正确顺序启动、完成 Java 空库启动恢复、经 Vite 代理被浏览器正常访问，并在结束后**完整关停且不污染正式数据**。

本阶段**不实现任何业务页面逻辑**（文档管理与问答分别属 5-B-1 与 5-C），只打通并证明"通道可用"。

---

## 2. 实施范围

| 项 | 内容 |
|---|---|
| 启动对象 | Python 内部 AI 服务（8001）、Java Spring Boot（本阶段用 **18080**）、Vite dev server（5173） |
| 验证层次 | L1 Vite 代理转发、L2 Java 业务接口、L3 浏览器页面端到端 |
| 数据隔离 | 临时 SQLite、临时上传目录、JVM 临时目录、Python 临时目录全部指向 `.tmp/phase-5-b-run2/` |
| 关停 | 三服务双身份核验 → 终止 → 端口释放 → 作业回收 |
| **不在范围** | 文档上传/删除（5-B-1）、问答（5-C）、便携部署（PHASE 6） |

---

## 3. 前置条件

来自 `docs/PHASE-5/PHASE-5-B-PRECHECK.md`（阶段级前置核查，**已在正式目录归档**）：

| 前提 | 要求 | 前置核查结论 |
|---|---|---|
| 端口 | 8080 在 5-A 时曾被第三方 CEF 占用，故准备备用端口 **18080** | 可用 |
| 端口覆盖方式 | Java 支持 `--server.port=` 启动参数覆盖，**无需改配置文件** | 已核验 |
| 临时数据隔离 | `--localrag.database.path`、`--localrag.documents.storage-path`、`-Djava.io.tmpdir`、`LOCALRAG_INTERNAL_TMP_DIR` 四项均可由启动参数/环境变量覆盖 | 已核验 |
| 正式数据基线 | `data/localrag.db` SHA `07CFC2B2172631244C6E05B0CF6C3062B77ACC54E9374E05C6A141C3B0B7BAF4`、目录指纹 `4A163287BB8D77BC4CD197AC32DBDB6BC290E1B05139DD94E6EE189D7641F33F` | 已记录 |

> **说明**：5-B-0 **没有独立于阶段级 5-B 前置核查之外的前置检查报告**；本阶段直接沿用上述阶段级前置核查，未另行编造。

---

## 4. 技术方案及关键设计

### 4.1 双身份进程模型（本阶段最重要的方法论产出）

本沙箱环境存在两项硬限制，直接决定了进程管理方案：

| 限制 | 表现 | 后果 |
|---|---|---|
| 无法读取命令行 / 父子关系 | `Get-CimInstance Win32_Process` → `Access denied (0x80041003)`；`tasklist` / `wmic` 不可用 | **不能靠"命令行包含 localrag"证明某进程是本项目的** |
| `Wait-Process` 被拒绝 | 返回 `Access denied`，无法持有进程句柄 | 不能用 `Wait-Process` 做保活 |

因此本阶段确立并沿用到后续所有阶段的**双身份四元组**：

- 每个服务同时记录 **launcher**（启动器）与 **listener**（真正监听端口的进程）两套身份；
- 每套身份记录 `PID / Name / Path / StartTime` 四元组；
- 关停前后各核验一次，**只有四元组 MATCH 才允许终止进程**；
- 另设 `ORPHAN_UNVERIFIED` 计数：只要存在"身份不明"的残留进程或仍被占用的端口，即计为未验证残留，**此时不得判 PASS**。

**为什么 launcher ≠ listener**：Python 用 `.venv\Scripts\python.exe` 启动，实际监听的是被转交的 `Anaconda3\python.exe`（PID 不同）；Vite 用 `npm.cmd` 启动，实际监听的是 `node.exe`。**只看 launcher 会杀错进程，只看 listener 会漏掉启动器。**

### 4.2 持久后台作业承载服务

服务必须由**持久后台作业**承载，而不是在前台工具调用内 `Start-Process`：

- 前台调用结束时，其子进程会被连带回收（**这正是 run1 失败的根因**，见 §5.1）；
- 后台作业内以 `Get-Process` 轮询保活，作业 ID 与 OS PID **严格区分**并分别记录。

### 4.3 隔离参数（全部为启动参数/环境变量，零配置改动）

| 目标 | 手段 | run2 取值 |
|---|---|---|
| SQLite | `--localrag.database.path` | `.tmp/phase-5-b-run2/db/localrag.db` |
| 上传目录 | `--localrag.documents.storage-path` | `.tmp/phase-5-b-run2/uploads` |
| JVM 临时 | `-Djava.io.tmpdir` | `.tmp/phase-5-b-run2/jvm-tmp` |
| Python 临时 | `LOCALRAG_INTERNAL_TMP_DIR` | `.tmp/phase-5-b-run2/python-tmp` |

---

## 5. 实际实施过程

### 5.1 run1（2026-12-11 13:xx）：**FAIL**

| 项 | 内容 |
|---|---|
| 过程 | 三服务均在前台工具调用内 `Start-Process` 启动 |
| 现象 | Python 先退出 → Java 启动恢复调用 `POST /internal/index/rebuild` 时连接被拒 → Java 日志记录 `启动恢复：调用内部 AI 服务重建索引失败: 无法连接内部 AI 服务，连接被拒绝` → `/api/index/status` 返回 `ready=false` |
| 根因 | **不是产品缺陷**，而是进程生命周期管理错误：前台调用结束 → 子进程被回收 → 后续验证失去后端 |
| 判定 | **FAIL**（证据目录 `.tmp/phase-5-b/`，33 文件 / 1,067,142 B，**原样保留**） |
| 处置 | 改为「持久后台作业 + 保活轮询 / 双身份四元组」重新执行（即 run2） |

**这一失败被完整保留，不得从历史中删除。** run1 的 `evidence/python.pid` 记录的是 venv 启动器 PID，而 Python 日志中的 `Started server process [xxxx]` 是另一个 pid —— 该差异在 run1 就已经被观察到，并成为 run2 引入双身份模型的直接原因。

### 5.2 run2（2026-12-11 18:52 – 19:00）：**PASS**

| 步骤 | 动作 | 结果 |
|---|---|---|
| 1 | 启动 Python（后台作业 `pwsh-3`） | launcher 28056 `.venv\Scripts\python.exe` / listener 18812 `Anaconda3\python.exe`；`status=ok`、`embedding.loaded=true`、`ollama.reachable=true` |
| 2 | 跨工具调用保活验证 | `keepalive-python.json` → 多次调用后 8001 仍监听 |
| 3 | 启动 Java（后台作业 `pwsh-4`，端口 18080 + 三项隔离参数） | launcher == listener 16928；`Tomcat started on port 18080`；`ready=true`、`recovery_phase=COMPLETED` |
| 4 | 启动 Vite（后台作业 `pwsh-5`） | launcher 5940 `node.exe` / listener 5940 `node.exe` |
| 5 | L1/L2/L3 三层验证 | 见《PHASE-5-B0-INTEGRATION-TEST-REPORT》 |
| 6 | 关停 | `taskkill` 全部 `Access denied` → 按 v5.1 受限回退 `Stop-Process -Force`（**身份已重新核验 MATCH**）→ 全部 `Exists=False`、三端口 `LISTENING=0`、`ORPHAN_UNVERIFIED=0` |

**关停顺序**：Vite → Java → Python（反向于启动顺序）。

---

## 6. 修改文件清单

### 6.1 产品源码：**零修改**

| 类别 | 结论 |
|---|---|
| Java 源码 | **未修改** |
| Python 源码 | **未修改** |
| 前端源码 | **未修改** |
| 配置文件 | **未修改**（`application.properties`、`vite.config.js` 最终 SHA 均等于基线） |
| 依赖 | **未新增/升级** |
| JAR | **未重建** |

### 6.2 唯一的临时改动（已回滚）

| 文件 | 修改性质 | 用途 | 是否回滚 |
|---|---|---|---|
| `frontend/vite.config.js` | **临时改动 1 行**（代理 target `8080` → `18080`） | 让 Vite dev server 把 `/api` 转发到本阶段使用的 18080 | **是** |

**回滚验证【历史】**（`evidence/vite-config-restore.txt`）：

| 项 | 值 |
|---|---|
| 恢复后 SHA-256 | `4C7B6E06E69E3BC18BA545D7253A5CD59EDD33EF93B79D7992EB706629B9F0E8` |
| 是否等于基线 | `MATCHES_BASELINE=True` |
| `node --check` 退出码 | `0` |
| 回滚是否成功 | `ROLLBACK_SUCCESS=True` |

> 该文件的历史基线哈希即上述值，可与 PHASE 5-A 报告 §2 第 4 行的记录逐字节对照 —— **两次记录一致**，说明回滚彻底。

### 6.3 本阶段产生的文件（非产品文件）

全部位于 `.tmp/phase-5-b-run2/`，共 **73 文件 / 1,107,707 B**，子目录：`db`、`evidence`、`jvm-tmp`、`logs`、`multipart`、`python-tmp`、`uploads`。**原样保留，未移动、未删除。**

---

## 7. 关键实现细节

### 7.1 Java 空库启动恢复

- 临时库首次创建（40,960 B），表结构由 `schema.sql` 自动建立：`chat_messages, chunks, documents, sqlite_sequence`【历史 `sqlite-check.txt`】；
- 启动恢复对 0 文档执行全量重建，日志记录 `启动恢复完成：DELETING 续删 0 个、PENDING 收敛 0 个、重建索引 0 个文档 / 0 个 Chunk`；
- 索引状态快照：`document_count=0`、`chunk_count=0`、`faiss_ready=false`、`bm25_ready=false`、**`index_built=true`**【历史 `java-index-status.json`】。
  **"空库时 faiss/bm25 未就绪但 index_built=true" 是设计语义，不是故障**（Java 侧 `validateRebuildResponse` 期望 `faissReady == (expectedChunks > 0)`）。

### 7.2 隔离数据库确实被使用（间接证据链）

**直接证据不可得**：命令行/父子关系不可读 → `direct_proof_obtained=false`【历史 `path-evidence.txt`】。

已记录的五项间接证据 + 一项辅助证据：

| 类型 | 证据 | 结果 |
|---|---|---|
| 间接 | 临时库在隔离目录被创建 | `temp_db_created_in_isolated_dir=true` |
| 间接 | 只读连接成功且表结构齐全 | `read_only_connect_ok=true`、`schema_tables_present=true` |
| 间接 | 业务行数为 0 且与接口一致 | `{"documents":0,"chunks":0,"chat_messages":0}`、`api_documents_empty=true` |
| 间接 | 正式库 SHA 未变 | `07CFC2B2…B0B7BAF4` unchanged |
| 间接 | 正式库无旁路文件、`data/uploads` 不存在 | `official_sidecar_files_absent=true`、`official_uploads_absent=true` |
| 辅助 | 临时库 mtime 晚于 Java 启动时刻（时区已统一为 UTC 比较） | `temp_db_mtime_after_java_start=true` |

**结论表述**：多项间接证据一致指向临时库；**未获得直接连接路径证明**；正式库未观察到写入或旁路污染。

---

## 8. 测试和验证过程

完整过程与逐项断言见《**PHASE-5-B0-INTEGRATION-TEST-REPORT**》。摘要：

| 层 | 验证内容 | 结果 |
|---|---|---|
| L1 | Vite 代理转发（proxy vs direct 响应逐字节比对）、API 路径、SPA 回退 | PASS |
| L2 | Java `/api/health`、`/api/index/status`、空库恢复语义 | PASS |
| L3 | 浏览器页面标题、状态灯、横幅、`/api/*` 状态、失败资源、JS 错误、截图 | PASS |
| 数据 | 正式数据指纹 / DB SHA / mtime / 旁路文件 / uploads | 零变化 |
| 关停 | 双身份终核、端口释放、配置回滚、作业回收 | 完整 |

---

## 9. 测试结果及关键断言

| 编号 | 断言 | 实测 | 判定 |
|---|---|---|---|
| P1 | Python 健康可用 | `status=ok`、`embedding.loaded=true`、`ollama.reachable=true` | PASS |
| P2 | Java 绑定 18080 且身份一致 | `LISTENING pid=16928` == launcher | PASS |
| P3 | `/api/health` 返回本项目标识 | `{"service":"localrag-backend","status":"ok","version":"0.1.0"}` | PASS |
| P4 | 空库启动恢复完成 | `ready=true`、`recovery_phase=COMPLETED`、`index_built=true` | PASS |
| P5 | `/api/documents` 空数组 | `[]`（数量 0） | PASS |
| P7 | 正式数据零变化 | 指纹 SHA MATCH、行差异 0、DB SHA/mtime MATCH、无旁路、uploads 仍不存在 | PASS |
| L1 | 代理与直连一致 | 两者均 200 / `application/json` / 62 B / SHA `83C9051F…44DAD1` 相同 | PASS |
| L2 | Java 健康 | 同 P3/P4 | PASS |
| L3 | 浏览器端到端 | 标题正确、状态灯「服务已就绪」、无横幅、失败资源 0、JS 错误 0、索引 0/0 | PASS |
| S | 关停完整 | `SHUTDOWN_COMPLETE=True`、`ORPHAN_UNVERIFIED=0` | PASS |

---

## 10. 相关证据路径

```
.tmp/phase-5-b/                      run1 FAIL（33 文件 / 1,067,142 B，原样保留）
.tmp/phase-5-b-run2/                 run2 PASS（73 文件 / 1,107,707 B）
├─ evidence/
│  ├─ run-state.txt                  Verdict=PASS、ShutdownCalled=true、TreeIntrospection=UNAVAILABLE
│  ├─ python-health.json             status/embedding/ollama/index
│  ├─ java-health.json               service/status/version
│  ├─ java-index-status.json         ready/COMPLETED/index_built
│  ├─ http-compare.txt               proxy vs direct 逐字节比对
│  ├─ l3-evidence.json               浏览器端断言 + 截图 SHA
│  ├─ data-compare-final.json        正式数据零变化
│  ├─ path-evidence.txt              隔离路径间接证据链
│  ├─ sqlite-check.txt / temp-db-rows.json  临时库表结构与行数
│  ├─ stop-verified.txt / shutdown-report.txt / identity-after-stop.txt  关停全过程
│  ├─ jobs.txt / job-kill.txt        作业 ID 与 PID 区分
│  ├─ *-launcher-identity.json / *-listener-identity.json   双身份四元组
│  ├─ vite-config-change.txt / vite-config-restore.txt      临时改动与回滚
│  └─ screenshots/5b0-ready.png      47,641 B，SHA C76E2A698863EB7E…
├─ db/localrag.db                    40,960 B（临时库）
├─ uploads/  jvm-tmp/  python-tmp/
└─ logs/
```

---

## 11. 未执行项目

| 编号 | 未执行项 | 原因 |
|---|---|---|
| U-1 | 文档上传/删除（5-B 的业务功能） | 属 PHASE 5-B-1 范围，本阶段只验证通道 |
| U-2 | `/api/chat` 问答调用 | 属 PHASE 5-C 范围 |
| U-3 | 进程命令行 / 父子树的直接读取 | 环境 `Get-CimInstance Win32_Process` → `Access denied`，**不可得** |
| U-4 | 隔离数据库连接路径的**直接**证明 | 同上（依赖命令行） |
| U-5 | 磁盘剩余空间核查 | 沙箱下 `Get-Volume`/WMI 返回空 |
| U-6 | `spring.servlet.multipart.location` 实效 | 需真实上传才能证明 → 留给 5-B-1 |

---

## 12. 遗留问题与风险

| 编号 | 问题 | 影响 | 后续处置 |
|---|---|---|---|
| **R-1** | 沙箱下 `taskkill /PID /T /F` 恒被拒绝 | 关停必须依赖 `Stop-Process -Force` 兜底 | 已在 5-B-1、5-C 沿用并在各自报告中记录 |
| **R-2** | 命令行不可读 → 身份判定只能靠四元组 + 响应内容 | 属**间接证据** | 各阶段均如实标注，不冒充直接证明 |
| **R-3** | Ollama 模型未驻留 → 首问冷启动约 64 s > Java 60 s 读超时 | 对 5-B **无影响**，对 5-C **影响明显** | 已在 5-C 前置核查与验收中处理 |
| **R-4** | `App.vue` 页脚文案写死「转发到 Java 8080」，而本阶段实际用 18080 | 仅本阶段临时不一致，回滚后自洽 | 5-B-1 起已明确「不改 `App.vue`」 |

---

## 13. 阶段结论

**PHASE 5-B-0：PASS**

依据：run2 中 P1–P5、P7、L1–L3 全部满足；`SHUTDOWN_COMPLETE=True`、`ORPHAN_UNVERIFIED=0`；正式数据零变化；Vite 配置完整回滚。

**同时保留的失败记录**：run1 **FAIL**（进程生命周期管理错误），证据原样保留于 `.tmp/phase-5-b/`。

> **不得表述为「一次成功」**。5-B-0 的真实历程是「run1 FAIL → 修正进程管理方案 → run2 PASS」。

---

## 14. 后续阶段衔接

| 衔接项 | 说明 |
|---|---|
| → PHASE 5-B-1 | 本阶段建立的**双身份四元组 / 持久后台作业 / 隔离参数 / 关停流程**被 5-B-1 与 5-C 原样复用；5-B-1 在此通道上实现文档管理页面真实联调 |
| → PHASE 5-C | 同上；5-C 另外需要处理 Ollama 冷启动与 60/55 秒双层超时（见 R-3） |
| → PHASE 6 | 便携部署尚未开始。本阶段的"三服务手工编排"在 PHASE 6 需转化为**双击启动脚本 + 健康检查**，且必须解决"先预热模型、再服务可用"的时序问题 |

---

## 15. 文件完整性记录（本文件）

| 项 | 值 |
|---|---|
| 相对路径 | `docs/PHASE-5/PHASE-5-B0-IMPLEMENTATION-REPORT.md` |
| 操作类型 | **新建（历史补录）** |
| 字节数 / 行数 / SHA-256 | 见《PHASE-5-DOCUMENT-INVENTORY-AND-CLOSEOUT》§3 归档清单 |
