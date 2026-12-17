# PHASE 5 开发总览——前端交互系统与端到端联调

- 项目：**LocalRAG 本地知识库智能问答系统**（`D:\GraduationProject\LocalRAG`）
- 主阶段：**PHASE 5：前端交互系统**
- **文档性质：阶段总览（本次整理于 2026-12-11）**
- 依据：本目录下 5-A / 5-B-0 / 5-B-1 / 5-C 各子阶段报告与 `.tmp/` 原始证据
- 证据标记：【历史】原始日志/JSON/截图；【今日复核】本次只读重新确认；【会话摘要】仅能从此前对话确认；【不可确认】材料不足

---

## 1. 阶段背景与目标

PHASE 1–4 完成的是**后端能力**：PHASE 1 建立工程与环境；PHASE 2 实现 RAG 核心（解析、切片、Embedding、FAISS、BM25、RRF、Pipeline）；PHASE 3 完成 Java/Python 协作、启动恢复与业务就绪门闸；PHASE 4 打通真实问答链路（`POST /api/chat` + 内部 `/internal/rag/answer`）。

**但这些能力此前只能通过 curl 或测试类访问，用户看不到、点不到。** PHASE 5 的目标就是补上这最后一段：

| 目标 | 含义 |
|---|---|
| ① 建立前端工程 | 从零搭建 Vue 3 + Vite 工程，浏览器可访问 |
| ② 打通代理通道 | 浏览器 → Vite 代理 → Java，同源、无 CORS |
| ③ 实现文档管理 | 上传 / 列表 / 状态 / 删除，真实落库落盘 |
| ④ 实现智能问答 | 提问 / 回答 / 引用来源 / 会话历史 |
| ⑤ 全过程隔离联调 | 不污染正式数据库与正式上传目录 |

> PHASE 5 的价值不是"新增算法"，而是**把已有能力变成用户可用的产品**，并在此过程中用四源/五源交叉验证证明"页面上看到的确实来自真实后端"。

---

## 2. 总体架构与模块关系

PHASE 5 在既有四层结构上新增了最外层的浏览器与前端工程：

```
┌─────────────────────────────────────────────────────────────┐
│ 浏览器（Chrome / Playwright）                                │
│   Vue 3 SPA  ─ DocumentsView / ChatView                      │
│   api/http.js（五类错误区分）  useReadiness（就绪轮询）        │
└───────────────────────────┬─────────────────────────────────┘
                            │ 同源 /api/*
                    ┌───────▼────────┐
                    │ Vite dev 5173  │  代理（开发期）
                    └───────┬────────┘
                            │
┌───────────────────────────▼─────────────────────────────────┐
│ Java Spring Boot 8080（唯一对外业务入口）                      │
│   BusinessReadinessInterceptor（未就绪 → 503）                │
│   DocumentController / ChatController                        │
│   DocumentService（文件+SQLite+索引协调）                      │
│   ChatService（校验+调用+成对持久化）                          │
│   StartupRecoveryService（启动恢复 + 全量重建）                │
└──────────┬──────────────────────────────┬───────────────────┘
           │ JDBC（maximumPoolSize=1）      │ HTTP 内部接口
    ┌──────▼──────┐              ┌────────▼──────────────────┐
    │ SQLite      │              │ Python FastAPI 8001        │
    │ 唯一事实源   │              │  BGE-small-zh-v1.5          │
    │ documents   │              │  FAISS IndexFlatIP          │
    │ chunks      │              │  BM25Okapi（jieba）          │
    │ chat_messages│             │  RRF k=60                   │
    └─────────────┘              │  RAGPipeline（预算+Prompt）  │
                                 └────────┬──────────────────┘
                                          │ POST /api/chat
                                 ┌────────▼──────────┐
                                 │ Ollama 11434       │
                                 │ qwen2.5:7b         │
                                 └───────────────────┘
```

**PHASE 5 对整体系统的贡献（只讲新增部分）**：

| 贡献 | 说明 |
|---|---|
| 唯一用户入口 | 浏览器成为唯一交互面；Python 8001 从不暴露给浏览器 |
| 就绪状态可见 | `useReadiness` 把 Java 的 `ready/degraded/reason` 与 Ollama 可达性转成状态灯 + 横幅 |
| 错误分层到 UI | `http.js` 区分 `network/timeout/aborted/http/parse`，业务层再按 `error` 码分派 |
| 数据真实性可验证 | 四源（页面/网络/SQLite/磁盘）与五源（+Python 索引）交叉校验方法的建立 |
| 会话持久化 | `conversationId` 存 localStorage，消息实际在 SQLite |

