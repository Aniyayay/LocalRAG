# PHASE 6 最终验收报告（最小部署验收 + 收尾）

- 日期：2026-12-17
- 方式：单代理顺序执行，未创建子代理
- 结论：**最小部署验收 = PARTIAL**（开发机实测冒烟通过；**干净 Windows 环境验收 = NOT TESTED**）；**GitHub 公开仓库 = 已发布并验证**（见 `GITHUB-PUBLICATION-REPORT.md`）
- 项目定位：个人毕业设计 + 长期自用工具，不追求企业级边界覆盖

---

## 一、本轮实际执行（最小部署验收）

### 1.1 VC++ Runtime 缺口的实际影响（实测，结论明确）

用**便携 Python**（`LocalRAG-Portable\runtime\python\python.exe`，`-B` 不写字节码）实测 `import` 时真正被加载的 VC 运行库 DLL（`GetModuleHandleW` + `GetModuleFileNameW`）：

| 时点 | msvcp140.dll | msvcp140_atomic_wait.dll | vcruntime140.dll | vcruntime140_1.dll | vcruntime140_threads.dll |
| --- | --- | --- | --- | --- | --- |
| 导入前 | not-loaded | not-loaded | **便携包内**（`runtime\python\VCRUNTIME140.dll`） | not-loaded | not-loaded |
| `import torch` 后 | **C:\WINDOWS\SYSTEM32** | **C:\WINDOWS\SYSTEM32** | 便携包内 | **便携包内** | **C:\WINDOWS\SYSTEM32** |
| `import pymupdf` 后 | 同上 | 同上 | 同上 | 同上 | 同上 |
| `import faiss` 后 | 同上 | 同上 | 同上 | 同上 | 同上 |

结论（`实测`）：

- `vcruntime140.dll`、`vcruntime140_1.dll` **随便携包提供**（位于 python.exe 同目录），不依赖系统；
- `msvcp140.dll`、`msvcp140_atomic_wait.dll`、`vcruntime140_threads.dll` **由系统提供**，且是 `import` 时就加载的**硬依赖**（不是延迟加载）；
- 因此：**目标 Windows 若未安装 Microsoft Visual C++ 2015-2022 x64 运行库，`import torch` 会失败 → BGE 模型无法加载 → Python 服务不就绪 → 应用无法启动**（PDF 解析 fallback 同理）。这是**唯一会真正阻止软件使用的问题**；
- 本机已安装该运行库：注册表 `HKLM\SOFTWARE\Microsoft\VisualStudio\14.0\VC\Runtimes\x64` → `Version=v14.51.36247.00`、`Installed=1`（所以开发机能跑）。

### 1.2 处置（按授权：微软官方运行库方案，不复制系统 DLL，不做自动安装框架）

- **未**安装/卸载任何运行库；**未**从 System32 复制任何 DLL；**未**改系统环境；**未**写自动检测/安装/修复代码；
- 在**两处用户可见位置**写明运行前置（唯一落盘的改动，纯文档）：
  1. `LocalRAG-Portable\VERSION.txt` 追加「【运行前置（重要）】」段落（含官方下载链接 `https://aka.ms/vs/17/release/vc_redist.x64.exe` 与缺失会出现的症状）→ 文件 1,747 B → **2,388 B / 29 行 / SHA-256 `E228F252C5C26BE6FDCFD4AA692960736E022D43D6F580FCA0B08E8956F11467`**；
  2. 仓库 `README.md` 第 7.1 节与架构图底部同名提示（已随仓库公开）。
- 结论：**不做任何“运行库自动修复”机制**；缺失时由安装 VC++ 运行库解决（官方方案）。

### 1.3 干净 Windows 环境验收

- 本机即开发机（已装 JDK 21 / Python / Node.js / VC++ 运行库 / Ollama）；**没有**可用的干净 Windows 虚拟机或第二台机器（`vmrun` 不可用、无其它环境）。
- 按要求**不用开发机冒充干净环境**：干净机最小验收（双击启动 → 页面打开 → 上传并读取 → Ollama 不可用降级 → 停止后数据保留）**标记为 NOT TESTED**，等有干净环境时按 §四 步骤执行。
- 报告与仓库 README 均写明该未完成项，**不宣称干净机验收通过**。

### 1.4 开发机最小冒烟（仅作"可用性"冒烟，不冒充干净机）

