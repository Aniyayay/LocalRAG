# PHASE 3-C-4-5-D-2-G 开发报告：正常 JVM 关闭与重新启动补测

- 项目：`D:\GraduationProject\LocalRAG`
- 历史阶段编号：**PHASE 3-C-4-5-D-2-G**
- 文档整理日期：2026-12-08
- 阶段结论：**BLOCKED**
- 上级总报告：[PHASE 3 开发日志](./PHASE-3-DEVELOPMENT-LOG.md)
- 前置阶段：[D 阶段：真实进程重启与恢复验证](./PHASE-3-C-4-5-D-REAL-PROCESS-RECOVERY.md)

---

## 1. 阶段基本信息

| 项 | 内容 |
|---|---|
| 阶段编号 | PHASE 3-C-4-5-D-2-G |
| 阶段主题 | 正常（优雅）JVM 关闭与重新启动验证 |
| 实施时间 | 2026-12-08（会话实施） |
| 实施性质 | **以验证为主**：复用 D 阶段隔离环境，新增本阶段脚本与证据目录；生产代码零改动 |
| 阶段验收 | **BLOCKED** |
| 已完成部分 | 环境检查、隔离 Python 启动、第一个 JVM 启动与恢复（12 项断言通过） |
| 未完成部分 | 正常关闭 JVM、第二个 JVM 启动与恢复验证 |

**一句话结论**：当前 DSH 沙箱执行环境**无法向独立 JVM 送达任何"正常关闭"请求**，唯一可用的终止方式是 `TerminateProcess`（强制终止，JVM 不执行 shutdown hook）。按任务要求**不得以强制终止替代正常关闭**，因此本阶段标记 BLOCKED，未产出第二次 JVM 启动与完整正常关闭证据。

---

## 2. 背景与问题

1. **D 阶段只验证了强制终止**：D-2 用 `taskkill /F /T` 结束 Java JVM，证明的是"异常终止后的冷启动恢复"，**不等于**正常关闭。
2. **正常关闭的验证价值**：需要确认 JVM 在正常关闭时执行 Spring 的 shutdown hook（上下文关闭、HikariCP 连接池关闭、Tomcat 停止），并确认"正常关闭 → 新 JVM 启动 → 依据 SQLite 恢复"这条路径同样成立。
3. **不能修改生产代码换取测试通路**：不引入 Spring Boot Actuator `shutdown` 端点或本地管理接口来"制造"正常关闭能力——这属于生产功能变更，超出验证任务范围。

---

## 3. 阶段目标

1. 复用 D 阶段隔离环境（`.tmp/phase-3-c-4-5-d/db-2/`、`documents-2/`、`python-tmp-2/`），不重新初始化。
2. 启动隔离 Python 与第一个真实 Java JVM，确认启动恢复完成（`status=READY`）。
3. **以正常关闭方式**结束第一个 JVM（禁止 `taskkill /F`、`Stop-Process -Force`），并取得 shutdown hook 执行证据。
4. 启动第二个全新 JVM，确认 PID 不同且能依据 SQLite 恢复、索引统计一致、数据库未被重置。
5. 正常关闭剩余测试进程并核验端口释放。

---

## 4. 实施范围

| 类别 | 内容 |
|---|---|
| 新增（仅 `.tmp/` 内） | `normal-shutdown/scripts/normal_shutdown.py`（主验证脚本）、`probe_shutdown_methods.py`、`probe2_shutdown.py`、`probe3_causality.py`（关闭通道探测脚本） |
| 隔离环境（复用） | `.tmp/phase-3-c-4-5-d/db-2/localrag.db`、`documents-2/`、`python-tmp-2/` |
| 证据目录 | `.tmp/phase-3-c-4-5-d/normal-shutdown/`（41 个文件，含 `probe/` 与 `attempt-1-blocked/`） |
| 生产代码 | **零改动**（未新增 Actuator、未改 `application.properties`、未改 Python） |
| 未修改 | `data/localrag.db`、D 阶段既有证据、`docs/` 既有文档、前端 |

---

## 5. 核心设计与技术方案

### 5.1 测试前状态（已只读核验）

