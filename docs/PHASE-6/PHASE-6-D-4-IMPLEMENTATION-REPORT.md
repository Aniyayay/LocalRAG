# PHASE 6-D-4 实施报告：启动器集成与便携包构建集成

- 阶段：PHASE 6-D-4（6-D 系列第 4 阶段，前序 6-D-1 / 6-D-2 / 6-D-3 均为「范围内 PASS」）
- 实施日期：2026-12-15
- 实施范围（对应任务书目标 1–6）：
  1. 启动器读取便携根目录配置；2. 启动器向 Python 服务注入正确的 Ollama 环境变量；
  3. Ollama 生命周期管理具备可靠的进程身份保护；4. 最新前端与 Java 后端进入便携包；
  5. 便携版能访问 `/settings` 与 `/api/ollama/*`；6. Ollama 不可用时应用仍可正常启动，文档管理不受影响。
- 本轮结论（范围内）：**PASS**；真实 Ollama 的启动 / 关闭路径：**NOT TESTED（未授权，未执行）**
- 未进入 PHASE 6-E；未改动任何业务代码、SQLite 表结构、Ollama 配置、系统代理、模型清单

---

## 1. 实施结果总览

| 目标 | 实现位置 | 验证方式 | 结论 |
| --- | --- | --- | --- |
| 1 启动器读取便携根配置 | `LocalRAG-Portable\app\launcher\localrag.ps1`（`$script:ConfigFile`、`--localrag.config.path`）、`ollama-lifecycle.ps1`（`Read-LauncherConfigFile` / `Get-OllamaSettingsFromConfig`） | 隔离根 `config\localrag.properties` 两套配置（11434/deepseek-r1:7b/direct 与 127.0.0.1:1/qwen2.5:7b/system）实际生效 | PASS |
| 2 向 Python 注入 Ollama 环境变量 | 同上（`Start-PythonService` 注入 4 个变量，并在派生前后清理旧键 `LOCALRAG_OLLAMA_USE_PROXY`） | **真实子进程**读回：Python `/internal/health` 返回 `ollama.model` / `proxyMode` / `configValid` 与注入值一致 | PASS |
| 3 Ollama 进程身份保护 | `ollama-lifecycle.ps1`：`Resolve-OllamaAddressClass` / `Resolve-OllamaPlan` / `Test-OllamaOwnedRecord` / `Test-OllamaStoppable`；`localrag.ps1`：`Invoke-OllamaStartup` / `Invoke-OllamaShutdown` | mock 单测 72 项 + 场景三用**无害占位进程**验证 4 条判定分支（详见测试报告） | PASS（真实 Ollama 启动/关闭 = NOT TESTED） |
| 4 最新前端与 Java 后端进入便携包 | `frontend\dist`（9 文件）→ `mvn -o -B -DskipTests clean package` → `LocalRAG-Portable\app\java\localrag-backend-0.1.0.jar`；**另发现并修复**便携 Python 后端仍为 6-C 版本，已同步 6 个文件 | jar 内静态资源清单 / `.class` 清单核对；便携 Python 与仓库 `backend\` 逐文件 SHA 比对 0 差异 | PASS（含一项范围外但必要的补齐，见 §4） |
| 5 便携版可访问 `/settings` 与 `/api/ollama/*` | 同上（前端 chunk 与 Java 6-D-2 控制器 + Python 6-D-1 路由同时在包内） | 启动后 HTTP 实测：首页 200、`/assets/SettingsView-BK_yKnyL.js` 200、`/assets/SettingsView-DgiF0iLn.css` 200、`/api/ollama/status` 200、`PUT /api/ollama/model` 空体 400 | PASS |
| 6 Ollama 不可用时仍可正常启动 | 启动器不把 Ollama 纳入就绪判定；Python 就绪条件仅 `embedding.loaded`；`BusinessReadinessConfig` 排除 `/api/ollama/**`（6-D-2 既有） | 场景二：地址 `http://127.0.0.1:1` + 用户选择不启动 → 应用 READY，文档上传/列表/删除全部成功 | PASS |

---

## 2. 启动器改动明细（目标 1、2、3）

### 2.1 `localrag.ps1`（改动前 6-C：36,290 B / 763 行 / `D87AEFBE273A337D…`；改动后：55,338 B / 1,125 行 / `AC33D74BE11830A0…`）

新增 / 修改内容：

1. **配置路径**：新增 `$script:ConfigFile = <便携根>\config\localrag.properties`；`Start-JavaService` 增加 `--localrag.config.path=$script:ConfigFile`，使 Java 与启动器读取同一份配置文件。
2. **点源加载**：启动器点源同目录 `ollama-lifecycle.ps1`（纯函数模块，可单独 mock 测试）。
3. **环境变量注入**：`Start-PythonService` 在派生 Python 前按 `Get-OllamaEnvMap` 注入
   `LOCALRAG_OLLAMA_BASE_URL` / `LOCALRAG_OLLAMA_MODEL` / `LOCALRAG_OLLAMA_PROXY_MODE` / `LOCALRAG_OLLAMA_PROXY_ENABLED`，
   并清理历史键 `LOCALRAG_OLLAMA_USE_PROXY`（派生后恢复原值，避免污染当前会话）。
   **绝不注入任何以 `_proxy` 结尾的变量**（CPython `urllib.request.getproxies()` 会把它们当作代理配置，见 6-D-1 记录）。
   启动日志打印实际注入值，例如：
   `Python 的 Ollama 环境变量：BASE_URL=http://127.0.0.1:11434 MODEL=deepseek-r1:7b PROXY_MODE=direct PROXY_ENABLED=false`
4. **决策入口**：新增参数 `-OllamaDecision ask|skip|start`（`-Headless` 与 `ask` 组合时自动按 `skip` 处理，无人值守不弹窗）。
5. **生命周期编排**：
   - `Invoke-OllamaStartup`（在 D-8 首页五项校验之后调用，返回分类记录，**任何分支都不影响启动退出码**）；
   - `Invoke-OllamaShutdown`（在 Java、Python 都处理完之后调用；返回 `stopped|gone|refused|kept|skipped`；只走温和停止链路，复用已有 `signal -TargetPid`，**没有强制结束分支**）；
   - `Invoke-Status` 输出 Ollama 分类；
   - `New-State` 增加 `ollama = $null` 字段，并新增 `Set-StateProperty`（对 PSCustomObject 安全增补/赋值，修复「属性不存在」异常）。
6. **辅助函数**：`Find-OllamaExe`（依次取测试钩子环境变量 `LOCALRAG_LAUNCHER_OLLAMA_EXE` → `%LOCALAPPDATA%\Programs\Ollama\ollama.exe` → PATH）、`Get-OllamaPortFromUrl`、`Test-OllamaEndpoint`（GET `/api/version`）、`Get-OllamaListenerIdentity`、`Ask-OllamaStart`（WinForms 二选一，默认「不启动」）。
7. **状态机行为**：`USER_EXISTING` / `UNKNOWN` / `NONE` 等非 OWNED 分类在停止时**不停止任何进程**，停止后记录清空；只有 `kept`（温和停止未生效）才保留记录，且不影响 Java / Python 的停止结果与退出码。

### 2.2 `ollama-lifecycle.ps1`（新增：19,096 B / 424 行 / `5920D64B91CE7FC9…`）

纯函数模块（不产生副作用，便于单测）：

| 函数 | 职责 |
| --- | --- |
| `Read-LauncherConfigFile` | 扁平 `key=value` 解析（剥 BOM、键小写、首个 `=` 分割、忽略空行/`#`） |
| `Test-OllamaBaseUrlValid` / `Test-OllamaModelValid` | 地址仅允许 http(s)；模型名非空、无空白、长度受控 |
| `Get-OllamaSettingsFromConfig` | 生成有效配置视图（地址 / 模型 / 代理模式 + 各自来源 file/default + Errors / Warnings / Valid）；`proxy-mode` 与 `proxy-enabled` 冲突时报错并回退默认 |
| `Get-OllamaEnvMap` | 生成 4 个环境变量（`system`→`PROXY_MODE=system, ENABLED=true`；`direct`→`direct, false`） |
| `Get-OllamaHostFromUrl` / `Get-LocalIPv4List` | 取主机名与本机 IPv4 列表（解析 `ipconfig`） |
| `Resolve-OllamaAddressClass` | 地址分四类：C-1 回环 / C-2 本机非回环 / C-3 远端 / C-4 未知 |
| `Resolve-OllamaPlan` | 由「是否已安装 / 端点是否可达 / 地址类别 / 用户决策」得出动作：`not-installed`、`connect-user-existing`、`remote-connect-only`、`unmanageable`、`skip-user-choice`、`start-owned` 及对应分类 |
| `Test-OllamaOwnedRecord` | 归属五重核验：PID 存在 + 进程名一致 + 创建时间差 ≤ 2 秒（防 PID 复用）+ 可执行文件完整路径与记录一致 + 路径位于 Ollama 安装目录内 + 若给定监听 PID 必须等于记录 PID |
| `Test-OllamaStoppable` | 只有 `OWNED` + C-1 + 身份核验通过才允许；`Mode` 恒为 `graceful`（另有 `gone` / `none`），无强制结束路径 |

---

## 3. 便携包构建集成（目标 4、5）

实施顺序（严格按 备份 → 隔离构建 → 重打包 → 校验内容 → 更新便携 → 验证）：

1. **备份**：`.tmp\phase-6-d-4-backup\` 下保存 `localrag.ps1.6c`、便携 jar（`C18CDC69…`）、`target\` jar、6-D-3 版 `frontend\dist`（7 文件）、6-C 版便携 Python 后端（17 文件）。
2. **隔离前端构建**：在 `.tmp\phase-6-d-4-build\frontend-dist` 单独执行 vite 构建（1,636 modules，6.92 s），产物 9 文件。
3. **发布前端产物**：以隔离产物替换 `frontend\dist`（7 → 9 文件，新增 `assets\SettingsView-BK_yKnyL.js` 与 `assets\SettingsView-DgiF0iLn.css`）；构建产物与已发布 dist 逐文件 SHA 比对：9/9 一致。
4. **重打包 Java 后端**：`mvn -o -B -DskipTests clean package`（**必须带 `clean`**，见 §5 发现二）。
   产物 36,989,757 B / `C6821B1B371ECE9C…`。
5. **校验 jar 内容**：`BOOT-INF/classes/static/` 下**恰好 9 个**静态文件（含两个 SettingsView 资源），无 6-D-3 的旧文件名残留；包含全部 6-D-2 新增类（`OllamaController`、`OllamaExceptionHandler`、`OllamaStatusService`、`OllamaModelSwitchService`、`OllamaModelSyncService`、`OllamaConfigStore`、`OllamaStatusSnapshot`、`InternalOllamaStatus`/`InternalOllamaPrecheck` 等 40 个类文件）。
6. **更新便携包**：`LocalRAG-Portable\app\java\localrag-backend-0.1.0.jar` ← 新 jar（`C18CDC69…` → `C6821B1B…`）；`LocalRAG-Portable\app\launcher\` ← 新 `localrag.ps1` + `ollama-lifecycle.ps1`。
7. **同步便携 Python 后端**（见 §4 发现一）：17 → 19 文件，与仓库 `backend\` 逐文件 SHA 比对 0 差异。
8. **未创建** `LocalRAG-Portable\config\`（便携包出厂不带配置，全部走默认值；配置由用户在部署时创建，或由 Java `/api/ollama/model` 首次持久化时生成）。

---

## 4. 本轮发现并处理的问题（如实披露）

### 发现一：便携包里的 Python 后端停留在 6-C 版本（**已修复**）

- 现象：首次跑场景一时，Java `/api/ollama/status` 返回 200 但
  `connection.state=UNKNOWN`、`errorKind=python_unavailable`、`reason=内部 AI 服务返回 HTTP 404`；
  直连 Python `:8001/internal/health`、`/internal/ollama/status` 均 404。
- 定位：`LocalRAG-Portable\app\python\backend\` 缺少 `ollama_config.py`、`ollama_client.py`，
  `internal_api\app.py`（18,051 B）、`service.py`（20,672 B）、`schemas.py`（5,463 B）、`rag_pipeline.py`（17,486 B）均为 6-C 期版本；
  即 6-D-1 的 Python 改动此前只存在于仓库，没有进入便携包。
- 处理：备份 6-C 版（`.tmp\phase-6-d-4-backup\portable-python-backend-6c\`，17 文件）→ 以仓库 `backend\` 覆盖同步（4 改 2 增）→ 清理 3 个过期 `__pycache__` → 逐文件 SHA 比对 0 差异。
- 复核：同步后同一接口返回 `REACHABLE` / `0.40.21` / 3 个模型 / `qa.ready=true`。
- 结论：属于「任务目标 4/5 的前置缺口」，本轮 MUST 修复；**不是**新增功能，也没有改动任何 Python 源码（只是把仓库里已验收的 6-D-1 代码复制进便携包）。

### 发现二：`mvn package` 不带 `clean` 会把旧静态资源留在 jar 里（已规避）

`pom.xml` 在 `prepare-package` 阶段把 `../frontend/dist` 复制进 `target/classes/static`；
不带 `clean` 时，上一版的文件名（`index-l5U3xEo_.js`、`ChatView-CLthZINk.js`、`DocumentsView-YcxQI-V_.js`）会继续留在 `target\classes\static` 并被一起打进 jar（实测出现 12 个静态文件：9 新 + 3 旧）。
处理：统一改用 `mvn -o -B -DskipTests clean package`，并增加「jar 内静态文件清单核对」作为验收步骤。

### 发现三：任务书配置键名与实现不一致（**需确认，未擅自改键名**）

- 任务书 §3.1 提到 `localrag.ollama.use-proxy`；
- 仓库既有实现（6-D-1 / 6-D-2 已验收）使用 `localrag.ollama.proxy-mode`（`system|direct`）与别名 `localrag.ollama.proxy-enabled`（`true|false`），**不存在 `localrag.ollama.use-proxy` 键**。
- 本轮启动器按**实际实现**读取（`proxy-mode` / `proxy-enabled`），且刻意不复用 `use-proxy` 这一带 `_proxy` 语义风险的旧键名（历史环境变量 `LOCALRAG_OLLAMA_USE_PROXY` 已被 6-D-1 废弃并保留告警 + 系统代理回退）。
- 因 6-D-1 违反 `set_proxy_cfg` 语义会引出 CPython `getproxies()` 陷阱，本轮**不**新增 `use-proxy` 键；如需统一命名，应在后续单独阶段（例如 6-D-5 文档/命名统一）处理，属待用户决策项。

### 发现四：Java `/api/internal/health` 不携带 6-D-1 的配置字段（记录，不阻塞）

Java 的 `InternalHealthResponse`（6-B/6-C 期 DTO）使用 `@JsonIgnoreProperties(ignoreUnknown = true)`，
Python `/internal/health` 在 6-D-1 新增的 `ollama.model` / `proxyMode` / `configValid` 不会被 Java 透传。
因此「环境变量是否真的注入到 Python 子进程」的证据取 **Python 自身的 `/internal/health`**（场景一 / 二均按此验证）。
`/api/internal/health` 的定位是存活与索引计数探针，配置视图的权威入口是 `/api/ollama/status`，故不做改动。

---

## 5. 未执行事项（明确列出，避免误读为已完成）

| 事项 | 状态 | 原因 |
| --- | --- | --- |
| 真实 Ollama 的「由启动器启动（OWNED）」端到端流程 | **NOT TESTED** | 任务书明确「不授权启动/停止真实 Ollama」；仅做 mock 单测 + 占位进程验证判定逻辑 |
| 真实 Ollama 的温和停止（`CTRL_C` / `WM_CLOSE` 是否能让 `ollama serve` 退出） | **NOT TESTED** | 同上；真实实例（PID 11388）全程未被触碰，场景后仍可响应 `/api/version` |
| 交互式弹窗「是否启动 Ollama」的人工点击 | **NOT TESTED** | 无头环境；`Ask-OllamaStart` 代码路径经静态审阅，`-Headless` 自动按 `skip` 处理 |
| 便携包在**另一台干净 Windows 机器**上的复核 | **NOT TESTED** | 本轮只在当前机器以隔离根目录验证（沿用 6-B-2 关于 `msvcp140` 的 PARTIAL 结论） |
| 非回环地址（C-2 / C-3 / C-4）的真实实例联调 | **NOT TESTED** | 逻辑由 mock 单测覆盖；本机无第二台 Ollama 主机 |

---

## 6. 与既有结论的关系（不改判）

- PHASE 5：**PARTIAL**（不变）
- 6-B-1：PARTIAL；6-B-2：PARTIAL（T10 `msvcp140`）；6-B-3：范围内 PASS；6-C：范围内 PASS（61 项）
- 6-D-1：范围内 PASS（Python 517 / 新增 114）；6-D-2：范围内 PASS（Java 352）；6-D-3：范围内 PASS（前端 52）
- 6-D-4：**范围内 PASS**（本报告），其中「真实 Ollama 生命周期」标注 **NOT TESTED**（未授权）
- 未进入 PHASE 6-E，等用户评审。

---

## 7. 相关产物

- 测试报告：`docs\PHASE-6\PHASE-6-D-4-TEST-REPORT.md`
- 步骤记录：`docs\PHASE-6\PHASE-6-D-4-STEP-RECORDS.md`
- 文件清单与 SHA-256：`docs\PHASE-6\PHASE-6-D-4-FILE-INVENTORY-AND-SHA256.md`
- 测试脚本：`.tmp\phase-6-d-4-tests\ollama-lifecycle-mock-tests.ps1`、`verify-scenario1.ps1`、`verify-scenario2.ps1`、`verify-scenario3.ps1`
- 备份：`.tmp\phase-6-d-4-backup\`；隔离构建：`.tmp\phase-6-d-4-build\frontend-dist\`；隔离测试根：`.tmp\phase-6-d-4-test\`
