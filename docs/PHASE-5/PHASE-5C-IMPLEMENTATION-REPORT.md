# PHASE 5-C 实施报告（问答页 + 真实 RAG 问答端到端联调）

- 项目：`D:\GraduationProject\LocalRAG`
- 工作根：`.tmp/phase-5c-run/`（80 文件 / 6,576,132 B，含 `evidence/` 与 4 张截图）
- 执行时间：2026-12-11 20:54 – 21:18
- 依据：`PHASE-5C-READONLY-INVENTORY.md` / `PHASE-5C-IMPLEMENTATION-PLAN.md` / `PHASE-5C-ACCEPTANCE-CRITERIA.md`（均在前置阶段交付）
- **最终判定：PARTIAL**（44 项中 **37 PASS / 4 PARTIAL / 3 NOT RUN / 0 FAIL**；全部偏差均为"未执行 / 未按规格执行 / 仅在非页面层验证"，**无任何产品行为违反验收标准**）

> **适用范围声明（修订新增，置前披露）**：本阶段验证的是本机**当前页缓存状态**下的模型驻留、重载和热启动行为。真正约 **64 秒**的冷启动**尚未复现**，因此**无法判断其是否会超过 Python 服务的 55 秒生成超时限制**。该风险仍处于**开放状态**，本阶段**不宣称已解决**。

---

## 1. 修改文件及前后 SHA-256

**授权范围：仅 4 个前端文件。0 行 Java、0 行 Python、未改 Ollama 配置。**

### 新增（3 个）

| 文件 | 字节 | SHA-256 |
|---|---|---|
| `frontend/src/api/chat.js` | 8,801 | `92D56232F33E043539AA7ACB801CCC14665F110A733E1AFCC1F240F10D275047` |
| `frontend/src/composables/useChatSession.js` | 7,716 | `C0A31FC9F7E0DE9C86E76ABD713D9966B12261C576F2C3EA7D6B9683E7523CD2` |
| `frontend/src/components/chat/ChatMessageItem.vue` | 6,365 | `682D1E366E0F8CE6788C8494CB2BB5A4593EC9E3172B6E04C8AF5660CFDFC93A` |

### 重写（1 个）

| 文件 | 修改前 | 修改后 | 字节变化 |
|---|---|---|---|
| `frontend/src/views/ChatView.vue` | `081692F9D8F24520A141017AC4D558C83B0CE2DEDCDA6C76659AFC04DDA85A1C`（占位页） | `1442D5FD29B7CDAE4E7F0903002538E4A68D737EEC8A07B5CE4E5465B89D08B1` | 1,894 → 10,354 |

### 受保护文件复核（全部 = 基线，逐项 match=True）

`http.js` `AE6858AD…`｜`useReadiness.js` `547B2950…`｜`documents.js` `A5E62A71…`｜`DocumentsView.vue` `A65E4096…`｜`DocumentStatusTag.vue` `EFE8F996…`｜`App.vue` `5B5058E6…`｜`vite.config.js` `4C7B6E06…`｜`package.json` `09078CBB…`｜`router/index.js` `A737F9E2…`｜`main.js` `7C534058…`｜JAR `A028A308…`

### 备份与回滚

`backup/` 内存 3 个原始文件（`ChatView.vue`、`package.json`、`vite.config.js`），SHA 与改动前一致。项目无 Git，回滚依赖此备份（记录见 `evidence/backup-record.txt`）。

---

## 2. 回归测试结果（全部通过，未运行项为 0）

| 套件 | 命令 | 结果 |
|---|---|---|
| Python unittest | `.venv\Scripts\python.exe -m unittest discover -s tests` | **403 tests OK**，exit 0，10.932 s（= 基线 403） |
| Java Maven | `mvn -q test` | **exit 0**，31 个 surefire 报告：tests **305** / passed **304** / failures **0** / errors **0** / skipped **1**（`RealPythonIntegrationTest`，`@EnabledIfEnvironmentVariable` 默认跳过，= 基线） |

隔离确认：13/13 个 `@SpringBootTest` 均有 `@DynamicPropertySource` 覆盖数据库路径；测试期间正式 `data/` 未被写入（最终 SHA 与指纹均等于基线）。

---

