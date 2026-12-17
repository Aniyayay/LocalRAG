# PHASE 6-C 实施总报告（便携版一键启动/停止启动器）

> 阶段：PHASE 6-C
> 结论：**PASS（范围内）**
> 编写时间：2026-12-13
> 动态测试：61 项检查全部通过（生命周期 47 项 + 界面/批处理真实路径 14 项），0 项失败
> 关联：`PHASE-6-C-PREPARATION-AND-SCRIPT-AUDIT.md`、`PHASE-6-C-DYNAMIC-TEST-REPORT.md`、`PHASE-6-C-FILE-INVENTORY-AND-SHA256.md`

---

## 1. 结论

在 PHASE 6-B-3 已完成的便携应用之上，新增三个交付文件，实现了"双击启动 / 双击停止"：

| 交付文件 | 作用 | 大小 | 行数 | SHA-256（前 16 位） |
| --- | --- | --- | --- | --- |
| `LocalRAG-Portable\start.bat` | 双击启动入口 | 546 B | 19 | `FFE3864AFA6C4AA7` |
| `LocalRAG-Portable\stop.bat` | 双击停止入口 | 404 B | 13 | `BBE1A07A9833DFBE` |
| `LocalRAG-Portable\app\launcher\localrag.ps1` | 启动器主体（start/stop/status） | 36,290 B | 763 | `D87AEFBE273A337D` |

三条硬性要求逐条落实：

