# PHASE 3-C-4-5-D 开发报告：真实进程重启与启动恢复验证

- 项目：`D:\GraduationProject\LocalRAG`
- 历史阶段编号：**PHASE 3-C-4-5-D**
- 文档整理日期：2026-12-08
- 阶段结论：**CONDITIONAL PASS**
- 上级总报告：[PHASE 3 开发日志](./PHASE-3-DEVELOPMENT-LOG.md)
- 前置阶段：[C 阶段：失败隔离与状态可见性](./PHASE-3-C-4-5-C-FAILURE-ISOLATION-AND-STATUS.md)
- 后续阶段：[D-2-G：正常 JVM 关闭补测](./PHASE-3-C-4-5-D-2-G-NORMAL-SHUTDOWN-VERIFICATION.md)

---

## 1. 阶段基本信息

| 项 | 内容 |
|---|---|
| 阶段编号 | PHASE 3-C-4-5-D |
| 阶段主题 | 真实独立进程（Java JVM + Python 服务）重启与启动恢复验证 |
| 实施时间 | 2026-12-08（会话实施） |
| 实施性质 | **以验证为主**：新增本阶段专用测试脚本与隔离测试数据；生产代码零改动 |
| 阶段验收 | **CONDITIONAL PASS** |
| 真实进程断言 | 第 2 批次 **56/56 项检查通过** |
| A/B/C 回归 | Java **162/162** 通过 |

**阶段背景**：A/B/C 三阶段的能力此前主要由 Mock Python（JDK HttpServer）与 Spring 测试上下文验证。真实行为需要确认三件事：
1. Python 索引确实只驻留内存，进程重启后为空；
2. Java 在**全新 JVM 进程**启动时能依据 SQLite 完成 DELETING 续删、PENDING 收敛与 READY 全量重建；
3. 恢复完成后检索统计与数据库预期一致，且不依赖上一个 JVM 的内存状态。

---

## 2. 背景与问题

1. **测试上下文不等于进程重启**：`@SpringBootTest` 重建的是 Spring Context，不会产生"进程退出 → 新 JVM → 冷启动"的真实时序。
2. **跨重启的内存状态不可依赖**：`ReadinessState`、`RecoveryPhase`、`RecoveryReport` 都是进程内状态，新 JVM 必然从零开始，需要验证"从零开始也能正确恢复"。
3. **真实数据不可污染**：必须证明演练全程未触碰 `data/localrag.db`、真实文档目录与生产 Python 索引。
4. **异常终止与正常关闭不同**：D 阶段验证的是**异常终止后的冷启动恢复**（强制终止，无 shutdown hook），与 D-2-G 的"正常关闭"是两个不同命题。

---

## 3. 阶段目标

1. 搭建完全隔离的演练环境（独立 SQLite、独立文档目录、独立 Python 临时目录、独立端口）。
2. 使用**真实 Java JVM 进程**与**真实 Python 服务进程**执行 D-1～D-5 场景。
3. 覆盖：正常启动重建、JVM 退出后重启重建、DELETING 续删、PENDING 收敛、Python 不可用与恢复后重启。
4. 每次场景后分别核验 **SQLite 状态**、**Python 实际索引**、**Java API 响应**三者一致。
5. 校验真实数据库与真实文档目录未被修改。

---

## 4. 实施范围

| 类别 | 内容 |
|---|---|
| 新增（仅 `.tmp/` 内） | `scripts/prepare_db.py`（用现有 `schema.sql` + `BgeEmbedder` 造隔离数据）、`scripts/run_scenarios.py`（真实进程编排 + 断言 + 取证） |
| 隔离数据 | `.tmp/phase-3-c-4-5-d/db-2/localrag.db`、`documents-2/`、`python-tmp-2/`、`logs-2/`、`reports-2/` |
| 生产代码 | **零改动**（未修改 Java/Python/配置/Schema） |
| 构建产物 | `java-backend/target/localrag-backend-0.1.0.jar`（`mvn package -DskipTests` 重新构建，供真实进程启动） |
| 未修改 | `data/localrag.db`、真实文档目录、Python 生产代码、`pom.xml`、`application.properties`、前端 |

