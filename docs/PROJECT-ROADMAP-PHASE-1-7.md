# LocalRAG 项目整体规划与阶段路线图（PHASE 1～7）

- 项目：`D:\GraduationProject\LocalRAG`
- 整理日期：2026-12-08
- 文档性质：**项目整体规划 / 阶段导航文档**（唯一的全局路线图文件）
- 职责边界：本文档只负责全局阶段划分、阶段目标、验收重点、历史编号映射与推进顺序；**不替代**任何阶段的实施报告、开发日志或验收记录，也不改变任何历史结论。
- 编写依据：PHASE 1～5 的实际源码、自动化测试与既有阶段报告；PHASE 4 与 PHASE 5 已于 2026-12-10 / 2026-12-11 完成（状态见下文各节）；PHASE 6～7 仍为规划内容，**尚未开始实施**。

---

## 1. 项目基本信息

- **项目名称**：《基于检索增强生成（RAG）的本地知识库智能问答系统设计与实现》
- **项目定位**：面向个人使用的本地知识库智能问答系统，在 Windows 上以本地便携方式运行；不上云、不做多租户。
- **技术栈**：
  - 前端：Vue 3 + Vite + Element Plus
  - 主业务后端：Java Spring Boot
  - 内部 AI 服务：Python FastAPI
  - 数据持久化：SQLite
  - 检索：FAISS 向量检索 + BM25 关键词检索 + RRF 融合排序
  - Embedding：BGE-small-zh-v1.5（本地 CPU 推理，512 维 float32）
  - 大语言模型：Ollama 本地运行模型
- **架构职责边界**：
  - 浏览器只访问 Java 业务后端，不直接访问 Python 服务。
  - **Java 是业务数据库（SQLite）的唯一写入方**。
  - Python 负责文档解析、切片、Embedding、索引与检索等 AI 能力，不写业务库。
  - SQLite 是业务事实来源；FAISS / BM25 索引是可重建的运行时数据（当前驻留内存，进程重启后由 Java 触发全量重建）。

---

## 2. PHASE 1～7 总体阶段体系

### PHASE 1：项目基础与环境准备（PASS／已完成）

- **目标**：建立可运行、可重复的本地开发环境，完成项目基础结构和技术选型验证。
- **主要工作**：
  - 项目基础目录和开发环境（Java、Python、Node.js、Maven、Python 虚拟环境）。
  - 核心依赖准备与验证。
  - 本地模型运行验证。
  - 项目技术路线确认。
- **当前状态**：**PASS（已完成）**
- **历史证据**（不重命名、不修改）：`docs/PHASE-1/PHASE-1A-IMPLEMENTATION-RECORD.md`、`docs/PHASE-1/PHASE-1B-LLM-VALIDATION-RECORD.md`；`docs/PHASE-1/PHASE-1-00-DEVELOPMENT-RECORD.md` 为 0 字节占位文件。

### PHASE 2：基础架构与核心基础模块（PASS／已完成）

- **目标**：建立系统基础架构，完成文档处理、数据处理、Embedding 和基础检索能力。
- **主要工作**：
  - 后端基础架构。
  - 文档处理和文本切分。
  - Embedding 生成。
  - FAISS、BM25 基础检索。
  - RAG 基础模块。
- **当前状态**：**PASS（已完成）**
- **历史证据**：`docs/PHASE-2/` 下 4 份文档（开发日志、阶段总览、A/B 两篇拆分文档）。PHASE 2 的既有实现范围以这些历史报告为准，**不把 PHASE 3 后来新增的工作倒移回 PHASE 2**。

### PHASE 3：后端基础设施与可靠性（CONDITIONAL PASS／接近完成）

- **目标**：完成 Java 与 Python 的索引通信、启动恢复、业务就绪门闸、状态可见性和真实进程恢复验证。
- **主要工作**：Java→Python 全量索引重建通信；启动恢复器；业务就绪门闸；索引状态查询；真实 JVM/Python 进程重启验证；异常隔离与恢复行为验证。

**子项与当前真实状态**

