# PHASE 6-E-2 测试报告：更新后验证

- 日期：2026-12-15（单代理顺序执行，未创建子代理）
- 结论：**范围内 PASS**（静态/单测/集成合计 **91 项断言全部通过**）；**干净 Windows（VC++ 运行库）行为 NOT TESTED**；**配置写回端到端 NOT TESTED**
- 环境事实：用户 Ollama `ollama app` 20872 / `ollama` 3960（端口 11434，`/api/version`=0.40.21）**全程未被启动、停止或改配置**；所有验证服务都用隔离根 + 不可达 Ollama 地址 `http://127.0.0.1:1` + `-Headless -NoBrowser -OllamaDecision skip`

---

## 一、测试汇总

| 编号 | 测试 | 结果 |
| --- | --- | --- |
| U-1 | `data-guard.ps1` 单元测试（`.tmp\phase-6-e-2-work\tests\data-guard-unit-tests.ps1`） | **PASS 30 / FAIL 0** |
| V-1 | `verify-e2.ps1` 集成验证（T1–T6） | **PASS 61 / FAIL 0** |
| ├ T1 | 含空格路径 + **带 BOM** 配置：启动 → 检查 → 停止 | PASS 24 / 0 |
| ├ T2 | 无空格路径 + 无 BOM 配置（空 data，首次建库） | PASS 13 / 0 |
| ├ T3 | 升级前备份 + 二次备份保留 | PASS 11 / 0 |
| ├ T4 | 数据库 `user_version=99` 不兼容 → 安全停止 | PASS 5 / 0 |
| ├ T5 | 数据库文件损坏 → 安全停止 | PASS 4 / 0 |
| └ T6 | 升级模拟（替换程序文件后 data/config 不变） | PASS 4 / 0 |
| J-1 | Java 单元测试（`clean package` 之后复跑 `mvn -o -B test`） | **Tests run 357 / Failures 0 / Errors 0 / Skipped 1，BUILD SUCCESS** |
| J-2 | 新 JAR 内容核对（静态资源 / BOM 修复 / 类清单） | **PASS**（见 §3） |
| S-1 | 安装后的 3 个 `.ps1`：语法与 BOM | **PASS**（语法错误 0、均 `EF BB BF` 开头） |
| S-2 | 便携包最终盘点与一致性 | **PASS**（24,131 文件；backend 19 源文件与仓库 0 差异；jar 与 target 相同） |
| S-3 | 受保护对象复核 | **PASS**（正式库/正式 uploads/schema.sql/pom.xml/application.properties/frontend dist 全部未变） |
| S-4 | 端口 / 进程 / Ollama 归属 | **PASS**（无残留 java/LocalRAG-python；8001·8002·8080·8081 空闲；Ollama PID 3960 存活） |
| — | 干净 Windows（无 VC 运行库）`import torch/pymupdf` | **NOT TESTED** |
| — | 配置写回（模型切换）端到端 | **NOT TESTED**（需授权） |
| — | 中文路径 | **NOT TESTED** |

---

## 二、U-1 `data-guard.ps1` 单元测试（PASS 30 / 0）

脚本已固化可重跑：`.tmp\phase-6-e-2-work\tests\data-guard-unit-tests.ps1`（7,475 B / 103 行）。

| 组 | 覆盖 | 断言数 |
| --- | --- | ---: |
| 1 `Get-SqliteUserVersion` | 文件不存在 / 非 SQLite / 过小（<64 B）/ `user_version` = 0、1、99（大端） | 6 |
| 2 `Test-DatabaseCompatible` | 无库 → `fresh`；`uv=0`、`uv=1` → `ok`；`uv=99` → `too-new`（提示含「user_version=99」「不会自动迁移」）；损坏库 → `invalid`（提示含「不会覆盖或迁移」）；**两次判定后文件 SHA 不变**（只读） | 9 |
| 3 `Invoke-DataBackup` / `Get-DataBackupList` | 首次备份（文件数、目录位置、db/uploads SHA 一致）、`manifest.txt`（文件数行、来源行、2 条 SHA、db 与 uploads 的 SHA 与源一致）、二次带 `-upgrade` 标签备份、不把 `backup\` 自身当数据、旧备份保留（2 份）、数据目录不存在时 `Ok=true/-Files=0` | 15 |

**测试过程中发现的真实缺陷（已修复并复测）**：
`manifest.txt` 的编写最初写成 `@('# 来源: ' + $DataDir, ...)`，因 PowerShell **逗号比 `+` 绑定更紧**，被解析成两个数组元素，导致 `# 来源: ` 与路径被拆成两行、`# 文件数: 2` 被拆成 `# 文件数: ` / `2`。修复为 `List[string]` + 显式括号后，manifest 4 项断言全部 PASS（首轮 23 PASS / 1 FAIL → 最终 30 PASS / 0 FAIL）。

