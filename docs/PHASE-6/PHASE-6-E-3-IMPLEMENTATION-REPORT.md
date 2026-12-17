# PHASE 6-E-3 核心功能回归实施报告

- 日期：2026-12-17
- 执行方式：**单代理顺序执行**，未创建子代理，未恢复旧工作流 B/C
- 前置闸门：先完成 E-2 收尾核查的 D-1/D-2 最小修复，**A/B 复核均 PASS** 后才进入本阶段（见 `PHASE-6-E-2-FIX-IMPLEMENTATION-REPORT.md`、`PHASE-6-E-2-FINAL-READONLY-CHECK.md`）
- 被测对象：**当前正式便携包**（`LocalRAG-Portable\`，24,131 文件）——启动器 `A4DAFBBA…`（含 E-1 空格路径修复 + E-2 数据保护钩子）、jar `6CA78B50…`（含 E-1 Java BOM 修复）、`data-guard.ps1` `58227BE6…`、`backup-data.bat` `9632DE6E…`、`VERSION.txt` `0F847493…`
- 结论：**范围内 PASS**（有效断言 **112 项 PASS / 0 FAIL**）；真实 Ollama 生成等 6 项为 **NOT TESTED**（未授权），发现 1 个低风险小缺口（已记录、不修）
- 边界遵守：**未写入正式数据库**、未删除/新增正式上传文件、未覆盖 `config\`、**未操作 Ollama**（只读 `/api/version` 与只读状态检查；真实生成 0 次）、未操作其他项目服务、未强制结束无法确认归属的进程、未自动进入 E-4

---

## 一、测试环境与隔离方式

工作区 `.tmp\phase-6-e-3-run\`，内含 **5 个隔离根**（目录名故意含**中文与空格**，路径基准 `D:\GraduationProject\LocalRAG\.tmp\phase-6-e-3-run\`）：

| 隔离根 | 配置 | 用途 |
| --- | --- | --- |
| `中文 与 空格 根` | `base-url=http://127.0.0.1:1`（不可达）/ `model=qwen2.5:7b` / `proxy-mode=direct`，**带 UTF-8 BOM** | 启停/实例复用/中文空格路径/文档管理/问答降级/删除/重启恢复/进程归属 |
| `普通 根` | 同上但 `proxy-mode=system`、**无 BOM** | 端口冲突（8080+8081 均被占）、`/settings` 状态码、拒答文本、`PUT /api/ollama/model` 语义 |
| `版本过高 根` | `user_version=99` 的伪造库 | 数据保护：版本不兼容停止启动 |
| `损坏库 根` | 非 SQLite 文本文件作 `localrag.db` | 数据保护：损坏库停止启动 |
| `在线Ollama 只读 根` | `base-url=http://127.0.0.1:11434` / `model=deepseek-r1:7b` / `proxy-mode=direct` | **只读**检查真实 Ollama 状态与 `USER_EXISTING` 保护 |