| 新导航编号 | 工作内容 | 历史任务编号 | 当前状态 |
|---|---|---|---|
| PHASE 3.1 | Java → Python 全量索引重建通信 | PHASE 3-C-4-5-A | **PASS** |
| PHASE 3.2 | 启动恢复器与业务就绪门闸 | PHASE 3-C-4-5-B | **PASS** |
| PHASE 3.3 | 失败隔离与状态可见性 | PHASE 3-C-4-5-C | **PASS** |
| PHASE 3.4 | 真实进程重启与启动恢复验证 | PHASE 3-C-4-5-D | **CONDITIONAL PASS** |
| PHASE 3.5 | 正常 JVM 关闭与重新启动补测 | PHASE 3-C-4-5-D-2-G | **待执行／尚未完成（BLOCKED）** |

**PHASE 3 阶段整体状态：CONDITIONAL PASS（不得标记为 PASS）**

**未完成事项**

1. 完成 D-2-G 正常关闭与重启补测。
2. 根据补测证据重新评定 D 阶段结论。
3. 完成 PHASE 3 整体验收。

**已知未验证项（必须保留事实，不得包装）**

- **D-2-G 正常 JVM 关闭补测：BLOCKED**。当前 DSH 沙箱环境无法向独立 JVM 送达任何"正常关闭"请求：
  - `jcmd <pid> VM.shutdown` → attach 被拒（`java.io.IOException: 拒绝访问`）；
  - `os.kill(pid, CTRL_BREAK_EVENT)` → JVM 视为线程转储信号，不触发关闭；
  - `taskkill`（含/不含 `/F`、含/不含 `/T`）→ `ERROR: Access denied`，JVM 不退出；
  - 控制台注入（`CREATE_NEW_CONSOLE` + `AttachConsole` + `CTRL_C`）→ `AttachConsole` 返回 `ERROR_INVALID_HANDLE`，无法送达；
  - 唯一可用的 `TerminateProcess`（`Popen.kill`）属**强制终止**，JVM 日志无任何 shutdown 行。
  - 因此**未以强制终止结果替代正常关闭**，D-2-G 保持 BLOCKED。相关证据保存在 `.tmp/phase-3-c-4-5-d/normal-shutdown/`。
- **PHASE 3-C-4-5-D 的 DELETING 删除失败 → DEGRADED 分支：NOT TESTED（真实进程）**。该分支目前只有 `MockPythonServer` 的自动化测试覆盖（B/C 阶段），尚未在真实独立进程环境中构造并验证；不得描述为"真实进程测试已通过"。

**遗留限制**

- 当前 DSH 沙箱无法可靠向独立 JVM 送达正常关闭请求；D-2-G 未完成，不得将强制终止等价为正常关闭。
- Python 索引驻留内存，进程重启后需要全量重建（索引不落盘，属既定设计）。
- Python 服务当前固定使用 `127.0.0.1:8001`（代码内固定，无环境变量覆盖）。
- DELETING 失败降级路径尚无真实独立进程验证。

**说明**

- 已有测试证据和历史报告继续保留；**不要求为此增加生产管理接口**（如 Actuator 停机端点），也不以新增接口方式强行关闭 D-2-G。
- D-2-G 可作为未来在**普通 Windows 交互式终端环境**下的可选补测，**不作为 PHASE 4 的前置条件**。
- PHASE 3 的阶段性收尾保留 **CONDITIONAL PASS** 的真实结论。

**当前自动化测试基线（截至 PHASE 3-C-4-5-C）**

- Java：`mvn test` 共 **162 项全部通过**（基线 66 + A 31 + B 33 + C 32），BUILD SUCCESS。
- Python：**309 项全部通过**（截至 PHASE 3-C-4-4-PYFIX）。
- 真实进程场景：PHASE 3-C-4-5-D 第 2 批次 **56/56 项检查通过**（D-1、D-2、D-3 正常路径、D-4、D-5）。

### PHASE 4：RAG 核心问答系统（**已完成**）

- **目标**：实现完整、可运行的本地 RAG 问答链路。
- **主要工作**：
  - 4.1 Java 问答业务接口。
  - 4.2 Python 混合检索接口。
  - 4.3 FAISS + BM25 检索与 RRF 融合排序。
  - 4.4 上下文构建与 Ollama 回答生成。
  - 4.5 Java/Python 问答链路集成、异常处理和测试。
