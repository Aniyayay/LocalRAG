# PHASE 6-C 各阶段实施记录

> 阶段：PHASE 6-C
> 说明：本文件记录本轮**实际执行顺序**、每一步的判定依据，以及实施过程中**发现并修正的缺陷**。
> 凡未真实执行的步骤一律不写入；凡被作废的数据一律说明作废原因。

---

## 0. 总览

| 序号 | 步骤 | 结果 |
| --- | --- | --- |
| S-0 | 前置核查（交付物是否存在、端口/进程基线） | 完成，三件交付物均不存在 |
| S-1 | 编写 `app\launcher\localrag.ps1`（首版） | 完成，661 行 |
| S-2 | 补 UTF-8 BOM + `Parser::ParseFile` 语法检查 + 禁止模式静态扫描 | 0 语法错误；5 类禁止模式均无命中 |
| S-3 | 核对健康检查契约（Python `/internal/health`、Java `/api/health`、配置键） | 发现缺陷 D-1 并修正 |
| S-4 | junction 路径与进程身份可观测性探针 | 通过（junction 路径被 `Get-Process.Path` 保留） |
| S-5 | 建立隔离测试根 + 首次 C-1 预演 | 启动成功，但**证据作废**（见 D-7） |
| S-6 | 发现缺陷 D-2（bat 行尾/编码）、D-3（停止三态）、D-4（停止权限）并修正 | 完成 |
| S-7 | 发现并修正 D-5（无谓 8s 等待）、D-6（管道捕获挂起） | 完成 |
| S-8 | C-1…C-6 + 安全 + C-3 加强 动态测试 | 47/47 PASS |
| S-9 | 界面与批处理真实路径测试（双击等价） | 14/14 PASS |
| S-10 | 以最终制品重跑 S-8（保证结论与制品一一对应） | 47/47 PASS |
| S-11 | 文件度量 / SHA-256 / 与既有阶段一致性核对 | 完成 |

---

## S-0 前置核查

