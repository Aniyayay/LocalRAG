# PHASE 6-E-2 实施报告：有限整理便携包与最小数据保护

- 阶段：PHASE 6-E-2（**单代理顺序执行**，未创建任何子代理，未恢复 B/C 工作流）
- 日期：2026-12-15
- 结论：**范围内 PASS**（E-2-1…E-2-6 全部完成；VC++ 干净机行为仍为 **NOT TESTED**，见 §6）
- 边界遵守：未启动任何其他项目服务；**未操作 Ollama**（PID 3960 全程存活）；未安装/卸载系统运行库；未复制 System32 DLL；未删除或覆盖正式数据库/用户上传/配置；未清理来源不明文件；未擅自重构启动器；未自动进入 E-3

---

## 一、执行摘要

| 步骤 | 内容 | 结果 |
| --- | --- | --- |
| E-2-1 | 更新前状态核对 + 备份将被替换的正式文件 | **PASS**（备份 5 个文件 37,105,424 B，SHA 与源一致） |
| E-2-2 | 更新启动器（含 E-1 空格路径修复）+ 以 `clean package` 重打 JAR（含 BOM 修复） | **PASS**（启动器 `AC33D74B…` → `A4DAFBBA…`；jar `C6821B1B…` → `6CA78B50…`） |
| E-2-3 | 有限清理 6-C 历史测试残留（**移入备份，不直接删除**） | **PASS**（便携包 24,173 → **24,131** 文件；data/logs/tmp 已空） |
| E-2-4 | 最小数据备份与配置保留保护（新增 `data-guard.ps1` + 启动器 3 处钩子 + `VERSION.txt` + `backup-data.bat`） | **PASS**（单测 30/0、集成 61/0） |
| E-2-5 | VC++ Runtime —— 采用**方案 C**：不安装、不复制 DLL、不改系统环境，只整理诊断材料与验收步骤 | **PASS（材料）／NOT TESTED（干净机实测）** |
| E-2-6 | 更新后验证（启动器语法/BOM、含空格与无空格启动、BOM 端到端、配置保留与编码、jar 完整性、备份结构、不兼容安全停止、数据库只读检查、端口/进程归属） | **PASS 61 / FAIL 0** |

---

## 二、E-2-1 更新前保护

### 2.1 状态核对（与 E-0/E-1 记录一致，无冲突）