- **验收重点**：
  - 真实问答链路可运行；
  - 检索结果和融合排序正确；
  - 回答能够关联知识库来源；
  - 空检索、Python 不可用、模型不可用等异常得到合理处理；
  - 完成真实 Ollama 端到端验证；
  - 保留可重复的测试证据。
- **当前状态**：**已完成（2026-12-10 收尾）**；**不存在正式的主阶段级判定**

> **2026-12-11 更新说明（事实性更正；含复核后修订）**：本节原写"待开始"，与事实不符，已更正为"已完成"。PHASE 4 实际于 2026-12-10 完成。
>
> **关于阶段级判定（重要）**：现存 PHASE 4 文档**没有给出正式的主阶段级判定**——`PHASE-4.6-DEVELOPMENT-LOG.md` §10「PHASE 4 最终结论」只有 6 条事实陈述，末条为"可以进入下一主阶段"，**未写 PASS / CONDITIONAL PASS 等阶段级结论**。因此本节**只更正实施状态，不自行推导、也不标注任何阶段级判定**。
>
> 以下为**各子阶段原有判定**（出处：`PHASE-4.6-DEVELOPMENT-LOG.md` §5 各小节标题，**本次未作任何修改**）：
> 4.1-A **PASS**｜4.2-A～E **PASS**（真实链路已执行，但原始实施报告未落盘）｜**4.3 CONDITIONAL PASS**（真实参数联调当时未执行，Ollama 被手动关闭，该结论不得改写为 PASS）｜4.4 **PASS**｜4.5 **PASS**（I-14 NOT RUN）｜4.6 收尾完成。
>
> **文档层面的已知缺口**：**PHASE 4.2 无任何落盘报告**，原始证据完整保存在 `.tmp/phase-4-2-e/`（15 文件 / 229,845 B）；详见 `docs/PHASE-4-5-HISTORICAL-DOCUMENT-INVENTORY-2026-12-11.md` §6（M-1～M-6）与 `docs/PHASE-4/PHASE-4.6-DEVELOPMENT-LOG.md` §6。

### PHASE 5：前端交互系统（**PARTIAL／功能闭环完成**）

- **目标**：完成用户可实际使用的本地知识库交互界面。
- **主要工作**：Vue 3 + Vite + Element Plus；极简界面布局；文档上传和管理；问答交互；历史问答展示；索引状态展示；前后端联调。
- **当前状态**：**PARTIAL（已完成，2026-12-11）**

| 子阶段 | 工作内容 | 真实结论 |
|---|---|---|
| **PHASE 5-A** | 前端工程骨架、路由、Vite 代理通道、就绪状态机、占位页 | **PASS**（真实代理联调当时 NOT RUN，已如实记录） |
| **PHASE 5-B-0** | 隔离启动 Python/Java/Vite、Java 空库启动恢复、代理转发、浏览器验证、完整关停 | **PASS**（**run1 曾 FAIL**，改为持久后台作业 + 双身份后 run2 PASS） |
| **PHASE 5-B-1** | 文档管理页面真实联调（上传/列表/状态/删除）、四源一致性、错误分类、收尾补测 | **PASS**（30 项验收标准收尾后全 PASS） |
| **PHASE 5-C** | 智能问答页面 + 真实 RAG 端到端联调（回答/引用/会话持久化/冷热启动） | **PARTIAL**（44 项：37 PASS / 4 PARTIAL / 3 NOT RUN / 0 FAIL） |