隔离手法（与 E-2 一致）：
- `runtime\`、`app\python\`、`app\java\` 用 **目录联接**指向 `LocalRAG-Portable\` 对应目录（因此用的是**正式便携包**里的 jar 与 Python 运行时/后端、模型）；
- `app\launcher\{localrag.ps1, data-guard.ps1, ollama-lifecycle.ps1}`、`config\`、`data\`、`logs\`、`tmp\` 为各根独立实体；
- `data\` 初始为空（首次启动按 `schema.sql` 建空库）；测试文档只上传到各根自己的 `data\uploads\`；
- 启动一律 `-Headless -NoBrowser -OllamaDecision skip`（无头、不弹窗、**不会启动 Ollama**）。

测试脚本（全部 5 个隔离根内操作，可重跑）：
`.tmp\phase-6-e-3-run\e3-a.ps1`（21,094 B）、`e3-b.ps1`（8,935 B）、`e3-c.ps1`（9,816 B）、`e3-ownership.ps1`（9,488 B，由 E-1 场景三脚本改编，仅把 `$Test` 指向本阶段的中文空格根）、`run-launcher-wrapper.ps1`（776 B，复用 E-1）。
日志：`out\e3-a.log`、`out\e3-b.log`、`out\e3-c.log`、`out\e3-ownership.log`。

**复用的历史样本**：`.tmp\phase-6-e-3-prep\samples\`（早前工作流 B 的准备产物）：`01-chinese-facts.txt`(131 B)、`02-chinese-facts.docx`(36,729 B)、`03-chinese-facts-2pages.pdf`(2,672 B)、`07-empty-0bytes.txt`(0 B)、`08-bad-ext.md`(68 B)。历史脚本**未盲目执行**：先审查了 `02-launcher-cycle.ps1` 等的行为，本阶段改用新写的 `e3-*.ps1`（更小、职责清晰、全部指向隔离根）。

---

## 二、本次实际执行 vs 历史证据

| 类别 | 内容 |
| --- | --- |
| **本次实际执行（新证据）** | 4 个脚本、5 个隔离根：首次启动、重复启动复用、停止、重启恢复、端口冲突回退、中文+空格路径、BOM 配置读取、`/settings` 状态码、文档上传 3 格式、列表/详情/索引计数、上传失败一致性、删除、问答降级（Ollama 不可用的 502）、空检索拒答、`PUT /api/ollama/model` 语义、真实 Ollama 只读状态（REACHABLE/3 模型/qa.ready）、`USER_EXISTING` 保护（停止不关 Ollama）、`user_version=99`/损坏库停止启动、进程归属与停止保护（4 分支占位进程） |
| **复用的历史证据（仅作基线）** | E-1：空格路径 28/0 + mock 72/0 + Java 357/0；E-2：`data-guard` 单测 30/0 + 集成 61/0 + 修复验证 41/0；6-D-4 三场景（含 6-C 61 项的部分项）；上述均不当作本次通过依据 |
| **未执行** | 真实模型生成（`/api/chat` 走 LLM 成功路径）、真实模型切换、真实 `OWNED` 启停、`CONSISTENCY_BROKEN` 端到端构造、干净 Windows 整包验收（E-4） |

---

## 三、覆盖矩阵（对应任务书的 A–E）

| 类别 | 测试项 | 判定 | 证据（摘要） |
| --- | --- | :-: | --- |
| **A 启动与停止** | 首次启动 | **PASS** | `start` exit=0；状态 `READY`；`/api/health 200`；`/api/index/status ready=true`；首页五项通过 |
| | 重复启动不产生重复实例 | **PASS** | 第二次 `start` 提示「已有 LocalRAG 实例在运行（Java 端口 8081），复用，不重复启动」；`instanceId`/两个 PID 未变；java 进程数 1→1 |
| | 停止后端服务 | **PASS** | `stop` exit=0；`STOPPED`；两端口释放；java/python 进程退出（日志「未使用强制终止」） |
| | 再次启动（重启） | **PASS** | 再次 `start` exit=0；`READY`；文档与索引恢复（见 B） |
| | 端口占用时安全选择备用端口 | **PASS** | 8080 被第三方 `steamwebhelper` 占用 → 自动选 **8081**（警告「跳过（不终止该进程）」）；再人为占用 8081 → 自动选 **8088**，占用进程未被终止 |
| | 含空格与中文路径 | **PASS** | 根名「中文 与 空格 根」全程可用（启动/上传/删除/停止/归属）；`configPath` 显示正确中文路径 |
| | 停止只作用于 LocalRAG 自有进程 | **PASS** | 归属回归 16 项：名称不符→拒绝、C-3→拒绝、记录 PID 已不存在→视为已停止、身份一致→仅温和停止（本次 `kept`，不强制结束）；占位进程存活；真实 Ollama PID 不变 |
| **B 文档管理** | PDF / DOCX / TXT 上传 | **PASS** | 三个均 **HTTP 201**：TXT `chunkCount=1`、DOCX `chunkCount=1`、PDF（2 页）`chunkCount=2`，`status=READY`、`indexSynced=true` |
| | 文档列表与详情 | **PASS** | `GET /api/documents` → 3 条均 READY；`GET /api/documents/{id}` → 200，含 fileName/fileType/fileSize/status/chunkCount/createdAt/indexSynced |
| | 删除测试文档 | **PASS** | `DELETE` → 200 `{"deleted":true,"fileDeleted":true}`；列表 3→2；`uploads\{id}\` 下**文件已移除** |
| | 重启后文档与索引恢复 | **PASS** | 停止→再启动：`/api/documents` 仍 2 条 READY；`/api/index/status document_count=2, chunk_count=3, faiss_ready=true, bm25_ready=true` |
| | 上传失败的一致性 | **PASS** | 空文件 → **400**「上传文件为空」；`.md` → **400**「不支持的文档格式: md（仅支持 pdf/docx/txt）」；文档列表数 3→3，**无残留记录** |
| **C 问答** | Ollama 只读状态检查 | **PASS** | 在线根 `/api/ollama/status`：`REACHABLE` / `0.40.21` / 3 个模型 / `qa.ready=true` / `consistent=true, syncState=ALIGNED`；状态记录 `USER_EXISTING` + PID 18740 + C-1；`stop` 日志「USER_EXISTING…不停止」；停止后 Ollama PID 仍 18740、`/api/version` 正常 |
| | 真实生成（Ollama 可用时问答链路） | **NOT TESTED** | 本轮**未发送任何生成请求**（未授权）；仅做了只读状态/模型列表检查 |
| | Ollama 不可用时的降级提示 | **PASS** | 离线根：生成路径 `POST /api/chat` → **HTTP 502** `{"error":"INTERNAL_AI_HTTP_ERROR","upstreamStatus":502,"message":"内部 AI 服务返回 HTTP 502"}`（不伪装成成功/拒答）；之后 `/api/health` 与 `/api/documents` 仍 200 |
| | 空检索拒答 | **PASS** | 空索引 `POST /api/chat` → 200，`refused=true`，`answer="未检索到相关资料，无法根据当前知识库回答该问题。"`，`sources=[]`，`retrieval.hits=0`（未调用 LLM） |
| | 多轮上下文连续性主张 | **不宣称** | 本轮**未验证/未声称**模型具备多轮上下文连续性；API 为单轮问答 + `conversationId` 消息持久化；报告中不作该主张 |
| **D 设置页面** | Ollama 状态展示 | **PASS** | `/api/ollama/status`：离线根 `UNREACHABLE/reachable=false/errorKind=timeout`、`models.listAvailable=false`、`qa.ready=false` 且 `reason` 非空、4 条 `checks` 逐条 `ok=false`；在线根 `REACHABLE` + 版本 + `qa.ready=true` |
| | 模型列表展示 | **PASS** | 离线根 `listAvailable=false,count=null`；在线根 `listAvailable=true,count=3,installed=[nomic-embed-text:latest, qwen2.5:7b, deepseek-r1:7b],configuredModelExists=true` |
| | 配置读取 / BOM 兼容 | **PASS** | BOM 配置（前 3 字节 `EF BB BF`）端到端生效：`baseUrl/model/proxyMode` 三项 `*Source=file` 且值正确、`valid=true`、`errors=[]` |
| | 配置切换（隔离环境） | **PASS（隔离）** | 仅离线根：`PUT {}` → **400**「模型名不能为空」；`PUT {"model":"qwen2.5:7b"}`（Ollama 不可达）→ **503**「Ollama 不可用，模型未切换…」；配置文件 SHA 未变。**未对用户当前模型做任何实际切换** |
| | 异常状态 / 一致性错误提示 | **PARTIAL** | 离线/在线两种状态与 `PUT` 错误路径已验证；`CONSISTENCY_BROKEN` 的**端到端触发不可构造**（启动器同时向 Java/Python 注入同一份配置，二者不会分叉）→ 该项由 Java 单测覆盖（`OllamaModelSwitchConsistencyTest` 等，357 项全绿），端到端标 **NOT TESTED** |
| | `/settings` 页面入口 | **PASS** | 前端为 `createWebHashHistory`（hash 路由）：`GET /` 200、`GET /#/settings` 等价 `/` → 200、`SettingsView-BK_yKnyL.js` 与 `SettingsView-DgiF0iLn.css` 均 200；`GET /settings`（无 `#`）返回 **404 属设计**（6-D-3 已记录：hash 模式无需服务器 history 回退） |
| **E 数据保护** | 正常备份 / 连续多次备份 | **PASS** | 隔离 data 连续 3 次：每次 `Files=2`、三份体积相同（41,438 B）、无嵌套、manifest 各记 2 条 SHA、旧备份保留（E-2 修复验证 41/0 已实测 + 本轮 A 组复核 8/8） |
| | 配置保留 | **PASS** | 全流程（启动/上传/删除/停止/重启）后隔离根 `config\localrag.properties` SHA 未变；便携包 `config\` 仍不存在 |
| | 版本过高时安全停止 | **PASS** | `user_version=99` 根：`start` **exit=1、0.9 s 内立即失败**；输出「…本程序不会自动迁移数据库，已停止启动；请改用匹配版本的程序，不要删除数据」；数据库 SHA 未变；未生成 `READY` 状态 |
| | 损坏数据库时安全停止 | **PASS** | 文本假库：`start` exit=1；输出「数据库文件异常，已停止启动…本程序不会覆盖或迁移该文件…」；文件 SHA 未变；未生成状态文件 |
| | 不执行自动迁移 | **PASS** | 两个隔离根数据文件 SHA 均未变；`VERSION.txt` 与启动器文案明确「不执行自动数据库迁移」 |

---

## 四、本轮发现与说明

| 编号 | 发现 | 级别 | 处置 |
| --- | --- | :-: | --- |
| **F-1** | **删除文档后 `data\uploads\<documentId>\` 空目录保留**（文件已删、记录已删、`fileDeleted=true`、列表正确）。多次上传/删除会在 uploads 下留下空目录 | 低 | **已记录，本轮不修改**（属业务代码改动，未授权；不影响任何功能与数据一致性；建议后续在删除逻辑末尾尝试删除空父目录，或列入已知限制） |
| **F-2** | `GET /settings`（无 `#`）返回 **404** | 说明（非缺陷） | 前端 `createWebHashHistory` 设计，页面入口是 `/#/settings`（6-D-3 已记录）；应用外壳 `/` 与 SettingsView 资源均 200 |
| **F-3** | 8080 被第三方 `steamwebhelper`(PID 21316) 占用；本轮启动均落到 8081；再占用 8081 时落到 8088 | 说明（环境事实） | 启动器「跳过、不终止第三方进程」的行为符合设计；未处理该第三方进程 |
| **F-4** | E-3 测试通过目录联接复用便携 `app\python`，导致**便携包内新增 21 个 `.pyc`**（backend 19 个 + `runtime\python\Lib` 2 个），包文件数 24,131→24,152 | 低（测试副作用） | 测试结束后已把这 21 个文件**移入** `.tmp\phase-6-e-3-run\cleaned-pycache\`（未删除，可回溯）；便携包文件数恢复 **24,131**，除 D-1/D-2 授权修改外**无其它变化** |
| **F-5** | 测试脚本自身缺陷（3 类）导致首轮 6 项误报 FAIL：上传期望 200（实际 **201**）、`Invoke-WebRequest` 按 ISO-8859-1 解码致中文断言失败（已改 UTF-8 解码）、`/settings` 断言（hash 模式） | 测试脚本问题（非产品） | 已修正并在 `e3-b.ps1` 中重测通过（详见测试报告 §2） |

---

## 五、未执行 / NOT TESTED 清单

| # | 项 | 原因 |
| --- | --- | --- |
| 1 | 真实模型生成（Ollama 可用时 `/api/chat` 走 LLM 成功路径） | 未获真实生成授权（本轮 0 次生成请求） |
| 2 | 真实模型切换端到端（`PUT /api/ollama/model` 成功路径 + 写配置 + 重启保持） | 同上；本轮仅在离线根验证了 400/503 与"配置未被改写" |
| 3 | 真实 `OWNED` 启动 / 温和停止（由启动器启动 Ollama） | 未授权（用户已有 Ollama 为 `USER_EXISTING`，本轮只读不改） |
| 4 | `CONSISTENCY_BROKEN` 端到端构造 | 无法用启动器制造 Java/Python 配置分叉；单测已覆盖 |
| 5 | 干净 Windows（无 JDK/Python/Node/VC++ 运行库）整包验收 | 属 E-4；R-1（VC 运行库）未处理 |
| 6 | `data\` 非空时的升级模拟（替换程序文件 + 真实用户数据） | 属 E-4/后续；本阶段只用隔离数据验证 |

---

## 六、保护核对（测试前/后均实测）

| 对象 | 结果 |
| --- | --- |
| 正式库 `data\localrag.db` | 1,060,864 B / **`5F68915ECBECBF1B…` 未变**（全程未写入） |
| 正式 `data\uploads\` | 2 文件未变（`<示例文档A>.docx` 10,758,507 B、`<示例文档B>.docx` 43,078 B；未删除/未新增） |
| `config\`（正式与便携） | 均**不存在**（未创建、未覆盖） |
| 便携包 | **24,131 文件**；jar `6CA78B50…`、`localrag.ps1` `A4DAFBBA…`、`data-guard.ps1` `58227BE6…`、`ollama-lifecycle.ps1` `5920D64B…`、`start.bat` `FFE3864A…`、`stop.bat` `BBE1A07A…` **均未变**；仅 D-1/D-2 授权的 `backup-data.bat` `9632DE6E…`、`VERSION.txt` `0F847493…` 为本轮前置修复 |
| 便携 `data\` / `logs\` / `tmp\` | 0 / 0 / 0 文件 |
| Ollama | PID **18740**（用户侧重启于 2026-12-17 12:35）；`/api/version`=0.40.21；**未被启动/停止/改配置**，本轮仅只读检查（`/api/version`、由被测服务发起的 `/api/tags`、`/api/show`） |
| 端口 | 8001/8002/8081/8088 空闲；8080 仍为第三方 `steamwebhelper`(21316)（未处理） |
| 进程 | 无 java、无 LocalRAG-python 残留（占位进程已随测试结束退出） |
| 其他项目 | DSH `node` 进程数 2（未受影响）；未操作其他项目服务 |

---

## 七、遗留风险

1. **VC++ 运行库缺口（R-1，高）**：仍会在无 VC 运行库的干净 Windows 上导致 `import torch/pymupdf` 失败 → **NOT TESTED**（E-4；按要求"不得自行处理 VC++ Runtime"）。
2. **真实 Ollama 路径**（生成、模型切换、OWNED）：均 **NOT TESTED** → 交付前需单独授权验证。
3. **F-1 空目录残留**（低）：不影响功能；建议后续清理逻辑补齐或写入已知限制。
4. **6-C 61 项全量重跑（R-11）**：本轮按核心范围覆盖了关键项（启动/停止/文档/问答降级/归属/数据保护），未逐条重跑历史 61 项 → 记为 PARTIAL/未全量。
5. 中文路径：本轮已用「中文 与 空格 根」实测通过（此前 R-14 为"未确认"→ 现 **实测通过**，仍建议在干净机复核）。
6. 仍**未实现**自动数据库迁移与升级自动回滚（按设计不作承诺，`VERSION.txt` 已明确）。