## 3. 前端构建结果

| 阶段 | 命令 | 结果 |
|---|---|---|
| 构建 | `npm run build` | **exit 0**，6.21 s |
| 产物 | — | `ChatView-*.js` **13.65 kB**（gzip 6.65 kB）、`ChatView-*.css` **4.02 kB**；`DocumentsView` 未见回归（10.10 kB，与 5-B-1 一致） |

日志：`logs/build.log`。

---

## 4. 浏览器真实联调证据

三服务以**持久后台作业**启动，双身份核验（**证据分两处**：`evidence/identities.json` 覆盖 Python 与 Java；**Vite 的身份不在该文件内**，见 `evidence/identities-before-stop.json` 的 `"vite"` 节点）：

| 服务 | 作业 ID | launcher | listener |
|---|---|---|---|
| Python 8001 | `pwsh-30` → `pwsh-36` | 14472 → 15428（`.venv\Scripts\python.exe`） | 3640 → 8260（`Anaconda3\python.exe`） |
| Java 8080 | `pwsh-31` → `pwsh-34` → `pwsh-37` → `pwsh-38` | 11788 → 19512 → 5940 → 12596 | 同 launcher |
| Vite 5173 | `pwsh-32` | 18408 `cmd.exe` | 28024 `node.exe` |

**全部问答动作均由页面输入框 + 发送按钮发起**（`browser_click` / 页面内真实事件链路），未用 curl 代替页面联调。curl 仅用于：① 上传隔离样本；② 删除文档构造空索引；③ 后端 400 契约旁证。

| # | 用例 | 结果 | 关键证据 |
|---|---|---|---|
| CF1 | 页面结构完整 | PASS | 消息列表 / 输入框 / 发送 / 等待反馈 / 错误区 / 空态 / 会话标识 七项齐备；无「PHASE 5-C 实现」占位残留 |
| CF2 | 空会话初始态 | PASS | 「还没有对话。输入问题开始第一次提问…」+ 输入为空时发送禁用 |
| CF3 | 单轮问答成功 | PASS | 等待反馈「正在思考…已等待 N 秒」→ user + assistant 气泡 → 内容与 `answer` 一致 → 输入框清空 → 等待期间发送禁用 |
| CF4 | conversationId 生成与回用 | PASS | 首次响应 `c8cccbaed3a649cd882a7cac4f17f9a2` → localStorage `localrag.chat.conversationId.v1` → 第二次请求体携带同一值 → 响应同值 |
| CF5 | 多轮（线程化） | PASS | 同一会话 7 组问答 = 14 行，user/assistant 交替，顺序正确，每组各自带来源 |
| CF6 | 引用来源展示 | PASS | 每条 assistant 气泡 5 张来源卡（文件名/类型/页码/片段序号/snippet）；数量 == `sources.length` |
| CF8 | 拒答正常呈现 | PASS | `refused=true` → 徽标「未检索到相关资料」+ 固定文案 + 无来源卡 + **无错误弹窗** |
| CF9 | 历史回读（刷新恢复） | PASS | 真重载后 12→10 条消息与来源全量复原；提示「历史恢复于 21:05:37」 |
| CF11 | 输入校验与前端预校验 | **PARTIAL** | **前端本地预校验已验证**：① 空问题发送按钮禁用 + `submit()` 双重判断；② >1000 字符有计数告警。**后端级已验证**：1001 字符 / 纯空白 / `{}` 经 curl 返回 400 `VALIDATION_ERROR`（`evidence/req-*.json`）。**页面级未验证**：标准第 ③ 项要求"后端 400 时页面显示可读错误"，因前端预校验拦截，页面从未收到后端 400 → 该完整路径无运行期证据 |
| CF7 | 来源字段 `null` 渲染 | **代码审阅 PASS，运行期 NOT RUN** | 真实来源字段均非空，无法构造；见 §10 |
| CF10 | `persisted=false` 降级提示 | **代码审阅 PASS，运行期 NOT RUN** | 写库失败不可安全构造；见 §10 |

**重复发送防护**（同 tick 连点 3 次）：`POST /api/chat` 计数 = **1**，消息 8→10（+1 对），无重复提交。

---

## 5. 五源一致性记录

