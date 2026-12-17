# PHASE 6-C 实施准备与现有脚本核查记录

> 阶段：PHASE 6-C（便携版一键启动/停止启动器）
> 状态：**PASS（范围内）**
> 编写时间：2026-12-13
> 关联文档：`PHASE-6-A-DEPLOYMENT-ARCHITECTURE-AND-PRECHECK.md`（v2.3）、`PHASE-6-B-3-IMPLEMENTATION-REPORT.md`

---

## 1. 本阶段目标（逐字引用）

> 让已经完成 PHASE 6-B-3 的便携应用能够通过双击启动和停止，不依赖开发环境，不误操作用户的其他程序。

拆解为四条可判定要求：

| 编号 | 要求 | 判定方式 |
| --- | --- | --- |
| R-1 | 双击即可启动、双击即可停止 | `start.bat` / `stop.bat` 真实执行成功 |
| R-2 | 不依赖开发环境 | 启动器内无开发机绝对路径；只用便携目录内的 `runtime\python`、`runtime\java`、`app\*` |
| R-3 | 不误操作用户的其他程序 | 不按端口/进程名终止；PID+创建时间+完整路径三重核验；冲突端口只跳过不终止 |
| R-4 | 在 PHASE 6-B-3 成果之上，不重构业务代码 | 业务代码与打包产物零改动（SHA 对照） |

**本阶段明确不做**：Ollama 探测/启停/管理（属 PHASE 6-D）、干净机验收（属 PHASE 6-E）。

---

## 2. 核查对象一：既有开发环境控制脚本

| 项目 | 值 |
| --- | --- |
| 路径 | `scripts\localrag.ps1` |
| 大小 | 28,742 B |
| 行数 | 673 |
| SHA-256 | `1EFA999EAD20E29D2DDC5D943327474795F43241D139793394011EB9140190B7` |
| 最后修改 | 2026-12-11 23:31:11 |
| 本轮是否修改 | **否（零改动）** |

### 2.1 可复用的逻辑（概念级复用，不复制文件）

| 原脚本函数 | 作用 | 在便携启动器中的对应实现 |
| --- | --- | --- |
| `Get-ListenerPid` | 用 `netstat -ano` 解析监听端口所属 PID | `Get-ListenerPid`（同思路：`LISTENING` 行 + 正则取端口与 PID） |
| `Test-PortListening` | 判断端口是否在监听 | 合并进 `Wait-PortState` / `Get-ListenerPid` |
| `Wait-PortState` | 轮询等待端口状态变化 | `Wait-PortState`（同签名：端口 + 期望状态 + 超时） |
| `Get-ProcIdentity` | 取进程名/路径/启动时间 | `Get-ProcIdentity`（增加 `StartTicks` 字段用于精确比对） |
| `Test-OwnedRecord` | 校验记录是否属于本程序 | `Test-OwnedRecord`（补充"路径必须在便携根内"这一条） |
| `Write-State` | 写状态文件 | `Save-State`（改为先写 `.tmp` 再 `Move-Item -Force` 原子替换） |
| `Start-One` | 启动单个服务 | 拆为 `Start-PythonService` / `Start-JavaService` |
| `Stop-One` | 停止单个服务 | `Stop-RecordSafely`（三重核验 + 分级停止） |
| `Invoke-Cleanup` / `Invoke-Status` | 清理与状态输出 | `Invoke-Stop` / `Invoke-Status` |

### 2.2 为什么不能直接复用脚本本身