---

## 5. 核心设计与技术方案

### 5.1 隔离方案（三层隔离）

| 存储 | 隔离手段 | 实际路径 |
|---|---|---|
| SQLite | Java 命令行参数 `--localrag.database.path=` | `.tmp/phase-3-c-4-5-d/db-2/localrag.db` |
| 文档目录 | `--localrag.documents.storage-path=` | `.tmp/phase-3-c-4-5-d/documents-2/` |
| Python 侧 | 独立 Python 进程（索引驻留内存，无磁盘索引）+ `LOCALRAG_INTERNAL_TMP_DIR` | 进程内存 + `.tmp/phase-3-c-4-5-d/python-tmp-2/` |

补充约束：
- Java 端口 `18080`，Python 端口固定 `127.0.0.1:8001`（代码内固定，无环境变量覆盖；开测前确认端口空闲，测试进程独占）。
- Embedding 模型 `models/bge-small-zh-v1.5` 只读共享，不复制、不修改。

### 5.2 隔离测试数据（由现有代码生成）

用 `java-backend/src/main/resources/schema.sql` 建表，用项目现有 `backend.embedding.BgeEmbedder` 计算向量（每条 2048 字节），构造：

| 文档 | 状态 | Chunk | 本地文件 |
|---|---|---|---|
| `dtest-ready-0001` | READY | 3 | 有 |
| `dtest-deleting-0001` | DELETING | 2 | 有 |
| `dtest-pending-0001` | PENDING | 0 | 无 |

基线：**3 文档 / 5 Chunk / 5×2048 B Embedding / 2 个磁盘文件**。
预期恢复后：**1 个 READY 文档参与重建（3 Chunk）**；DELETING 被删除；PENDING → FAILED。

### 5.3 场景编排（`run_scenarios.py`）

- 真实进程：`java -jar target/...jar --server.port=18080 --localrag.database.path=... --localrag.documents.storage-path=... --localrag.internal-ai.base-url=http://127.0.0.1:8001`；Python：`python -m backend.internal_api.app`（带 `LOCALRAG_INTERNAL_TMP_DIR`）。
- 就绪等待：先轮询 `/api/health`，再轮询 `/api/index/status` 直至 `recovery_phase ∈ {COMPLETED, FAILED}`。
- 每次断言同时记录：Java 状态接口快照、Python `/internal/index/status`、SQLite 快照（文档/状态/Chunk/Embedding 长度/磁盘文件）。

---

## 6. 关键实现与文件清单

| 文件/目录 | 说明 |
|---|---|
| `.tmp/phase-3-c-4-5-d/scripts/prepare_db.py` | 隔离测试数据准备（现有 schema + 现有 BgeEmbedder） |
| `.tmp/phase-3-c-4-5-d/scripts/run_scenarios.py` | D-1 / D-2 / D-5 真实进程编排与 56 项断言 |
| `.tmp/phase-3-c-4-5-d/db-2/`、`documents-2/`、`python-tmp-2/` | 隔离数据（第 2 批次最终采用） |
| `.tmp/phase-3-c-4-5-d/logs-2/java-1..4.log`、`python-1..3.log` | 真实进程日志 |
| `.tmp/phase-3-c-4-5-d/reports-2/{01-db-baseline.json, 02-restart-scenarios.json}` | 基线快照与 56 项断言证据（35,653 B） |
| `.tmp/phase-3-c-4-5-d/{db,documents,logs,reports}/` | 第 1 批次证据（保留未删除） |

---

## 7. 测试方案与验证结果

### 7.1 第 1 批次（tag 1）与第 2 批次（tag 2）

| 批次 | 结果 | 说明 |
|---|---|---|
| 第 1 批次 | D-1 全部通过；D-2 在"验证 Java[1] 进程已退出"处失败（`checks_total=27`，失败 1，`stopped_early=true`） | 原因是**测试脚本时序缺陷**：`taskkill` 返回后立即检查进程存活，Windows 尚未完成进程回收（`alive_after_kill=true`）；`finally` 兜底清理后端口已释放，属脚本问题而非产品缺陷 |
| 第 2 批次 | **56/56 项检查全部通过** | 修复脚本（轮询等待进程消失最多 60 s 后再断言），在**全新隔离数据集**上完整重跑 D-1 → D-2 → D-5 |

