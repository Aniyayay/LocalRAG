# PHASE 6-E 并行工作流暂停快照（协调者记录）

- 记录时间：2026-12-15 21:10（Asia/Shanghai）
- 触发原因：用户要求暂停 PHASE 6-E 多代理并行执行，优先恢复 DSH 响应速度与稳定性
- 处理范围：**只处理代理数量与资源占用**，未改变任何项目开发内容
- 后续执行方式：PHASE 6-E 改为**单代理顺序执行**，不再默认创建多个子代理

---

## 一、三个工作流的最终状态

| 工作流 | 子代理 ID | 最终状态 | 说明 |
| --- | --- | --- | --- |
| A：E-1 部署问题修复 | `41adce31-3d17-43ca-8363-7b761a5560af` | **已安全暂停**（可恢复，会话保留） | 在其当前启动周期结束后中断；中断时正在复现 R-4 缺陷，**未开始任何文件改写修复** |
| B：E-3 回归测试准备 | `e7ac2911-df9e-420b-97ae-280b967db134` | **已停止**（可恢复，会话保留） | 在写测试脚本过程中停止；已落盘 9 个脚本 + 11 个样本文件 |
| C：E-5 交付文档初稿 | `8a685c21-41aa-4d15-a39a-d7c4d321b8df` | **已停止**（已完成当前授权范围后自行结束） | 6 份交付文档初稿 + 1 份状态汇报已全部落盘 |

- 当前**运行中**的子代理：**0 个**
- 可恢复（ready 状态）会话：3 个（A/B/C），**未删除任何工作目录、测试文件或报告**
- 未启动任何新的子代理，未重新分配任务

---

## 二、工作流 A（E-1）进度保存

### 2.1 已完成工作

1. **独立工作副本已建立**：`.tmp\phase-6-e-1-workspace\`，含 `patched\`、`scripts\`、`tests\`、`test-output\`、`evidence\` 与两个隔离测试根；`runtime`、`app\java`、`app\python` 用目录联接指向 `LocalRAG-Portable\`（未复制 1.05 GB，**未覆盖正式便携包**）。
2. **两个隔离测试根就绪**：
   - `test root 含空格\`（路径含空格，用于复现/验证 R-4）
   - `test-root-plain\`（无空格回归）
   - 两处 `config\localrag.properties` 均为 `base-url=http://127.0.0.1:1` / `model=qwen2.5:7b` / `proxy-mode=direct`（不可达地址，配合 `-OllamaDecision skip`，**全程未触碰用户 Ollama**）。
3. **基线哈希留档**：`evidence\baseline-hashes.txt`（304 B）。
4. **R-4 缺陷已成功复现（关键成果，硬证据）**：
   - Java 侧 stderr 原文（`test root 含空格\logs\java-20261215-210614.err.log`，95 B）：
     `Error: Unable to access jarfile D:\GraduationProject\LocalRAG\.tmp\phase-6-e-1-workspace\test`
     → 正是"含空格路径导致 `-jar <路径>` 被空格截断"的实测证据（静态推断已被证实）。
   - 启动器行为（`test-output\repro-orig-space-summary.txt`）：`state_after_start=FAILED`、`javaPid=0`、`lastError=Java 未就绪`、`start_sec=237.3`、`PASS=0 FAIL=0`（该轮未做检查项计数）。
5. **复现/测试脚本已写好**：
   - `scripts\01-setup-workspace.ps1`（4,418 B）工作区搭建（幂等）
   - `scripts\02-launcher-cycle.ps1`（13,893 B）启动→检查→停止一轮的驱动脚本
   - `scripts\run-launcher-wrapper.ps1`（776 B）用于取真实退出码的包装脚本

### 2.2 正在处理（被打断处）