| 检查项 | 结果 |
| --- | --- |
| `LocalRAG-Portable\app\launcher\` 是否存在 | **False**（不存在） |
| `LocalRAG-Portable\start.bat` 是否存在 | **False** |
| `LocalRAG-Portable\stop.bat` 是否存在 | **False** |
| 便携根顶层目录 | `app`、`data`、`logs`、`runtime`、`tmp` |
| `app\java\localrag-backend-0.1.0.jar` | 36,917,506 B（与 6-B-3 报告一致） |
| 8080 | `steamwebhelper` PID 23124 监听 |
| 11434 | `ollama` PID 24180 监听 |
| 8001 / 8081 / 8088 | 空闲 |

结论：需要在 PHASE 6-B-3 产物之上**新增**三个文件，不需要重建运行时、jar、模型或数据。

---

## S-1 编写启动器主体

产出 `LocalRAG-Portable\app\launcher\localrag.ps1`（首版 661 行）。结构见《实施总报告》§2.3。

设计取舍：

1. **单文件**：start/stop/status 共用一个脚本，避免多文件间路径推导不一致；内部动作 `signal` 也放在同一文件，减少交付面。
2. **根目录推导**：`$PSScriptRoot`（`...\app\launcher`）→ 上两级得便携根；不出现任何开发机绝对路径。
3. **端口候选表内置且有序**：`8001,8002,18001,18002,18011` / `8080,8081,8088,18080,28080`，顺序即优先级。
4. **不引入新依赖**：只用 `netstat`、`Get-Process`、`Invoke-WebRequest`、`Start-Process`、`System.Windows.Forms`（Windows 自带）。

---

## S-2 静态检查

| 检查 | 命令/方法 | 结果 |
| --- | --- | --- |
| UTF-8 BOM | 读取前 3 字节 | 首版无 BOM → 已补（PS 5.1 中文必需） |
| 语法 | `[Parser]::ParseFile` | **0 个语法错误** |
| 禁止 `taskkill` | 文本扫描 | 无命中 |
| 禁止按进程名停止（`Stop-Process -Name`） | 文本扫描 | 无命中 |
| 禁止 `Get-NetTCPConnection` | 文本扫描 | 无命中 |
| 禁止给 `PYTHONHOME` 赋值 | 文本扫描 | 无命中（只有"清除"逻辑） |
| 禁止硬编码开发机路径（`<WORK_ROOT>`） | 文本扫描 | 无命中 |
| 关键安全要素存在性 | 文本扫描 | `Test-OwnedRecord`×5、`startTicks`×6、`Get-ListenerPid`×6、`Select-FreePort`×3、`Test-HomepageIdentity`×3、`CloseMainWindow`×1、`Move-Item`×1 |

---

## S-3 健康检查契约核对（发现缺陷 D-1）

实际读取源码确认契约：

| 端点 | 真实返回 | 结论 |
| --- | --- | --- |
| Python `GET /internal/health` | `{"status": "ok"/"degraded", "service": {"name": "localrag-internal-ai", "version": "0.1.0"}, "embedding": {...}, "index": {...}, "ollama": {...}}` | 启动器的 `service.name` 探针正确 |
| Java `GET /api/health` | `{"service": "localrag-backend", ...}`（`HealthController.SERVICE_NAME`） | 探针正确 |
| Java `GET /api/index/status` | `ready` 字段来自 `ReadinessState`（启动恢复完成即为 true），**与 Ollama 无关** | 可作就绪判据 |
| 配置键 | `application.properties`：`localrag.internal-ai.base-url`、`connect-timeout`、`read-timeout` | 启动器传入的 `--localrag.internal-ai.base-url` 正确 |

### 缺陷 D-1：Python 就绪判定错误地依赖 Ollama

- **现象（源码证据）**：`backend/internal_api/service.py` 的 `health()` 中 `ready = embedding["loaded"] and ollama["reachable"]`，`status` 为 `"ok"` 仅当 Ollama 可达；Ollama 不可达时为 `"degraded"`。
- **首版判据**：`status -eq 'ok' -and embedding.loaded -eq $true`。
- **问题**：本阶段**不管理 Ollama**（属 6-D）。若用户机器未启动 Ollama，Python 明明可用却被判"未就绪"，启动器会在等待 180s 后失败——这与"不依赖开发环境/不耦合非本阶段服务"的目标冲突。
- **修正**：就绪判据改为 `embedding.loaded -eq $true`；若同时 `status != 'ok'`，仅打印告警
  `Python 已就绪，但 Ollama 暂不可达（status=...）；启动器不管理 Ollama，继续启动`。
- **验证**：本轮测试环境 Ollama 可达（status=ok），故该分支未被触发；修正是为正确性服务的，不属于"为通过测试而放宽"。

---

## S-4 junction 路径可观测性探针

隔离测试根计划用目录联接复用 977 MB 运行时，但启动器的归属核验要求"记录路径必须在便携根内"。若通过 junction 启动的进程其 `Get-Process.Path` 返回真实目标路径，则核验必然失败、测试方式不成立。

| 探针 | 做法 | 结果 |
| --- | --- | --- |
| junction 启动进程后的路径 | `mklink /J <probe>\runtime <便携根>\runtime`，启动 `<probe>\runtime\python\python.exe` 并读取 `Get-Process.Path` | 返回 **`<EXAMPLE_DRIVE>\...\.tmp\phase-6-c-probe\runtime\python\python.exe`**（保留 junction 路径） |
| 是否以真实路径返回 | 与真实目标路径比较 | 否（`StartsWith(真实根)=False`） |

结论：隔离测试方案可行且与生产语义一致。探针目录事后已删除。

---

## S-5 隔离测试根与首次 C-1 预演

测试根结构（详见《实施总报告》§6）：

```
.tmp\phase-6-c-test\
  runtime      -> junction -> LocalRAG-Portable\runtime
  app\python   -> junction -> LocalRAG-Portable\app\python
  app\java     -> junction -> LocalRAG-Portable\app\java
  app\launcher\localrag.ps1   （文件复制，SHA 与便携根一致）
  start.bat / stop.bat        （文件复制，SHA 与便携根一致）
  data\ tmp\ logs\            （真实独立目录）