### 5.1 逐次问答的其中一次完整校验（首问，Q1）

`evidence/five-source-q1.json`：

| 源 | 结果 |
|---|---|
| ① 页面 DOM | assistant 文本 == 响应 `answer`；来源卡 5 张 == `sources.length` 5 |
| ② 响应 JSON | 200；`retrieval.hits` = 5 == `sources.length` = 5；`refused=false` 且 `sources` 非空，自洽 |
| ③ `chat_messages` | 该会话新增 **2 行**（id 1 user / id 2 assistant）；`user.content` == 请求问题（27 字）；`assistant.content` == 响应 `answer`；`assistant.sources` 反序列化后与响应逐字段相等 |
| ④ `chunks` | 5 条来源的 `chunkId` **全部存在**；`snippet_is_substring=true`（长度均 120）；`documentId/sourceFile/sourceType/pageNumber/chunkIndex/startOffset/endOffset` **八个字段逐字段相等** → `all_checks_pass=true` |
| ⑤ 索引状态 | `/api/index/status` docs=2 / chunks=14 == 隔离库 READY 文档 2 / Chunk 14 |

### 5.2 全部 7 条 assistant 消息

| 消息 | 来源数 | chunk 库内复核 | snippet 溯源（对原始样本文件） |
|---|---|---|---|
| id 2（Q1 标记词） | 5 | **PASS**（`all_checks_pass=true`，已存档） | PASS |
| id 4（Q2 三步） | 5 | 不可复核（源文档已删除，见下） | **PASS** |
| id 6（Q3 两路检索） | 5 | 同上 | **PASS** |
| id 8（Q4 无关问题→模型级拒答） | 5 | 同上 | **PASS** |
| id 10（Q5 嵌入模型名） | 5 | 同上 | **PASS** |
| id 12（空索引→程序级拒答） | 0 | 空集，自洽 | 空集 |
| id 14（空闲后再次提问） | 2 | **PASS**（`all_checks_pass=true`） | PASS |

`evidence/snippet-traceability.json`：**7 条消息的全部 snippet 均可溯源到原始样本文件正文**（`all_snippets_traceable=true`），证明引用片段不是拼接或编造的。

**必须披露的限制**：Q2–Q5 的 `chunkId` 在库内复核为 `false`，原因是**我随后为构造"空索引拒答"场景删除了这两份文档**，其 `chunks` 行随之级联删除。这不是产品缺陷，但导致这 4 条消息的 chunk 级逐字段复核**事后不可重做**；我已用"原始样本文件 + snippet 子串"做了替代溯源。

**因此 AC-CS1 的覆盖率为「2 次完整复核（Q1、Q7）+ 4 次降级溯源（Q2–Q5）」，判定为 PARTIAL——不得宣称"所有成功问答均完成五源完整核验"。**

### 5.3 实时响应与历史回读同构（AC-CS4）

刷新页面后从 `GET /api/chat/conversations/{id}/messages` 取回的 `sources`，与当时实时响应的 `sources` 在页面上呈现一致（来源卡数、文件名、页码、片段序号均相同）。实时响应与持久化共用同一个 `ChatService.ChatSource` record，结构上同构。

---

## 6. Ollama `/api/ps` 快照与冷/热/空闲记录

### 6.1 `/api/ps` 快照序列（关键，含他方应用干扰）

| 时刻 | `model_count` | 驻留模型 | 说明 |
|---|---|---|---|
| 20:54（步骤 0） | 0 | — | 无模型驻留 |
| 20:59（回归后） | 0 | — | 仍无驻留 → **冷启动窗口成立** |
| 21:01:38（首问前） | 0 | — | 再次确认，`evidence/ollama-ps-before-cold.json` |
| 21:02:11（首问后） | 1 | **`qwen2.5:7b`** | 4,755,397,016 B VRAM，context 4096，`expires_at 21:07:03` |
| 21:16:34（空闲后） | 1 | **`deepseek-r1:7b`** | **`qwen2.5:7b` 已被挤出**，`expires_at 21:18:06` |
| 21:17:xx（空闲后提问完成） | 1 | **`qwen2.5:7b`** | 我方模型被重新载入 |