| 项 | 状态 |
|---|---|
| 隔离数据库 `db-2/localrag.db` | 存在，SHA256 `10ECA69E926FBD099EBCDD668EB4E2B5D2BF6146782169214926AFC158CCB1E8` |
| SQLite 内容 | 2 文档（`dtest-ready-0001`=READY、`dtest-pending-0001`=FAILED）、3 个 Chunk、Embedding 均 2048 字节 |
| 隔离文档目录 | `documents-2/dtest-ready-0001/ready-sample.txt` 存在 |
| 隔离 Python 临时目录 | `python-tmp-2/` 存在 |
| 端口 | 8001、18080 均空闲；无遗留 Java 测试进程 |
| 真实库 | `data/localrag.db` 40,960 B / 2026-12-07 12:17:54 / SHA256 `07CFC2B2…BAF4`（未触碰） |

### 5.2 正常关闭通道探测设计

对 6 种可能的"正常关闭"通道逐一探测，判定标准是：**JVM 是否执行 shutdown hook（日志出现 HikariCP `Shutdown initiated/completed`、Tomcat 停止等）+ 进程是否退出 + 端口是否释放**。

| 编号 | 通道 | 设计意图 |
|---|---|---|
| P1 | `jcmd <pid> VM.shutdown` | JDK 官方有序关闭命令（执行 shutdown hook） |
| P2 | `os.kill(pid, CTRL_BREAK_EVENT)` | Windows 控制台中断信号 |
| P3 | `CREATE_NEW_CONSOLE` + `AttachConsole(pid)` + `GenerateConsoleCtrlEvent(CTRL_C)` | 独立控制台 Ctrl+C |
| P4 | `taskkill /PID <pid>`（不带 `/F`、不带 `/T`） | Windows 正常关闭请求（发送关闭消息） |
| P5 | `taskkill /F /T /PID <pid>` | 对照：强制终止路径 |
| P6 | `subprocess.Popen.kill()`（`TerminateProcess`） | 兜底清理（**强制终止**） |

---

## 6. 关键实现与文件清单

| 文件 | 说明 |
|---|---|
| `.tmp/phase-3-c-4-5-d/normal-shutdown/scripts/normal_shutdown.py` | 主脚本：环境检查 → Python 启动 → JVM#1 → 正常关闭 → JVM#2 → 清理；含 29 处 `check(...)` 断言调用 |
| `.../scripts/probe_shutdown_methods.py` | P1 / P3 探测（jcmd、控制台注入） |
| `.../scripts/probe2_shutdown.py` | 基线对照、P4 探测、P3 复测 |
| `.../scripts/probe3_causality.py` | 因果性验证：对照 / `taskkill /PID` / `taskkill /F /PID` |
| `.../probe/` | 探测原始日志（15 个）+ 结果 JSON（3 个） |
| `.../attempt-1-blocked/` | 第一次主流程尝试的证据快照（CTRL_BREAK 触发线程转储） |
| `.../blocked-analysis.json` | 关闭通道探测矩阵、结论与建议（5,909 B） |
| `.../result.json` | 主脚本执行结果（结论 BLOCKED，13 条断言，12 通过 / 1 失败） |
| `.../java-first-start.log`、`java-first-status.json` | 第一个 JVM 启动日志与状态快照 |
| `.../environment-check.json`、`sqlite-before.json`、`python-status-before.json` | 环境与前置状态证据 |
| `.../java-normal-shutdown.log` | 正常关闭尝试的完整记录（含 `command=taskkill /PID 1676`、`command_stderr=ERROR: Access denied`、`exited=False`） |

---

## 7. 测试方案与验证结果

### 7.1 已完成部分（通过）

| 检查 | 结果 |
|---|---|
| 环境检查（隔离库/文档/Python 临时目录存在、数据库状态符合预期、端口空闲、无遗留 Java 进程） | 6 项通过 |
| 隔离 Python 启动，索引初始为空（0 文档 / 0 Chunk，`index_built=false`） | 1 项通过 |
| 第一个 JVM 启动与恢复：`status=READY`、`ready=true`、`recovery_phase=COMPLETED`、`last_recovery_success=true`、`index_available=true`、`document_count=1`、`chunk_count=3` | 5 项通过 |

第一个 JVM：PID **1676**，13:41:25 启动（`Started LocalRagApplication`），`java-first-start.log` / `java-first-status.json` 留存。

### 7.2 正常关闭探测结果（P1～P6，全部未取得正常关闭）