---

## 三、J-1 / J-2 Java 单测与新 JAR 核对

- `mvn -o -B -DskipTests clean package` → `BUILD SUCCESS`（Compiling 81 源文件 + 40 测试源文件）。
- 打包后复跑 `mvn -o -B test` → **`Tests run: 357, Failures: 0, Errors: 0, Skipped: 1`，`BUILD SUCCESS`**（含 `OllamaConfigStoreBomTest` 5 项；跳过的 1 项为既有 `RealPythonIntegrationTest`）。
- 新 JAR（`6CA78B50…`）内容：

| 核对项 | 结果 |
| --- | --- |
| `BOOT-INF/classes/static/` | 恰好 9 个文件；与 `frontend\dist` **逐文件 SHA 全等** |
| 旧哈希前端资源（`index-l5U3xEo_.js` / `ChatView-CLthZINk.js` / `DocumentsView-YcxQI-V_.js` / `index-CuJrYIXA.css`） | **均不存在**（`clean` 构建生效） |
| BOM 修复是否入包 | `OllamaConfigStore.class`（18,795 B）含 `readConfigText`、引用 `StringReader`、**不再引用 `java/io/Reader`** |
| `application.properties` | 500 B，与仓库文件逐字一致 |
| 类数量 | `BOOT-INF/classes/*.class` = 118；`OllamaController`/`OllamaStatusService`/`OllamaConfigStore`/`DocumentController`/`ChatController` 均在 |

---

## 四、V-1 集成验证（`verify-e2.ps1`，PASS 61 / 0）

隔离方式：`.tmp\phase-6-e-2-verify\` 下两个根 `test root 空格\`（含空格）、`test-root-plain\`；`runtime\`、`app\python\`、`app\java\` 用**目录联接**指向便携包（因此用的是刚安装的启动器副本 + 新 jar + 便携 Python 运行时），`app\launcher\`、`config\`、`data\`、`logs\`、`tmp\` 为独立实体。

### T1 含空格路径 + 带 BOM 配置文件（24 项 PASS）— 这是本次最关键的一组

- **配置**：`config\localrag.properties`（前 4 字节 `EF BB BF 6C`，**带 BOM**）
  `base-url=http://127.0.0.1:1` / `model=deepseek-r1:7b` / `proxy-mode=direct`。
- **数据**：预先放入 `data\localrag.db`（`5BB0AD10…`，含 1 条测试文档）+ `uploads\…\s4-upload-test.txt`，用于验证"更新不损数据"。
- **启动**（exit=0，41.2 s）：`数据保护：数据库兼容（schema user_version=0）` → Python 就绪 → Java 就绪 → 首页五项通过 → `启动完成`。
- **关键断言**：

| 断言 | 结果 |
| --- | --- |
| 状态 `READY`；`/api/health 200`；`/api/index/status ready=true`；首页 200 且含 `application-name=LocalRAG` | PASS |
| **`[BOM 端到端]` `base-url` 值=`http://127.0.0.1:1` 且 `baseUrlSource=file`** | **PASS** |
| **`[BOM 端到端]` `model` 值=`deepseek-r1:7b` 且 `modelSource=file`** | **PASS** |
| **`[BOM 端到端]` `proxy-mode` 值=`direct` 且 `proxySource=file`** | **PASS** |
| `config.valid=true`、`errors=[]`（BOM 不再导致错误/回退默认） | PASS |
| `connection.reachable=false`（`UNREACHABLE`）、`qa.ready=false`（未触碰 Ollama，记录为 `NONE`） | PASS |
| `/api/documents` 仍返回 1 条原有文档 | PASS |
| 启动器**未改写**配置文件（SHA 前后相同 `B812B36264C51C28…`） | PASS |
| 原有上传文件 SHA 未变（`6A85F773…`） | PASS |
| 停止（exit=0，19.2 s）→ `STOPPED`、Java/Python 端口释放、**停止后数据库 SHA 仍为 `5BB0AD10…`**、配置 SHA 仍不变 | PASS |