在隔离副本 `.tmp\phase-6-final\shot root\`（`runtime`/`app\python`/`app\java` 目录联接指向正式便携包，配置 Ollama 指向不可达 `127.0.0.1:1`）中执行：

| 步骤 | 实测 |
| --- | --- |
| 启动（启动器 `start`，与双击同链路） | `Python 就绪（embedding.loaded=true）`、`Java 就绪（index ready=true）`、`首页五项全部通过`、`启动完成：http://127.0.0.1:8080/`（`数据保护：未发现已有数据库，将按首次运行初始化`） |
| 页面打开（浏览器访问） | `/#/documents`：显示「索引文档 2 / 索引片段 2」与 2 条文档（`01-chinese-facts.txt`、`02-chinese-facts.docx`，状态「就绪」）；`/#/chat`：正常渲染，并显示「每次提问独立检索；系统不会把历史消息作为模型上下文」；`/#/settings`：完整展示 Ollama 状态卡与 Q&A 就绪卡 |
| 上传并读取 | 2 份文档上传均 **HTTP 201**、`status=READY`、`chunkCount=1`；列表/详情可读；索引计数 2/2 |
| Ollama 不可用降级 | 设置页显示「Ollama 当前不可达 · 无法连接 Ollama 服务，智能问答不可用；文档管理仍可正常使用」，并列出 4 条预检查明细（均「未通过」）；导航栏仍显示「服务已就绪」；文档管理一切正常 |
| 停止 | `stop` 退出码 0；「Java/Python：进程已停止（未使用强制终止）」；端口 8080/8001 释放；状态 `STOPPED`；无残留 java / LocalRAG-python 进程 |
| 数据保留 | 文档记录（SQLite `data\localrag.db`）与上传文件（`data\uploads\<id>\<文件名>`）保留在数据目录；**重启后文档与索引恢复**已在 E-3 于同一构建实测通过（`document_count=2, chunk_count=3, faiss_ready=true, bm25_ready=true`） |

截图（带统一水印）已放入 `docs/showcase/screenshot-documents.png`、`screenshot-chat.png`、`screenshot-settings.png`。

---

## 二、本轮实际修复内容

| 项 | 内容 | 性质 |
| --- | --- | --- |
| VC 运行库前置说明 | 便携 `VERSION.txt` 追加「运行前置（重要）」段落；`README.md` 7.1 节与架构图同提示 | 纯文档，**无代码变更** |
| Python 依赖清单 | 新增根目录 `requirements.txt`（17 个直接依赖，版本与本项目实测环境一致；torch 走 CPU 索引） | 新增依赖清单文件 |
| 公开仓库整理 | `.gitignore`、`README.md`、`docs/showcase/`（封面/架构图/3 张截图，全部带 `© 2026 Aniyayay | LocalRAG` 水印）、12 份历史报告做个人信息脱敏 | 文档/展示材料 |

**没有**做：新功能、低风险 F-1 空目录修复、代码重构、测试范围扩大、系统级依赖安装、任何对 Ollama 的操作、任何对正式数据库/知识库/配置的修改。

---

## 三、正式数据与用户环境（终态核查）