| 编号 | 实际观测 | shutdown hook | 结论 |
|---|---|---|---|
| P1 | `java.io.IOException: 拒绝访问`（`sun.tools.attach.VirtualMachineImpl.openProcess` 被拒） | 否 | 不可用（attach 权限受限） |
| P2 | JVM 输出 `Full thread dump`（把 CTRL_BREAK 当作线程转储信号），随后继续正常服务 | 否 | 不可用（Java 语义如此，非关闭信号） |
| P3 | `AttachConsole` 返回 0，`GetLastError=6 (ERROR_INVALID_HANDLE)`：子进程无可附加的控制台 | 否 | 不可用（控制台分配/附加受限） |
| P4 | `taskkill /PID` 返回码 1，`ERROR: Access denied`；JVM 在 40 s 观察窗内持续运行 | 否 | 不可用 |
| P5 | `taskkill /F /T /PID` 同样 `Access denied`，JVM 未终止（30 s 后仍存活） | 否 | 不可用 |
| P6 | 进程立即消失、端口释放，但日志**无任何 shutdown 行** | 否 | 仅能强制终止，**不能证明正常关闭** |

**结论**：本机执行环境（DSH 沙箱会话）无法向独立 JVM 送达任何优雅关闭请求；唯一可用手段是 `TerminateProcess`，按任务要求**不得将其记为正常关闭成功**。

### 7.3 重要澄清：探测中的"假优雅退出"

探测期间曾出现"进程退出 + `HikariPool Shutdown initiated/completed`"的现象，经逐条核对日志确认是**端口 18080 被占用导致的启动失败**（日志序列为 `Tomcat initialized with port 18080` → `Shutdown initiated/completed` → `Error starting ApplicationContext`），属于 Spring 上下文兜底关闭，**不是外部正常关闭请求**，因此已从证据中排除。
对照日志：`probe/probe2-d.log`、`probe2-e.log`、`probe3-v2.log`、`probe3-v3.log`。

### 7.4 收尾清理方式

由于正常关闭不可用，最终以强制终止清理进程（记录于 `process-lifecycle.json` 的 `forced_cleanup_in_finally: true`，以及 `blocked-analysis.json` 的 P6 条目）。清理后确认：**无 java 进程、8001 与 18080 均无监听**。

### 7.5 数据一致性

| 项 | 结果 |
|---|---|
| 隔离测试库 SHA256 | 前后一致：`10ECA69E926FBD099EBCDD668EB4E2B5D2BF6146782169214926AFC158CCB1E8` |
| 隔离库内容 | 仍为 2 文档 / 3 Chunk（恢复只做索引重建，无 DELETING / PENDING 待处理项，未写库） |
| 真实库 `data/localrag.db` | 40,960 B、2026-12-07 12:17:54、SHA256 `07CFC2B2…BAF4` —— 未触碰 |
| Python 索引 | 启动后 0 文档 / 0 Chunk（空索引）→ 第一个 JVM 恢复后 **1 文档 / 3 Chunk** |

### 7.6 断言统计口径说明（如实解释）

- `result.json` 记录：`checks_total=13`、`checks_passed=12`、`checks_failed=1`，结论 `BLOCKED`，唯一失败项为 `D2G-7 Java#1 已退出`。
- 主脚本 `normal_shutdown.py` 中实际共有 **29 处 `check(...)` 调用**（覆盖 `D2G-1`～`D2G-14` 编号，其中若干编号对应多条断言）；脚本在第一条失败断言处 `raise` 停止，因此只落盘 13 条。
- 提示词中提到的"14 项检查口径"与实际脚本不符：**以脚本源码（29 处 `check`）与实际 `result.json`（13 条记录）为准**；两者差异来自"失败即停止"的执行策略，不是统计错误。
- 未产出证据：`java-second-start.log`、`java-second-status.json`、`python-status-after.json`、`sqlite-after.json`（`blocked-analysis.json` 的 `required_evidence_not_produced` 已声明）。

---

## 8. 测试证据索引

| 证据 | 路径 | 大小/说明 |
|---|---|---|
| 探测矩阵与结论 | `.tmp/phase-3-c-4-5-d/normal-shutdown/blocked-analysis.json` | 5,909 B |
| 主脚本结果 | `.../result.json` | 7,929 B（BLOCKED，13 条断言） |
| JVM#1 状态快照 | `.../java-first-status.json` | 882 B |
| JVM#1 启动日志 | `.../java-first-start.log` | 3,338 B |
| 正常关闭尝试记录 | `.../java-normal-shutdown.log` | 3,903 B（含 taskkill 输出与 `exited=False`） |
| 环境与前置证据 | `.../environment-check.json`、`sqlite-before.json`、`python-status-before.json` | 1,664 / 819 / 200 B |
| 进程生命周期 | `.../process-lifecycle.json` | 5,166 B |
| 探测原始日志 | `.../probe/*.log` | 15 份 |
| 探测结果 JSON | `.../probe/probe-result.json`、`probe2-result.json`、`probe3-result.json` | 1,507 / 1,478 / 2,008 B |
| 第一次主流程尝试 | `.../attempt-1-blocked/` | 含 `java-normal-shutdown.log`（线程转储证据） |