```

首次 C-1 预演（通过后台作业执行）输出：

```
端口 8080 被其他程序占用，跳过（不终止该进程）
端口选定：Python=8001，Java=8081
[OK] Python 就绪（PID 22332，embedding.loaded=true）
[OK] Java 就绪（PID 25520，index ready=true）
[OK] 首页五项全部通过（JS：/assets/index-l5U3xEo_.js）
[OK] 启动完成：http://127.0.0.1:8081/
```

state.json 内容正确（status=READY、两端口、两 PID、路径均在测试根内）。**该次数据不作为验收证据**，原因见 D-7。

---

## D-7：首次 C-1 预演证据作废（工具链原因）

- **现象**：预演结束后约 3 分钟，用独立调用查询时 python/java 进程已不存在；随后 C-2 输出 `记录中的进程无法核验（进程已不存在 / 进程已不存在），忽略旧记录` 并重新启动。
- **定位**：测试工具链把每次工具调用包装为作业对象，调用（作业）结束时回收其全部子进程；`job_kill` 与调用超时同样会连带终止子进程。C-1 首次预演是通过后台作业执行的，作业被终止导致服务被回收。
- **处理**：将该次数据标记为"预演、不作证据"；把 C-1…C-6 改为**在一次调用内连续执行**，重新取得正式数据。
- **附带确认**：该现象顺带验证了"陈旧状态记录不会导致误判"——记录虽为 READY 但进程已不存在时，启动器如实报告"无法核验、忽略旧记录"后重新启动，未出现重复实例或端口争用。

---

## S-6 缺陷 D-2 / D-3 / D-4

### 缺陷 D-2：批处理文件行尾为 LF，导致 cmd 解析错乱

- **现象**：测试包装批处理 `run.bat` 执行时报错
  `'文件分开，退出码原样透传' is not recognized as an internal or external command` + `The syntax of the command is incorrect.`（退出码 255），即 `rem` 注释行被截断后当作命令执行。
- **定位**：文件由编辑器以 **LF** 行尾写入，且内容含中文、并在第 2 行执行了 `chcp 65001`；cmd 在切换代码页后按字节偏移继续读取，遇到 LF 行尾时解析错位。
- **三变体对照实验**（均为 CRLF 时的结果）：

  | 变体 | 行尾 | 编码 | 是否 `chcp 65001` | 解析 | 中文显示 |
  | --- | --- | --- | --- | --- | --- |
  | A | CRLF | UTF-8 无 BOM | 是 | 正常 | 正常 |
  | B | CRLF | GBK(936) | 否 | 正常 | 当前控制台为 65001 时乱码 |
  | C | CRLF | 纯 ASCII | 是 | 正常 | —（无中文） |

- **修正**：`start.bat`、`stop.bat` 全部改为 **CRLF + UTF-8(无 BOM) + `chcp 65001`**（变体 A），并做"把真正启动行替换为 `echo`"的解析自检：

  ```
  --- start.bat ---  LAUNCH_ACTION= PARSE_OK  退出码: 0
  --- stop.bat  ---  LAUNCH_ACTION= PARSE_OK  退出码: 0
  ```

  同时确认修正前后度量：`start.bat` 504 B（19 个独立 LF）→ **546 B（19 个 CRLF，0 个独立 LF）**；`stop.bat` 301 B（12 个独立 LF）→ **404 B（13 个 CRLF，0 个独立 LF）**。
- **影响面**：这是一个**会导致双击完全不可用**的缺陷，若不修正，用户双击 `start.bat` 只会看到一闪而过的报错。

### 缺陷 D-3：停止流程把"进程已不存在"当成失败

- **现象**：早期版本中，若服务在上次运行中已被外部终止（记录仍在），`stop` 会输出"部分服务未能停止"并把状态写成 `FAILED`。
- **问题**：对用户而言"进程已经不在了"就是"已停止"，报失败既不准确，也让状态文件长期停在 `FAILED`。
- **修正**：`Stop-RecordSafely` 改为三态返回：
  - `stopped`：身份已核验并停止成功
  - `gone`：进程已不存在（视为已停止，输出 `[OK]`）
  - `failed`：已核验但未能停止，或身份无法核验（不停止、不谎报）
  
  `Invoke-Stop` 仅在出现 `failed` 时保留状态记录并返回 1；`stopped`/`gone` 均清空记录、返回 0。

### 缺陷 D-4：子上下文无法 `Stop-Process`，停止方式改为控制台事件

- **现象**：在沙箱中以 `cmd → powershell.exe` 链执行 `stop` 时：
  ```
  Java：停止 PID 12028（身份已核验）
  [WARN] Java：停止失败：Cannot stop process "java (12028)" ... Access is denied
  ```
  同一批 PID 由工具直接派生的主上下文 `Stop-Process` 却可以停止。
- **定位实验**（逐步排除，均有实测）：

  | 实验 | 结论 |
  | --- | --- |
  | 主上下文启动 python 再 `Stop-Process` | 成功 |
  | 经 `powershell.exe` 中间层启动、主上下文停止 | 成功 |
  | 子上下文启动 python 并在**同一调用内**停止 | 成功（`P1 Stop-Process OK`） |
  | 子上下文停止**其它调用**留下的 python/java | 失败（`拒绝访问`） |
  | 伪造记录指向 Ollama / steamwebhelper | 身份核验拒绝（进程名不符），未尝试停止 |

  即：**子上下文对非本调用创建的进程缺少 `PROCESS_TERMINATE` 权限**（受限令牌所致），属本机测试沙箱限制。
- **修正（同时是设计改进）**：停止改为"**温和优先**"三级策略，正常路径不依赖 `TerminateProcess`：
  1. 内部助手进程 `localrag.ps1 signal -TargetPid <pid>`：`FreeConsole` → `AttachConsole(pid)` → `SetConsoleCtrlHandler(NULL, true)`（自身忽略 CTRL_C）→ `GenerateConsoleCtrlEvent(CTRL_C)`，随后轮询最多 8s；
  2. 仍未退出 → `GetConsoleWindow()` + `PostMessage(WM_CLOSE)`，等价"关闭控制台窗口"，进程收到 `CTRL_CLOSE_EVENT`；
  3. 仍未退出 → `CloseMainWindow`（仅当有主窗口）+ `Stop-Process -Force`。
- **验证效果**：停止耗时从"失败"变为 7.2s / 18.4s / 18.5s（视是否触发第 2 级），退出码 0，端口释放，数据库无 `-journal` / `-wal` 残留，`PRAGMA integrity_check` = `ok`。
- **附带收益**：该策略在真实用户环境中同样更安全——优先让进程自己收尾，而不是直接终止。

---

## S-7 缺陷 D-5 / D-6

### 缺陷 D-5：对控制台型进程调用 `CloseMainWindow` 后无谓等待 8 秒

- **现象**：python/java 无主窗口，`CloseMainWindow()` 恒返回 false，随后的 8 秒等待纯属浪费，使停止耗时被拉长。
- **修正**：先判断 `MainWindowHandle -ne [IntPtr]::Zero`，只有存在主窗口才走"关窗"分支；轮询间隔由 400ms 降为 300ms。

### 缺陷 D-6：测试包装层的管道捕获导致工具调用挂起

- **现象**：以 `& powershell.exe ... | Tee-Object` 或 `$out = & powershell.exe ...` 方式捕获启动器输出时，启动器输出完整打印后调用**长期不返回**，最终超时（并连带回收子进程）。
- **定位**：被启动的服务进程继承了该管道句柄，管道不出现 EOF，捕获方永远等不到结束。
- **修正**：测试包装改为 `Start-Process` + **文件重定向**（`> out.txt 2> err.txt`），完全不经管道；`Start-Process` 直接执行 `run.bat` 还能可靠取得退出码（`cmd /c ...` 方式在本沙箱下退出码为空）。
- **附带发现**：`Start-Process -NoNewWindow -RedirectStandardOutput` 组合在本沙箱下 `ExitCode` 读不到（`$p.ExitCode` 为空），因此正式测试统一用 `Start-Process -FilePath <bat> -WindowStyle Hidden -PassThru` + `WaitForExit`。

---

## S-8 生命周期动态测试（正式数据）

一次调用内连续执行，输出写入 `logs\phase-6-c-dynamic-test.txt`（9,681 B / 155 行）。结果 **47 PASS / 0 FAIL**。逐项数值见《PHASE-6-C-DYNAMIC-TEST-REPORT.md》。

关键断言与实测：

| 断言 | 实测 |
| --- | --- |
| C-1 启动耗时 | 13.5 s（Python+Java+首页五项） |
| C-1 端口协商 | 8080 被占用 → Java=8081；Python=8001 |
| C-1 首页 D-8 | ①200=True ②CT=True ③app-name=True ④id-app=True ⑤js=True，935 B，`/assets/index-l5U3xEo_.js` |
| C-2 复用 | 退出码 0，1.0 s，instanceId 与 PID 均未变，python/java 进程各 1 个 |
| C-4 停止 | 退出码 0，18.6 s，两进程退出、两端口释放、状态 STOPPED 且记录清空 |
| C-4 数据安全 | `data\` 仅 `localrag.db`（无 `-journal`/`-wal`） |
| C-5 再次启动 | 退出码 0，14.2 s，新 instanceId，首页五项通过 |
| C-6 重复停止 | 第一次 18.7 s 退 0；第二次 0.5 s 退 0（"无记录，跳过"） |
| 安全测试 | 伪造记录 → 退出码 1，Ollama(24180)、steamwebhelper(23124)、11434、8080 全部存活 |
| C-3 加强 | 人为占用 8001+8081 → 自动改用 **8002 / 8088**，新端口首页五项通过，占位进程存活 |

---

## S-9 界面与批处理真实路径测试

输出写入 `logs\phase-6-c-ui-test.txt`（1,376 B / 29 行）。结果 **14 PASS / 0 FAIL**。

| 断言 | 实测 |
| --- | --- |
| `start.bat` 已拉起轻量窗口 | 等待 20 s 后窗口标题 **「LocalRAG 已启动」**（PID 30080） |
| 启动后状态/端口/首页 | READY；python=6868/8001、java=28076/8081；首页 200 / 935 B |
| 关闭窗口后服务继续运行 | python、java 均存活，首页仍 200 |
| `stop.bat` 已拉起结果窗口 | 等待 19.2 s 后窗口标题 **「LocalRAG 停止结果」** |
| 停止后 | 两进程退出、端口全释放、状态 STOPPED、Ollama 存活 |

该测试同时验证了"关窗不停服"这一交互语义（关闭窗口进程后服务不受影响）。

---

## S-10 以最终制品重跑

S-8 执行后，为把停止提示语从笼统的"已停止"改为准确的"进程已停止（未使用强制终止）"，对启动器做了一次**文字级**修改（36,290 B / 763 行 / `D87AEFBE273A337D…`）。为保证"报告结论 = 最终制品行为"，**重跑了整套 S-8**：

- 便携根与测试根三件制品 SHA-256 逐一致（`D87AEFBE` / `FFE3864A` / `BBE1A07A`）；
- 重跑结果同样 **47 PASS / 0 FAIL**，证据文件为最终版本。

S-8 首次执行数据与本次一致（同为 47/0），仅日志中的停止提示措辞不同；报告一律以最终制品数据为准。

---

## S-11 一致性与度量核对

| 项 | 值 |
| --- | --- |
| `start.bat` | 546 B / 19 行 / `FFE3864AFA6C4AA705C2F494A800A3BE0D1E7201ABBE373F4CCBACC0C5191AA3` |
| `stop.bat` | 404 B / 13 行 / `BBE1A07A9833DFBEB1EFDFE72298DA0C3F14B9F0F520361294C1332008B70B78` |
| `app\launcher\localrag.ps1` | 36,290 B / 763 行 / `D87AEFBE273A337DBF9B66787AFB53CC2D3E313883E31B300B0A84B112665CBF` |
| jar / 数据 / 前端 / pom / 开发脚本 | 与 PHASE 6-B-3 完全一致（详见《实施总报告》§8） |

---

## 12. 未执行的步骤（如实声明）

| 事项 | 原因 |
| --- | --- |
| 在干净机（无 Python/Java/Ollama）上双击验收 | 属 PHASE 6-E，本阶段不做 |
| 在 `LocalRAG-Portable\` 真实目录内启动停止 | 会写入/改动 B-3 的 `data\localrag.db`（SHA `5BB0AD10…` 为 B-3 证据），故改在隔离根以**逐字节相同**的制品验证；便携根数据本轮保持零改动 |
| 整包复制到含中文与空格的路径后双击 | 属 PHASE 6-E；本轮仅沿用 6-B-3 的 junction 路径兼容结论 |
| 验证 Java 侧 shutdown hook 是否执行 | 日志中未观察到 Spring/JVM 关闭日志，无法确认是否执行；见《已知限制》L-4 |
