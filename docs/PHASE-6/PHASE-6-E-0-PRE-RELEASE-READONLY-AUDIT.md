# PHASE 6-E-0 发布前只读核查报告（最终便携部署验收准备）

- 阶段：PHASE 6-E-0（**只读**，未执行部署 / 构建 / 替换 / 真实服务启停 / 配置修改 / 数据库修改）
- 核查日期：2026-12-15
- 核查基线：**以当前文件实测为准**。历史报告中的哈希一律重新核对，未沿用旧结论。
- 证据分级（全文统一）：
  - `[实测]` = 本轮实际测量（SHA / 字节 / 行数 / 目录清单 / HTTP 或端口探测外的只读结果）
  - `[历史]` = 引自已验收阶段报告（6-A…6-D-4），非本轮复测
  - `[静态]` = 静态代码审查 + 文件存在性 + PE 导入表解析等静态推断（未运行验证）
  - `[未确认]` = 本轮无法确认，须在 PHASE 6-E 实测
- 严重程度：`高` = 可能导致最终验收失败；`中` = 影响发布质量或需明确范围决定；`低` = 记录项；`信息` = 无风险

---

## 0. 一句话结论

便携包**程序侧内容完整且与开发源码一致**（jar / 前端 9 文件 / Python backend 19 文件三者逐文件 SHA 全等，`[实测]`），
但**存在 3 项会直接影响干净 Windows 验收的高/中风险**：

1. **`高`** 便携包未自带 `msvcp140.dll` 与 `vcruntime140_threads.dll`，而 `torch_cpu.dll` / `c10.dll` / `mupdfcpp64.dll` 明确导入它们（PE 导入表实测）→ 干净 Windows 上极可能导入失败（A-3 假设不成立）。
2. **`高`** 启动器用 `Start-Process -ArgumentList` 传 Java 参数时**未给路径加引号**（静态审查 + PS 语义）→ 便携路径**含空格**时 Java 极可能启动失败。
3. **`中`** 6-A 设计的升级保护机制（`VERSION.txt` / 升级备份 / 数据库迁移）**尚未实现**，6-A §14.4 的「数据库结构迁移」「升级模拟」两条目前**无法执行**，属范围决策点。

---

## 1. 便携包是否完整（E0-1）