- **PHASE 5-D / 5-E：不设独立阶段**。原 5-A 报告中"5-B～5-D"的泛称为早期口头划分，经裁决不展开：原可能归入"5-D"的会话历史展示与来源展示**已在 5-C 内完成**；**不创建空阶段，不为编号连续而补造。**
- **阶段整体判定：PARTIAL**（核心功能闭环完成，部分验证与证据条件尚未完整满足）——上传 → 索引 → 提问 → 回答 → 引用 → 历史恢复的闭环已完成且有真实证据，**不是** BLOCKED 或 FAIL；但 5-C 存在 4 项 PARTIAL 与 3 项 NOT RUN，故主阶段按**冻结验收档位（PASS / PARTIAL / BLOCKED / FAIL）保守聚合为 PARTIAL**，**不新增第五种档位**，亦**不得表述为 PHASE 5 已完全通过**。依据见 `docs/PHASE-5/PHASE-5-00-DEVELOPMENT-OVERVIEW.md` §7。
- **正式文档**：`docs/PHASE-5/` 共 21 份（阶段总览 1、主开发日志 1、文档完整性与收尾 1、5-A 1、5-B 前置 1、5-B-0 3、5-B-1 7、5-C 6）。

### PHASE 6：便携式部署与系统集成验收（待开始）

- **目标**：形成可在 Windows 环境下便携运行的完整系统。
- **主要工作**：Windows 便携目录组织；Java/Python 服务启动管理；双击启动入口；浏览器访问；服务健康检查；完整业务流程回归；部署环境和运行说明。
- **当前状态**：**待开始**

### PHASE 7：项目收尾与论文答辩（待开始）

- **目标**：完成毕业设计交付和论文答辩准备。
- **主要工作**：整理开发日志和阶段记录；整理测试证据；准备系统截图和演示流程；论文撰写与修改；答辩 PPT；答辩问题与技术原理准备；最终交付检查。
- **当前状态**：**待开始**

---

## 3. 历史阶段编号映射

新编号仅用于整体规划导航，**不改变任何历史报告的原始编号、文件名、内容和验收结论**；历史文档不重命名、不移动、不覆盖。

| 新阶段导航编号 | 历史任务编号 | 历史成果 |
|---|---|---|
| PHASE 3.1 | PHASE 3-C-4-5-A | Java→Python 全量索引重建通信（`InternalAiClient.rebuildIndex`、重建 DTO、`IndexRebuildAssembler`、Repository 查询能力） |
| PHASE 3.2 | PHASE 3-C-4-5-B | 启动恢复器与业务就绪门闸（`StartupRecoveryService`、`ReadinessState`、拦截器与 503 语义） |
| PHASE 3.3 | PHASE 3-C-4-5-C | 失败隔离与状态可见性（`GET /api/index/status`、恢复阶段与恢复明细） |
| PHASE 3.4 | PHASE 3-C-4-5-D | 真实进程重启与启动恢复验收（真实 JVM/Python 进程，56/56 检查） |
| PHASE 3.5 | PHASE 3-C-4-5-D-2-G | 正常 JVM 关闭与重新启动补测（BLOCKED，未完成） |

补充说明：

- PHASE 3 之前的编号体系（`PHASE 3-C-4-4-FIX`、`PHASE 3-C-4-4-PYFIX`、`PHASE 2-*`、`PHASE 1-*`）同样保持原样，不在本文档中重新编号。
- 若后续需要回溯细节，请以对应历史报告原文与 `.tmp/` 下的运行证据为准；本文档只建立索引关系。

---

## 4. 阶段依赖与推进顺序

```
PHASE 1 → PHASE 2 → PHASE 3 → PHASE 4 → PHASE 5 → PHASE 6 → PHASE 7
```

- PHASE 1、PHASE 2 已完成（PASS）。
- PHASE 3 当前为 **CONDITIONAL PASS**；其 D-2-G BLOCKED **不阻塞** PHASE 4，但 PHASE 3 的阶段结论在补测完成前不得美化为 PASS。
- **PHASE 4 是下一项核心开发阶段**（RAG 核心问答系统）。
- PHASE 5 依赖 PHASE 4 已完成的后端问答能力。
- PHASE 6 依赖前后端核心功能完成。
- PHASE 7 在系统主体完成后进行。
- 每个主阶段需要用户**独立授权**，前一阶段的授权不自动延续到下一阶段。

---

## 5. 统一阶段管理规则

