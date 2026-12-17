# PHASE 6-E-1 测试报告：部署问题修复验证

- 日期：2026-12-15（单代理顺序执行，未创建子代理）
- 隔离方式：`.tmp\phase-6-e-1-workspace\` 下两个隔离测试根
  - `test root 含空格\`（路径含空格，验证 R-4）
  - `test-root-plain\`（无空格回归）
  - 两者 `runtime\`、`app\java\`、`app\python\` 均为**目录联接**指向 `LocalRAG-Portable\`（不复制 1.05 GB，不修改便携包）
  - 两者 `config\localrag.properties` = `base-url=http://127.0.0.1:1`（不可达）、`model=qwen2.5:7b`、`proxy-mode=direct`；启动一律 `-Headless -NoBrowser -OllamaDecision skip` → **不触碰用户 Ollama（本轮期间 PID 3960）**
- 真实 Ollama：`ollama app` 20872 / `ollama` 3960，端口 11434，`/api/version` = 0.40.21；**全程未被启动、停止、改配置**
- 结论：**范围内 PASS**；未验证项在 §4 逐条列出（不得由此推导"部署已可交付"）

---

## 一、测试汇总

| 编号 | 测试 | 结果 |
| --- | --- | --- |
| T-1 | `Quote-ProcArg` 行为单测（从 `patched\localrag.ps1` 的 AST 抽取真实函数体执行） | **PASS**（3 断言 + 5 组展示，见 §2.1） |
| T-2 | 含空格路径 verify 周期（start → 21 项检查 → stop → 7 项检查） | **PASS 28 / FAIL 0** |
| T-3 | 无空格路径 verify 周期（同上，回归） | **PASS 28 / FAIL 0** |
| T-4 | Ollama 生命周期 mock 单测（`ollama-lifecycle.ps1`） | **PASS 72 / FAIL 0** |
| T-5 | 进程归属与停止保护回归（占位进程，4 条判定分支） | **PASS 16 / FAIL 0** |
| T-6 | Java 单元测试 `mvn -o -B test` | **Tests run 357 / Failures 0 / Errors 0 / Skipped 1，BUILD SUCCESS**（基线 352 + 新增 5 项 BOM） |
| T-7 | 干净 Windows（无 VC 运行库）`import torch/pymupdf` 实测 | **NOT TESTED** |
| T-8 | BOM 修复端到端（打包后 jar） | **NOT TESTED**（未 `mvn package`；仅单元测试） |
| T-9 | 真实 Ollama OWNED 启动/温和停止、模型切换 | **NOT TESTED**（需单独授权） |

---

## 二、逐项明细

### 2.1 T-1 `Quote-ProcArg` 行为单测（PASS）

- 目的：验证修复函数对「含空格/含引号/空值」的参数能正确加引号，对普通参数不改写。
- 做法：用 `[System.Management.Automation.Language.Parser]::ParseFile` 解析 `patched\localrag.ps1`，
  找到 `FunctionDefinitionAst` 名为 `Quote-ProcArg` 的节点并 `Invoke-Expression` 其真实定义，
  再以测试值调用（**测的是真实文件里的代码，不是复制的副本**）。
- 结果：

| 输入 | 输出 |
| --- | --- |
| `abc` | `abc`（原样，不加引号） |
| `C:\a b\c.txt` | `"C:\a b\c.txt"` |
| `a<TAB>b` | `"a<TAB>b"` |
| `a"b` | `"a\"b"`（内部双引号按 Windows 命令行规则转义） |
| 空字符串 | 空字符串 |

- 断言：plain / space / quote 三条全过 → **PASS**。

### 2.2 T-2 含空格路径 verify 周期（PASS 28 / FAIL 0）

- 命令：`powershell.exe -File scripts\02-launcher-cycle.ps1 -Root "<...>\test root 含空格" -Label fix-space -Mode verify`
- 启动（exit=0，18.1 s）关键输出：

```
  便携根目录：D:\GraduationProject\LocalRAG\.tmp\phase-6-e-1-workspace\test root 含空格
  端口选定：Python=8001，Java=8080
  Python 的 Ollama 环境变量：BASE_URL=http://127.0.0.1:1 MODEL=qwen2.5:7b PROXY_MODE=direct PROXY_ENABLED=false
  [OK]   Python 就绪（PID …, embedding.loaded=true）
  [OK]   Java 就绪（PID …，index ready=true）
  [OK]   首页五项全部通过（JS：/assets/index-BswM-kc-.js）
  [WARN] Ollama：用户选择不启动 Ollama；问答将不可用，但应用与文档管理照常可用
  [OK]   启动完成：http://127.0.0.1:8080/
```

