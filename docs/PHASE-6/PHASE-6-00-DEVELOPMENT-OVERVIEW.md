# PHASE 6 总体开发记录（从部署架构设计到 GitHub 公开发布）

- 项目：**LocalRAG 本地知识库智能问答系统**（`D:\GraduationProject\LocalRAG`）
- 文档性质：**PHASE 6 阶段汇总文档**（文档工程产物）
- 整理日期：**2026-12-17**（本次为汇总结集，按各阶段报告记录的真实开发时间顺序叙述）
- 写法约定：
  - 本文件**不新增任何测试、不重跑任何验证、不改判任何历史结论**；
  - 每一项结论都标注来源报告，读者可回到原报告查证据；
  - 对已修正的阶段性结论，按"先写当时结论 → 再写后续修正"的顺序呈现，**不删除历史过程**；
  - 状态标记沿用项目既有口径：`PASS / PARTIAL / FAIL / NOT TESTED`（以及"范围内 PASS"这一限定写法）。

---

## 0. 本文件的定位

PHASE 6 的开发跨度是 **2026-12-13 14:33 → 2026-12-17**，目标只有一个：**把已经在开发机上跑通的 LocalRAG，做成"换一台干净 Windows 机器也能用"的可交付形态，并把源代码与文档公开**。

这条主线包含四个动作，对应 6-A 之后的四个大阶段：

| 动作 | 阶段 | 结果 |
| --- | --- | --- |
| 设计部署形态 + 只读核查现有资产 | 6-A | 设计定稿（D-1…D-10） |
| 造出可搬移的运行环境 | 6-B-1 → 6-B-3 | 便携 Python + jlink JRE + 前端进 jar |
| 造出"双击就能用"的入口 | 6-C → 6-D-4 | 启动器 + Ollama 配置/状态/生命周期 |
| 把风险查清、把功能回归、把交付做实 | 6-E-0 → 最终验收 + GitHub | 范围内 PASS；干净机验收 NOT TESTED |

---

## 1. 阶段总览（按时间顺序）