| 对象 | 状态 |
| --- | --- |
| 正式库 `data\localrag.db` | 1,060,864 B / `5F68915ECBECBF1B726FD4EC7AD64C71E213D33262A3C025B883AD20887108CF`（**未变**） |
| 正式 `data\uploads\` | 2 个文件未变（**未删除/未新增**） |
| `config\`（正式与便携） | 均不存在 |
| 便携包 | 24,131 文件（本轮仅 `VERSION.txt` 追加说明 → `E228F252…`；`backup-data.bat` `9632DE6E…`、`localrag.ps1` `A4DAFBBA…`、`data-guard.ps1` `58227BE6…`、jar `6CA78B50…` 均未变） |
| Ollama | **未被操作**（只读 `/api/version` 与本轮未新增任何生成请求；未启停、未改配置、无下载/删除模型） |
| 进程/端口 | 8080/8001 空闲；无 java / LocalRAG-python 残留 |
| 其他项目 | 未修改、未停止 |

---

## 四、未完成的测试及原因

| # | 未完成项 | 原因 | 建议步骤（有干净环境时） |
| --- | --- | --- | --- |
| 1 | **干净 Windows 最小部署验收** | 本机即开发机，无干净 VM/第二台机 | 全新 Win10/11 x64（无 JDK/Python/Node/VC++ 运行库）→ 记录 `winver` 与 VC 注册表 → 解压便携包 → 双击 `start.bat` → 浏览器打开页面 → 上传 1 份文档并读取 → 设置页查看降级 → `stop.bat` → 重启确认数据保留 |
| 2 | VC++ 运行库缺失时的真实报错文本 | 同 1（需无运行库环境） | 干净机首次启动时采集 `logs\python-*.err.log` 的 `DLL load failed` 原文 |
| 3 | 真实模型生成与模型切换端到端 | 未获真实生成授权（本轮 0 次生成请求） | 授权后在 `/settings` 选择模型并做一次真实提问 |
| 4 | 由启动器拉起 Ollama（`OWNED`）与温和停止 | 未授权（用户已有 Ollama 为 `USER_EXISTING`，只读） | 单独授权测试 |
| 5 | `CONSISTENCY_BROKEN` 端到端 | 启动器同时向两侧注入同一配置，无法构造分叉 | 由 Java 单测覆盖（357 项全绿） |
| 6 | 6-C 61 项全量重跑（R-11） | 收尾阶段不扩大测试范围 | 需要时按历史报告逐条重跑 |
| 7 | F-1 删除后空 `uploads\<id>\` 目录残留 | 明确要求本轮**不处理** | 后续如需处理：删除文档后尝试移除空的文档目录 |

---

## 五、当前已完成的验收范围（与历史结论的关系）

| 阶段 | 结论（不改写） |
| --- | --- |
| PHASE 1–5 | 各自报告为准；PHASE 5 = PARTIAL（历史） |
| PHASE 6-B-1 / 6-B-2 | PARTIAL（B-2 的 T10 即 VC 运行库系统依赖，本轮 §1.1 已进一步确认其影响） |
| PHASE 6-B-3 / 6-C / 6-D-1…6-D-4 | 范围内 PASS |
| PHASE 6-E-0 | 只读核查完成 |
| PHASE 6-E-1 | 范围内 PASS（空格路径引用修复 + Java BOM 修复；`mvn test` 357/0） |
| PHASE 6-E-2 | 范围内 PASS（整理 + 最小数据保护）；D-1/D-2 修复验证 41/0 |
| PHASE 6-E-3 | 范围内 PASS（核心回归 112 项有效断言 PASS / 0 FAIL；6 项 NOT TESTED） |
| **PHASE 6 最终** | **最小部署验收 = PARTIAL（干净机 NOT TESTED）；源代码已公开发布** |

---

## 六、剩余风险（按影响排序）

| # | 风险 | 级别 | 现状 / 缓解 |
| --- | --- | --- | --- |
| 1 | 干净 Windows 未验收，且 VC++ 运行库为硬前置 | **中-高** | 已实测确认依赖关系并在 `VERSION.txt`/README 写明安装官方运行库；**仍需一次干净机验证** |
| 2 | 真实模型生成 / 模型切换 / `OWNED` 路径未验证 | 中 | 需单独授权；离线降级与只读状态已充分验证 |
| 3 | 多轮模型上下文连续性未实现 | 中（功能边界） | README 与界面均如实说明：历史消息持久化但每次提问独立检索 |
| 4 | 便携包约 1 GB、BGE 权重 96 MB 不入库 | 低 | README 写明自行准备方式；便携包本地保留未动 |
| 5 | 未指定开源许可证 | 低 | README 已说明"暂未指定、保留全部权利"，未擅自添加 LICENSE |
| 6 | F-1 空目录残留、无自动迁移/回滚 | 低 | 已在 README 已知限制中列出 |

---

## 七、结论

- 就**个人毕业设计与自用**的目标而言：软件在开发机（Windows 11 + VC++ 运行库）上**可用**——启动、文档管理、离线降级、停止与数据保留均已实测；数据保护（备份、版本门槛、BOM 兼容、空格路径）已就位；源代码与文档已**公开发布**到 GitHub。
- 唯一确定会阻止使用的条件是**目标机器缺少 Microsoft Visual C++ 2015-2022 x64 运行库**，已用官方方案在文档中明确告知，未做任何侵入式处理。
- **未完成**：干净机器实机验收（NOT TESTED）与真实模型生成相关项（未授权）。以上均如实记录，未以开发机结果冒充。

`© 2026 Aniyayay | LocalRAG`