| 要求 | 落实方式 | 验证 |
| --- | --- | --- |
| 双击启动/停止 | `start.bat` / `stop.bat` → 后台 `powershell.exe -File localrag.ps1 <action>` → WinForms 轻量窗口显示结果 | 界面测试 14/14 PASS；窗口标题实测为「LocalRAG 已启动」/「LocalRAG 停止结果」 |
| 不依赖开发环境 | 根目录由脚本自身位置推导（`app\launcher` → 上两级）；零开发机绝对路径；只用 `runtime\python`、`runtime\java`、`app\*`、`data\`、`tmp\`、`logs\` | 在**与便携根不同的隔离目录**中运行成功即证明无硬编码路径 |
| 不误操作他人程序 | 不按端口/进程名终止；`PID + 进程名 + 创建时间(±2s) + 完整路径 + 路径必须在便携根内` 五重核验；冲突端口只跳过；伪造记录被拒绝 | 安全测试 4/4 PASS（伪造记录指向 Ollama 与 steamwebhelper，两者均存活） |

**范围内 PASS**：本阶段不涉及 Ollama 管理（6-D）与干净机验收（6-E），相关能力不在判定范围。

---

## 2. 交付物说明

### 2.1 `start.bat`

```
@echo off
chcp 65001 >nul                 ← 中文控制台输出
setlocal
title LocalRAG
set "PS1=%~dp0app\launcher\localrag.ps1"
if not exist "%PS1%" ( ... pause & exit /b 1 )
where powershell.exe >nul 2>nul  ← 检查 Windows PowerShell 存在
start "" powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File "%PS1%" start
exit /b 0
```

要点：

1. `start "" powershell.exe ...` 使批处理**自身控制台立即退出**，只留下 PowerShell 拉起的轻量窗口——用户看到的是"一个状态窗口"，而不是黑底控制台。
2. 找不到启动器或找不到 PowerShell 时**暂停并给出中文提示**，不会静默失败。
3. 文件使用 **CRLF 行尾 + UTF-8(无 BOM) + `chcp 65001`**（原因见《实施记录》缺陷 D-2）。

### 2.2 `stop.bat`

与 `start.bat` 同构，仅最后一行动作改为 `stop`。停止结果同样以轻量窗口呈现。

### 2.3 `app\launcher\localrag.ps1`

单文件启动器，24 个函数，分三层：

| 层 | 函数 | 说明 |
| --- | --- | --- |
| 基础 | `Say`、`Initialize-Dirs`、`New-Stamp`、`Get-ListenerPid`、`Get-ProcIdentity`、`Wait-PortState`、`Get-Http` | 输出、目录、端口/进程/HTTP 查询（全部带超时，不抛异常） |
| 判定 | `Test-LocalRagPort`、`Select-FreePort`、`Test-OwnedRecord`、`Test-Prerequisites`、`Wait-ServiceReady`、`Test-HomepageIdentity` | 项目专属端口探针、端口协商、归属核验、前置检查、就绪等待、D-8 首页五项 |
| 动作 | `Start-PythonService`、`Start-JavaService`、`Stop-RecordSafely`、`Invoke-Start`、`Invoke-Stop`、`Invoke-Status`、`Show-StatusWindow`、`Invoke-ConsoleSignal` | 启停主体、状态输出、WinForms 窗口、内部控制台信号助手 |

参数：`-Action start|stop|status|signal`（`signal` 为内部动作，不对外）、`-Headless`（不显示窗口，自动化测试用）、`-NoBrowser`（不打开浏览器）、`-TargetPid`（`signal` 专用）。

---

## 3. 启动流程（实现与 PHASE 6-A §7 状态机一致）

```
start.bat
  └─ powershell.exe -File localrag.ps1 start
       ├─ 1. Initialize-Dirs：创建 data\ uploads\、tmp\svc|hf|torch\、logs\
       ├─ 2. Test-Prerequisites：python.exe / java.exe / backend 代码 / BGE 模型 / jar / data 目录
       │      └─ 缺任一 → 逐条中文报错 → 退出码 1（不启动任何进程）
       ├─ 3. 已有实例判定（幂等）
       │      └─ state.json 中 python 与 java 记录均通过五重核验 且 状态 READY 且 首页五项通过
       │           → 打印"复用，不重复启动" → 打开浏览器 → 退出码 0
       ├─ 4. 端口协商（D-3）
       │      Python 候选 8001,8002,18001,18002,18011
       │      Java   候选 8080,8081,8088,18080,28080
       │      空闲 → 直接采用（不发探针）
       │      已占用 → 项目专属探针：/internal/health 的 service.name=localrag-internal-ai
       │                              /api/health 的 service=localrag-backend
       │           ├─ 是本项目实例 → 中止并提示（绝不并存）
       │           └─ 是他人程序   → 告警跳过（绝不终止）
       ├─ 5. 写 STARTING 状态（含 instanceId、两个端口）
       ├─ 6. 启动 Python：runtime\python\python.exe -m uvicorn backend.internal_api.app:app --host 127.0.0.1 --port <py>
       │      cwd=app\python，PYTHONPATH=app\python，TEMP/TMP/HF_HOME/TORCH_HOME 指向 tmp\，显式清除 PYTHONHOME
       │      等待就绪：/internal/health 中 embedding.loaded=true（上限 180s）
       │      记录监听进程身份 → 写状态 → 打印端口/PID
       ├─ 7. 启动 Java：runtime\java\bin\java.exe -jar app\java\*.jar
       │      --server.port=<java> --server.address=127.0.0.1
       │      --localrag.database.path=<root>\data\localrag.db
       │      --localrag.documents.storage-path=<root>\data\uploads
       │      --localrag.internal-ai.base-url=http://127.0.0.1:<py>
       │      等待就绪：/api/health 200 且 /api/index/status ready=true（上限 180s）
       ├─ 8. D-8 首页五项校验（全通过才继续）
       │      ① GET / → 200  ② Content-Type 含 text/html  ③ 含 <meta name="application-name" content="LocalRAG">
       │      ④ 含 id="app"  ⑤ /assets/*.js 引用的 JS 资源 200
       ├─ 9. 写 READY 状态（url、两个日志路径）→ 打开默认浏览器 → 退出码 0
       └─ 10. 关闭轻量窗口：不停止服务（提示语明示"关闭本窗口不会停止服务；需要停止请双击 stop.bat"）
```

失败回滚：任一阶段失败都把状态写为 `FAILED` + `lastError`，并按**身份核验**只回收本次启动的进程，不触碰他人进程。

---

## 4. 停止流程

```
stop.bat
  └─ powershell.exe -File localrag.ps1 stop
       ├─ 1. 读状态；无记录 → 打印"没有状态记录"→ 退出码 0（幂等，不报错）
       ├─ 2. 先 Java 后 Python（Java 依赖 Python 内部服务）
       │      Stop-RecordSafely：
       │        a. 进程不存在            → 'gone'（视为已停止，不报失败）
       │        b. 五重核验不通过        → 'failed'（不停止、不谎报成功）
       │        c. 通过 → 分级停止：
       │             ① 内部助手进程 localrag.ps1 signal -TargetPid <pid>
       │                  FreeConsole → AttachConsole(pid) → 忽略自身 CTRL_C
       │                  → GenerateConsoleCtrlEvent(CTRL_C)（Python=SIGINT，uvicorn 可正常收尾）
       │                  → 轮询最多 8s；仍未退出 → 对控制台窗口 PostMessage(WM_CLOSE)
       │                    （等价"关闭控制台窗口"，进程收到 CTRL_CLOSE，比 TerminateProcess 安全）
       │             ② 仍未退出 → CloseMainWindow（仅当有主窗口）→ Stop-Process -Force
       │             ③ 全部失败 → 'failed'
       │      每步之后等待端口释放（上限 15s）
       ├─ 3. 全部 'stopped'/'gone' → 状态写 STOPPED 并**清空 python/java/url 记录**
       │      任一 'failed'      → 状态写 FAILED 并**保留记录**（便于排障与再次停止）
       └─ 4. 打印"未触碰 Ollama 及其他程序"→ 退出码 0 / 1
```

关键设计点：

1. **不按端口、不按进程名停止**——只按"身份核验通过的 PID"停止。
2. **优先温和停止**：控制台事件 → 关闭控制台会话 → 强制结束，共三级；正常路径不出现强制终止。
3. **幂等**：重复停止退出码 0，输出"无 Java/Python 记录，跳过"，不产生任何危险错误。
4. **陈旧记录自愈**：进程已不存在时按"已停止"处理并清空记录，下次启动不会被旧 PID 误导。

---

## 5. 状态文件

路径：`<便携根>\logs\launcher-state.json`（UTF-8，原子写入：先 `.tmp` 再 `Move-Item -Force`）

```json
{
  "version": 1,
  "status": "READY",                     // STARTING / READY / FAILED / STOPPED
  "instanceId": "45220f9845c5482f869d98bf18f1c2d4",
  "startedAt": "2026-12-13T18:02:11.1234567+08:00",
  "updatedAt": "2026-12-13T18:02:25.7654321+08:00",
  "python": { "pid": 27704, "name": "python",
              "path": "...\\phase-6-c-test\\runtime\\python\\python.exe",
              "startTicks": 639327524538703836, "port": 8001,
              "launcherPid": 27704, "log": "...\\logs\\python-20261213-180211.log" },
  "java":   { "pid": 6132,  "name": "java",
              "path": "...\\phase-6-c-test\\runtime\\java\\bin\\java.exe",
              "startTicks": 639327524621243872, "port": 8081,
              "launcherPid": 6132, "log": "...\\logs\\java-20261213-180220.log" },
  "pyPort": 8001, "javaPort": 8081,
  "url": "http://127.0.0.1:8081/",
  "logs": { "python": "...", "java": "...", "state": "..." },
  "lastError": null
}
```

`startTicks` 为进程创建时间的 UTC Ticks，用于识别 **PID 复用**：即使 PID 相同，只要创建时间偏差超过 2 秒（20,000,000 ticks）即判定"不是同一个进程"。

---

## 6. 测试隔离方案（不污染 PHASE 6-B-3 数据）

| 项 | 做法 |
| --- | --- |
| 测试根 | `D:\GraduationProject\LocalRAG\.tmp\phase-6-c-test\` |
| `runtime\`、`app\python\`、`app\java\` | **目录联接（junction）**指向便携根同名目录——只读复用 977 MB 运行时与代码，避免复制 |
| `app\launcher\`、`start.bat`、`stop.bat` | **文件复制**（与便携根 SHA-256 完全一致，逐字节等价） |
| `data\`、`tmp\`、`logs\` | **真实独立目录**（空库从 40,960 B 起建） |
| 便携根 `data\localrag.db` | 全程未被访问：大小 40,960 B 与 SHA-256 `5BB0AD10…` 测试前后一致 |

联接可用的关键前提已实测：通过 junction 路径启动的进程，`Get-Process.Path` 返回的是**启动时使用的 junction 路径**（而非真实目标路径），因此"记录路径必须位于便携根内"的核验在测试根下同样成立（实测通过）。

---

## 7. 验证结果摘要

| 测试集 | 检查项 | PASS | FAIL | 证据文件 |
| --- | --- | --- | --- | --- |
| 生命周期（C-1…C-6 + 安全 + C-3 加强） | 47 | 47 | 0 | `.tmp\phase-6-c-test\logs\phase-6-c-dynamic-test.txt` |
| 界面与批处理真实路径（双击等价） | 14 | 14 | 0 | `.tmp\phase-6-c-test\logs\phase-6-c-ui-test.txt` |
| **合计** | **61** | **61** | **0** | — |

单项与验收的对应关系见《PHASE-6-C-ACCEPTANCE-MAPPING.md》，逐条实测数据见《PHASE-6-C-DYNAMIC-TEST-REPORT.md》。

---

## 8. 与既有阶段的一致性

| 项 | 断言 | 结果 |
| --- | --- | --- |
| 业务代码零改动 | `backend\*.py`、`java-backend\src\**` 本轮未修改 | 一致 |
| 打包产物零改动 | `app\java\localrag-backend-0.1.0.jar` = 36,917,506 B / `C18CDC69B298E679…` | 一致（与 6-B-3 相同） |
| 前端零改动 | `frontend\index.html` = 836 B / `8A4B62323A53BFF2…` | 一致（与 6-B-3 相同） |
| 构建配置零改动 | `java-backend\pom.xml` = 3,275 B / `12AF32ED4BDC2DF1…` | 一致（与 6-B-3 相同） |
| 开发脚本零改动 | `scripts\localrag.ps1` = 28,742 B / `1EFA999EAD20E29D…` | 一致 |
| 运行时零改动 | `runtime\python`、`runtime\java` 未增删文件 | 一致 |
| B-3 数据零改动 | 便携根 `data\localrag.db` = 40,960 B / `5BB0AD10…` | 一致 |

---

## 9. 本阶段不覆盖的范围（如实声明）

| 事项 | 归属 |
| --- | --- |
| Ollama 探测/启动/停止/模型检查 | PHASE 6-D |
| 干净机（无 Python/Java/Ollama）验收 | PHASE 6-E |
| `msvcp140.dll` 等 VC++ 运行库依赖核验 | PHASE 6-E（6-B-2 T10 遗留） |
| 整包中文+空格路径下的双击验收 | PHASE 6-E（本轮仅做 junction 内的路径兼容抽查） |
| LICENSES / VERSION 等发布材料 | PHASE 6-E |
| 开机自启、托盘常驻、多实例并存 | 未纳入项目范围 |