- 正在用改进后的包装脚本**重跑 R-4 复现**以取得真实退出码（其最后一条消息即"现在用改进后的包装脚本重跑一次复现，取得真实退出码，并覆盖相同证据文件"）。
- 该轮启动周期进行到"Java 已派生但未就绪"，被协调者中断；**中断后其派生进程已随工具调用结束全部消失**。
- 中断时的中间态（A 的隔离根，非正式包）：`test root 含空格\logs\launcher-state.json` 为 `status=STARTING`、记录了 `python` 记录、`java=null` —— 属**隔离测试根内的陈旧状态**，恢复时可直接重跑覆盖。

### 2.3 修改或创建的文件（全部在 A 的工作区内，**正式便携包与源码零改动**）

| 文件（相对 `.tmp\phase-6-e-1-workspace\`） | 字节 | SHA-256 | 性质 |
| --- | ---: | --- | --- |
| `patched\localrag.ps1` | 55,338 | `AC33D74BE11830A0FAD1C99DC7D47FF7E92BE3B98D4E9DEF4A925B0C94241B10` | **仍是原样副本（未修改）** |
| `patched\localrag.ps1.orig` | 55,338 | `AC33D74BE11830A0FAD1C99DC7D47FF7E92BE3B98D4E9DEF4A925B0C94241B10` | 原始备份（与便携包同 SHA） |
| `patched\ollama-lifecycle.ps1` | 19,096 | `5920D64B91CE7FC919F48F6BA16D7F1075B1185E393C2713F1F7FD2F3BB086F6` | 原样副本（未修改） |
| `scripts\01-setup-workspace.ps1` | 4,418 | `97F6496C74A1E8D95F4531EBE52EF7D7EA4DB1F10DFAD14B7071E1FE041FC3BF` | 新建 |
| `scripts\02-launcher-cycle.ps1` | 13,893 | `AE87FBA1B6DA343611B108C935BAB9F9F2AAE7BA6F8E8039C4E9411F37A0CBFA` | 新建 |
| `scripts\run-launcher-wrapper.ps1` | 776 | `5557E99B34B61592ACDBF1781F3F1D6A881FF08EB6B0ADA8498572DB08CFCF4B` | 新建 |
| `evidence\baseline-hashes.txt` | 304 | `C97E743EF6675A38D4B940E5639AFD4ECAE83A9EF587D8EEEAFBE20771AB9486` | 新建 |
| `test-output\repro-orig-space-summary.txt` | 1,971 | `D14D175267A9731F6CD70E3B82A6D8D8C0B8266A53347A28BFC37C90ABD24888` | 新建（R-4 复现证据） |
| 其余 `test-output\*`、`test root 含空格\logs\*`、`test-root-plain\*` | — | 未逐一立档 | 运行产物与日志（**保留，未删除**） |

**未改动**：`java-backend\src\main\java\com\localrag\service\OllamaConfigStore.java`（20,191 B / 457 行 / `48499805DEDE0D1BF3E5A576F6C71A900A433F7C0C78A0A1102C6F12A3AA070D`，仍无 BOM 处理）、`java-backend\src\test\java\`（近 12h 新增 0 个文件）、`LocalRAG-Portable\`（只读）、`backend\`、`frontend\`。

### 2.4 当前测试状态

| 项 | 状态 |
| --- | --- |
| R-4 缺陷复现（含空格路径） | **已复现成功**（Java `Unable to access jarfile …\test`；状态 `FAILED`、`lastError=Java 未就绪`） |
| 修复后可用性验证 | **NOT TESTED**（尚未改脚本） |
| 无空格路径回归 | **NOT TESTED** |
| mock 单测 72 项回归 | **NOT TESTED**（未跑） |
| Java `mvn -o -B test` 与 BOM 单测 | **NOT TESTED**（源码与测试均未改） |
| VC++ 运行库 PE 导入表诊断 | **未完成**（仅继承 6-E-0 已做部分：`torch_cpu.dll`/`c10.dll`/`mupdfcpp64.dll`） |
| 4 份 E-1 报告 | **未产出** |

### 2.5 尚未完成的工作（恢复后按此顺序继续）

1. 完成 R-4 复现的真实退出码取证（包装脚本已就绪）。
2. 修 `patched\localrag.ps1`：`Start-Process -ArgumentList` 中**含路径的元素显式加双引号**，覆盖三处（`Start-JavaService` 的 `-jar` 与三个 `--localrag.*=<路径>`；`Stop-RecordSafely` 的助手 `-File $helper`；`Invoke-OllamaShutdown` 的助手 `-File $PSCommandPath`），保持 UTF-8 BOM 与语法 0 错误。
3. 修复后在 `test root 含空格\` 与 `test-root-plain\` 各跑一轮"启动→检查→停止"，期望 `READY`/`STOPPED`、端口释放。
4. 复制并跑 `.tmp\phase-6-d-4-tests\ollama-lifecycle-mock-tests.ps1` → 期望 72 PASS / 0 FAIL。
5. Java BOM 修复（`OllamaConfigStore` 三处读取剥 BOM）+ JUnit 覆盖 + `mvn -o -B test`（不改 `package`）。
6. VC 运行库导入表诊断补全 + 三方案对比。
7. 写 4 份报告：`PHASE-6-E-1-IMPLEMENTATION-REPORT.md`、`PHASE-6-E-1-TEST-REPORT.md`、`PHASE-6-E-1-FILE-INVENTORY-AND-SHA256.md`、`PHASE-6-E-1-WORKSTREAM-STATUS.md`。

### 2.6 恢复时需注意的观察（未验证，勿当结论）

在 A 的隔离环境里，启动器"温和停止助手"返回退出码 **-196608**（0xFFFD0000），随后 `Stop-Process` 报
`Cannot stop process "python (28296)" because of the following error: Access is denied`，
导致该轮回滚失败并留下 `leftover_pids`。**在 6-D-4 的同类测试中停止是成功的**（"未使用强制终止"），因此这更可能是当前受限执行环境对跨进程终止的限制，而非产品缺陷；恢复后应在不受限环境复验，**不要**据此判定启动器停止链路有问题。

---

## 三、工作流 B（E-3 回归测试准备）已落盘产物（保留）

`.tmp\phase-6-e-3-prep\`（19 文件）：
- `samples\`（11 项）：`01-chinese-facts.txt`、`02-chinese-facts.docx`、`03-chinese-facts-2pages.pdf`、`04-corpus-12records.txt`、`05-injection.txt`、`06-ok-small.txt`、`07-empty-0bytes.txt`、`07b-whitespace-only.txt`、`08-bad-ext.md`、`09-fake-content.pdf`、`SAMPLES.md`（10,100 B）
- `scripts\`（7 个）：`_e3lib.ps1`、`00-precheck.ps1`、`01-new-isolated-root.ps1`、`10-lifecycle-start-stop.ps1`、`20-documents.ps1`、`30-settings-and-degradation.ps1`、`40-config-persistence.ps1`、`50-process-ownership.ps1`
- 未产出：`docs\PHASE-6\PHASE-6-E-3-*.md`（报告未写）、`expected-results\`、`evidence-index\`（尚未生成或未落盘）

**本轮未执行任何测试**（授权仅限准备），恢复后需补：证据索引文件、预期结果表、E-3 报告与状态汇报。

---

## 四、工作流 C（E-5 交付文档初稿）已落盘产物（已完成当前范围）

`docs\PHASE-6\PHASE-6-E-5-DRAFT\`（6 份，125,812 B）：
- `01-用户使用说明.md`（15,261 B / `873FF5D9…3028478`）
- `02-启动与停止说明.md`（19,073 B / `129789B2…3E52E26`）
- `03-目录结构说明.md`（13,616 B / `3901FF4D…F139E98`）
- `04-Ollama配置说明.md`（19,694 B / `FB0E3A4A…DA010CD`）
- `05-常见问题与故障排查.md`（28,926 B / `28A39C63…A741FC7`）
- `06-已知限制说明-模板.md`（29,242 B / `CD66902F…DC278C`）
- 状态汇报：`docs\PHASE-6\PHASE-6-E-5-WORKSTREAM-STATUS.md`（10,102 B）
- 结论标签：**BLOCKED**（等 E-1/E-2/E-3/E-4 结果回填定稿）；本轮 **NOT TESTED**。

---

## 五、协调者核对：受保护资源全部未受影响（21:10 复检）

| 对象 | 字节 | SHA-256 / 状态 |
| --- | ---: | --- |
| `LocalRAG-Portable\app\java\localrag-backend-0.1.0.jar` | 36,989,757 | `C6821B1B371ECE9CFB63812CDD2F7D46D2932B15A7521654646A01FCB70E0DDC`（未变） |
| `LocalRAG-Portable\app\launcher\localrag.ps1` | 55,338 | `AC33D74BE11830A0FAD1C99DC7D47FF7E92BE3B98D4E9DEF4A925B0C94241B10`（未变） |
| `LocalRAG-Portable\app\launcher\ollama-lifecycle.ps1` | 19,096 | `5920D64B91CE7FC919F48F6BA16D7F1075B1185E393C2713F1F7FD2F3BB086F6`（未变） |
| `LocalRAG-Portable\data\localrag.db` | 40,960 | `5BB0AD1043DDCA24D7DED1EFE3E415F57BC10DECB9E413A81221F7DAFFFD1EB2`（未变） |
| `data\localrag.db`（正式库） | 1,060,864 | `5F68915ECBECBF1B726FD4EC7AD64C71E213D33262A3C025B883AD20887108CF`（未变） |
| `java-backend\src\main\resources\schema.sql` | 1,502 | `17AD25DA3FF4E816CEA1BC828D0DF84659672AA2EB855053DDBF35234392F9C2`（未变） |
| `java-backend\src\main\resources\application.properties` | 500 | `135992A53BD5414851EA5070CDE8DAD421EE773F430D0378ED60C85A0753E3EE`（未变） |
| 便携包文件计数 | — | **24,173**（未变）；`config\` 仍不存在 |

- 端口 8001 / 8080：**已释放**（无监听）；无任何 java / 便携 python 残留进程（仅剩 20:10 启动的 `D:\develop\Anaconda3\python.exe` PID 28036，与本项目无关）。
- Ollama：PID 3960（`ollama app` 20872，20:05 由用户侧重启，非本批任务触发），11434 监听、`/api/version` 返回 0.40.21 —— **全程未被启动/停止/改配置**。
- DSH Web GUI 探测：`GET http://127.0.0.1:3080/` → **HTTP 200 / 139 ms / 16,574 B**；宿主 `node` PID 12800 CPU 累计 5,055s（主要负载来自本批 3 个子代理会话已结束）。
- 未删除任何工作目录、测试文件或报告；`.tmp` 下无清理动作。

---

## 六、恢复方式（单代理顺序执行建议）

1. **先跑 C 的收尾**（可选，最短）：C 的内容已完成，仅等结论回填，无需再开代理。
2. **再续 A（E-1）**：复用现有会话即可继续（工作区、脚本、复现证据均在），按 §2.5 的顺序完成；提示时强调"不改 `LocalRAG-Portable\`、不 `mvn package`、不起真实 Ollama"。
3. **最后补 B（E-3）的报告部分**（证据索引 + 预期结果表 + 报告），测试脚本已就绪。
4. E-2 清理、E-3 最终回归、E-4 干净机验收、真实 Ollama OWNED 启停仍**未启动**，等用户决策 Q1–Q5 后再安排。

> 本文件由协调者在暂停时写入；A/B/C 三方会话均保留可恢复，未做任何项目内容变更。