1. 每个主阶段围绕**一个核心交付目标**推进。
2. 每个小阶段完成后提交实施报告和测试证据。
3. 验收通过后再进入下一小阶段。
4. 主阶段全部完成后，再统一整理该阶段的正式开发日志。
5. PHASE 3 未完成整体收尾前，不提前编写虚假的 PASS 结论。
6. 所有实质性源码、配置、依赖和数据变更必须取得用户明确授权。
7. DSH 深度参与开发，但不得越权扩大任务范围。
8. 优先保证可运行、可验证、可解释的实际功能。
9. 采用个人项目级工程严谨度，不进行低收益的无限扩展审计。
10. 核心模块必须配套原理说明、设计理由、关键代码走读、测试证据、局限性和答辩准备。
11. 不擅自清理临时证据、历史报告或其他项目文件。
12. LocalRAG 与 Project SELF 完全分离。

---

## 6. 本次阶段体系调整说明

**调整原因**：原 PHASE 3 任务范围过大，包含后端可靠性、RAG 问答、前端、部署和毕业设计收尾等不同性质的工作，不利于阶段验收和进度管理。

**调整结果**：将整体工作重新拆分为 PHASE 1～7：

| 主阶段 | 聚焦范围 |
|---|---|
| PHASE 1 | 项目基础与环境准备 |
| PHASE 2 | 基础架构与核心基础模块 |
| PHASE 3 | 后端基础设施与可靠性 |
| PHASE 4 | RAG 核心问答 |
| PHASE 5 | 前端交互 |
| PHASE 6 | 便携式部署与系统集成验收 |
| PHASE 7 | 项目收尾与论文答辩 |

**性质说明**：该调整属于**项目管理和导航体系调整**，不代表历史成果被重新实施或重新验收；历史报告、验收结论、测试证据与运行证据全部保持原状。

---

## 附录 A：相关历史文档索引（只读，不修改）

| 文档 | 阶段 | 说明 |
|---|---|---|
| `docs/PHASE-1/PHASE-1A-IMPLEMENTATION-RECORD.md` | PHASE 1-A | 项目目录初始化与独立 Python 环境配置 |
| `docs/PHASE-1/PHASE-1B-LLM-VALIDATION-RECORD.md` | PHASE 1-B | 本地大模型运行验证记录 |
| `docs/PHASE-1/PHASE-1-00-DEVELOPMENT-RECORD.md` | PHASE 1 | 0 字节占位文件（未写入内容） |
| `docs/PHASE-2/PHASE-2-DEVELOPMENT-LOG.md` | PHASE 2 | PHASE 2 开发日志（原始） |
| `docs/PHASE-2/PHASE-2-00-DEVELOPMENT-OVERVIEW.md` | PHASE 2 | PHASE 2 阶段总览 |
| `docs/PHASE-2/PHASE-2-A-DATA-PROCESSING-AND-EMBEDDING.md` | PHASE 2 | 解析 / 切片 / Embedding / FAISS |
| `docs/PHASE-2/PHASE-2-B-HYBRID-RETRIEVAL-AND-RAG.md` | PHASE 2 | BM25 / 双路检索 / RRF / Pipeline / Ollama |
| `docs/PHASE-3/PHASE-3-A-ENVIRONMENT-AND-ARCHITECTURE.md` | PHASE 3-A | 环境核验与混合架构路线确定 |
| `docs/PHASE-3/PHASE-3-B-DEVELOPMENT-LOG.md` | PHASE 3-B | Python 内部 AI 服务骨架开发记录 |

> 说明：PHASE 3-C-4-5-A ～ D-2-G 各子阶段的实施报告目前以会话实施报告与 `.tmp/` 运行证据形式存在，尚未整理为 `docs/` 正式开发日志；按统一管理规则，正式开发日志在对应主阶段整体完成后再整理。

## 附录 B：待核对项

以下细节在本文档中未做推断，需以历史报告原文为准：

1. PHASE 1-A/1-B 的具体环境版本组合与验收细节（以对应报告为准）。
2. PHASE 2 各子模块的最终测试数量基线（本文档只记录当前回归基线：Python 309、Java 162）。
3. PHASE 3-C-4-5-D 中 DELETING 删除失败 → DEGRADED 的真实进程行为（当前 NOT TESTED，仅 Mock 覆盖）。
4. D-2-G 补测结论（待普通 Windows 交互式终端环境下补测后更新）。