**⚠️ 归因声明**：21:16 出现的 `deepseek-r1:7b` 与本项目无关 —— 本项目全程只使用 `qwen2.5:7b`，且**未启停、未切换、未配置 Ollama**（pid 22248 与 version 0.40.21 全程未变）。该模型由本机其他应用加载并占用显存。**不得将外部应用行为归因于 LocalRAG。**

### 6.2 三次场景记录

| 场景 | `/api/ps` 前 | HTTP | 耗时 | `/api/ps` 后 | 结果 |
|---|---|---|---|---|---|
| **无模型驻留（首问）** | 0 个模型 | **200** | **8,917 ms** | `qwen2.5:7b` 驻留 | 回答正确（命中 `ZQ-MARK-5B1-A7X3`），2 条来源 |
| **热启动（第 2 问）** | `qwen2.5:7b` 驻留 | 200 | **2,150 ms** | 仍驻留 | 回答正确（三步） |
| **空闲后再次提问** | `deepseek-r1:7b`（我方模型未驻留） | 200 | **8,785 ms** | **`qwen2.5:7b`（重新载入）** | 回答正确，2 条来源，`modelReloaded=true` |
| 第 3 问（热） | 驻留 | 200 | 966 ms | — | 正确 |
| 第 4 问（无关问题） | 驻留 | 200 | 1,119 ms | — | 模型级拒答（见 §7.1） |
| 第 5 问（连点 3 次） | 驻留 | 200 | 974 ms | — | 仅 1 次请求 |

**⚠️ 对照口径说明（修订新增）**：上表"无模型驻留（首问）"与"热启动（第 2 问）"**不是同一个问题**（前者 27 字、后者 20 字；`chat-messages-dump.json` 中 user 消息长度依次 27/20/20/23/17/19/24）。因此 8,917 ms → 2,150 ms 的差异虽能反映"模型是否驻留"带来的速度变化，但**不满足 AC-CT3 要求的"同一问题"对照协议** → CT3 判 **PARTIAL**（详见 §10/U9）。

同样地，本轮**未做**"冷启动后用同一问题重试" → AC-CT2 判 **NOT RUN**（详见 §10/U8）。

### 6.3 **重要限制：64 秒真冷启动未被复现**

PHASE 4.2-E 记录的 **64.0 s 真冷启动未被本次复现**。本次两次"无模型驻留"场景分别耗时 **8,917 ms 与 8,785 ms**，与 PHASE 4.5 记录的 8,182 ms 同量级 —— 说明模型文件已在操作系统页缓存中，属**半冷**而非真冷。

**因此"64 s > Python 55 s 超时"的击穿风险本次仍未获得运行期验证**，只能作为已归档的历史观测 + 本次未复现的事实并存记录。不得据此声称该风险已解决或不存在。

---

## 7. 异常处理结果

### 7.1 一个重要语义区分：两种"拒答"

| 类型 | 触发条件 | 后端表现 | 本次是否实测 |
|---|---|---|---|
| **程序级拒答** | 检索结果为空（索引为空 / 预算不足） | 200，`refused=true`，`sources=[]`，`hits=0`，固定文案，**LLM 零调用**（75 ms） | **实测通过** |
| **模型级拒答** | 检索有结果但与问题无关（`min_retrieval_score` 按 4.4 决策保持关闭，故 RRF 总会返回 top-k） | 200，**`refused=false`**，`sources` 有 5 条，模型按 system prompt 在正文中声明「无法从当前知识库确认该问题」 | **实测出现** |

**含义**：在知识库非空时，"问了库里没有的内容"不会产生 `refused=true`，而是产生**带来源的模型级拒答**。这不违反契约（PHASE 4 就是如此设计），但验收与文案必须区分二者 —— 本报告与页面对此均按实际情况呈现（页面徽标「未检索到相关资料」只在 `refused=true` 时出现）。

### 7.2 已实测的异常类别（**3 类页面级 + 1 类仅后端级**）

> 覆盖范围口径：前 3 类的**页面级差异化提示**均已实测；第 4 类"参数不合法"只有**后端级**响应证据，页面因前端预校验拦截而不会收到该 400，**页面级提示未验证**。故 AC-CE1 判 **PARTIAL**，不得表述为"页面级 4 类"。