> 第 1 批次证据原样保留在 `.tmp/phase-3-c-4-5-d/reports/`，未删除。

### 7.2 真实进程证据

| 进程 | PID | 结果 |
|---|---|---|
| Python #1 / #2 / #3 | 16612 / 19232 / 7404 | 每次重启后内存索引为空（0 文档 / 0 Chunk，`index_built=false`） |
| Java #1 | **18124** | D-1 恢复完成，`status=READY` |
| Java #2 | **10740** | D-2 新 JVM 恢复完成，`status=READY` |
| Java #3 | **13204** | D-5 Python 不可用，`status=NOT_READY` |
| Java #4 | **3992** | D-5 Python 恢复后新 JVM，`status=READY` |

4 个 Java PID 互不相同；每个进程退出后 18080 端口验证释放。**D-2 的终止方式为 `taskkill /F /T`（强制终止）**，验证的是异常终止后的冷启动恢复。

### 7.3 场景结果

**D-1 正常启动与索引重建（Java #1）**
- 前置：全新 Python 索引为空；先把 DELETING 文档通过内部接口写入 Python 索引（1 文档 / 2 Chunk）。
- 结果：`status=READY, ready=true, degraded=false, recovery_phase=COMPLETED, last_recovery_success=true`；`last_recovery={ready_documents:1, ready_chunks:3, deleting_succeeded:1, deleting_failed:0, pending_succeeded:1, pending_failed:0, index_rebuilt:true}`；`document_count=1, chunk_count=3, faiss_ready=true, bm25_ready=true`。
- 业务：`GET /api/documents` → 200，仅剩 READY 与 FAILED 两条；`/api/health`、`/api/internal/health` → 200。

**D-2 JVM 退出与重启（Java #2）**
- 强制终止 Java #1（`taskkill /F /T`）→ 进程消失、端口释放；停止 Python #1 并重启全新 Python #2（索引 0/0，即"需要重建的状态"）。
- 新 JVM（PID 10740 ≠ 18124）恢复：`status=READY, recovery_phase=COMPLETED`，`last_recovery_at` 晚于本次 JVM 启动时间，Python 索引重建为 1 文档 / 3 Chunk（**无重复**），数据库重建前后均为 2 文档 / 3 Chunk（重建未改库）。

**D-3 DELETING 恢复（成功路径）**
- 恢复报告 `deleting_succeeded=1 / deleting_failed=0`；详情接口返回 **404**；SQLite 行与 2 条 Chunk 均被删除；本地文件 `documents-2/dtest-deleting-0001/deleting-sample.txt` 已删除；Python 文档数由 2 → 1（旧文档移除 + READY 重建）。
- **NOT TESTED（真实进程）**：DELETING 删除失败 → DEGRADED 分支。真实环境无法在"Python 删除失败但索引重建成功"的前提下自然构造该场景，目前仅有 B/C 阶段 `MockPythonServer` 覆盖。

**D-4 PENDING 收敛（Java #1 同次启动）**
- `status=FAILED`（未出现虚假 READY），`errorMessage=启动恢复：应用启动时该文档仍处于 PENDING（上次处理未完成），已收敛为 FAILED，可删除后重新上传`；`pending_succeeded=1 / pending_failed=0`；该文档未进入索引。

**D-5 Python 不可用 + 恢复后重启**
- Java #3（Python 已停）：`status=NOT_READY, ready=false, recovery_phase=FAILED, last_recovery_success=false, index_available=false`；`index_error=无法连接内部 AI 服务，连接被拒绝或不可达（…ConnectException…）`；`document_count=null, chunk_count=null, faiss_ready=null, bm25_ready=null`（未伪造零值）；`GET /api/documents` → **503 SERVICE_NOT_READY**；`/api/health` → 200；`/api/index/status` → **200**。
- 随后启动 Python #3（索引空）与新 JVM（Java #4）：`status=READY, document_count=1, chunk_count=3`，业务接口恢复 200，数据库仍为 2 文档 / 3 Chunk。