1. **路径语义不同**：开发脚本服务于仓库根目录（`.venv`、`backend\`、`models\`、`java-backend\target\*.jar`），便携版是 `runtime\python`、`runtime\java`、`app\python`、`app\java`。
2. **解释器不同**：开发脚本使用 `.venv\Scripts\python.exe`；便携版必须使用 `runtime\python\python.exe`（PHASE 6-B-2 验证过的 CPython NuGet 运行时）。
3. **交付形态不同**：开发脚本面向开发者终端（有控制台、有日志滚动）；便携版面向双击用户，需要轻量窗口与"关窗不停服"语义。
4. **关键运行约束不同**：便携版 Python 必须 `cwd = app\python`、`PYTHONPATH = app\python`，且**绝不能设置 `PYTHONHOME`**（否则 `Fatal Python error: Failed to import encodings module`）；开发脚本无此约束。

**结论**：新建独立启动器 `LocalRAG-Portable\app\launcher\localrag.ps1`，复用上述**逻辑设计**而非文件；开发脚本保持零改动，避免影响既有开发流程与历史验收基线。

---

## 3. 核查对象二：便携目录现状（PHASE 6-B-3 产物）

| 项目 | 值 |
| --- | --- |
| 根目录 | `D:\GraduationProject\LocalRAG\LocalRAG-Portable\` |
| 文件数 | 24,168 |
| 总大小 | 1,071.0 MB |
| 顶层 | `app\`、`data\`、`logs\`、`runtime\`、`tmp\` |

| 子项 | 内容 |
| --- | --- |
| `runtime\python\` | CPython 3.13.17（NuGet 版）+ 44 个第三方包（885.5 MB / 23,919 文件） |
| `runtime\java\` | jlink 精简运行时 21.0.8（48.3 MB / 176 文件，17 个模块） |
| `app\python\backend\` | 12 个业务模块 + 5 个 `__pycache__` 目录 |
| `app\python\models\bge-small-zh-v1.5\` | 7 个文件 / 91.9 MB |
| `app\java\localrag-backend-0.1.0.jar` | 36,917,506 B / SHA-256 `C18CDC69B298E67947B406BFBD1D31F62ABDD9CC1FA203DD322153E9109A0D2C` |
| `data\localrag.db` | 40,960 B / SHA-256 `5BB0AD1043DDCA24D7DED1EFE3E415F57BC10DECB9E413A81221F7DAFFFD1EB2` |

### 3.1 本轮开始前的缺失项（由本阶段补齐）

| 路径 | 启动前状态 |
| --- | --- |
| `LocalRAG-Portable\start.bat` | **不存在** |
| `LocalRAG-Portable\stop.bat` | **不存在** |
| `LocalRAG-Portable\app\launcher\` | **目录不存在** |

---

## 4. 核查对象三：本机端口与进程基线（测试环境事实）

| 端口 | 占用者 | 说明 |
| --- | --- | --- |
| 8080 | `steamwebhelper`（PID 23124） | **非本项目进程**；正是 C-3 端口冲突测试的真实载体 |
| 11434 | `ollama`（PID 24180） | Ollama 服务；本阶段**不探测、不启停**，仅作为"不得误杀"的观测对象 |
| 8001 | 空闲 | Python 内部服务首选端口 |
| 8081 / 8088 | 空闲 | Java 候选端口 |
| 5173 | 空闲 | 前端 dev server 端口，本轮不涉及 |

**结论**：8080 被他人占用是**真实存在**的冲突场景，无需人为构造即可验证 D-3 端口协商；同时提供了"冲突端口占用者必须存活"的强断言对象。

---

## 5. 核查对象四：既有约束清单（来自 PHASE 6-A / 6-B-2 / 6-B-3）

| 编号 | 约束 | 来源 | 本轮是否遵守 |
| --- | --- | --- | --- |
| 1 | 不得设置 `PYTHONHOME` | 6-B-1 | 遵守（启动前显式清除 `PYTHONHOME`，结束后恢复环境） |
| 2 | Python 进程 `cwd` 必须是 `app\python` | 6-B-3 | 遵守 |
| 3 | 模型目录必须与 `backend` 同级（`_PROJECT_ROOT = __file__.parent.parent`） | 6-B-3 | 遵守（`app\python\models\`） |
| 4 | Java 用绝对路径传 `--localrag.database.path` / `--localrag.documents.storage-path` | 6-B-3 | 遵守 |
| 5 | Java 内部 AI 地址需按实际 Python 端口传入 | 6-B-3 | 遵守（端口协商后动态拼接） |
| 6 | 不得终止占用端口的他人进程 | 6-A D-3 | 遵守（只跳过并告警） |
| 7 | PID 单独不足以判定归属 | 6-A §8.2 | 遵守（PID+名称+创建时间+完整路径+根目录归属） |
| 8 | 状态文件必须原子写入 | 6-A §7 | 遵守（`.tmp` + `Move-Item -Force`） |
| 9 | 空闲端口不发 HTTP 探针 | 6-A §8.1 | 遵守（仅对已占用端口做项目专属探针） |
| 10 | 前端为 hash 路由 + 相对 `/api`，无需 history 兜底 | 6-B-3 | 遵守（未新增路由规则） |

---

## 6. 本轮测试环境限制（如实记录，影响测试方式不影响结论）

| 限制 | 观测事实 | 对测试的影响 |
| --- | --- | --- |
| 每次工具调用被包装为作业对象，调用结束时回收其全部子进程 | C-1 预演结束后 python/java 在数分钟内消失；后续两次独立观测一致 | C-1…C-6 必须在**同一次调用**内连续执行；真实双击场景无此限制 |
| 子进程运行在受限令牌下，对"其它调用启动的进程"调用 `Stop-Process` 返回"拒绝访问" | 主上下文（工具直接派生的 pwsh）可停止同一批进程，子上下文（`cmd`→`powershell.exe`）被拒绝 | 促使停止流程采用"控制台事件"而非依赖 `TerminateProcess`（顺带获得更安全的停止方式）；已在动态测试中验证通过 |
| `Get-CimInstance Win32_Process`、`taskkill` 受限 | 历史阶段已知 | 启动器不使用这两条路径 |

> 上述三条属于**本机测试沙箱**的限制，不属于便携应用本身的缺陷；真实双击运行时进程处于用户完整令牌下。

---

## 7. 准备阶段结论

1. 交付物三件（`start.bat`、`stop.bat`、`app\launcher\localrag.ps1`）在本轮开始前**均不存在**，需新建。
2. 既有开发脚本可复用的是**设计逻辑**，不是文件；开发脚本保持零改动。
3. PHASE 6-B-3 产物（jar / 运行时 / 模型 / 数据）**完整可用**，无需重建。
4. 测试环境具备真实端口冲突（8080）与真实"第三方进程"（Ollama 11434），可直接支撑"不误操作他人程序"的验证。
5. 测试须在**隔离根**进行，避免污染 PHASE 6-B-3 的 `data\`（方案见《实施总报告》§6）。