| 类别 | 构造 | 后端返回 | 页面提示 | 是否写库 | 覆盖层级 |
|---|---|---|---|---|---|
| **Python 不可达** | 停隔离 Python | **502** `INTERNAL_AI_UNAVAILABLE`（14 ms） | 「内部 AI 服务不可达」+ 错误码 + 重新发送按钮 | **未写**（12 行不变） | **页面级** |
| **Python 503**（索引未就绪） | Python 重启后未 rebuild | **502** `INTERNAL_AI_HTTP_ERROR` + `upstreamStatus=503` | 「检索服务未就绪（Python 返回 503）」+ 上游状态码 | 未写 | **页面级** |
| **Java 不可达** | 停 Java | 代理 **500** 空体 | 「无法连接后端服务」+ `PROXY_ERROR`；且**UI 先禁用发送** + 横幅「无法连接后端服务」 | 未写 | **页面级** |
| **参数不合法** | curl 1001 字符 / 纯空白 / `{}` | **400** `VALIDATION_ERROR`（各自正确文案） | 页面为**双层前端预校验**拦截（**不发请求，故页面级未验证**） | 未写（12 行不变） | **仅后端级** |
| **Java 未就绪**（503 SERVICE_NOT_READY） | —— | 未在 `/api/chat` 上构造 | 页面以 `readiness.ready` 禁用发送 | — | **未验证**（U5） |

### 7.3 **一处必须记录的自我更正**

初次用 `curl -d $body`（PowerShell 变量内联引号）测 400 时，返回了 Spring 默认错误体 `{"timestamp","status":400,"error":"Bad Request","path":"/api/chat"}`，我一度怀疑后端未使用统一错误出口。改用**文件承载请求体**（`--data-binary @file`，UTF-8）重测后，三种用例均返回正确的 `{"error":"VALIDATION_ERROR","message":…}`。

**结论：先前的"默认错误体"是 PowerShell 原生命令参数转义破坏了 JSON 引号所致的假象，不是后端缺陷。** 该更正已写入证据（`evidence/req-*.json` 与本节记录）。

---

## 8. 正式数据零变化证明

`evidence/step0-baseline.txt`（前）vs `evidence/final-verification.txt`（后）：

| 指标 | 前 | 后 | 一致 |
|---|---|---|---|
| `data/` 目录指纹 SHA-256 | `b350498793fb8a3e9d814c60f5d82db4331c63100a0083185510063493d69b5b` | 同 | ✅ |
| `data/localrag.db` SHA-256 | `07CFC2B2172631244C6E05B0CF6C3062B77ACC54E9374E05C6A141C3B0B7BAF4` | 同 | ✅ |
| DB mtime | `2026-12-07T12:17:54.6315451+08:00` | 同 | ✅ |
| `data/uploads` | 不存在 | 不存在 | ✅ |
| WAL/SHM/journal | 无 | 无 | ✅ |
| 文件数 | 1 | 1 | ✅ |

隔离环境：`.tmp/phase-5c-run/iso/`（db / uploads / jvm-tmp / py-tmp），本轮全部业务写入均在此。隔离库最终 14 条 `chat_messages`、1 文档 / 2 chunk。

---

## 9. 进程身份与关停记录

`evidence/shutdown-report.txt`：

1. 关停前对 6 个身份逐一复核（PID / Name / Path / StartTime），写入 `evidence/identities-before-stop.json`
2. `taskkill /PID <launcher> /T /F` → 三个均返回 `ERROR: Access denied`（环境限制，与 5-B-0/5-B-1 一致）
3. 按 v5.1 受限兜底：身份已核验后 `Stop-Process -Force`
4. 关停后：java / python / vite 的 launcher 与 listener 全部 `exists=False`；5173 / 8080 / 8001 / 18080 全部 `LISTENING=0`；**`ORPHAN_UNVERIFIED=0`**
5. **Ollama 未启停**：pid 22248 全程存活，version 0.40.21 未变
6. 后台作业 `pwsh-30/31/32/34/36/37/38` 全部自然结束

**环境事件（如实记录）**：本轮有 **3 次**因在前台工具调用内 `Start-Process` 启动 Java / Python，导致进程在调用结束后被回收（表现为 `HTTP=000` 或代理 500）。这是 5-B-0 已记录的已知环境特性，我偏离了"必须用持久后台作业"的既有做法。每次均改用后台作业重启并补齐证据，未影响任何结论。