> 说明：以上路径在本次文档整理时已只读确认存在；探测与验证过程未在文档整理阶段重跑。

---

## 9. 设计理由与技术取舍

| 决策 | 理由 | 代价 |
|---|---|---|
| 先做 6 通道探测再跑主流程 | 避免在主流程里反复失败、浪费时间与证据完整性 | 需要额外脚本与证据目录 |
| 用"JVM 日志是否出现 shutdown hook 行"作为判定标准 | 这是"正常关闭"最直接、可复核的客观证据；强制终止永远不会出现 | 需要保留 JVM 完整日志 |
| 拒绝新增 Actuator `shutdown` 端点 | 那是生产功能变更，须单独授权；且会改变系统攻击面 | 无法在当前环境完成正常关闭验证 |
| 明确标注"假优雅退出"并排除 | 端口冲突导致的上下文关闭会被误读成"正常关闭成功"，必须澄清 | 需要额外核对日志 |
| 保留 `attempt-1-blocked/` 与 `probe/` 全部原始证据 | 便于复核"为什么不通过"，避免只有结论没有过程 | 证据目录文件较多 |

---

## 10. 局限性与遗留问题

1. **正常关闭验证未完成（BLOCKED）**：未取得"JVM 执行 shutdown hook 后退出"的证据，未启动第二个 JVM，`java-second-*.json` 等证据缺失。
2. **环境限制**：DSH 沙箱会话对 `taskkill`、JDK attach、控制台信号均有限制；仅 `TerminateProcess` 可用。
3. **不得以强制终止替代**：D 阶段已验证强制终止后的恢复，但那不能回答"正常关闭后的恢复是否同样成立"。
4. **建议的补测路径（不改生产代码）**：在**普通 Windows 交互式终端**（非沙箱会话）中执行已备好的脚本 `.tmp/phase-3-c-4-5-d/normal-shutdown/scripts/normal_shutdown.py`，届时 `taskkill /PID`（不带 `/F`）或窗口 Ctrl+C 应可触发 shutdown hook；脚本无需修改。
5. **不阻塞 PHASE 4**：本项目路线图已明确 D-2-G 不作为 PHASE 4 的前置条件。

---

## 11. 阶段验收结论

**BLOCKED**

依据：
1. 正常关闭通道 P1～P5 全部不可用，P6 只能强制终止且无 shutdown hook 证据；按任务要求不得以强制终止结果替代正常关闭。
2. 因此未产出第二次 JVM 启动与完整"正常关闭 → 重启 → 恢复"证据。
3. 已完成部分（环境检查、Python 启动、第一个 JVM 启动与恢复）真实通过 12 项断言，数据与真实库均未被破坏。

---

## 12. 对后续阶段的影响

- **PHASE 3 整体结论**：本阶段 BLOCKED 使 PHASE 3 无法升级为 PASS，整体保留 **CONDITIONAL PASS**。
- **PHASE 4（RAG 问答）**：不受阻塞；但 PHASE 4 的联调脚本同样应以"强制终止 + 下次启动恢复"为进程管理手段，并如实标注未验证优雅停机。
- **PHASE 6（便携部署）**：便携化启动/关闭脚本需要在**普通桌面终端**中设计并验证正常关闭（本阶段结论说明沙箱内无法完成）。若未来希望以程序方式实现受控停机，需单独授权评估 Actuator `shutdown` 等方案。

---

## 相关文档

- [PHASE 3 开发日志（总报告）](./PHASE-3-DEVELOPMENT-LOG.md)
- [D 阶段：真实进程重启与恢复验证](./PHASE-3-C-4-5-D-REAL-PROCESS-RECOVERY.md)
- [C 阶段：失败隔离与状态可见性](./PHASE-3-C-4-5-C-FAILURE-ISOLATION-AND-STATUS.md)