| 阶段 | 时间（+08:00） | 主要报告 | 结论（原报告口径） |
| --- | --- | --- | --- |
| **6-A** 部署架构设计与只读前置核查 | 2026-12-13 14:33 初版 → 14:40 v2 → 14:55 v2.2 → v2.3 | `PHASE-6-A-DEPLOYMENT-ARCHITECTURE-AND-PRECHECK.md` | 设计定稿；D-1…D-10 决策归档，功能性约束移交后续阶段 |
| **6-B-1** Python 运行时兼容性验证（代理运行时） | 2026-12-13 15:19–15:52 | `PHASE-6-B-1-PYTHON-RUNTIME-COMPATIBILITY-REPORT.md` | **PARTIAL**（代理运行时 V1–V8 PASS；官方 embeddable 方案 BLOCKED——未取得官方包） |
| **6-B-2** CPython NuGet 运行时验证 | 2026-12-13 16:19–16:36 | `PHASE-6-B-2-CPYTHON-NUGET-RUNTIME-VALIDATION-REPORT.md` | **PARTIAL**（T1–T9、T11 PASS；**T10 `msvcp140.dll` 来自开发机 SYSTEM32**） |
| **6-B-3** 最小便携部署 | 2026-12-13 16:44–17:10 | `PHASE-6-B-3-MINIMAL-DEPLOYMENT-PREPARATION.md`、`-IMPLEMENTATION-REPORT.md`、`-STEP-RECORDS.md`、`-TEST-REPORT.md`（本次补齐） | **PASS（范围内）**（启动/托管/上传/落盘/重启恢复；启动器与干净机不在范围内） |
| **6-C** 启动器实施 | 2026-12-13 18:02–18:07 动态测试 | `PHASE-6-C-PREPARATION-AND-SCRIPT-AUDIT.md`、`-IMPLEMENTATION-REPORT.md`、`-DYNAMIC-TEST-REPORT.md`、`-FILE-INVENTORY-AND-SHA256.md`、`-ACCEPTANCE-MAPPING.md`、`-KNOWN-LIMITATIONS-AND-NEXT-PHASES.md`、`-STEP-RECORDS.md` | **PASS（范围内）**：61 项动态检查全通过（47 生命周期 + 14 界面/批处理） |
| **6-D 准备** Ollama 工作流设计 | 2026-12-13 | `PHASE-6-D-IMPLEMENTATION-PREPARATION.md`、`PHASE-6-DEPLOYMENT-ROUTE-REVISION-PROPOSAL.md` | 准备就绪，等待授权（含 6 项待决策事项） |
| **6-D-1** Python 侧 Ollama 配置与只读状态 | 2026-12-13 | `PHASE-6-D-1-IMPLEMENTATION-REPORT.md`、`-TEST-REPORT.md`、`-STEP-RECORDS.md` | **PASS（范围内）**；Python 单测 **517** 项（新增 114，基线 403 无回归） |
| **6-D-2** Java 侧配置与 Ollama 状态接口 | 2026-12-14 | `PHASE-6-D-2-IMPLEMENTATION-REPORT.md`、`-TEST-REPORT.md`、`-STEP-RECORDS.md` | **PASS（范围内）**；Java 单测 **352** 项（基线 305 + 新增 47，0 失败/1 跳过） |
| **6-D-3** 前端 `/settings` 与两张状态卡 | 2026-12-14 | `PHASE-6-D-3-IMPLEMENTATION-REPORT.md`、`-TEST-REPORT.md`、`-STEP-RECORDS.md` | **PASS（范围内）**；前端测试 **52** 项 |
| **6-D-4** 启动器集成 + 便携包构建集成 | 2026-12-15 | `PHASE-6-D-4-IMPLEMENTATION-REPORT.md`、`-TEST-REPORT.md`、`-STEP-RECORDS.md`、`-FILE-INVENTORY-AND-SHA256.md` | **PASS（范围内）**；真实 Ollama 启停 **NOT TESTED（未授权）** |
| **6-E-0** 发布前只读审计 | 2026-12-15 | `PHASE-6-E-0-ACCEPTANCE-PLAN.md`、`-PRE-RELEASE-READONLY-AUDIT.md`、`-KNOWN-LIMITATIONS-AND-RISKS.md`、`-PORTABLE-INVENTORY-AND-SHA256.md` | 只读核查完成；登记风险 **R-1…R-18**（其中 R-1 / R-4 为「高」） |
| **6-E-1** 部署问题修复 | 2026-12-15 | `PHASE-6-E-1-COORDINATOR-PAUSE-SNAPSHOT.md`、`-IMPLEMENTATION-REPORT.md`、`-TEST-REPORT.md`、`-FILE-INVENTORY-AND-SHA256.md`（本次补齐） | **PASS（范围内）**：R-4 空格路径引用、R-6 配置 BOM 已修；R-1 仅诊断 |
| **6-E-2** 便携包整理 + 最小数据保护 | 2026-12-15 22:21–22:40 | `PHASE-6-E-2-IMPLEMENTATION-REPORT.md`、`-TEST-REPORT.md`、`-PORTABLE-INVENTORY-AND-SHA256.md`、`-FINAL-READONLY-CHECK.md` | **PASS（范围内）**（91 项断言）；首次复核 A=PASS / **B=PARTIAL**（缺陷 D-1、D-2） |
| **6-E-2 D-1/D-2 修复** | 2026-12-17 | `PHASE-6-E-2-FIX-IMPLEMENTATION-REPORT.md`、`-FIX-TEST-REPORT.md` | **PASS（41/0）**；复核 A=PASS、B=PASS → 通过闸门 |
| **6-E-3** 核心功能回归 | 2026-12-17 | `PHASE-6-E-3-IMPLEMENTATION-REPORT.md`、`-TEST-REPORT.md` | **PASS（范围内）**：有效断言 **112 PASS / 0 FAIL**；6 项 NOT TESTED |
| **6-E-4** 干净 Windows 验收 | 未进入（2026-12-17 曾尝试，无干净环境） | 无独立报告；记录见 `PHASE-6-FINAL-ACCEPTANCE-REPORT.md` §1.3 | **NOT TESTED**（无干净机器，未用开发机冒充） |
| **6-E-5** 交付文档初稿 | 2026-12-15 | `PHASE-6-E-5-WORKSTREAM-STATUS.md`、`PHASE-6-E-5-DRAFT\`（6 份初稿）、`PHASE-6-E-5-STAGE-CLOSEOUT.md`（本次补齐） | 初稿 BLOCKED 未定稿；最终交付文档改由 `README.md` + 两份最终报告承担 |
| **最终验收 + GitHub 发布** | 2026-12-17 | `PHASE-6-FINAL-ACCEPTANCE-REPORT.md`、`GITHUB-PUBLICATION-REPORT.md` | 最小部署验收 **PARTIAL**（干净机 NOT TESTED）；GitHub 公开仓库 **已发布并验证** |

---

## 2. 真实时间线（按开发顺序展开）

### 2.1 部署架构设计（6-A，2026-12-13 下午）

**起点**：PHASE 1–5 把功能做完了，但形态是"开发机能跑"——`.venv` 里是 Anaconda 的 Python、`frontend` 靠 `npm run dev`、`java -jar` 手动起、Ollama 去 `11434` 硬编码找。要交付就必须回答三件事：**装什么、放哪里、怎么启停**。

6-A 做的是**只读核查 + 设计定稿**，没有改一行代码。产出 16 章 888 行，最重要的两处：

1. **决策 D-1…D-10**（用户已确定，不是建议）：
   - D-1 数据默认放便携应用目录的 `data\`，允许配置外部数据目录，**升级不得覆盖数据**；
   - D-2 **接受约 1.2 GB 体积**，优先保证 PyTorch / FAISS / BGE 完整可靠，不做高风险裁剪；
   - D-3 默认优先 8080、**自动协商备用端口**，启动器必须拿到 Java 实际监听端口再开浏览器，**不得杀死占用端口的其他程序**；
   - D-4 启动器用 **BAT + PowerShell 轻量窗口**，不引入 Electron / Tauri；
   - D-5 Ollama **可选**：允许自定义地址与模型、只从已安装模型里选、**不自动下载**、不改 Ollama 自身配置、**不关闭用户原本启动的 Ollama**，且"能连接"≠"拥有进程"；
   - D-6 **干净 Windows 10/11 x64 是最终硬验收标准**，目标机不依赖 JDK/Python/Anaconda/Node；
   - D-7 Q&A READY 用 `GET /api/tags` + `POST /api/show` 判定，**启动阶段禁止 `POST /api/generate` 试探生成**；
   - D-8 首页身份**五项全满足**才开浏览器（200 + `text/html` + `application-name=LocalRAG` + `id="app"` + 本站 `/assets/` JS）；
   - D-9 Ollama 地址**五分类**（本机回环 / 本机非回环 / 主机名解析 / 远程 / UNKNOWN），只有 `OWNED` 且独立证据确认才允许自动关闭；
   - D-10 残留 `READY` 但健康检查不通时**逐个核验**，身份未知不许关，无法安全恢复就报错停止。
2. **架构选型**：采用"**Java 单一入口 + 内置前端 + 裁剪 JRE + 独立 Python 运行时 + 随包 BGE + 外部 Ollama**"（方案 A）。理由：前端进 jar 后只需管一个 HTTP 入口；Python 只做内部 AI 服务；Ollama 保持外部可选，才不会因为用户没装 Ollama 而让整个软件不可用。

**当时尚未实现**的是全部功能——6-A 明确写着"凡出现'将…''需要…'的表述，均指尚未实施的计划"。

### 2.2 便携 Python 与 Java 运行环境准备（6-B-1 → 6-B-3，2026-12-13 15:19–17:10）

**6-B-1（15:19–15:52）**：先验证"把 Python 依赖栈搬进一个隔离目录能不能跑"。做法是把依赖解包进代理运行时目录（888.3 MB / 23,921 文件），逐项验证导入与业务路径。
- V1–V8 全部通过（依赖 26 个顶层模块可导入、业务路径可跑、服务能在隔离运行时内启动）；
- 但**官方 python.org embeddable 方案判为 BLOCKED**：离线环境拿不到官方 zip，无法验证"官方包是否自带 `_ctypes` / `_bz2` / `_lzma` / `_sqlite3` 所需 DLL"；
- 因此 6-B-1 判定 **PARTIAL**，并且**没有**拿它当正式运行时。

**6-B-2（16:19–16:36）**：换一条路——从 **api.nuget.org 官方端点**下载 `python.3.13.17.nupkg`（PSF 作者、CPython 仓库、14,826,465 B），解包成候选运行时（885.5 MB / 23,919 文件），跑 T1–T11 共 11 项验证。
- T1–T9、T11 PASS：身份可确认、依赖可导入、服务可在 18002 启动、业务路径可跑；
- **T10 是唯一的 PARTIAL 根因**：`torch` 需要的 `msvcp140.dll` **来自开发机 `C:\WINDOWS\SYSTEM32`**，便携包内只提供 `vcruntime140.dll` / `vcruntime140_1.dll`；
- 6-B-2 当即给出的两条结论被后续一直沿用：**绝不可设置 `PYTHONHOME`**（T2 实测会被 Anaconda 路径污染）；`PYTHONPATH` 只在需要导入业务包时设置。

**6-B-3（16:44–17:10）**：把候选运行时变成"最小便携部署"`LocalRAG-Portable\`（1,071.0 MB）：
- Python 运行时 885.5 MB 从 6-B-2 候选复制；**Java 运行时不再用整包 JDK，改用 jlink 从本机 JDK 21.0.8 裁剪**（48.3 MB / 176 文件，17 个模块，其中 13 个来自 `jdeps --print-module-deps`，另补 `java.logging` / `java.naming` / `java.sql` / `jdk.crypto.ec`）；
- 只改两个现有文件：`frontend\index.html` +1 行（补 D-8 要求的 `application-name`）、`java-backend\pom.xml` +23 行（`maven-resources-plugin` 把 `../frontend/dist` 复制进 jar 的 `static\`）；
- **Python 业务代码一行未动**（便携 `backend\` 17 文件为原样复制）；BGE 模型 91.9 MB 随包放在 `app\python\models\`（与 `backend` 同级，满足 `__file__` 推导）；
- 实测链：D-8 五项 5/5 PASS → 上传返回 READY → 数据落盘 → 停服重启后文档与索引恢复 → 中文+空格路径经 junction 有限检查 OK；
- 结论 **PASS（范围内）**，并要求启动器（6-C）与干净机验收（6-E）另开阶段，**不得写进本轮 PASS**。

### 2.3 启动器设计与实现（6-C，2026-12-13 18:02–18:07）

**要解决的问题**：一个能让非开发者"双击就用"的入口，且不能"为了启动而杀掉别人的进程"。

**实现**（在 B-3 产物之上新增 3 个文件，不重建运行时/jar/模型/数据）：
- `LocalRAG-Portable\app\launcher\localrag.ps1`（36,290 B / 763 行 / `D87AEFBE…`）——启动器主体；
- `start.bat`（546 B / `FFE3864A…`）、`stop.bat`（404 B / `BBE1A07A…`）——双击入口。

**关键机制**（按实现顺序）：
1. **配置读取**：读便携根 `config\localrag.properties`（不存在也可以首次运行）；
2. **端口协商**：候选 8080 / 8081 / 8088 / 18080 / 28080（Java）与 8001 / 8002 / 18001 / 18002 / 18011（Python）；**遇到被占用的端口只跳过并 WARN，绝不终止占用进程**；
3. **服务派生与就绪判定**：Python 就绪看 `embedding.loaded`，Java 就绪看 `/api/index/status`；
4. **首页身份五项校验**（D-8）：全过才允许打开浏览器，避免"误连到别人的 8080"；
5. **单实例**：靠**状态文件 + 健康校验**复用已在运行的实例（无 OS 互斥体，属已知限制 R-8）；
6. **按身份核验停止**：`stop` 只停"身份核验通过"的进程（记录名 + 端口 + PID + 命令行综合判断）；身份不符一律拒绝。

**验证**：61 项动态检查（47 生命周期 + 14 界面/批处理真实路径）**全部 PASS / 0 FAIL**，落盘日志 `.tmp\phase-6-c-test\logs\`；其中包含"8080 被第三方占用时选下一个端口且不杀占用进程""停止后端口释放""重复启动复用实例"等硬证据。

**边界与遗留**（6-C 自己写进 `PHASE-6-C-KNOWN-LIMITATIONS-AND-NEXT-PHASES.md`）：无 Ollama 管理（属 6-D）、无端口冲突的极端竞态覆盖、**中文路径未实测**、`Ollama` 相关停止链未涉及。

### 2.4 Ollama 配置、状态与生命周期管理（6-D-1 → 6-D-4，2026-12-13 → 2026-12-15）

**目标**（6-D 准备文档，2026-12-13）：按 D-5 把"Ollama 是可选外部依赖"落到代码里，同时保证**不碰用户的 Ollama**。

四个阶段各司其职，都判 **PASS（范围内）**：

| 阶段 | 做了什么 | 验证 |
| --- | --- | --- |
| **6-D-1** | Python 侧配置读取（`ollama_config.py`）+ 只读状态路由（`/internal/health` 暴露 ollama 段） | Python 单测 **517**（新增 114，基线 403 无回归） |
| **6-D-2** | Java 侧 `OllamaConfigStore` / `OllamaStatusService` / `OllamaController` + 就绪判定拆分（`BusinessReadinessConfig` 排除 `/api/ollama/**`） | Java 单测 **352**（0 失败 / 1 跳过为既有 `RealPythonIntegrationTest`） |
| **6-D-3** | 前端 `SettingsView` + `OllamaStatusCard` + `OllamaQaReadinessCard`（只读展示，错误码 6 类） | 前端测试 **52**（`node tests/run-all.mjs`，零新增依赖） |
| **6-D-4** | 启动器集成：读便携根配置、向 Python 注入 `LOCALRAG_OLLAMA_*` 环境变量、新增 `ollama-lifecycle.ps1`（地址分类 / 计划解析 / 归属与可停判定）、jar 与前端进包 | 场景/单测断言 **101** + mock 断言 **72** + 既有单测 921（352+517+52）；**真实 Ollama 启停 NOT TESTED** |

**三个关键设计选择**：
1. **不把 Ollama 纳入应用就绪判定**：Python 就绪只看 `embedding.loaded`，所以 Ollama 不可用时应用照样 READY、文档管理照样能用（6-D-4 场景二实测：地址设为 `http://127.0.0.1:1` + 用户选择不启动 → READY、上传/列表/删除全部成功）；
2. **绝不注入以 `_proxy` 结尾的环境变量**：CPython 的 `urllib.request.getproxies()` 会把它当成代理配置（6-D-1 的踩坑），启动器只注入 `LOCALRAG_OLLAMA_BASE_URL / MODEL / PROXY_MODE / PROXY_ENABLED`，并清理历史键 `LOCALRAG_OLLAMA_USE_PROXY`；
3. **进程归属三态 + 地址五分类**：`OWNED` 才允许温和停止，`USER_EXISTING` / 远程 / `UNKNOWN` 一律不碰（用无害占位进程验证 4 条判定分支，可见负面证据：对占位进程的温和停止**未生效**，逻辑按策略返回 `kept`，不影响 Java/Python 停止结果）。

**6-D-4 的范围外补齐**：发现便携 Python 后端仍停留在 6-C 版本，同步 6 个文件（逐文件 SHA 与仓库 `backend\` 比对 0 差异）——这是"便携包内的 Python 代码必须和仓库一致"的必要补齐，已在报告中登记。

### 2.5 发布前检查（6-E-0，2026-12-15）

6-E-0 是**只读审计**：不修任何东西，只把"发布前到底有什么问题"列清楚。四份产物：验收计划、只读审计、风险清单、包清单与 SHA-256。

- 审计确认：便携包**不依赖目标电脑预装 Python / Anaconda / JDK / Node.js / Maven**，无盘符硬编码（换盘符理论上安全）；
- 结论性问题 3 处"包卫生"：`app\python\backend\__pycache__` 19 个 `.pyc`、`tmp\` 10.2 MB 与 `logs\` 19 个 6-C 残留、`data\` 内 6-C 测试文档；
- 风险 **R-1…R-18**，其中两个"高"：
  - **R-1** VC++ 运行库缺口（PE 导入表实测：`torch_cpu.dll` 导入 `MSVCP140.dll` 与 `VCRUNTIME140_THREADS.dll`；`c10.dll` / `mupdfcpp64.dll` 导入 `MSVCP140.dll`；全树 `vcruntime140_threads.dll` 不存在）→ 干净 Windows 上 `import torch` 很可能失败；
  - **R-4** 启动器 `Start-Process -ArgumentList` 未给路径加引号 → 便携路径**含空格**时 Java 极可能启动失败；
- 以及 R-2（无版本文件/备份/迁移）、R-3（发布残留）、R-6（配置 BOM）、R-7（Python 读环境变量不读文件）、R-11（6-C 61 项在 6-D 之后未全量重跑）、R-12（真实 `OWNED` 启停未验证）。
- 6-E-0 也如实记录了**历史结论不改判表**：PHASE 5 = PARTIAL、6-B-1 = PARTIAL、6-B-2 = PARTIAL、6-B-3 / 6-C / 6-D-1…6-D-4 = 范围内 PASS。

### 2.6 VC++ Runtime 与启动器参数问题（6-E-1，2026-12-15）

**6-E-1 的授权**是"只修两个高优先级缺陷 + 只诊断 VC 运行库，不装系统运行库"。

**R-4（空格路径）——先复现，再修**：
- 复现硬证据：隔离根 `test root 含空格\` 下 Java stderr 原文
  `Error: Unable to access jarfile D:\GraduationProject\LocalRAG\.tmp\phase-6-e-1-workspace\test`
  （路径在空格处被截断），启动器状态 `FAILED` / `lastError=Java 未就绪`；
- 根因：PowerShell 把 `-ArgumentList` 数组以**单个空格拼接**后原样交给子进程，**不替任何元素加引号**；
- 修复：新增 `Quote-ProcArg`（值含空白或引号时按 Windows 规则加引号并转义），对三处调用点统一引用：`Start-JavaService` 的 `-jar` 与 `--localrag.database.path` / `--localrag.documents.storage-path` / `--localrag.config.path`，`Stop-RecordSafely` 的助手 `-File`，`Invoke-OllamaShutdown` 的助手 `-File`；
- 验证：含空格路径一轮 **28 PASS / 0 FAIL**（含 Java 就绪、首页五项、停止干净）；无空格路径回归同样通过。

**R-6（配置 BOM）**：`OllamaConfigStore` 读取时剥掉 UTF-8 BOM，新增 JUnit `OllamaConfigStoreBomTest` 5 项，`mvn -o -B test` → **357 项 / 0 失败 / 1 跳过**（基线 352 + 5）；端到端要等 6-E-2 重打包后复验。

**R-1（VC 运行库）**：只做诊断——新增发现 `msvcp140_atomic_wait.dll`，确认共 3 个 VC 组件需要处理，给出三方案对比；**干净机行为 NOT TESTED**，**未安装任何系统运行库、未复制 System32 文件**。

**其他回归**：Ollama mock 单测 72 PASS / 0 FAIL；进程归属与停止保护 16 PASS / 0 FAIL。

**过程的坑（已写进报告供后续参考）**：`edit` / `write` 工具会毁掉"UTF-8 BOM + 中文"的 `.ps1`（BOM 丢失、中文乱码、168 个语法错误）；`Set-Content` 忘写 BOM 同样会毁脚本 —— 此后一律用"读全文 → 字符串替换 → `UTF8Encoding($true)` 写回 + `Parser::ParseFile` 校验"。

> 时间线上还有一段**协调者暂停记录**（`PHASE-6-E-1-COORDINATOR-PAUSE-SNAPSHOT.md`，2026-12-15 21:10）：当时 6-E 由三个并行子代理（A = 修复、B = 回归准备、C = 交付文档初稿）推进，因 DSH 响应速度问题被用户要求暂停并改为**单代理顺序执行**。该快照记录了三个工作流的落盘产物与恢复顺序；此后 B / C 未再恢复，6-E-1 由工作流 A 以单代理完成。

### 2.7 便携包整理与数据保护（6-E-2，2026-12-15 22:21–22:40）

**6-E-2 做了两件事**：

1. **整理与安装**（E-2-1…E-2-6）：把 6-E-1 的修复装进正式便携包 —— 启动器 `AC33D74B…` → **`A4DAFBBA…`（59,416 B / 1,177 行）**、jar `C6821B1B…` → **`6CA78B50…`（36,989,638 B）**（带 `clean` 重新构建，避免旧哈希静态资源残留）、清理 6-C 残留（`__pycache__`、`tmp\`、`logs\`、`data\` 测试文档），包文件数落到 **24,131**。
2. **最小数据保护**（对应 6-A §6.2③ 与 §14.4 的"备份 + 迁移"要求）：新增两个文件与一个纯函数模块 ——
   - **`app\launcher\data-guard.ps1`**（8,637 B / 153 行 / `58227BE6…`）：`Get-SqliteUserVersion`（读 SQLite 文件头偏移 60 的 4 字节大端 `user_version`）、`Test-DatabaseCompatible`（`fresh` / `ok` / `too-new` / `invalid`）、`Invoke-DataBackup`（把 `data\` 下文件（排除 `data\backup\`）复制到 `data\backup\<yyyyMMdd-HHmmss>[-标签]\`，**逐文件回读 SHA-256 与源比对**，写出 `manifest.txt`，**从不删除旧备份**）、`Get-DataBackupList`；
   - **`VERSION.txt`**（版本标识 + 升级步骤说明）与 **`backup-data.bat`**（双击备份）；
   - 启动器在启动前调用兼容性检查：**`user_version` 高于本程序支持值**或**数据库文件损坏**时，**停止启动并给出明确中文提示，绝不覆盖、修复或迁移**。

**为什么是"最小"**：项目定位是个人毕业设计与自用工具，不做完整迁移框架；"能识别不兼容并安全停下 + 能一键备份 + 备份可校验"就足以避免最坏情况（数据被新版程序写坏）。

**验证**：静态/单测/集成合计 **91 项断言全部通过**（范围内 PASS）；干净 Windows（VC 运行库）行为与配置写回端到端仍为 **NOT TESTED**。

**第一次只读复核（`PHASE-6-E-2-FINAL-READONLY-CHECK.md`）**：A 组（备份实现）= **PASS**，B 组（说明与文案）= **PARTIAL**，登记两个缺陷：
- **D-1**：`backup-data.bat` 用 `start ""` **异步**拉起 PowerShell，备份还没跑完 bat 就返回"成功"，用户可能已经动手替换程序文件；
- **D-2**：包内三处文案都没有明确写出"**备份成功 ≠ 数据库迁移成功**"。
按"两项均 PASS 才继续 E-3"的闸门，当时 **E-3 未开始**。

### 2.8 备份失败退出码修复（6-E-2 D-1/D-2 修复，2026-12-17）

- `backup-data.bat`：`3EE5D43F…`（421 B）→ **`9632DE6E…`（1,226 B / 26 行）**——去掉 `start ""` 异步启动，改为同步 `powershell.exe -File "%PS1%" backup -Headless`，并新增 `if errorlevel 1` 分支：`[FAIL] 数据备份失败：请勿继续替换程序文件` + `pause` + `exit /b 1`；成功分支补上"**备份成功只代表数据已复制，不代表数据库结构已经迁移**"。
- `VERSION.txt`：`78371112…`（423 B）→ `0F847493…`（1,747 B）——补"升级步骤 ①–⑤""重要区别：备份成功不等于数据库迁移成功""旧备份管理"。
- **未改启动器**：核查确认启动器 `backup` 成功提示没有误导，故按授权不动 `localrag.ps1`。
- 验证 **PASS=41 / FAIL=0**；复核 A=PASS、B=PASS → **闸门满足，继续 E-3**。

### 2.9 核心功能回归（6-E-3，2026-12-17）

**被测对象**：正式便携包（启动器 `A4DAFBBA…`、jar `6CA78B50…`、`data-guard.ps1` `58227BE6…`、24,131 文件）。
**方法**：在 `.tmp\phase-6-e-3-run\` 下建 5 个隔离根（目录名**含中文与空格**），`runtime\` / `app\python\` / `app\java\` 用目录联接指向便携包；Ollama 指向不可达 `http://127.0.0.1:1`（在线检查的根除外）。
**结果**：有效断言 **112 PASS / 0 FAIL**；**0 个产品缺陷 FAIL**。

四组脚本与覆盖：

| 脚本 | 覆盖 | 结果 |
| --- | --- | --- |
| `e3-a.ps1` | 首次启动、重复启动复用、BOM 配置读取、`/settings` 入口、上传 TXT/DOCX/PDF、列表/详情/索引、删除、问答降级、空检索拒答、停止、重启恢复、配置保留 | **54 PASS / 2 FAIL**（2 项为测试脚本缺陷，在 `e3-b` 重测通过） |
| `e3-b.ps1` | 端口冲突（8080+8081 被占 → 8088）、`/settings` 实际状态码、空检索拒答（UTF-8 解码）、`PUT /api/ollama/model` 语义 | **18 PASS / 0 FAIL** |
| `e3-c.ps1` | 真实 Ollama 只读状态、`USER_EXISTING` 保护、`user_version=99` 停止、损坏库停止 | **24 PASS / 0 FAIL** |
| `e3-ownership.ps1` | 进程归属与停止保护 4 分支（占位进程） | **16 PASS / 0 FAIL** |

**首轮 3 类 FAIL 的归因（全部是测试脚本问题，不是产品缺陷）**：
1. 上传断言写死 200，而接口实际返回 **201 Created**；
2. PowerShell `Invoke-WebRequest` 在 `Content-Type` 无 charset 时按 ISO-8859-1 解码，中文拒答文本变乱码；
3. 断言 `GET /settings` 为 200，但前端用 `createWebHashHistory`，`/settings`（无 `#`）**本就 404**，正确入口是 `/#/settings`。

**关键实测数据**：上传 3 格式均 201（chunk 1/1/2）；空文件与 `.md` 均 400 且**无残留记录**；删除 200 `fileDeleted:true`；空索引拒答原文 `未检索到相关资料，无法根据当前知识库回答该问题。`（`refused=true, hits=0, sources=[]`，未调用 LLM）；Ollama 不可用时 `/api/chat` → **502** `INTERNAL_AI_HTTP_ERROR`（不伪装成功、不伪装拒答）；在线根只读状态 `REACHABLE 0.40.21`、3 个模型、`qa.ready=true`；`USER_EXISTING` 保护下停止后 **Ollama PID 18740 未变**；`user_version=99` 与损坏库均 **0.9 s 内 exit 1** 且文件 SHA 未变；端口冲突 8080 → 8081 → 8088 且**未杀占用进程**。

**发现但按授权不修的低风险缺口**：删除文档后 `data\uploads\<documentId>\` **空目录残留**（F-1）。

**NOT TESTED（6 项，不得省略）**：真实模型生成、真实模型切换端到端、真实 `OWNED` 启停、`CONSISTENCY_BROKEN` 端到端、干净 Windows 整包验收、非空 `data\` 的升级模拟。

### 2.10 最小部署验收（2026-12-17，收尾阶段）

收尾阶段的授权是"不再追求边界覆盖、不再扩大工程复杂度"。做的三件事：

1. **VC++ 运行库影响的实测确认**（这次不是静态推断，是进程内模块实查）：用便携 `python.exe -B` 探测 `import` 后真正加载的 VC 运行库 —— `import torch` 后从 **`C:\WINDOWS\SYSTEM32`** 加载了 `msvcp140.dll`、`msvcp140_atomic_wait.dll`、`vcruntime140_threads.dll`，而便携包只提供 `vcruntime140.dll` / `vcruntime140_1.dll`；本机注册表 `HKLM:\SOFTWARE\Microsoft\VisualStudio\14.0\VC\Runtimes\x64` = `v14.51.36247.00`（所以开发机能跑）。**处置**：只写文档 —— `VERSION.txt` 追加「运行前置（重要）」段落（含官方链接 `https://aka.ms/vs/17/release/vc_redist.x64.exe`），`README.md` 7.1 节同名提示；**未安装系统运行库、未复制任何 DLL、未写自动检测/修复代码**。
2. **干净 Windows 环境验收 → NOT TESTED**：本机就是开发机（已装 JDK/Python/Node/VC 运行库/Ollama），没有干净 VM 或第二台机器，**不拿开发机冒充干净环境**；报告写明"验收步骤"供日后执行。
3. **开发机最小冒烟（仅作可用性冒烟）**：在隔离副本里走完整链路 —— 启动器启动（Python 就绪、Java 就绪、首页五项通过）→ 浏览器打开三个页面（`/#/documents` 显示 2 份文档就绪、`/#/chat` 正常并显示"每次提问独立检索"提示、`/#/settings` 完整展示 Ollama 状态卡与 Q&A 就绪卡）→ 上传 2 份文档均 201 → Ollama 不可达时设置页显示"无法连接 Ollama 服务，智能问答不可用；文档管理仍可正常使用" → `stop` 退出码 0、端口释放、状态 `STOPPED`、无残留进程 → 数据保留。

**结论**：最小部署验收 = **PARTIAL**（开发机冒烟通过；干净机 NOT TESTED）。

### 2.11 GitHub 公开发布（2026-12-17）

**目标**：把源码、依赖配置、设计/开发报告、README 与真实展示图公开，同时**绝不泄露**个人数据、密钥、模型与运行时。

- 仓库：**`https://github.com/Aniyayay/LocalRAG`**（**Public**，`private=false`）；创建前用网页 + API 双重复核 `Aniyayay/LocalRAG` 不存在，未覆盖任何已有仓库；
- 认证：使用本机 Git Credential Manager 中已有凭据（token 40 位，只在内存与临时文件存活，**未打印、未写入 git 配置/提交/远端 URL**，推送后立即删除临时文件）；
- 提交：初始提交 **`70ff7b1dc82c09734fb323ac6921eb00dad32518`**（313 文件 / 约 3.42 MB），报告补充提交 **`c0bdfd2d86df6afe837db89b4b088e1a1884d96c`**；
- **排除**（`.gitignore`，且远端实测 404）：`LocalRAG-Portable\`（约 1 GB 运行时）、`data\`（正式库与 2 份个人上传件）、`models\`（BGE 权重）、`config\`、`logs\`、`.tmp\`、`.venv\`、`node_modules\`、`target\`、`dist\`；
- **脱敏**：12 份历史报告中的本机用户名与两份私人文档名替换为 `<用户名>` / `<示例文档A|B>`，结论与数据未改；
- **未添加**开源许可证：README 第 12 节写明"暂未指定开源许可证，保留全部权利"，未替作者选协议；
- 发布后验证：仓库页 200 且含 `Public`；`README.md`（16,674 B / 289 行）、`requirements.txt`、`.gitignore`、3 张截图、封面、架构图、`docs/PHASE-6/PHASE-6-E-3-TEST-REPORT.md` 均 200；`LocalRAG-Portable/VERSION.txt`、`data/localrag.db`、`models/bge-small-zh-v1.5/config.json` 均 404；
- **未删除任何本地文件**：以上内容仅通过忽略规则排除。

### 2.12 最终交付状态（截至 2026-12-17）

| 对象 | 状态 |
| --- | --- |
| 便携包 `LocalRAG-Portable\` | 约 1.05 GB；jar `6CA78B50…`、启动器 `A4DAFBBA…`、`data-guard.ps1` `58227BE6…`、`ollama-lifecycle.ps1` `5920D64B…`、`start.bat` `FFE3864A…`、`stop.bat` `BBE1A07A…`、`backup-data.bat` `9632DE6E…`、`VERSION.txt` `E228F252…` |
| 正式数据库 `data\localrag.db` | 1,060,864 B / `5F68915ECBECBF1B…`，**全程未变** |
| 正式 `data\uploads\` | 2 个用户文件，**全程未动** |
| `config\`（正式与便携） | 均不存在（首次运行由用户/启动器决定） |
| Ollama | **全程未启停、未改配置、未下载模型**；`USER_EXISTING` 保护已验证 |
| 服务/端口 | 8001 / 8080 空闲，无 java / LocalRAG-python 残留 |
| GitHub | `Aniyayay/LocalRAG` Public，`main` = `c0bdfd2…`，工作区干净 |
| 未完成项 | 干净 Windows 实机验收（NOT TESTED）、真实模型生成与切换（未授权）、真实 `OWNED` 启停（未授权）、`CONSISTENCY_BROKEN` 端到端（环境不可构造） |

---

## 3. 关键设计选择与原因（汇总）

| # | 选择 | 备选 | 原因 | 结果 |
| --- | --- | --- | --- | --- |
| 1 | Java 单一入口 + 前端打进 jar `static\` | 单独前端 web 服务器 | 只暴露一个 HTTP 入口，用户只需打开一个地址 | 采用（6-B-3 起生效） |
| 2 | 独立便携 Python + jlink 裁剪 JRE | 整包 JDK / conda-pack / 要求用户装 Python | 目标机不依赖预装环境；jlink 只带 17 个模块（48.3 MB） | 采用 |
| 3 | CPython NuGet 官方包作为运行时来源 | python.org embeddable / python-build-standalone | embeddable 在离线环境取不到且未见实物；NuGet 端点可取且作者为 PSF/CPython 仓库 | 采用（6-B-2） |
| 4 | 启动器用 BAT + PowerShell | Electron / Tauri | 不引入新桌面运行时，体积与复杂度最小 | 采用（6-C） |
| 5 | 端口冲突只跳过、绝不杀进程 | 抢占端口 | 不能为了启动软件而破坏用户的其他程序 | 采用；E-3 实测 8080→8081→8088 未杀进程 |
| 6 | 首页身份五项校验后才开浏览器 | 只看 HTTP 200 | 防止误连到"别人占着 8080"的页面 | 采用（D-8） |
| 7 | Ollama 不参与应用就绪判定 | 与 Ollama 一起判定 | 用户没装 Ollama 时文档管理仍要可用 | 采用；E-3 实测离线降级正确 |
| 8 | Ollama 归属三态 + 地址五分类，`OWNED` 才可停 | 见到进程就关 | 不得关闭用户自己启动的 Ollama | 采用；`USER_EXISTING` 保护实测 PID 不变 |
| 9 | Q&A READY 只用 `/api/tags` + `/api/show` | 用 `POST /api/generate` 试探 | 启动阶段不能替用户发起真实生成 | 采用（D-7） |
| 10 | 数据库版本门槛 + 一键备份（最小数据保护） | 自动迁移框架 | 个人项目不做迁移框架；能安全停下 + 能备份可校验即可 | 采用（6-E-2） |
| 11 | VC++ 运行库只在文档中声明前置 | 随包带 DLL / 自动安装 | 系统运行库应由用户按官方方案安装；复制 System32 文件有许可与版本风险 | 采用（收尾阶段） |
| 12 | 干净机验收不用开发机结果替代 | —— | 开发机预装了全部依赖，结果不代表目标机 | 记为 NOT TESTED |

---

## 4. 测试总量（按报告口径汇总，**均为开发机环境**）

| 来源 | 数量 | 结论 |
| --- | --- | --- |
| 6-C 动态测试 | 61 项（47 生命周期 + 14 界面/批处理） | 全 PASS / 0 FAIL |
| 6-D-1 Python 单测 | 517 项（新增 114，基线 403） | OK |
| 6-D-2 Java 单测 | 352 项（新增 47，基线 305；1 跳过） | BUILD SUCCESS |
| 6-D-3 前端测试 | 52 项 | 全通过 |
| 6-D-4 场景/mock | 101 项场景/单测断言 + 72 项 mock | 全通过；真实 Ollama 启停 NOT TESTED |
| 6-E-1 | 含空格路径 28 项 + mock 72 项 + 归属 16 项 + Java 357 项 | 全通过 |
| 6-E-2 | 静态/单测/集成 91 项断言 | 全通过 |
| 6-E-2 D-1/D-2 修复 | 41 断言 | PASS=41 / FAIL=0 |
| 6-E-3 核心回归 | 112 项有效断言（54+18+24+16） | 112 PASS / 0 FAIL |
| **汇总（同一构建内的单测合计）** | Java 352/357 + Python 517 + 前端 52 + mock 72 + 场景 101 | 均通过（各自报告口径不同，**不合并计算**） |

> 说明：以上数字全部来自各自报告，**本次文档整理未重跑任何一项**；6-C 的 61 项在 6-D 之后**未全量重跑**（R-11），这一缺口保持原样。

---

## 5. 已知限制与 NOT TESTED（汇总）

**已知限制（与 README 第 11 节一致）**：多轮对话的**模型上下文尚未实现**（历史消息持久化，但每次提问独立检索）；不执行自动数据库迁移；F-1 删除后空 `uploads\<id>\` 目录残留；单实例无 OS 互斥体；`tmp\` / `logs\` 无轮转；`start.bat` 中文提示依赖 `chcp 65001`；包内含运行期不需要的开发件；无开源许可证。

**NOT TESTED（贯穿全程）**：① 干净 Windows 整包验收；② 真实模型生成链路；③ 真实模型切换端到端；④ 真实 `OWNED` 启动与温和停止；⑤ `CONSISTENCY_BROKEN` 端到端；⑥ 非空 `data\` 的升级模拟；⑦ VC 运行库缺失环境下的真实报错文本。

---

## 6. 报告索引

| 类别 | 文件 |
| --- | --- |
| 设计与准备 | `PHASE-6-A-DEPLOYMENT-ARCHITECTURE-AND-PRECHECK.md`、`PHASE-6-DEPLOYMENT-ROUTE-REVISION-PROPOSAL.md`、`PHASE-6-D-IMPLEMENTATION-PREPARATION.md`、`PHASE-6-B-3-MINIMAL-DEPLOYMENT-PREPARATION.md`、`PHASE-6-C-PREPARATION-AND-SCRIPT-AUDIT.md`、`PHASE-6-E-0-ACCEPTANCE-PLAN.md` |
| 运行时验证 | `PHASE-6-B-1-PYTHON-RUNTIME-COMPATIBILITY-REPORT.md`、`PHASE-6-B-2-CPYTHON-NUGET-RUNTIME-VALIDATION-REPORT.md` |
| 实施 | `PHASE-6-B-3-IMPLEMENTATION-REPORT.md`、`PHASE-6-C-IMPLEMENTATION-REPORT.md`、`PHASE-6-D-1…D-4-IMPLEMENTATION-REPORT.md`、`PHASE-6-E-1-IMPLEMENTATION-REPORT.md`、`PHASE-6-E-2-IMPLEMENTATION-REPORT.md`、`PHASE-6-E-2-FIX-IMPLEMENTATION-REPORT.md`、`PHASE-6-E-3-IMPLEMENTATION-REPORT.md` |
| 测试 | `PHASE-6-B-3-TEST-REPORT.md`（补齐）、`PHASE-6-C-DYNAMIC-TEST-REPORT.md`、`PHASE-6-D-1…D-4-TEST-REPORT.md`、`PHASE-6-E-1-TEST-REPORT.md`、`PHASE-6-E-2-TEST-REPORT.md`、`PHASE-6-E-2-FIX-TEST-REPORT.md`、`PHASE-6-E-3-TEST-REPORT.md` |
| 清单与哈希 | `PHASE-6-C-FILE-INVENTORY-AND-SHA256.md`、`PHASE-6-D-4-FILE-INVENTORY-AND-SHA256.md`、`PHASE-6-E-0-PORTABLE-INVENTORY-AND-SHA256.md`、`PHASE-6-E-1-FILE-INVENTORY-AND-SHA256.md`（补齐）、`PHASE-6-E-2-PORTABLE-INVENTORY-AND-SHA256.md` |
| 步骤记录 | `PHASE-6-B-3-STEP-RECORDS.md`、`PHASE-6-C-STEP-RECORDS.md`、`PHASE-6-D-1…D-4-STEP-RECORDS.md` |
| 核查与限制 | `PHASE-6-E-0-PRE-RELEASE-READONLY-AUDIT.md`、`PHASE-6-E-0-KNOWN-LIMITATIONS-AND-RISKS.md`、`PHASE-6-E-2-FINAL-READONLY-CHECK.md`、`PHASE-6-C-ACCEPTANCE-MAPPING.md`、`PHASE-6-C-KNOWN-LIMITATIONS-AND-NEXT-PHASES.md` |
| 交付文档 | `PHASE-6-E-5-WORKSTREAM-STATUS.md`、`PHASE-6-E-5-DRAFT\`（6 份初稿）、`PHASE-6-E-5-STAGE-CLOSEOUT.md`（补齐） |
| 最终结论 | `PHASE-6-FINAL-ACCEPTANCE-REPORT.md`、`GITHUB-PUBLICATION-REPORT.md`、`PHASE-6-DOCUMENT-COMPLETENESS-REPORT.md` |
| 本次汇总 | `PHASE-6-00-DEVELOPMENT-OVERVIEW.md`（本文件）、`LocalRAG-PHASE-6-完整开发报告.docx` |

---

`© 2026 Aniyayay | LocalRAG`