---

## 3. 子阶段实施历程

| 顺序 | 子阶段 | 目标 | 主要修改 | 测试 | 判定 | 报告 |
|---|---|---|---|---|---|---|
| 1 | **5-A**（2026-12-10 20:09–20:30） | 前端工程骨架 + 代理通道 | 新建 `frontend/` **14 个文件 / 71,164 B**（`index.html`、`package.json`、`vite.config.js`、`main.js`、`App.vue`、`router`、`api/http.js`、`api/system.js`、`useReadiness.js`、`StatusBanner.vue`、`DocumentsView.vue`、`ChatView.vue`、`styles/index.css` 等） | 构建通过；浏览器可打开；**真实 `/api/health` 代理联调 NOT RUN**（Java 未启动 + 8080 被第三方占用） | **PASS**（限工程骨架） | `PHASE-5-A-IMPLEMENTATION-REPORT.md` |
| 2 | **5-B-0**（2026-12-11 18:52–19:00） | 隔离启动与基础环境联调 | **0 行产品代码改动**；`vite.config.js` 临时改 1 行（8080→18080）并回滚 | L1 代理（proxy/direct 响应 SHA 相同）、L2 Java 接口、L3 浏览器；37 项断言全过 | **PASS**（run1 FAIL → run2 PASS） | `PHASE-5-B0-IMPLEMENTATION-REPORT.md` 等 3 份 |
| 3 | **5-B-1**（2026-12-11 19:15–20:30） | 文档管理页面真实联调 | 新建 `api/documents.js`、`components/documents/DocumentStatusTag.vue`；重写 `views/DocumentsView.vue`；收尾修复 `composables/useReadiness.js` 一处调用点 | Python 403 / Java 305（304+1skip）/ 构建 exit 0；35 个测试执行单元；30 项验收标准全 PASS | **PASS**（收尾后） | 6 份（前置 3 + 实施 1 + 收尾 2）+ 本目录测试报告 |
| 4 | **5-C**（2026-12-11 20:54–21:18） | 问答页与真实 RAG 端到端联调 | 新建 `api/chat.js`、`composables/useChatSession.js`、`components/chat/ChatMessageItem.vue`；重写 `views/ChatView.vue`；后端 **0 行改动** | Python 403 / Java 305（304+1skip）/ 构建 exit 0；44 项验收标准 | **PARTIAL**（37 PASS / 4 PARTIAL / 3 NOT RUN） | 5 份 + 本目录测试报告 |

### 阶段衔接关系

- **5-A → 5-B-0**：5-A 只做了骨架，真实联调因端口被占而 NOT RUN；5-B-0 的任务就是把"通道"真正打通并证明它。
- **5-B-0 → 5-B-1**：5-B-0 建立的**双身份四元组 / 持久后台作业 / 隔离参数 / 关停流程**被 5-B-1 与 5-C 原样复用，是后续两个子阶段的**方法论基础设施**。
- **5-B-1 → 5-C**：5-B-1 把"页面 ↔ Java ↔ SQLite ↔ 磁盘"跑通并建立四源校验；5-C 在此基础上加入 Python 生成层，把校验升级为**五源**（+Python 索引），并首次面对**模型冷启动与双层超时**问题。
- **关于 PHASE 5-D / 5-E**：**经用户裁决，不设独立 PHASE 5-D、5-E**。原 5-A 报告中"5-B～5-D"的泛称不再展开；原计划中可能归入"5-D"的内容（会话历史展示、来源展示）**已在 5-C 内完成**（`conversationId` 持久化、历史回读、引用卡片）。**不创建空阶段，不为编号连续而补造。**

---

## 4. 总体测试情况（**不得简单相加冒充唯一测试总数**）

### 4.1 三个层次必须分开看