- 21 项启动检查全部 PASS：`start 退出码=0`、`状态 READY`、`state.java/python 记录存在`、两个端口监听中、两个进程存在且记录路径以测试根开头（含空格路径）、`/api/health 200`、`/api/index/status ready=true`、Python `/internal/health 200 (degraded)` + `embedding.loaded=true` + `ollama.reachable=false`、`/api/ollama/status 200` + `reachable=false` + `qa.ready=false`、**Ollama 记录为 `NONE`**（未启动 Ollama）、`首页 200`、`首页含 application-name=LocalRAG`。
- 停止（exit=0，19.1 s）：`Java：进程已停止（未使用强制终止）` → 端口 8080 释放 → `Python：进程已停止（未使用强制终止）` → 端口 8001 释放 → `Ollama：记录状态为 NONE，不归本应用管理，不停止`。
- 7 项停止检查全部 PASS：`stop 退出码=0`、`状态 STOPPED`、java/python 记录清空、两个端口已释放、**Java/Python 进程均已退出（残留 PID=无）**。
- 证据文件：`.tmp\phase-6-e-1-workspace\test-output\fix-space-summary.txt`（4,071 B）与同名 `-start/stop.out.txt`、服务日志副本 `fix-space-svc-*`。

### 2.3 T-3 无空格路径 verify 周期（PASS 28 / FAIL 0）

- 同 T-2 流程，根为 `test-root-plain`（无空格），`fix-plain-summary.txt`（4,043 B）。
- 结论：修复后既能在含空格路径工作，也没有破坏无空格路径（无回归）。

### 2.4 T-4 Ollama 生命周期 mock 回归（PASS 72 / FAIL 0）