> 说明：运行中不计算数据库 SHA —— 实测 `Get-FileHash` 读被 Java 锁定的 `localrag.db` 会报 `The process cannot access the file … cannot be read`（属正常文件锁），因此改为**停止后比对**；运行中的数据完整性由 `/api/documents` 返回 1 条记录作证。

### T2 无空格路径 + 无 BOM 配置（13 项 PASS）

- 配置无 BOM：`base-url=http://127.0.0.1:1` / `model=qwen2.5:7b` / `proxy-mode=system`；`data\` 为空。
- 启动 exit=0（19.3 s）、`READY`；**首次运行自动创建 `data\localrag.db`（40,960 B）**；`/api/documents` 返回空列表；三项配置来源均为 `file`、值与配置一致；配置 SHA 未变；停止 `STOPPED`、端口释放。
- 结论：更新后**既能在含空格路径工作（T1），也没有破坏无空格路径（T2）**，且空数据目录能正常首次建库。

### T3 升级前备份（11 项 PASS）

- 在 T1 的根上执行 `localrag.ps1 backup`（exit=0，0.8 s）：日志显示 `备份目录：data\backup\20261215-221049`、`已备份文件数：2`、`现有备份份数：N（不自动删除任何旧备份）`。
- 断言：新增 1 个备份目录；备份内 `localrag.db` 与源 **SHA 一致**；`uploads\…\s4-upload-test.txt` **SHA 一致**；含 `manifest.txt`；manifest 记录 `# 文件数: 2` 与 2 条 SHA-256 记录；**第二次备份后旧备份仍在（份数 +2）**；两次备份后原始数据与上传文件 SHA 未变。

### T4 数据库不兼容（5 项 PASS）

- 隔离根放入 `user_version=99` 的库（4096 B，SQLite 魔数正确、user_version 字节 99）→ `start`：
  - **exit=1，耗时 0.9 s（立即失败，不去等 180 s 就绪超时）**；
  - 输出：`[FAIL] 数据保护：数据库由更高版本的程序创建（schema user_version=99，本程序最高支持 1）。本程序不会自动迁移数据库，已停止启动；请改用匹配版本的程序，不要删除数据。`
  - **未启动任何服务**（8001/8080 未监听）、未生成 `READY` 状态、**数据库文件 SHA 未变**。

### T5 数据库文件损坏（4 项 PASS）

- 放入 `not a sqlite database file` 文本文件 → `start`：exit=1、0.9 s；输出含「已停止启动」与「不会覆盖或迁移」；未启动服务；**损坏文件 SHA 未变（未被覆盖）**。

### T6 升级模拟（4 项 PASS）

- 把便携包当前 `app\launcher\{localrag.ps1, data-guard.ps1, ollama-lifecycle.ps1}` 重新覆盖到 T1 根（模拟"只替换程序文件"）：
  - `data\localrag.db`、`uploads` 文件、`config\localrag.properties` **SHA 全部未变**；
  - 备份目录仍在（未被清理）。

---

## 五、S 组：安装与受保护对象复核（PASS）