| 层次 | 指标 | 说明 |
|---|---|---|
| **自动化回归**（Python/Java 单测） | Python `Ran 403 tests OK`；Java `305 run / 304 passed / 1 skipped` | 这两个数字是**同一套测试的不同语言部分**，可并列但**不可与页面测试相加** |
| **阶段集成测试**（本阶段自建的断言集） | 5-B-0 **37 项**、5-B-1 **35 项**（对应 30 项验收标准）、5-C **44 项**（验收标准项数） | 三套断言集**口径不同、不可相加**（5-B-0 无冻结标准，5-B-1/5-C 有） |
| **人工/浏览器验收** | 截图 5-A 2 张、5-B-0 1 张、5-B-1 12 张、5-C 4 张 | 截图只证明"当时页面长什么样"，不构成功能正确性证明 |

### 4.2 逐阶段真实测试结果

| 阶段 | Python | Java | 构建 | 阶段集成测试 | 未运行/跳过 |
|---|---|---|---|---|---|
| 5-A | 未运行 | 未运行 | `vite build` 通过 | 无独立测试（手工验收） | 真实代理联调 **NOT RUN** |
| 5-B-0 | 未运行 | 未运行 | 未重建 | 37 项全 PASS（run2） | run1 **FAIL**；N-1～N-7 见测试报告 |
| 5-B-1 | **403 OK** | **305 / 304 passed / 1 skipped** | exit 0 | 35 个执行单元全 PASS（30 项标准全 PASS） | 413、进度%、`PENDING`/`ACTIVE`、F9-c 等 |
| 5-C | **403 OK** | **305 / 304 passed / 1 skipped** | exit 0 | 44 项：**37 PASS / 4 PARTIAL / 3 NOT RUN** | 真冷启动、同问题重试、Ollama 三类故障等 |

**`skipped=1` 的性质**：`RealPythonIntegrationTest` 由 `@EnabledIfEnvironmentVariable(LOCALRAG_REAL_PYTHON=true)` 门控，**默认跳过属设计**，不是失败。

### 4.3 不得使用的推论

| 禁止推论 | 原因 |
|---|---|
| "Python 403 + Java 305 = 708 项测试全通过" | 两者是不同语言、不同层的测试；且 305 中含 1 项跳过 |
| "5-B-0 37 项 + 5-B-1 35 项 + 5-C 44 项 = 116 项全部通过" | 口径不同（5-B-0 无冻结标准）；且 5-C 有 7 项非 PASS |
| "有截图 = 功能已验证" | 截图不证明数据真实性与引用可追溯 |

---

## 5. 系统当前能力（PHASE 5 完成后）

| 能力 | 状态 | 落点 |
|---|---|---|
| 浏览器访问（`http://127.0.0.1:5173`） | ✅ 可用 | 5-A |
| 服务就绪状态可视化（状态灯 / 横幅 / 索引计数 / Ollama 可达性） | ✅ 可用 | 5-A + 5-B-1 收尾修复 |
| 文档上传（PDF/DOCX/TXT，≤50 MB） | ✅ 可用 | 5-B-1 |
| 文档列表 / 状态标签 / Chunk 数 / 删除（含二次确认） | ✅ 可用 | 5-B-1 |
| 上传/删除结果与数据库、磁盘同步 | ✅ 可用（四源验证） | 5-B-1 |
| 提问并获取真实 RAG 回答 | ✅ 可用（热启动条件） | 5-C |
| 引用来源展示（文件名/类型/页码/片段序号/snippet） | ✅ 可用（与 Chunk 逐字段一致） | 5-C |
| 程序级拒答（检索无据） | ✅ 可用（LLM 零调用） | 5-C |
| 会话持久化与刷新恢复 | ✅ 可用（localStorage + 历史接口） | 5-C |
| Java 重启后历史回读 | ✅ 可用 | 5-C |
| 错误分类提示（网络/超时/业务码/未就绪） | ✅ 部分可用（4 类实测，1 类仅后端级） | 5-B-1 + 5-C |
| 流式输出 | ❌ 不支持 | 后端 `stream=false` |
| 多轮上下文记忆 | ❌ 不支持 | 后端不传历史（见 §6） |

---

## 6. 当前限制和遗留问题

### 6.1 语义限制（最容易被误读）