- 脚本：`.tmp\phase-6-e-1-workspace\tests\ollama-lifecycle-mock-tests.ps1`（从 `.tmp\phase-6-d-4-tests\` **复制**后只改两处路径：点源目标改为工作区的 `patched\ollama-lifecycle.ps1`，临时目录改为工作区 `test-output\mock-tmp-*`；原文件未改）。
- 结果：`==== 汇总：PASS=72  FAIL=0 ====`（配置读取 / 解析与冲突 / 环境变量映射 / 地址分类 / 计划矩阵 / 归属核验 / 可停止判定 七组）。
- 说明：`ollama-lifecycle.ps1` 本轮**未改动**（`5920D64B…`），本项用于确认启动器改动没有影响既有纯函数行为。

### 2.5 T-5 进程归属与停止保护回归（PASS 16 / FAIL 0）

- 脚本：`tests\verify-ownership-scenario3.ps1`（从 6-D-4 场景三**复制**并把 `$Test` 改为本轮含空格隔离根，从而顺带验证修补后的启动器在含空格路径下的 `stop` 链路）。
- 结果（占位进程为 `powershell.exe -Command Start-Sleep 300`，**不是 Ollama**）：

| 分支 | 结果 |
| --- | --- |
| 3-A 记录名称 `ollama` 与实际进程 `powershell` 不符 | 拒绝停止（日志「身份核验未通过：进程名不符」），占位进程存活，记录被清空 |
| 3-C 地址分类 C-3（远程） | 拒绝停止（日志「地址分类 C-3 不允许关闭」），占位进程存活 |
| 3-D 记录 PID 已不存在 | 判定 `gone`（「进程已不存在（视为已停止）」），占位进程未被牵连 |
| 3-B 身份完全一致 | 允许温和停止（「身份核验通过，仅温和停止」），**结果 kept（温和停止未生效 → 保留进程、不强制结束）**，状态仍为 `STOPPED`、`ollama` 记录保留为 `OWNED` |
| 真实 Ollama 影响 | PID 仍为 3960、`/api/version` 仍 `{"version":"0.40.21"}` |

- 说明：3-B 的 `kept` 是既有安全策略（对占位 `powershell.exe` 的 CTRL_C/关闭控制台会话未生效时不强制结束），与 6-D-4 结果一致；**对真实 `ollama serve` 的温和停止效果仍属未验证**。

### 2.6 T-6 Java 单元测试（Tests run 357 / 0 失败 / 0 错误 / 1 跳过，BUILD SUCCESS）

- 命令：`cd java-backend; mvn -o -B test`
- 关键行：

```
[INFO] Running com.localrag.service.OllamaConfigStoreBomTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0 -- in com.localrag.service.OllamaConfigStoreBomTest
[INFO] Tests run: 19, Failures: 0, Errors: 0, Skipped: 0 -- in com.localrag.service.OllamaConfigStoreTest
[WARNING] Tests run: 1, Failures: 0, Errors: 0, Skipped: 1 -- in com.localrag.RealPythonIntegrationTest
[INFO] Tests run: 357, Failures: 0, Errors: 0, Skipped: 1
[INFO] BUILD SUCCESS
```

- 基线对比：改前 352 项；改后 357 项（+5 BOM 测试），无回归；`RealPythonIntegrationTest` 照旧跳过（1 项，属既有限制）。
- 过程中出现的两条 ERROR 日志（`StartupRecoveryService 启动恢复失败`、`OllamaModelSwitchService 模型切换失败且回滚失败`）是**既有测试用例刻意构造的失败路径日志**，对应测试本身 `Failures: 0`（6-D-2 报告已记录同样现象）。

---

## 三、缺陷复现证据（修复前）

| 证据 | 内容 | 位置 |
| --- | --- | --- |
| Java stderr | `Error: Unable to access jarfile D:\GraduationProject\LocalRAG\.tmp\phase-6-e-1-workspace\test` | `test root 含空格\logs\java-20261215-210614.err.log`（95 B，6-E-1 中断前那次运行） |
| 启动器状态 | `status=FAILED`、`lastError=Java 未就绪`、`start_sec=237.3`、`javaPid=0` | `test-output\repro-orig-space-summary.txt`（1,971 B） |
| 启动 stdout | `Java 启动中（launcher PID …，端口 8080）` 之后 180 s 内未就绪 | `test-output\repro-orig-space-start.out.txt` |

修复后同一隔离根：Java 在 **18.1 s 内就绪**，`/api/index/status ready=true`。

---

## 四、未测试项（NOT TESTED，不得省略）

| # | 项 | 原因 | 建议 |
| --- | --- | --- | --- |
| 1 | 干净 Windows（无 VC++ 2015-2022 x64 运行库）下 `import torch` / `import pymupdf` | 无干净环境；本轮只有 PE 静态推断 + 开发机对照 | E-4 干净机验收；或先做最小验证（干净 VM 里跑 `python -c "import torch, pymupdf"`） |
| 2 | BOM 修复的**端到端**行为（带 BOM 的 `config\localrag.properties` → `/api/ollama/status` 的 `*Source=file`） | 未 `mvn package`，便携 jar 仍是 `C6821B1B…`（未含修复） | E-2 重打包后复验 |
| 3 | 含空格路径下的**工具/停止助手**全链路（本轮已通过启动器自身的 stop 验证；`signal` 助手在含空格路径下的独立调用未单独断言） | 需要真实「温和停止生效」的场景才能区分 | 可选：在含空格根用占位进程走一遍 `Stop-RecordSafely`（本轮 3-B 走的是 Ollama 分支） |
| 4 | 中文路径（非空格）实测 | 本轮只验证"含空格" | E-3/E-4 的 K-3 项 |
| 5 | 真实 Ollama OWNED 启动与温和停止 | 未授权 | 需单独授权（M-2） |
| 6 | 模型切换端到端（写配置 + 运行时切换 + 重启保持） | 未授权（模型切换需单独授权） | E-3 的 I-2 / J-2 |
| 7 | 便携包残留清理后的哈希与一致性 | 属 E-2（Q5） | E-2 |

---

## 五、环境与只读性复核（测试结束后）

| 项 | 结果 |
| --- | --- |
| `LocalRAG-Portable\app\java\localrag-backend-0.1.0.jar` | 36,989,757 B / `C6821B1B371ECE9C…`（**未变**） |
| `LocalRAG-Portable\app\launcher\localrag.ps1` | 55,338 B / `AC33D74B…`（**未变**，修复尚未装入） |
| `LocalRAG-Portable\app\launcher\ollama-lifecycle.ps1` | 19,096 B / `5920D64B…`（未变） |
| `LocalRAG-Portable\data\localrag.db` | 40,960 B / `5BB0AD10…`（未变） |
| `data\localrag.db`（正式库） | 1,060,864 B / `5F68915E…`（未变） |
| `java-backend\src\main\resources\schema.sql` | 1,502 B / `17AD25DA…`（未变） |
| `java-backend\src\main\resources\application.properties` | 500 B / `135992A5…`（未变） |
| `java-backend\pom.xml` | 3,275 B / `12AF32ED…`（未变） |
| 便携包文件计数 | 24,173（未变）；`config\` 仍不存在 |
| 端口 8001 / 8080 | 均未监听（已释放） |
| java / 便携 python 残留进程 | 无（仅 Anaconda 的 `D:\develop\Anaconda3\python.exe` PID 12692 / 18304，与本项目无关） |
| 用户 Ollama | PID 3960 存活，`/api/version` 正常 |

---

## 六、与历史结论的关系（不改判）

- PHASE 5 = PARTIAL；6-B-1 = PARTIAL；6-B-2 = **PARTIAL 仍然成立**（T10 `msvcp140` 之外本轮新增 `msvcp140_atomic_wait.dll`、`vcruntime140_threads.dll` 两项缺失证据）；6-B-3 / 6-C / 6-D-1…6-D-4 = 范围内 PASS；6-E-0 = 只读核查完成。
- 本阶段（6-E-1）结论：**范围内 PASS**，未验证项如 §4（其中第 1、2 项与"能否干净机交付"直接相关，\*\*不得\*\*在报告中省略）。
- E-2 清理/更新、E-3 最终回归、E-4 干净机验收、真实 Ollama 授权项均未开始。