### 7.4 数据一致性核验（第 2 批次）

| 时点 | 文档总数 | READY | FAILED | DELETING | PENDING | Chunk | 磁盘文件 |
|---|---|---|---|---|---|---|---|
| 准备阶段 | 3 | 1 | 0 | 1 | 1 | 5 | 2 |
| D-1 后 | 2 | 1 | 1 | 0 | 0 | 3 | 1 |
| D-2 后 | 2 | 1 | 1 | 0 | 0 | 3 | 1 |
| D-5 后 | 2 | 1 | 1 | 0 | 0 | 3 | 1 |

- **文档数（2）≠ 参与重建文档数（1）≠ Python 当前索引文档数（1）**：三者分别核验，未互相冒充。
- Embedding 全程 2048 字节/条，未被重建改写。
- 隔离库 SHA256：`10ECA69E926FBD099EBCDD668EB4E2B5D2BF6146782169214926AFC158CCB1E8`（演练前后一致）。
- **真实库 `data/localrag.db`**：40,960 B、2026-12-07 12:17:54、SHA256 `07CFC2B2172631244C6E05B0CF6C3062B77ACC54E9374E05C6A141C3B0B7BAF4` —— 演练前后**完全一致**。

### 7.5 A/B/C 回归

```powershell
mvn -B "-Dmaven.repo.local=D:\GraduationProject\LocalRAG\.tmp\m2-3c1" -f java-backend\pom.xml test
[INFO] Tests run: 162, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

---

## 8. 测试证据索引

| 证据 | 路径 | 说明 |
|---|---|---|
| 基线快照 | `.tmp/phase-3-c-4-5-d/reports-2/01-db-baseline.json` | 1,786 B，准备阶段数据库状态与期望值 |
| 56 项断言与过程数据 | `.tmp/phase-3-c-4-5-d/reports-2/02-restart-scenarios.json` | 35,653 B：`checks_total=56 / checks_failed=0`、进程列表、状态快照、前后 DB 快照 |
| JVM 日志（4 份） | `.tmp/phase-3-c-4-5-d/logs-2/java-1..4.log` | 含 `启动恢复：DELETING 续删完成`、`PENDING 已收敛为 FAILED`、`启动恢复完成：…重建索引 1 个文档 / 3 个 Chunk` |
| Python 日志（3 份） | `.tmp/phase-3-c-4-5-d/logs-2/python-1..3.log` | 含 `Uvicorn running on http://127.0.0.1:8001` |
| 隔离数据库 | `.tmp/phase-3-c-4-5-d/db-2/localrag.db` | 61,440 B |
| 隔离文档 | `.tmp/phase-3-c-4-5-d/documents-2/` | 保留 `dtest-ready-0001/ready-sample.txt`；`dtest-deleting-0001/` 仅剩空目录 |
| 编排脚本 | `.tmp/phase-3-c-4-5-d/scripts/` | `prepare_db.py`、`run_scenarios.py` |
| 第 1 批次证据 | `.tmp/phase-3-c-4-5-d/{reports,logs,db,documents}/` | 原样保留 |
| Java 测试报告 | `java-backend/target/surefire-reports/` | 162 项，0 失败 |

> 说明：本报告数字取自已存证据文件（本次文档整理时只读核对）；演练本身未在文档整理阶段重跑。

---

## 9. 设计理由与技术取舍

| 决策 | 理由 | 代价 |
|---|---|---|
| 用真实独立进程而非 Spring 上下文 | 只有真实进程才能验证"内存状态随进程消失"与"冷启动恢复" | 需要进程编排、端口管理与超时处理，成本高 |
| 强制终止（`taskkill /F /T`）+ 冷启动 | 模拟最坏情况（无 shutdown hook），能证明恢复不依赖优雅关闭 | **不能代表正常关闭**（正常关闭由 D-2-G 单独验证，该阶段 BLOCKED） |
| 隔离数据由现有代码生成 | 保证 embedding 与真实链路一致（2048 字节/条），不引入伪造向量 | 需要加载 BGE 模型（约 6 s） |
| 每次场景都核对三方状态 | 防止"数据库数""请求数""Python 索引数"互相冒充 | 断言与证据文件较多 |
| 每次重启 Python 制造空索引 | 验证"Python 重启 → 索引丢失 → Java 全量重建"这一核心假设 | 增加一次 Python 启动耗时 |
| 不引入自动重试 | 与 B 阶段策略一致：失败记录，下次启动重试 | 单次失败不自动恢复 |