| # | 限制 | 事实 |
|---|---|---|
| **L-1** | **多轮对话 ≠ 跨轮上下文理解** | Java `ChatService.ask` 只传 `question/topK/candidateK`；`RagAnswerRequest` 无 history 字段；Python `_build_messages` 只产出 `system + user` 两条。**每次提问独立检索、独立生成** |
| **L-2** | 会话**可持久化可恢复**，但**不能声称已实现多轮上下文记忆** | `chat_messages` 保存历史并经接口回读；模型从未看到历史 |
| **L-3** | `conversationId` 存于浏览器 localStorage，消息存于 SQLite | 清理浏览器存储会**丢失当前会话入口**（不知道去查哪个 id），但数据库记录仍存在 |

### 6.2 证据限制

| # | 限制 | 事实 |
|---|---|---|
| **L-4** | **Q2–Q5 的 Chunk 级证据降级** | 为构造"空索引拒答"删除了两份源文档，其 `chunks` 行级联消失，**事后不可重做** Chunk 级逐字段复核；改用**原始样本文件 snippet 溯源**作为降级证据。完整复核仅 Q1、Q7 两次 |
| **L-5** | F9-b 重复删除采用 `dispatchEvent` 而非第二次真实鼠标点击 | 因共享浏览器被外部进程抢占；该替代更严格（`dispatchEvent` 会强制送达 disabled 元素）但**方法学上不等同真实鼠标** |

### 6.3 超时与冷启动风险

| # | 项 | 现状 |
|---|---|---|
| **L-6** | 三层超时 | 前端 `timeout: 0`；Java→Python **60 s**；Python→Ollama **55 s**（55 < 60 是刻意分层，让 Python 先超时返回 502）。**超时风险仍存在** |
| **L-7** | 约 64 秒冷启动**未复现** | 两次"模型未驻留"实测为 8,917 ms / 8,785 ms（OS 页缓存已热，属**半冷**）。**"64 s > 55 s 击穿"风险仍开放** |
| **L-8** | 模型驻留被本机其他应用共享 | 测试期间观察到 `deepseek-r1:7b` 抢占导致我方模型被挤出并重载（8,785 ms）。**该现象不归因于 LocalRAG** |

### 6.4 未验证场景

`persisted=false` 的 UI、来源字段 `null` 渲染、Ollama 不可达、生成超时、模型返回非法内容、Java 自身 503（在 `/api/chat` 上）、冷启动后同问题重试、同问题冷热对照、413 超大文件、上传进度百分比、进程命令行/父子树。

（详见 5-C 实施报告 U1–U11 与 5-B-1 测试报告 N-1～N-7）

---

## 7. 阶段总体判定

| 子阶段 | 判定 | 依据 |
|---|---|---|
| **5-A** | **PASS** | 工程骨架与构建通道完成；真实代理联调当时 NOT RUN（已如实记录） |
| **5-B-0** | **PASS** | run2 中 P1–P5、P7、L1–L3 全通过；`SHUTDOWN_COMPLETE=True`、`ORPHAN_UNVERIFIED=0`；**run1 曾 FAIL** |
| **5-B-1** | **PASS** | 30 项验收标准收尾后全 PASS；Python 403 / Java 305；正式数据零变化 |
| **5-C** | **PARTIAL** | 44 项：37 PASS / 4 PARTIAL / 3 NOT RUN / 0 FAIL |

### 主阶段总体判定：**PARTIAL**（核心功能闭环完成，部分验证与证据条件尚未完整满足）

**理由（不得因某子阶段 PASS 就把整个 PHASE 5 判为 PASS）**：

1. **4 个子阶段中 3 个 PASS、1 个 PARTIAL**。5-C 的 PARTIAL 不是"环境未测"的托词，而是**明确列出了 7 项非 PASS**（4 PARTIAL + 3 NOT RUN），且其中"真冷启动未复现""同问题重试未执行""参数不合法页面级未验证"属**本可补测而未补测**的项目。
2. **5-B-0 的 PASS 建立在 run1 FAIL 之上**，其方法学限制（命令行不可读 → 隔离只能间接证明）至今未消除。
3. **功能层面用户可用的闭环已经完成**：上传 → 索引 → 提问 → 回答 → 引用 → 历史恢复，全部有真实证据。因此**不是 BLOCKED，也不是 FAIL**。
4. 取 **PARTIAL** 而非其他档位：主阶段判定只在冻结验收档位 `PASS / PARTIAL / BLOCKED / FAIL` 中选取，**不新增第五种档位**。功能闭环已完成且有真实证据，故**不是** BLOCKED 或 FAIL；但 5-C 存在 4 项 PARTIAL 与 3 项 NOT RUN，无法满足"全 PASS"，因此按冻结标准对 `PARTIAL` 的定义（功能行为正确，但证据/验证不完整）**保守聚合为 PARTIAL**。