---

## 10. 未验证事项清单（含对结论的影响）

| # | 未验证项 | 原因 | 替代证据 | 对结论影响 |
|---|---|---|---|---|
| **U1** | **真冷启动（64 s）** | 模型文件已在 OS 页缓存，两次"无驻留"实测均约 8.8–8.9 s；授权禁止卸载模型/启停 Ollama | PHASE 4.2-E 历史实测 64.0 s；本次未复现 | **不得声称"64 s > 55 s 超时风险已验证/已解决"**；C-T 判据为"如实测量"，故不构成 CT1 的判据缺口，但**风险客观仍开放** |
| **U2** | `persisted=false` 的降级提示 | 写库失败无法安全构造（需破坏 SQLite 或注入异常） | 代码审阅确认分支存在（`useChatSession` 的 `persisted` 判断 + `ChatMessageItem` 的 `el-alert`） | AC-CF10 运行期 **NOT RUN** |
| **U3** | 来源字段 `null` 渲染 | 真实链路中 `documentId/pageNumber/score` 等均非空 | 代码审阅确认 `show()` 对 `null/undefined/''` 返回 "—" | AC-CF7 运行期 **NOT RUN** |
| **U4** | Ollama 不可达 / 生成超时 / 模型返回非法内容 | **授权禁止启停 Ollama、改配置、切模型**；不可控 | 无（**不得用代码审阅冒充实测**） | AC-CE5 所标注的底层三项 **NOT RUN**（CE5 本身作元判据判 PASS，不重复计数） |
| **U5** | Java 自身 503（`SERVICE_NOT_READY`）在 `/api/chat` 上 | 需让启动恢复失败，会破坏隔离环境一致性 | 5-B-1 收尾已在 `/api/documents` 上实测同一门闸；本轮页面通过 `readiness.ready` 禁用发送 | AC-CE1 该项 **NOT RUN** |
| **U6** | Q2–Q5 的 chunk 级逐字段复核 | 我为构造"空索引拒答"删除了两份文档，其 chunks 级联删除，**事后不可逆** | snippet 全部可溯源到原始样本文件；Q1 与 Q7 的 chunk 级复核为 PASS | AC-CS1 **PARTIAL**（2 次完整复核 + 4 次降级溯源） |
| **U7** | 上传进度 / 流式输出 | 后端 `stream=false`，fetch 无进度事件 | 页面如实显示已等待秒数，明示「不提供生成进度百分比」 | 不构成判据缺口，属能力披露 |
| **U8** | 冷启动后的**同一问题重试**（AC-CT2） | **本轮未执行**：7 次提问均为不同问题（`chat-messages-dump.json` 中 user 内容长度 27/20/20/23/17/19/24）；冷启动虽可构造但未做重试 | 无（未执行即无证据） | AC-CT2 **NOT RUN**——标准无 N/A 档，**不得把未执行标为 PASS** |
| **U9** | 冷/热启动的**同一问题对照**（AC-CT3） | 冷启动问的是"…唯一标记词是什么？"（27 字），热启动问的是"…分成了哪三个步骤？"（20 字），**并非同一问题** | 两组耗时已记录（8,917 ms vs 2,150 ms），仍能反映驻留状态带来的速度差异 | AC-CT3 **PARTIAL**（协议偏移，不记满 PASS） |
| **U10** | **页面级** 400 可读错误（AC-CF11 ③） | 前端两层预校验拦截，请求不会发出 → 页面永远收不到后端 400 | 后端 400 契约经 curl 验证（`evidence/req-*.json`） | AC-CF11 **PARTIAL**（前端预校验 + 后端契约 PASS，页面级路径 NOT RUN） |
| **U11** | **页面级**"参数不合法"差异化提示（AC-CE1 必测项之一） | 同 U10：被前端预校验拦截 | 后端响应体与错误码已留存 | AC-CE1 **PARTIAL**（3 类页面级实测 + 1 类后端级） |

---

## 11. 最终判定