| 对象 | 实测值 | 与 E-0/E-1 记录 |
| --- | --- | --- |
| `LocalRAG-Portable\app\launcher\localrag.ps1` | 55,338 B / `AC33D74B…` / 2026-12-15 13:38:36 | 一致 |
| `LocalRAG-Portable\app\launcher\ollama-lifecycle.ps1` | 19,096 B / `5920D64B…` | 一致 |
| `LocalRAG-Portable\app\java\localrag-backend-0.1.0.jar` | 36,989,757 B / `C6821B1B…` | 一致 |
| `LocalRAG-Portable\data\localrag.db` | 40,960 B / `5BB0AD10…` / 2026-12-13 17:00:09 | 一致 |
| `LocalRAG-Portable\data\uploads\e6abf1b6…\s4-upload-test.txt` | 273 B / `6A85F773…` | 一致 |
| 便携包文件总数 | 24,173 | 一致 |
| `LocalRAG-Portable\config\` | **不存在** | 一致 |
| 正式库 `data\localrag.db` | 1,060,864 B / `5F68915E…` / 2026-12-11 23:55:34 | 一致（**本阶段全程未触碰**） |
| LocalRAG 进程 / 端口 | 无 java / 无 LocalRAG-python；8001、8002、8080、8081 均空闲 | 无占用 |

数据库只读检查（`mode=ro` URI，不写入）：

| 库 | integrity_check | user_version | documents | chunks | chat_messages |
| --- | --- | --- | --- | --- | --- |
| 便携库（40,960 B） | ok | 0 | **1**（`s4-upload-test.txt`） | 1 | 0 |
| 正式库（1,060,864 B） | ok | 0 | 2 | 232 | 16 |

→ 便携库**只含 6-C 的测试文档**，可判定为测试残留（E-2-3 依据）；正式库含真实业务数据，**不做任何清理**。

### 2.2 备份（`.tmp\phase-6-e-2-backup\pre-update\`，5 文件 / 37,105,424 B）

| 备份文件 | 字节 | SHA-256 |
| --- | ---: | --- |
| `localrag.ps1`（旧便携启动器） | 55,338 | `AC33D74BE11830A0FAD1C99DC7D47FF7E92BE3B98D4E9DEF4A925B0C94241B10` |
| `ollama-lifecycle.ps1` | 19,096 | `5920D64B91CE7FC919F48F6BA16D7F1075B1185E393C2713F1F7FD2F3BB086F6` |
| `localrag-backend-0.1.0.jar`（旧便携 jar） | 36,989,757 | `C6821B1B371ECE9CFB63812CDD2F7D46D2932B15A7521654646A01FCB70E0DDC` |
| `data-localrag.db` | 40,960 | `5BB0AD1043DDCA24D7DED1EFE3E415F57BC10DECB9E413A81221F7DAFFFD1EB2` |
| `data-uploads-s4-upload-test.txt` | 273 | `6A85F7739EA947161AA5A55B0C3AA626DA65DAA629A5E21269D4F6F4E7F5B7E7` |

**旧 JAR 与旧启动器全部保留**，未丢弃。

---

## 三、E-2-2 更新启动器与 JAR

### 3.1 启动器：E-1 修复 + E-2 数据保护钩子

安装到便携包的 `localrag.ps1` 是在 **E-1 已验证版本**（`6207D3D8…`，含 `Quote-ProcArg` 空格路径修复）之上，追加 E-2 的最小钩子（§5.3），其余逻辑未改：

| 版本 | 字节 | 行数 | SHA-256 |
| --- | ---: | ---: | --- |
| 更新前（6-D-4 版） | 55,338 | 1,125 | `AC33D74BE11830A0FAD1C99DC7D47FF7E92BE3B98D4E9DEF4A925B0C94241B10` |
| E-1 交付（仅供参照，未直接安装） | 57,839 | 1,144 | `6207D3D86A87A2BB33A5C74DEFDDD7E832053FE05532A2B943DD4247C096210F` |
| **E-2 安装版** | **59,416** | **1,177** | **`A4DAFBBAB1E3CE50AC9B0D406F452BD9C8803EB3777113E1897E000A232D65A9`** |

校验：`Parser::ParseFile` **语法错误 0**；文件头 `EF BB BF`（**UTF-8 BOM 保留**）。

### 3.2 JAR：干净重打包（含 Java BOM 修复）

- 命令：`mvn -o -B -DskipTests clean package`（**带 `clean`**，避免 `target\classes\static` 残留旧哈希前端资源）→ `BUILD SUCCESS`（Compiling 81 源文件 + 40 测试源文件）。
- 产物：36,989,638 B / **`6CA78B50B939ECBB51F7FA1502FEAAA8BE28599805FA6D10948A49CB69E770FF`**（旧：36,989,757 B / `C6821B1B…`）。
- 便携包 jar 与 `java-backend\target\localrag-backend-0.1.0.jar` **SHA 相同**。

JAR 内容核对（实测）：

| 项 | 结果 |
| --- | --- |
| `BOOT-INF/classes/static/` 静态资源 | **恰好 9 个**：`index.html`(935 B)、`assets/index-BswM-kc-.js`(1,077,330)、`assets/index-DD2-PxeE.css`(367,043)、`assets/ChatView-xACDHnZo.js`(15,738)、`assets/ChatView-gONCrVZQ.css`(4,023)、`assets/DocumentsView-BiD4baFJ.js`(12,332)、`assets/DocumentsView-BaRCQege.css`(1,601)、`assets/SettingsView-BK_yKnyL.js`(23,986)、`assets/SettingsView-DgiF0iLn.css`(3,647) |
| 与 `frontend\dist` 逐文件 SHA | **9/9 一致** |
| 旧哈希前端资源残留（4 个旧名） | **均不存在** |
| **BOM 修复是否在 jar 内** | `OllamaConfigStore.class`（18,795 B）含方法名 `readConfigText`、引用 `StringReader`，**不再引用 `java/io/Reader`** |
| `application.properties` | 500 B，与仓库文件逐字一致（未改） |
| 关键控制器类 | `OllamaController`、`OllamaStatusService`、`OllamaConfigStore`、`DocumentController`、`ChatController` 均存在；`BOOT-INF/classes/*.class` 共 118 个 |

---

## 四、E-2-3 有限清理

### 4.1 清理原则

- 只清理**能逐项证明归属**的 6-C 历史测试残留；
- 一律**移入 `.tmp\phase-6-e-2-backup\cleaned\`**（不直接删除，可回溯）；
- 便携数据库只含 1 条测试文档（§2.1 只读证据），随上传文件一并移入备份；
- 正式库、正式 uploads、`config\`、`runtime\` 未触碰。

### 4.2 清理清单与归属依据（实测）

| 项 | 位置（原） | 数量 / 字节 | 归属依据 | 去向 |
| --- | --- | --- | --- | --- |
| 测试临时文件 | `tmp\` 下 `jieba.cache`(9,254,935)、`s1_verify.py`(3,802)、`s4-upload-test.txt`(273)、`sqlite-…sqlitejdbc.dll`(989,696) + `.lck`(0) | 5 文件 / 10,248,706 B | 全部为 6-C 验证期（2026-12-13）产生的缓存/脚本/解包产物；`.lck` 为伴随锁文件 | `cleaned\tmp\` |
| 测试临时目录 | `tmp\hsperfdata_<用户名>`、`tmp\svc`、`tmp\tomcat-docbase.18084.*`、`tmp\tomcat.18084.*`、`tmp\torchinductor_<用户名>`（均为空） | 5 个空目录 | 6-C 跑 Java/Python 时 JVM/Tomcat/torch 生成的临时目录，运行时自动重建 | `cleaned\tmp\` |
| 测试日志 | `logs\s1-*`…`s4-*` | 19 文件 / 37,467 B | 文件名与内容均为 6-C 四个场景（S1–S4）的验证产物；`launcher-state.json` 不存在 | `cleaned\logs\` |
| Python 字节码缓存 | `app\python\backend\{,internal_api,parsers}\__pycache__` | 3 目录 / 19 文件 / 203,812 B | 6-D-4 测试期生成，Python 运行时会自动重建 | `cleaned\pycache\` |
| 测试文档（上传文件） | `data\uploads\e6abf1b6cef64bf28e005dea056b2b40\s4-upload-test.txt` | 1 文件 / 273 B | 文件名与 6-C S4 场景一致；对应 DB 中唯一文档记录 | `cleaned\data\s4-upload-dir\` |
| 测试数据库 | `data\localrag.db`（仅含上述 1 条测试文档） | 40,960 B | 只读检查：documents=1（`s4-upload-test.txt`）、chunks=1、chat_messages=0，无任何业务数据 | `cleaned\data\localrag.db` |
| 本阶段验证再生的字节码 | `app\python\backend\**\__pycache__`（隔离根通过目录联接复用便携 `app\python` 时重新生成） | 3 目录 / 19 文件 / 204,230 B | 由本次 E-2 验证运行产生（mtime 为本次） | `cleaned\pycache-run\` |

### 4.3 清理后状态（实测）

- 便携包文件总数：**24,173 → 24,131**（移出 47 个文件，新增 3 个文件：`data-guard.ps1`、`VERSION.txt`、`backup-data.bat`）。
- `data\`：仅剩空目录 `uploads\`（**无 `localrag.db`** → 首次启动按 schema.sql 自动建空库，T2 已实测）。
- `logs\`：0 项；`tmp\`：0 项；`config\`：仍不存在；`app\python\backend`：19 个源文件 / 0 个 `.pyc`。
- 未清理：`runtime\`（24,096 文件，不动）、`app\python\models`（8 文件）、`data\uploads` 目录本身（保留结构）。

---

## 五、E-2-4 最小数据备份与配置保留

### 5.1 现有实现核查与问题

- 现有启动器**没有任何备份逻辑**；`config\` 由 **Java 独占写入**（启动器只读、不改写）→ "配置保留"依靠"启动器不写配置 + 升级只替换 `app\`/`runtime\`"即可满足，**不需要新代码**。
- 真正缺的是两件事：① 升级前没有把用户 `data\` 备份下来的机制；② 当库结构与程序版本不匹配时，没有任何检测，程序会直接启动并可能写坏数据。
- 依据 6-A §6.2③（"若存在 `data\localrag.db`，先复制为 `data\backup\…` 并用 SHA-256 校验"）与 6-A §14.4（"迁移失败时旧库完好"），补这两件最小能力**必要且足够**。

### 5.2 方案（最小、可解释，不做迁移、不做自动更新/回滚框架）

新增模块 **`app\launcher\data-guard.ps1`**（被 `localrag.ps1` 点源加载的纯函数，8,637 B / 153 行 / `58227BE6C8A3D5503037EEF5311E35BA80630633547E6A4F1FD239A56FAFB079`）：

| 函数 | 行为 |
| --- | --- |
| `Get-SqliteUserVersion` | **只读**读取 SQLite 文件头（偏移 0..15 魔数 `SQLite format 3`；偏移 60..63 大端 `user_version`）。不打开数据库引擎，不产生任何写入 |
| `Test-DatabaseCompatible` | 兼容性判定：库不存在 → `fresh`（可按空库初始化）；文件不是有效 SQLite / 不足 64 字节 → `invalid`；`user_version > 1` → `too-new`。后两种都**停止启动并给出明确中文提示**，**绝不覆盖、修复或迁移** |
| `Invoke-DataBackup` | 把 `data\` 下（排除 `data\backup\` 自身）全部文件复制到 `data\backup\<yyyyMMdd-HHmmss>[-标签]\`，**逐文件回读 SHA-256 与源比对**，写出 `manifest.txt`（含来源路径、时间、文件数、每文件 SHA/字节）。任一步失败返回 `Ok=$false`。**从不删除旧备份** |
| `Get-DataBackupList` | 只读列出已有备份目录名 |

### 5.3 启动器钩子（`localrag.ps1` 仅 3 处改动，无重构）

1. 参数：`[ValidateSet(...)]` 增加 `'backup'`；
2. 点源：`. (Join-Path $script:LauncherDir 'data-guard.ps1')`；
3. `Invoke-Start` 在 `Test-Prerequisites` 之后、任何服务启动之前插入：
   ```powershell
   $compat = Test-DatabaseCompatible -DataDir $script:DataDir
   if (-not $compat.Ok) { Say ('数据保护：' + $compat.Message) 'fail'; return 1 }
   Say ('数据保护：' + $compat.Message) 'ok'
   ```
4. 新增 `Invoke-DataBackupAction`（打印备份目录/文件数/现有备份份数；失败返回 1）与分发分支 `'backup'`。

### 5.4 新增便携包根文件

| 文件 | 字节 | SHA-256 | 用途 |
| --- | ---: | --- | --- |
| `VERSION.txt` | 423 | `78371112A7A9655801407A4283A43C1D78A2FA15721CFD40C11E89E644602D4F` | 版本标识 + 升级流程说明（`app_version=0.3.0-e2`、`schema_user_version_max=1`、`launcher_rev=ph6-e1(quote-fix)+e2(data-guard)`、`java_bom_fix=yes`） |
| `backup-data.bat` | 421 | `3EE5D43FD4D1619FEBA7B12E9537B68F987DC3767725659CB3D80AF8BA9B0ADC` | 双击执行 `localrag.ps1 backup`（升级前备份），与 `start.bat`/`stop.bat` 同风格 |

### 5.5 明确**不做**的事（按要求）

- 不实现数据库结构迁移（`user_version` 只做"是否兼容"的门槛判定，不升级、不改表）；
- 不实现自动更新、版本回滚框架、企业级升级系统；
- 不删除旧备份、不限制用户保留份数；
- 不写任何默认配置、不覆盖用户已有配置；
- 备份失败时由调用方（`backup` 动作返回 1 / 升级流程）停止，不继续覆盖正式文件。

---

## 六、E-2-5 VC++ Runtime（方案 C）

- **本阶段未安装系统运行库、未复制任何 System32 DLL、未改系统环境变量**（按要求）。
- 已整理可直接复用的诊断材料与验收步骤（供 E-4 干净机使用）：
  1. **诊断清单**（E-1 已实测，PE 导入表）：`runtime\python\Lib\site-packages\torch\lib\torch_cpu.dll` 需要 `MSVCP140.dll` + `VCRUNTIME140_THREADS.dll`；`torch_python.dll` 需要 `msvcp140_atomic_wait.dll`；`c10.dll` / `pymupdf\mupdfcpp64.dll` / `pymupdf\_mupdf.pyd` / `_extra.pyd` 需要 `MSVCP140.dll`。便携包内**完全没有** `vcruntime140_threads.dll` 与 `msvcp140_atomic_wait.dll`；`msvcp140.dll` 只在 `runtime\java\bin` 与 `faiss_cpu.libs`（均不在 torch/pymupdf 搜索路径）。
  2. **最小验收步骤**（干净 Win10/11 x64，未装 VC++ 2015-2022 运行库）：
     - 记录注册表 `HKLM\SOFTWARE\Microsoft\VisualStudio\14.0\VC\Runtimes\x64`（或确认键不存在）；
     - `runtime\python\python.exe -c "import torch, pymupdf, faiss; print('ok')"`（逐模块试，记录首个失败模块与原始报错文本）；
     - 再跑一次启动器：若 Python 不就绪，采集 `logs\python-*.err.log`；
     - 安装 VC++ 2015-2022 x64 运行库后重复上两步，对比结果。
  3. **判定**：当前无干净 Windows 环境 → **NOT TESTED**；静态分析结论不得当作实测结论。
- 决策点 Q1 仍待用户选择：A 写安装前置要求 / B 随包补齐 3 个 DLL / C 先实测再定（本阶段即执行 C 的准备部分）。

---

## 七、E-2 变更文件清单与 SHA（更新前后）

### 7.1 便携包（本次更新）

| 文件 | 更新前 | 更新后 | 说明 |
| --- | --- | --- | --- |
| `app\launcher\localrag.ps1` | 55,338 B / `AC33D74B…` | **59,416 B / 1,177 行 / `A4DAFBBAB1E3CE50AC9B0D406F452BD9C8803EB3777113E1897E000A232D65A9`** | E-1 空格路径修复 + E-2 数据保护钩子 |
| `app\launcher\data-guard.ps1` | — | **8,637 B / 153 行 / `58227BE6C8A3D5503037EEF5311E35BA80630633547E6A4F1FD239A56FAFB079`** | 新增 |
| `app\java\localrag-backend-0.1.0.jar` | 36,989,757 B / `C6821B1B…` | **36,989,638 B / `6CA78B50B939ECBB51F7FA1502FEAAA8BE28599805FA6D10948A49CB69E770FF`** | 含 BOM 修复的干净重打包 |
| `VERSION.txt` | — | **423 B / `78371112A7A9655801407A4283A43C1D78A2FA15721CFD40C11E89E644602D4F`** | 新增 |
| `backup-data.bat` | — | **421 B / `3EE5D43FD4D1619FEBA7B12E9537B68F987DC3767725659CB3D80AF8BA9B0ADC`** | 新增 |
| `app\launcher\ollama-lifecycle.ps1` | 19,096 B / `5920D64B…` | 未变 | — |
| `start.bat` / `stop.bat` | `FFE3864A…` / `BBE1A07A…` | 未变 | — |

### 7.2 移出便携包（移入 `.tmp\phase-6-e-2-backup\cleaned\`）

`tmp\` 10 项（5 文件 10,248,706 B + 5 空目录）、`logs\` 19 文件 37,467 B、`app\python\backend\__pycache__` 3 目录 19 文件 203,812 B、`data\localrag.db` 40,960 B + `data\uploads\…\s4-upload-test.txt` 273 B、以及本次验证再生的 19 个 `.pyc`（204,230 B）。

### 7.3 开发仓库（本阶段被改动的文件）

| 文件 | 变化 |
| --- | --- |
| `java-backend\target\localrag-backend-0.1.0.jar` | 重新构建（`clean package`）→ `6CA78B50…`（与便携 jar 相同） |
| `.tmp\phase-6-e-2-work\launcher\{localrag.ps1, data-guard.ps1, ollama-lifecycle.ps1}` | 新增（E-2 版启动器与模块的构建/测试副本） |
| `.tmp\phase-6-e-2-work\tests\data-guard-unit-tests.ps1` | 新增（30 项单测脚本，可重跑） |
| `.tmp\phase-6-e-2-verify\` | 新增（两个隔离验证根 + `scripts\verify-e2.ps1` + `out\` 证据） |
| `.tmp\phase-6-e-2-backup\` | 新增（`pre-update\` 备份 + `cleaned\` 移出物） |

**未改动**：`java-backend\src\**`（E-1 之后未再改）、`frontend\dist`（9 文件未变）、`schema.sql` `17AD25DA…`、`application.properties` `135992A5…`、`pom.xml` `12AF32ED…`、`backend\`（19 文件与便携一致）、正式库 `5F68915E…`、正式 `data\uploads\`（2 文件）。

---

## 八、未执行项及原因

| 项 | 状态 | 原因 |
| --- | --- | --- |
| 干净 Windows 上 VC++ 运行库相关实测 | **NOT TESTED** | 无干净环境（E-2-5 采用方案 C，只准备材料与步骤） |
| 安装系统运行库 / 复制 System32 DLL / 改系统环境 | **未做** | 授权禁止 |
| 中文路径（非空格）实测 | **未做** | 本阶段只复验含空格与无空格路径；中文路径仍属未确认（R-14） |
| 真实 Ollama 启停 / 模型切换端到端 | **未做** | 未授权；验证一律用不可达地址 `http://127.0.0.1:1` + `-OllamaDecision skip` |
| 正式库迁移 / 结构升级 | **未做** | 按要求不自动迁移；`user_version` 只作门槛 |
| 6-C 61 项全量重跑（R-11）、N-3/N-4/N-7 | **未做** | 属 E-3 回归范围 |
| 删除 `.tmp` 下旧工作区/备份 | **未做** | 按要求不清理；旧备份全部保留 |
| E-3 / E-4 | **未进入** | 按要求停止，等待人工审阅 |

---

## 九、遗留风险与后续建议

| # | 事项 | 建议 |
| --- | --- | --- |
| 1 | **VC++ 运行库**（R-1，高） | 按 §6 的最小步骤在干净机实测；若 `import torch` 失败 → 用户决策 Q1（写前置 / 随包补 3 个 DLL） |
| 2 | 升级/迁移机制仍不完整（R-2，中） | 本阶段只做了"备份 + 版本门槛"；真正的结构迁移仍需 Q2 决策 |
| 3 | 便携包在下次运行后会再生 `__pycache__`、`tmp\`、`logs\` | 属正常运行时行为；发布打包前后各清理一次即可（本阶段已清理） |
| 4 | 中文路径未实测（R-14） | 建议 E-3/E-4 的 K-3 项补测 |
| 5 | 6-C 61 项未全量重跑（R-11） | E-3 补做（注意先备份 `data\`：可先跑 `backup-data.bat`） |
| 6 | 用户须知 | 升级流程应写入交付文档（C 工作流的 `03-目录结构说明.md` 已按"只替换 `app\`、`runtime\`、入口 bat"写，可回填 `VERSION.txt` 与 `backup-data.bat`） |

---

## 十、本阶段踩坑记录（供后续参考）

1. **PowerShell 里逗号优先级高于 `+`**：`@('# 来源: ' + $DataDir, ...)` 被解析成两个数组元素，导致 `manifest.txt` 首个键行被拆行（单测发现、已修）。修法：改用 `List[string]` + 显式括号。
2. **`Get-FileHash` 读不到被 Java 占用的 SQLite 文件**（`The process cannot access the file … cannot be read`）：运行中的库不能算 SHA —— 验证脚本改为"停止后再比对"（产品行为不变）。
3. `$home` 只读自动变量再次踩到（验证脚本里 `$home = Get-Text`）→ 改名 `$homePage`。
4. `Start-Process` 传 `$true` 时若写进双引号字符串会被插值成 `True`，参数绑定失败 → 用反引号转义。
5. 含中文的 `.ps1` 必须 **UTF-8 BOM**，且**不要用 `edit`/`write` 工具**改（E-1 已记录）；本阶段全部改用"PowerShell 读全文 → 字符串替换 → `UTF8Encoding($true)` 写回 → `Parser::ParseFile` 校验"。