| 项 | 结果 |
| --- | --- |
| 安装后 `localrag.ps1` / `data-guard.ps1` / `ollama-lifecycle.ps1` | 语法错误均 **0**；文件头均 `EF BB BF`（UTF-8 BOM）；1,177 / 153 / 424 行 |
| 便携包文件总数 | **24,131**（更新前 24,173；移出 47，新增 3） |
| `data\` | 仅空目录 `uploads\`（无 `localrag.db`） |
| `logs\` / `tmp\` | 均 0 项 |
| `config\` | 仍**不存在**（出厂不带配置） |
| `app\python\backend` | 19 源文件 / **0 个 `.pyc`**；与仓库 `backend\` 逐文件 SHA **0 差异** |
| `java-backend\target\localrag-backend-0.1.0.jar` 与便携 jar | **SHA 相同**（`6CA78B50…`） |
| 正式库 `data\localrag.db` | 1,060,864 B / **`5F68915ECBECBF1B…` 未变**（只读检查 `integrity_check=ok`、`user_version=0`、documents=2、chunks=232、chat_messages=16） |
| 正式 `data\uploads\` | 2 个文件，未触碰 |
| `schema.sql` / `application.properties` / `pom.xml` | `17AD25DA…` / `135992A5…` / `12AF32ED…` 均未变 |
| `frontend\dist`（9 文件） | 未变（jar 内 9 静态资源与其 SHA 全等） |
| 进程 / 端口 | 无 java、无 LocalRAG-python；8001、8002、8080、8081 均空闲 |
| Ollama | PID 3960 存活，`/api/version` = 0.40.21（**全程未操作**） |

---

## 六、E-2-6 要求项对照

| 要求 | 结论 | 证据 |
| --- | --- | --- |
| 新启动器语法正确、保留 UTF-8 BOM | **PASS** | S-1（语法 0 错误、`EF BB BF`） |
| 含空格路径启动器参数引用回归 | **PASS** | T1（24/24，含 start/stop） |
| 无空格路径启动回归 | **PASS** | T2（13/13） |
| Java BOM 配置读取端到端行为 | **PASS** | T1 三条 `[BOM 端到端]` 断言（来源均为 `file`、值正确、`valid=true`） |
| 配置中其他键得到保留 | **PASS** | T1/T2/T6 配置 SHA 不变；单测 `persistModelPreservesOtherKeysFromBomFile` |
| 配置写回编码符合约定 | **PARTIAL（端到端 NOT TESTED）** | 写回需模型切换（未授权）；单测覆盖"写回不带 BOM、扁平 key=value、保留其他键"（`OllamaConfigStoreBomTest` 5 项 + `OllamaConfigStoreTest` 19 项） |
| JAR 首页及前端资源完整 | **PASS** | J-2（9 静态=dist、无旧资源、118 类）；T1 首页 200 + `application-name` |
| 备份目录结构和数据备份结果正确 | **PASS** | T3（11/11）+ U-1 第三组（15 项） |
| 配置保留行为正确 | **PASS** | T1/T2/T6 |
| 不兼容情况能安全停止、不覆盖用户数据 | **PASS** | T4（too-new）、T5（invalid），均 0.9 s 立即停止、服务未起、文件 SHA 未变 |
| 正式数据库完整性检查（只读） | **PASS** | `PRAGMA integrity_check = ok`（两个库均 ok）；SHA 未变 |
| 端口、进程和服务归属核对 | **PASS** | T1/T2 停止后端口释放；S-4 无残留进程；Ollama 未被触碰 |

---

## 七、NOT TESTED 项（不得省略）

| # | 项 | 原因 | 建议 |
| --- | --- | --- | --- |
| 1 | 干净 Windows（未装 VC++ 2015-2022 x64 运行库）下 `import torch/pymupdf` | 无干净环境；E-2-5 走方案 C（只准备材料与步骤） | E-4 用 §6 的最小步骤实测；失败则按 Q1 决策 |
| 2 | 配置写回（`PUT /api/ollama/model`）端到端 | 需模型切换授权；本轮 Ollama 指向不可达地址 | 授权后在含 BOM 配置的隔离根上做一次切换并检查文件字节 |
| 3 | 中文路径（非空格） | 本轮只覆盖"含空格"与"无空格" | E-3/E-4 的 K-3 |
| 4 | 真实 Ollama OWNED 启动 / 温和停止 | 未授权 | 单独授权（M-2） |
| 5 | 6-C 61 项全量重跑 + N-3/N-4/N-7 | 属 E-3 回归范围 | E-3 执行（可先跑 `backup-data.bat`） |
| 6 | 便携包"首次启动在真实目录双击" | 本轮所有启动都在隔离根执行（避免污染便携 `data\`） | E-3/E-4 在干净机验证 |

---

## 八、与历史结论的关系（不改判）

- PHASE 5 = PARTIAL；6-B-1 = PARTIAL；6-B-2 = **PARTIAL 仍成立**（缺 `msvcp140.dll`/`vcruntime140_threads.dll`/`msvcp140_atomic_wait.dll` 的静态证据仍在，E-2 未改动运行时）；6-B-3 / 6-C / 6-D-1…6-D-4 / 6-E-1 = 范围内 PASS；6-E-0 = 只读核查完成。
- 本阶段（6-E-2）= **范围内 PASS**，未验证项见 §7；不得由"91 项断言通过"推出"干净机可交付"。
- E-3 最终回归、E-4 干净机验收、真实 Ollama 授权项均未开始。