| 组 | 条数 | PASS | PARTIAL | BLOCKED/NOT RUN | FAIL |
|---|---|---|---|---|---|
| C-F 功能 | 11 | 8 | 1（CF11） | 2（CF7、CF10 运行期） | 0 |
| C-Q 真实联调 | 4 | 4 | 0 | 0 | 0 |
| C-S 一致性 | 5 | 4 | 1（CS1） | 0 | 0 |
| C-T 冷热启动 | 5 | 3 | 1（CT3） | 1（CT2） | 0 |
| C-E 异常 | 5 | 4 | 1（CE1） | 0 | 0 |
| C-D 数据隔离 | 4 | 4 | 0 | 0 | 0 |
| C-P 进程关停 | 5 | 5 | 0 | 0 | 0 |
| C-H 报告诚实 | 5 | 5 | 0 | 0 | 0 |
| **合计** | **44** | **37** | **4** | **3** | **0** |

**核算**：条数 11+4+5+5+5+4+5+5 = 44；PASS 8+4+4+3+4+4+5+5 = 37；PARTIAL 1+0+1+1+1 = 4；NOT RUN 2+0+0+1 = 3；37+4+3+0 = 44 ✓

### 总判定：**PARTIAL**

**判 PARTIAL 而非 PASS 的理由（按验收标准 §9.1 严格执行，不上调）**：

1. **C-F 未全 PASS**：AC-CF7、AC-CF10 运行期无法验证（U2/U3）；AC-CF11 因第 ③ 项"页面收到后端 400 并显示可读错误"未验证而由 PASS 降为 PARTIAL。
2. **C-S 未全 PASS**：AC-CS1 为 **PARTIAL**——6 次成功问答中仅 Q1、Q7 完成 Chunk 级逐字段复核，Q2–Q5 因源文档删除而只能做 snippet 溯源（U6），即"2 次完整复核 + 4 次降级溯源"。
3. **C-T 未全 PASS**：**AC-CT2 判 NOT RUN**——本轮未执行"冷启动后用同一问题重试"（7 次提问均为不同问题），标准无"N/A 转 PASS"规则，不得把未执行的测试标为 PASS；**AC-CT3 判 PARTIAL**——热启动确更快（8,917 ms → 2,150 ms），但未按标准使用"同一问题"作对照。
4. **C-E 未全 PASS**：AC-CE1 为 **PARTIAL**——3 类页面级差异化提示已实测，但标准列为必测的"参数不合法"只在后端层验证，页面级未验证。**AC-CE5 保留 PASS**（它是"不可构造项是否如实标注"的元判据；其底层三项不可验证的事实已单独登记在 U4，不重复计数）。
5. **64 s 真冷启动未复现**（U1）。该项不作为 C-T 的判据缺口（CT1 以其"如实测量"条款判 PASS），但**风险客观仍开放，不得在结论中弱化**。

**不判 FAIL 的理由**：全部偏差的性质是"未执行 / 未按规格执行 / 仅在非页面层验证"，**没有任何一条属于"产品行为不符合验收标准"**；核心链路（真实 Python + 真实 Ollama 的问答、引用可追溯、程序级拒答、多轮留存、刷新/重启恢复、数据零污染、关停完整）均实测通过。

**不判 BLOCKED(环境) 的理由**：核心链路（C-F/C-Q/C-S 的主要功能）已成功验证，不存在"因禁止的操作而无法验证核心链路"的情形。

### 结论陈述（措辞受控）

- 已实现：问答页的真实问答、引用展示、多轮留存、会话持久化与恢复、错误分类提示、重复发送防护。
- 已实现但需注意：**多轮 ≠ 上下文连续**（后端不传历史），页面与文案均未宣称模型记得上一轮。
- 未验证 / 未按规格执行：真冷启动 64 s 超时击穿、冷启动后同问题重试（CT2）、同问题冷热对照（CT3）、页面级 400 提示（CF11 ③ / CE1 ④）、`persisted=false` UI、来源 `null` 渲染、Ollama 三类故障、Java 自身 503。
- **不得声称**：引用"完全正确"（只能说"来源元数据与 Chunk 逐字段一致 / snippet 可溯源"）、"冷启动问题已解决"、"支持上下文连续对话"、"所有成功问答均完成五源核验"。