| 组成 | 位置 | 实测结果 | 判定 |
| --- | --- | --- | --- |
| Java 运行时 | `runtime\java\` | jlink 镜像，176 文件 / 50,601,639 B；`release`：`JAVA_VERSION="21.0.8"`，18 个模块（含 `java.sql`、`java.desktop`、`java.naming`、`java.management`、`java.net.http`、`jdk.crypto.ec`、`jdk.unsupported`）；`bin\java.exe` 存在 `[实测]` | 完整 |
| Java JAR | `app\java\localrag-backend-0.1.0.jar` | 36,989,757 B / `C6821B1B371ECE9C…`，与 `java-backend\target\localrag-backend-0.1.0.jar` **SHA 完全相同** `[实测]` | 完整且为最新 |
| Python 运行时 | `runtime\python\` | 23,920 文件 / 928,558,002 B；`python.exe`、`python313.dll`、`vcruntime140.dll`、`vcruntime140_1.dll`；`DLLs\` 含 `libssl-3.dll`、`libcrypto-3.dll`、`sqlite3.dll`、`libffi-8.dll` 等；无 `._pth`（非 embeddable 模式）`[实测]` | 完整（**缺 2 个 VC DLL**，见 §2） |
| Python site-packages | `runtime\python\Lib\site-packages\` | 98 个顶层目录；关键包：torch 2.15.0+cpu、transformers 4.57.6、faiss_cpu 1.15.0、pymupdf 1.28.2、python-docx 1.2.0、lxml 6.2.1、fastapi 0.165.2、uvicorn 0.55.0、rank_bm25 0.2.2、jieba 0.42.1、numpy 2.1.3、pydantic 2.14.4、tokenizers 0.22.2、safetensors 0.8.0 `[实测]` | 完整 |
| Python backend | `app\python\backend\` | 源文件 **19 个**，与仓库 `backend\` 逐文件 SHA 比对 **0 差异**（含 6-D-1 新增 `ollama_config.py`、`ollama_client.py`）`[实测]` | 完整且与开发源码一致 |
| BGE 模型 | `app\python\models\bge-small-zh-v1.5\` | 8 文件 / 96,378,120 B；`model.safetensors` 95,827,648 B、`config.json`、`tokenizer.json`、`tokenizer_config.json`、`vocab.txt`、`modules.json`、`special_tokens_map.json`、`1_Pooling\config.json` `[实测]` | 完整 |
| 前端静态资源 | jar 内 `BOOT-INF/classes/static/` | **恰好 9 个**：`index.html`、`assets/index-BswM-kc-.js`、`assets/index-DD2-PxeE.css`、`assets/ChatView-xACDHnZo.js`、`assets/ChatView-gONCrVZQ.css`、`assets/DocumentsView-BiD4baFJ.js`、`assets/DocumentsView-BaRCQege.css`、`assets/SettingsView-BK_yKnyL.js`、`assets/SettingsView-DgiF0iLn.css`；与 `frontend\dist` 逐文件 **SHA 全等（9/9）** `[实测]` | 完整 |
| 启动器 | `app\launcher\` | `localrag.ps1` 55,338 B / 1,125 行 / `AC33D74BE11830A0…`；`ollama-lifecycle.ps1` 19,096 B / 424 行 / `5920D64B91CE7FC9…`；两者均为 **UTF-8 BOM** `[实测]` | 完整 |
| 入口脚本 | `start.bat` / `stop.bat` | 546 B / `FFE3864A…`、404 B / `BBE1A07A…`；`chcp 65001`、`%~dp0` 加引号 `[实测]` | 完整（**注：无 `LocalRAG.bat`**，见 §5 风险 R-2） |
| config 目录 | `config\` | **不存在** `[实测]` | 出厂无配置（设计如此：全部走默认值） |
| data 目录 | `data\localrag.db` + `data\uploads\` | 40,960 B / `5BB0AD1043DDCA24…`；`uploads\e6abf1b6cef64bf28e005dea056b2b40\s4-upload-test.txt` 273 B `[实测]` | **含 6-C 验证残留**（见 §5 风险 R-3） |
| logs 目录 | `logs\` | 19 个文件 / 37,467 B，全部为 6-C 阶段验证产物（`s1-*`…`s4-*`，2026-12-13）；**无 `launcher-state.json` 残留** `[实测]` | 含残留 |
| tmp 目录 | `tmp\` | 5 文件 / 10,248,706 B（`jieba.cache` 9,254,935 B、`sqlite-…sqlitejdbc.dll` 989,696 B + `.lck`、`s1_verify.py`、`s4-upload-test.txt`）+ 5 个空目录（`hsperfdata_*`、`svc`、`tomcat-docbase.*`、`tomcat.*`、`torchinductor_*`）`[实测]` | 含残留 |
| 整包体量 | `LocalRAG-Portable\` | **24,173 文件 / 1,123,301,146 B（约 1.05 GB）** `[实测]` | — |

**旧版本残留专项核对 `[实测]`**：

| 检查项 | 结果 |
| --- | --- |
| jar 内是否含旧哈希前端文件（`index-l5U3xEo_.js` 等 3 个） | **不存在**（jar 内静态文件恰 9 个） |
| 便携包全树是否含旧哈希前端文件 | **不存在**（4 个旧文件名逐一搜索均无） |
| 便携 Python backend 是否存在旧版源码 | **不存在**（19/19 与仓库一致；但存在 19 个 `.pyc` 缓存，见下） |
| `app\python\backend\**\__pycache__` | **存在 19 个 `.pyc`**（mtime 2026-12-15 13:53，6-D-4 测试期间生成，与当前源码匹配）`[实测]` |
| 便携包内是否有状态文件残留 | **无** `launcher-state.json` `[实测]` |
| jar 是否含 `/api/ollama/*` 与 `/settings` 资源 | **是**：`OllamaController`、`OllamaExceptionHandler`、`OllamaStatusService`、`OllamaModelSwitchService`、`OllamaModelSyncService`、`OllamaConfigStore`、`OllamaStatusSnapshot`（5 个嵌套类）、`OllamaSettings`、`OllamaConfigProperties`、`InternalOllamaStatus/Precheck/ModelSwitchResult`、6 个异常类，共 **37 个 Ollama 相关 `.class`** `[实测]`；`SettingsView-BK_yKnyL.js` + `SettingsView-DgiF0iLn.css` 在包内 `[实测]` |

**E0-1 判定：完整**（3 处"包卫生"问题：`__pycache__`、`tmp\`/`logs\` 残留、`data\` 残留测试文档 → 记录为风险，本轮未清理）。

---

## 2. 运行时依赖（E0-2）

### 2.1 是否仍依赖目标电脑预装开发工具

| 依赖 | 是否随包提供 | 证据 |
| --- | --- | --- |
| Python | **已随包提供**（`runtime\python\python.exe`） | `[实测]` 启动器 `$script:PyExe = <root>\runtime\python\python.exe` |
| Anaconda | **不依赖** | `[实测]` 便携运行时独立；`PATH` 未被启动器修改（只按绝对路径调 `python.exe`）；6-B-2 T10 已查明 Anaconda 加载来源 0 `[历史]` |
| JDK / JRE | **已随包提供**（`runtime\java\`，jlink 21.0.8） | `[实测]` |
| Node.js | **不依赖**（前端已构建为静态资源进 jar） | `[实测]` jar 内 9 个静态文件 |
| Maven | **不依赖** | 同上 |
| Windows PowerShell 5.1 | **Windows 10/11 自带**；`start.bat` 用 `where powershell.exe` 检查 | `[实测]` + `[静态]` |

**结论：不依赖目标电脑预装 Python / Anaconda / JDK / Node.js / Maven（`[实测]`+`[静态]`）。**
但**不得由此推出"干净 Windows 可运行"**：仍需 §2.2 的系统 DLL 与 §2.3 的未确认项。

### 2.2 系统 DLL 与 VC++ 运行库（**本轮最重要的新发现，`[实测]` PE 导入表**）

用只读 PE 导入表解析（未执行任何程序）得到：

| 二进制 | 导入的非 Windows-API DLL |
| --- | --- |
| `runtime\python\...\torch\lib\torch_cpu.dll` | `c10.dll`、`libiomp5md.dll`、`uv.dll`（包内同在 `torch\lib`）＋ **`MSVCP140.dll`**、`VCRUNTIME140.dll`、`VCRUNTIME140_1.dll`、**`VCRUNTIME140_THREADS.dll`** |
| `runtime\python\...\torch\lib\c10.dll` | **`MSVCP140.dll`**、`VCRUNTIME140.dll`、`VCRUNTIME140_1.dll` |
| `runtime\python\...\pymupdf\mupdfcpp64.dll` | **`MSVCP140.dll`**、`VCRUNTIME140.dll`、`VCRUNTIME140_1.dll` |
| `runtime\java\bin\java.dll` / `zip.dll` | 仅 `VCRUNTIME140.dll` + jlink 自有 `jvm.dll` |
| `runtime\python\Lib\site-packages\faiss_cpu.libs\*` | 自带 `msvcp140.dll` + `vcomp140.dll` + `libopenblas.dll`（同目录） |
| `numpy.libs` | 自带 `msvcp140-<hash>.dll` + OpenBLAS |

便携包内实际存在的 VC DLL（全树搜索 `[实测]`）：

| DLL | 便携包内位置 | 是否在 torch / pymupdf 的 DLL 搜索路径上 |
| --- | --- | --- |
| `msvcp140.dll` | `runtime\java\bin\`（578,384 B）、`faiss_cpu.libs\`（575,056 B） | **否** |
| `vcruntime140.dll` | `runtime\python\`、`runtime\java\bin\` | 是（`runtime\python\` 在 python.exe 同目录） |
| `vcruntime140_1.dll` | `runtime\python\`、`runtime\java\bin\` | 是 |
| `vcruntime140_threads.dll` | **全树不存在** | **否** |
| `msvcp140_1.dll` / `msvcp140_2.dll` / `concrt140.dll` | **全树不存在** | — |

开发机对照 `[实测]`：`C:\Windows\System32\` 中 `msvcp140.dll`（643,512 B）、`vcruntime140.dll`、`vcruntime140_1.dll`、`vcruntime140_threads.dll` **四者都存在** —— 这正是"开发机跑得通"的原因。

**判定 `[静态]`（高置信，需 6-E 实测确认）**：
`torch_cpu.dll` 与 `mupdfcpp64.dll` 需要 `MSVCP140.dll`，`torch_cpu.dll` 还需要 `VCRUNTIME140_THREADS.dll`；这两个 DLL **不在** `runtime\python\`（python.exe 目录）也不在 `torch\lib` / `pymupdf` 同目录，DLL 搜索顺序只会命中 `System32`。
→ **干净 Windows 上若无 "VC++ 2015-2022 x64 运行库"预装**，`import torch`（→ BGE 加载 → Python 服务不就绪）与 `import pymupdf`（→ PDF 解析）**很可能失败**。
→ 6-A §15.2 的假设 **A-3**（"torch/faiss 在干净机器上无需额外 VC++ 运行库"）**当前证据指向不成立**；6-B-2 T10 的 PARTIAL 结论（`msvcp140.dll` 来自 `SYSTEM32`）**仍然成立，且现在可以精确到具体导入方**。

**本轮未修复（阶段禁止）**；可选处置见 `PHASE-6-E-0-KNOWN-LIMITATIONS-AND-RISKS.md` R-1。

### 2.3 依赖清单三分类

| 类别 | 内容 |
| --- | --- |
| **已随包提供** | Python 3.13 运行时 + 98 个 site-packages 目录（torch/transformers/faiss/pymupdf/docx/lxml/fastapi/uvicorn/jieba/rank_bm25 等）、jlink Java 21.0.8（18 模块）、BGE-small-zh-v1.5 模型、前端 9 静态资源、启动器脚本、`vcruntime140.dll`/`vcruntime140_1.dll`（Python 侧）、`msvcp140.dll`（仅 java bin 与 faiss_cpu.libs） |
| **Windows 通常自带** | `ucrtbase.dll` 及 `api-ms-win-crt-*`（UCRT，Win10+ 系统组件）、`KERNEL32/USER32/ADVAPI32/WS2_32/CRYPT32/netapi32…`、Windows PowerShell 5.1、`netstat`、`chcp`、`where` |
| **需要目标电脑额外安装（`[静态]`推断）** | **VC++ 2015-2022 x64 运行库**（提供 `MSVCP140.dll`、`VCRUNTIME140_THREADS.dll`）；如需 PDF 解析则同样依赖它 —— **待 6-E 实测确认**（开发机已有） |
| **尚未确认** | 上面那条在真实干净机上的实际表现；ARM64 机器（当前目标为 x64）；低配机器 1.05 GB 解压与 3.2 GB 级内存峰值（A-7）；Windows 7/8（不在目标范围） |

**再次强调**：本轮**没有**干净 Windows 机器，§2.2 的结论是静态证据 + 开发机对照，**不是**干净机验证结论。

---

## 3. 配置文件行为（E0-3）

配置文件：`LocalRAG-Portable\config\localrag.properties` —— **当前不存在** `[实测]`。三处默认值经代码核对完全一致 `[静态]`：

| 项 | 启动器（`ollama-lifecycle.ps1`） | Java（`OllamaConfigStore`） | Python（`ollama_config.py`） |
| --- | --- | --- | --- |
| 默认地址 | `http://127.0.0.1:11434` | `http://127.0.0.1:11434` | `http://127.0.0.1:11434` |
| 默认模型 | `qwen2.5:7b` | `qwen2.5:7b` | `qwen2.5:7b` |
| 默认代理 | `system` | `system` | `use_proxy=True`（等价 `system`） |

逐条回答任务书 7 个问题：

| # | 问题 | 结论 | 依据 |
| --- | --- | --- | --- |
| 1 | 首次启动是否要求预先存在配置文件 | **不要求**。启动器 `Read-LauncherConfigFile` 文件缺失时返回空表 → 全用默认值；Java `readFileSnapshot` 返回 `exists=false` → 全用默认值；`application.properties` 里**故意不设** `localrag.ollama.*` 默认值（避免压住用户配置）| `[静态]` + `[实测]` 6-D-4 场景的 `fileExists`、`*Source=default` 记录 `[历史]` |
| 2 | Java 能否创建 config 目录和配置文件 | **能**。`persistModel` 先 `Files.createDirectories(parent)`，再写同目录临时文件 + `ATOMIC_MOVE`（不支持则 `REPLACE_EXISTING`），仅更新 `localrag.ollama.model` 键并保留其他键，输出为**扁平 `key=value`（UTF-8 无 BOM）**，键按字典序 | `[静态]`（`OllamaConfigStore.java` L157-219） |
| 3 | 用户修改模型后是否能持久化 | **能**。`PUT /api/ollama/model` → `OllamaModelSwitchService` 持久化 + 事后核验（`readPersistedModel` 回读），失败回滚；6-D-2 单测 352 项 + 6-D-4 场景一 `PUT {}` 返回 400（未实际切换）| `[静态]` + `[历史]`；**真实切换持久化在便携包内未实测**（本轮禁止）|
| 4 | 升级程序是否保留原有配置 | **结构上保留**（`config\` 不在 `app\`、`runtime\` 内，替换程序文件不会动它；便携包当前**不含** `config\`，不会覆盖用户文件）；但**没有**版本号/备份脚本等自动化保护（见 §5 R-2） | `[实测]` 便携包无 `config\` + `[静态]` |
| 5 | 代理模式能否正确读取 | **能**。四层来源：Spring 属性 > 环境变量 > 配置文件 `proxy-mode` > 默认 `system`；同层 `MODE`/`ENABLED` 冲突报错并回退默认；6-D-4 场景一（`direct`）、场景二（`system`）实测 `/api/ollama/status`、Python `/internal/health` 均一致 | `[静态]` + `[历史]` 实测 |
| 6 | 是否仍有旧代理环境变量命名风险 | **有残留（低-中）**：Python 仍读 `LOCALRAG_OLLAMA_USE_PROXY`（带告警，兼容旧值）；**Java 不读该名**（源码中 `USE_PROXY` 零命中 `[实测]`）；启动器会在启动 Python 前主动清除它 `[静态]`。→ 若用户在**系统环境变量**里手工设了它，Python 会照它走、Java 报告 `system`，出现口径分叉；且该名字以 `_proxy` 结尾会触发 CPython `getproxies()` 陷阱 | `[实测]`+`[静态]`，见 R-5 |
| 7 | 中文和空格路径下读写路径是否可靠 | **部分可靠，存在已知风险**：Java 用 `Path.of(configuredPath)`（由启动器传**绝对路径**）+ UTF-8 读写 `[静态]`；启动器读取用 `-LiteralPath`（无通配符展开问题）`[静态]`；**但** ① `Start-Process -ArgumentList` 未加引号（空格路径风险，R-4，**高**）；② 配置文件带 **BOM** 时 Java 的 `Properties.load` 不剥 BOM，首键名会变成 `\uFEFFlocalrag.ollama.base-url` 而被忽略，而启动器会剥 BOM → 两侧结论不同（R-6，`[静态]`）；③ **中文路径从未实测**（见 §4） | `[静态]` |

---

## 4. 路径与便携性（E0-4，全部为静态审查）

**硬编码绝对路径检查 `[实测]`**：`localrag.ps1` 中 `[A-Za-z]:\` 匹配 **0 处**；所有路径均由 `$PSScriptRoot` 推导：

```
$script:Root = Split-Path -Parent (Split-Path -Parent $script:LauncherDir)   # <root>
PyExe=<root>\runtime\python\python.exe    JavaExe=<root>\runtime\java\bin\java.exe
AppPython=<root>\app\python   AppJava=<root>\app\java
DataDir=<root>\data   TmpDir=<root>\tmp   LogDir=<root>\logs
ConfigFile=<root>\config\localrag.properties   StateFile=<root>\logs\launcher-state.json
```

结论：**无硬编码开发机路径，无盘符依赖** → 换盘符（如 `D:` → `E:`）理论上安全 `[静态]`。

| 场景 | 判定 | 依据 |
| --- | --- | --- |
| 普通英文路径 | **可用（已实测）** | 6-D-4 在 `.tmp\phase-6-d-4-test` 下三个场景全通过 `[历史]` |
| 路径含空格 | **高风险（静态）**：`Start-Process -ArgumentList` 数组元素**不加引号**（PS 语义：数组以空格拼接后原样传给子进程）。`-jar <路径>` 与 `--localrag.database.path=<路径>`、`--localrag.config.path=<路径>` 一旦含空格，`java` 会收到被截断的 token（典型错误 `Unable to access jarfile C:\My`）。同样问题存在于温和停止助手的 `-File $helper`（L417、L738） | `[静态]`（localrag.ps1 L325-327 / L417-419 / L738-740），**未实测**（本轮禁止起服务） |
| 路径含中文 | **未确认**：启动器/Java/Python 全部按 UTF-8 处理文本，`-LiteralPath` 与 `[Console]::OutputEncoding=UTF8` 已设置，`start.bat` 有 `chcp 65001`；但**完整包 + 启动器从未在中文路径下运行**。间接证据：`tmp\hsperfdata_<用户名>`、`tmp\torchinductor_<用户名>` 说明非 ASCII 用户名下的临时目录已被正确创建；6-B-2 曾在 `.tmp\phase-6-b-2\路径 兼容 测试\candidate\`（中文+空格）下跑通 Python 运行时 T5–T11 `[历史]` | `[未确认]` |
| 移到其他盘符 | **可用（静态）** | 无盘符硬编码；`data`/`tmp`/`logs`/`config` 均相对根推导 `[实测]` |
| 无管理员权限 | **未确认（倾向可用）**：不写 `Program Files`、不写注册表、不改系统环境变量（`SetEnvironmentVariable(..., 'Process')` 仅进程级）、临时目录全部重定向到 `<root>\tmp`（`TEMP`/`TMP`/`HF_HOME`/`TORCH_HOME`/`LOCALRAG_INTERNAL_TMP_DIR`）；但若把包放在受保护目录（如 `C:\Program Files`）则 data/tmp/logs 不可写 | `[静态]`，`[未确认]` 需实测 |
| 位于非系统盘 | **可用（静态）** | 同上；`data\uploads` 与数据库由启动器传绝对路径给 Java（`--localrag.database.path` / `--localrag.documents.storage-path`），Java 以 `-WorkingDirectory <root>` 启动 `[静态]` |
| 工作目录依赖 | **已消除（仅限经启动器启动）**：Java 用绝对路径参数；Python 以 `-WorkingDirectory <root>\app\python` + `PYTHONPATH=<root>\app\python` 启动；`embedding.py` 模型路径由 `Path(__file__).parent.parent/models/bge-small-zh-v1.5` 推导（与 cwd 无关）`[静态]`。**但**若手工 `java -jar`（不走启动器），`application.properties` 的 `data/localrag.db`、`data/uploads` 会落到 cwd 下 `[静态]` | `[静态]` |
| 引号/转义 | **存在缺陷**：见上"路径含空格"；`start.bat`/`stop.bat` 侧 `%~dp0` 已加引号，无问题 | `[实测]` bat 内容 + `[静态]` ps1 |
| 文件编码 | `.ps1` 两个文件均 **UTF-8 BOM**（PS 5.1 必需，正确）；`start.bat`/`stop.bat` 为 UTF-8 **无 BOM** + `chcp 65001`；Java 写配置 UTF-8 无 BOM；启动器读配置 `-Encoding UTF8`。**风险**：用户在 PS 5.1 用 `Set-Content -Encoding UTF8` 生成的配置文件会带 BOM → Java 侧忽略首键（R-6） | `[实测]` 字节头 + `[静态]` |
| 临时/日志路径 | 全部落在 `<root>\tmp`、`<root>\logs`（Java 日志、Python 日志、`launcher-state.json`）；另观察到 Java/torch 会额外创建 `tmp\hsperfdata_<用户>`、`tmp\torchinductor_<用户>`、`tmp\tomcat.*`（本次残留）`[实测]` | `[实测]` |

---

## 5. 数据库与升级保护（E0-5）

| 项 | 实测 / 静态结论 |
| --- | --- |
| 正式数据库位置 | `D:\GraduationProject\LocalRAG\data\localrag.db`：1,060,864 B / `5F68915ECBECBF1B…` `[实测]`（**本轮未触碰**） |
| 便携数据库位置 | `LocalRAG-Portable\data\localrag.db`：40,960 B / `5BB0AD1043DDCA24…` `[实测]`。启动器以 `--localrag.database.path=<root>\data\localrag.db` 显式指定 `[静态]` |
| uploads 目录 | `LocalRAG-Portable\data\uploads\e6abf1b6cef64bf28e005dea056b2b40\s4-upload-test.txt`（273 B）`[实测]`；启动器以 `--localrag.documents.storage-path=<root>\data\uploads` 指定 `[静态]` |
| **便携库含 6-C 测试残留** | 对 `localrag.db` 原始字节检索：`s4-upload-test` 出现 **3 次** `[实测]` → 6-C 阶段上传的测试文档仍留在随包发布的数据库里（配套文件也在 `data\uploads\`）。**发布前需清理**（本轮禁止） |
| SQLite WAL/SHM 处理 | **未启用 WAL**：`DatabaseConfig` 用 `jdbc:sqlite:<path>?busy_timeout=5000` + `maximumPoolSize=1`，未设置 `journal_mode=WAL` `[实测]` 源码。→ 不存在 `.db-wal` / `.db-shm` 文件（实测两处 data 目录均无 WAL/SHM/`-journal` `[实测]`）；写入期间只会有短暂 `-journal` 回滚日志。**升级/备份规则因此简单：停止应用 → 直接复制 `localrag.db` 即可**（无需 checkpoint） |
| 数据库备份与恢复设计 | **设计已有、实现没有**：6-A §6.2③ 规定升级前把 `data\localrag.db` 复制为 `data\backup\localrag.db.<旧版本>-<时间戳>` 并用 SHA-256 校验 `[历史]`；当前便携包**无 `data\backup\`**、无备份脚本 `[实测]` |
| 新旧版本替换规则 | 6-A §6.2③ + §13 目录树：**替换清单** = `app\` + `LocalRAG.bat` + `VERSION.txt`；**保留清单（绝不覆盖）** = `data\`、`config\`、`logs\` `[历史]`。**实现现状**：`app\` 可独立替换（配置、数据、日志均不在 `app\` 内）`[实测]`；但 **`VERSION.txt` 不存在、`LocalRAG.bat` 不存在（现为 `start.bat`/`stop.bat`）、`runtime\` 未在 6-A 的替换清单中却必须一并替换、无备份脚本** `[实测]` |
| 数据库结构迁移 | **未实现**：`schema.sql` 仅 `CREATE TABLE IF NOT EXISTS`（documents / chunks / chat_messages + 2 索引），`spring.sql.init.mode=always` 每次启动执行 `[实测]`；6-A 已明确写"对已有库的结构升级无能为力，迁移机制属于 6-E 必做项" `[历史]`。→ 6-A §14.4 的「数据库结构迁移」「升级模拟」两条**当前无法执行** |
| 升级时是否误覆盖用户数据 | **结构上不会**：`data\`、`config\`、`logs\` 均不在 `app\`、`runtime\` 内；便携包出厂**不含** `config\` `[实测]`。风险只在"人工整包解压覆盖"（用户把新包整个覆盖到旧目录时，新包的 `data\localrag.db`（当前 40 KB 含测试残留）会覆盖用户库）→ 必须在发布说明中写明"只替换 `app\`、`runtime\`、入口 bat" |

---

## 6. Ollama 生命周期遗留项（E0-6）

| 项 | 结论 | 证据 |
| --- | --- | --- |
| **真实 OWNED 启动** | **NOT TESTED** | 6-D-4 明确未授权启停真实 Ollama；仅 mock 72 项 + 占位进程场景三 16 项 `[历史]` |
| **真实温和停止** | **NOT TESTED** | 同上。**且场景三 3-B 已经看到负面证据**：对占位进程（`powershell.exe`）的温和停止（CTRL_C / 关闭控制台会话）**未生效**，启动器按策略"保留进程、不强制结束"并返回 `kept` `[历史]`。→ 对真实 `ollama serve` 是否同样退出，**完全未知**；若同样不退出，就只能提示用户手动关闭 |
| **启动失败 / 异常退出恢复** | **未测试（代码存在）** | `Invoke-OllamaStartup` 有失败分支（不改变退出码）；但"启动器被强杀后残留 `OWNED` 记录如何恢复"（D-10 类）未做故障注入验证 `[静态]` |
| **USER_EXISTING 保护** | **已实测（本机）** | 6-D-4 场景一：识别 `USER_EXISTING` + 真实 PID 11388 + C-1；`stop` 日志"不归本应用管理，不停止"；停止后 PID 仍为 11388、`/api/version` 仍 0.40.21 `[历史]` |
| **UNKNOWN 保护** | **仅 mock** | `Test-OllamaStoppable` 矩阵覆盖（状态非 OWNED / C-2 / C-3 / UNKNOWN → 拒绝）`[历史]`；无真实 `UNKNOWN` 实例实测 |
| **C-2 本机非回环** | **仅 mock** | 判定逻辑经单测；无局域网 IP 真实联调 `[历史]` |
| **C-3 远端** | **仅 mock** | 同上；6-A 的 A-7（C-2 + 非 OWNED 可问答、退出不关闭）未验证 |
| **C-4 未知** | **仅 mock** | 主机名/异常输入分类；无实测 |
| 并发启动（A-9） | **未测试** | 用户与启动器同时起 Ollama → 应判 `USER_EXISTING`/`UNKNOWN`、绝不关闭 |
| 不下载模型 / 不改 Ollama 配置 / 不管理远程 | **代码审查通过** | 启动器只有 `serve` 启动与温和停止；无 `pull`/`rm`；不改 `%LOCALAPPDATA%\Ollama` 配置 `[静态]` |

---

## 7. 与开发源码的一致性（Q2）

| 对比 | 结果 |
| --- | --- |
| 便携 `app\python\backend`（19 源文件）vs 仓库 `backend\`（19 源文件） | **逐文件 SHA 全等，0 差异** `[实测]` |
| 便携 jar vs `java-backend\target\localrag-backend-0.1.0.jar` | **SHA 相同**（36,989,757 B / `C6821B1B371ECE9C…`）`[实测]` |
| jar 内静态资源（9）vs `frontend\dist`（9） | **逐文件 SHA 全等，9/9** `[实测]` |
| 便携启动器 vs `.tmp` 中 6-D-4 使用的副本 | 便携 `localrag.ps1` = `AC33D74BE11830A0…`、`ollama-lifecycle.ps1` = `5920D64B91CE7FC9…`（与 6-D-4 报告记录一致）`[实测]` |
| 未核对项 | 便携 `runtime\python` 与仓库 `.venv` 的依赖版本对应关系（便携是独立部署，不以 `.venv` 为源）；`frontend\dist` 与当前 `frontend\src` 是否"最新"只能由 6-D-3/6-D-4 的构建记录保证 `[历史]` |

---

## 8. 本轮核查中否定的/未采纳的推断

- 未把"Maven / Node 未安装也能构建"当作运行依赖问题（运行不依赖它们）。
- 未把 `ucrtbase.dll` 当作缺失（Win10+ 系统自带；`runtime\java\bin` 另附一份）。
- 未把 `faiss_cpu.libs\msvcp140.dll`、`runtime\java\bin\msvcp140.dll` 当作"已解决 torch 的依赖"——DLL 搜索路径不同（`faiss` 通过 `faiss_cpu.libs` 相对加载；`torch` 只会在 `torch\lib`、python.exe 目录、PATH、System32 中查找）。
- 未把 6-D-4 的 mock / 占位进程测试当作真实 Ollama 生命周期验证。
- 未把本机（有 VC++ 运行库、有 Ollama、有 JDK/Python/Node）的结果当作干净 Windows 结果。

---

## 9. 待用户决策的问题（阻塞 6-E 范围）

| # | 决策点 | 说明 |
| --- | --- | --- |
| Q1 | **VC++ 运行库如何处置** | 方案 A：在发布说明中写明"需安装 VC++ 2015-2022 x64 运行库"（不动包）；方案 B：后续阶段把 `msvcp140.dll` + `vcruntime140_threads.dll` 放进 `runtime\python\`（需评估许可证与是否需再带 `msvcp140_1.dll`）；方案 C：先做 6-E 干净机实测再定 |
| Q2 | **6-E 是否包含"升级/迁移机制实现"** | 6-A §14.4 要求"数据库结构迁移"与"升级模拟"，但 `VERSION.txt` / 备份脚本 / 迁移脚本都不存在。选项：① 6-E 只做验收（迁移项标 NOT TESTED）；② 先补一个 6-E-1 实现升级保护再做验收 |
| Q3 | **是否授权真实 Ollama 启停验证** | `OWNED` 启动与温和停止目前 NOT TESTED；要在 6-E 关闭该项，需单独授权（并承担启动真实 Ollama 的风险） |
| Q4 | **是否授权在含空格/中文路径下实测启动器** | 目前含空格路径存在静态风险（R-4），只有实测才能定论 |
| Q5 | **发布前清理范围** | `tmp\` 10.2 MB 残留、`logs\` 19 文件、`app\python\backend\__pycache__`、`data\` 内的 6-C 测试文档与 DB 行 —— 建议发布前清理并在清理后重算哈希 |

---

## 10. 关联报告

- 便携包清单与 SHA-256：`docs\PHASE-6\PHASE-6-E-0-PORTABLE-INVENTORY-AND-SHA256.md`
- 最终验收方案（PHASE 6-E 验收矩阵）：`docs\PHASE-6\PHASE-6-E-0-ACCEPTANCE-PLAN.md`
- 已知限制与风险清单：`docs\PHASE-6\PHASE-6-E-0-KNOWN-LIMITATIONS-AND-RISKS.md`