---

## 10. 局限性与遗留问题

1. **D-2 的终止方式是强制终止**：证明的是"异常终止后冷启动恢复"，**不是正常优雅关闭**；正常关闭验证见 [D-2-G 报告](./PHASE-3-C-4-5-D-2-G-NORMAL-SHUTDOWN-VERIFICATION.md)（BLOCKED）。
2. **DELETING 失败 → DEGRADED 真实进程分支未测试（NOT TESTED）**：仅有 Mock 覆盖。
3. **Python 索引驻留内存**：进程重启后必须全量重建，恢复耗时随 Chunk 数增长（本次 1 文档 / 3 Chunk 实测 < 1 s）。
4. **Python 端口固定 `127.0.0.1:8001`**：演练必须独占该端口；若用户本机已有 Python 服务占用则无法执行。
5. **删除后空目录残留**：`DocumentStorage.delete` 只删文件不删目录，`documents-2/dtest-deleting-0001/` 仍为空目录（低风险）。
6. **未做并发压测**：恢复期并发上传/删除由门闸保证 503，但未在真实进程下压测该竞争。
7. **venv 启动器与真实服务 PID 不同**：Windows 下 `python.exe` 是启动器，uvicorn 子进程 PID 不同；停止需杀进程树（脚本用 `taskkill /F /T` 并验证端口释放）。

---

## 11. 阶段验收结论

**CONDITIONAL PASS**

依据（通过项）：
1. 隔离环境成立：独立 SQLite / 文档目录 / Python 临时目录 / 端口，真实数据库与真实文档目录校验和未变。
2. 4 个不同 Java JVM 真实进程与 3 次 Python 进程重启，D-1 / D-2 / D-3（成功路径）/ D-4 / D-5 场景全部通过（56/56 断言）。
3. 状态接口、业务门闸、Python 索引统计与 SQLite 三方数据在各场景下一致，无重复索引。
4. A/B/C 回归 162/162 通过。

条件（未通过项）：
- **DELETING 删除失败 → DEGRADED 的真实进程分支 NOT TESTED**（仅 Mock 覆盖）；
- **正常关闭（优雅停机）未验证**，本阶段只覆盖强制终止后的恢复路径（由 D-2-G 承接，结论 BLOCKED）。

因此本阶段不标记为 PASS，保留 **CONDITIONAL PASS**。

---

## 12. 对后续阶段的影响

- **D-2-G**：本阶段暴露"强制终止 ≠ 正常关闭"后，单独补充正常关闭验证任务；其结果（BLOCKED）不影响本阶段已通过的场景结论。
- **PHASE 4（RAG 问答）**：本阶段证明"真实进程重启后索引可恢复"，是问答链路可用的运行时前提；PHASE 4 的联调同样只能以"强制终止 + 下次启动恢复"作为进程管理手段，**不得声称做过优雅停机验证**。
- **PHASE 6（便携部署）**：D 阶段暴露的"Python 端口固定""venv 启动器 PID 差异""正常关闭受限"三点，是便携化启动/关闭脚本设计时必须考虑的现实约束。

---

## 相关文档

- [PHASE 3 开发日志（总报告）](./PHASE-3-DEVELOPMENT-LOG.md)
- [C 阶段：失败隔离与状态可见性](./PHASE-3-C-4-5-C-FAILURE-ISOLATION-AND-STATUS.md)
- [D-2-G：正常 JVM 关闭与重新启动补测](./PHASE-3-C-4-5-D-2-G-NORMAL-SHUTDOWN-VERIFICATION.md)