> **判定口径说明**：本档位与 5-C 各 AC 的判定同级同表，未引入 `CONDITIONAL PASS` 等冻结表外档位（该表述仅在 PHASE 3 的子阶段级历史上使用过，**不适用于本主阶段**）。

> **不得表述为「PHASE 5 已完全通过」**。准确表述为：**PHASE 5 功能闭环完成；验收层面 5-C 为 PARTIAL（4 PARTIAL + 3 NOT RUN），主阶段整体判定为 PARTIAL（核心功能闭环完成，部分验证与证据条件尚未完整满足）。**

---

## 8. 后续阶段衔接

| 衔接项 | PHASE 5 已提供 | 下一阶段仍需处理 |
|---|---|---|
| **PHASE 6（便携部署）** | 三服务可手工编排启动、双身份关停流程、隔离参数经验、代理通道形态 | **尚未开始**。需把三服务手工编排转为**双击启动脚本 + 健康检查 + 静态托管**；必须处理"先预热模型、服务才可用"的时序（L-7）；`dist` 的运行时验证在 5-A 即标为 NOT RUN，留待 PHASE 6 |
| **PHASE 7（收尾与论文）** | 全部子阶段报告、证据目录、四源/五源校验方法 | 论文"系统实现"章节可直接引用 5-A/5-B-0/5-B-1/5-C 报告；须在论文中如实陈述 L-1～L-8 限制，**不得夸大** |

**明确声明**：便携部署与论文工作**均未开始**，本总览不宣称任何 PHASE 6/7 成果。

---

## 9. 本阶段文档索引

| 文档 | 作用 |
|---|---|
| `PHASE-5-A-IMPLEMENTATION-REPORT.md` | 5-A 实施报告（历史补录件） |
| `PHASE-5-B-PRECHECK.md` | PHASE 5-B 阶段级前置核查（历史补录件） |
| `PHASE-5-B0-IMPLEMENTATION-REPORT.md` | 5-B-0 实施报告（run1 FAIL → run2 PASS） |
| `PHASE-5-B0-INTEGRATION-TEST-REPORT.md` | 5-B-0 集成测试报告（37 项） |
| `PHASE-5-B0-ACCEPTANCE-RESULT.md` | 5-B-0 验收结果（16 项） |
| `PHASE-5-B1-READONLY-INVENTORY.md` | 5-B-1 只读现状核查 |
| `PHASE-5-B1-IMPLEMENTATION-PLAN.md` | 5-B-1 实施计划 |
| `PHASE-5-B1-ACCEPTANCE-CRITERIA.md` | 5-B-1 验收标准（30 项，冻结原件） |
| `PHASE-5-B1-IMPLEMENTATION-REPORT.md` | 5-B-1 实施报告（原始实施记录） |
| `PHASE-5-B1-INTEGRATION-TEST-REPORT.md` | 5-B-1 集成测试报告 |
| `PHASE-5-B1-CLOSEOUT-REPORT.md` | 5-B-1 收尾报告 |
| `PHASE-5-B1-ACCEPTANCE-REASSESSMENT.md` | 5-B-1 重新判定 |
| `PHASE-5C-READONLY-INVENTORY.md` | 5-C 只读现状核查 |
| `PHASE-5C-IMPLEMENTATION-PLAN.md` | 5-C 实施计划 |
| `PHASE-5C-ACCEPTANCE-CRITERIA.md` | 5-C 验收标准（44 项，冻结原件） |
| `PHASE-5C-IMPLEMENTATION-REPORT.md` | 5-C 实施报告（**最终修订版**） |
| `PHASE-5C-INTEGRATION-TEST-REPORT.md` | 5-C 集成测试报告 |
| `PHASE-5C-ACCEPTANCE-RESULT.md` | 5-C 验收结果（**最终修订版**） |
| `PHASE-5-DEVELOPMENT-LOG.md` | PHASE 5 主开发日志 |
| `PHASE-5-DOCUMENT-INVENTORY-AND-CLOSEOUT.md` | 文档完整性与收尾记录 |
