# PHASE 6-D 实施准备（Ollama 可选连接与管理）

> 阶段：PHASE 6-D（**仅实施准备，未开始正式实施**）
> 编写时间：2026-12-13
> 结论：**准备就绪，等待授权**。本轮完成了现状取证、约束符合性检查、交互流程设计、进程归属与停止安全设计、接口与数据流设计、实施步骤拆分与验收标准，并登记 6 项需用户决策事项。
> 本文全部"现状"结论均带有**文件路径 + 行号**或**实测输出**；未执行项集中登记在 §12。

---

## 0. 本轮边界（先说清楚做了什么、没做什么）

### 0.1 本轮实际执行（全部只读）

| 类别 | 具体动作 |
| --- | --- |
| 读文件 | 6-A 设计文档（§7.3.4-B、§7.4.3、§7.4.5、§9.1–§9.3.5、§14–§15）、6-B-2/6-B-3/6-C 报告、路由修订提案；Java 源码（Controller/Client/Service/ReadinessState）、Python 源码（app.py/service.py/rag_pipeline.py/schemas.py）、前端源码（App.vue/views/api/composables/router）、便携启动器全文、`application.properties`、`schema.sql` |
| 查进程/端口 | `Get-Process ollama*`、`netstat -ano`（11434 / 8080 / 8001 / 8081 等） |
| 查文件存在性 | Ollama 安装目录、便携根 `config\`、`logs\launcher-state.json` |
| 只读查询 Ollama HTTP | `GET /api/version`、`GET /api/tags`、`POST /api/show`（模型信息读取，**非生成**）。均未改变 Ollama 任何状态 |
| 只读查询系统代理 | 注册表 `Internet Settings`、`urllib.request.getproxies()` / `proxy_bypass()` 计算 |

### 0.2 本轮明确未执行

未修改任何源码/配置/数据库/报告；未安装升级卸载；未启动/停止/重启 Ollama、Java、Python、Vite；未下载模型；未执行任何会改变项目数据的测试；**未创建 6-D 正式实施代码**。全部禁止项与未验证项见 §12。

---

## 1. 现状核查（任务 A）

### 1.1 Ollama 相关配置与默认值

| 项 | 现值 | 证据位置 |
| --- | --- | --- |
| Ollama 地址 | `http://127.0.0.1:11434` | `backend\internal_api\service.py:35` `DEFAULT_OLLAMA_BASE_URL`；`backend\rag_pipeline.py:171` 同值默认参数 |
| 模型名 | `qwen2.5:7b` | `service.py:36` `DEFAULT_OLLAMA_MODEL`；`rag_pipeline.py:172` 同值默认参数 |
| 问答生成超时 | 55.0 s | `service.py:39` `DEFAULT_OLLAMA_CHAT_TIMEOUT`，注释明确"必须短于 Java 侧 60 s 读超时" |
| 版本探测超时 | 2.0 s | `service.py:40` `DEFAULT_OLLAMA_VERSION_TIMEOUT` |
| Java→Python 连接/读取超时 | 2 s / 60 s | `java-backend\src\main\resources\application.properties:6-7` |
| Java→Python 基础地址 | `http://127.0.0.1:8001` | 同上 `:5`；便携启动器运行时按协商端口覆盖 |
| 采样参数 | `temperature=0.2`、`num_predict=512`、`stream=false` | `rag_pipeline.py:197-203` |
| 上下文窗口假设 | `NUM_CTX_TOKENS = 4096`（不修改） | `rag_pipeline.py:38-41` |

**关键结论（硬事实）**：Ollama 地址与模型名是**硬编码常量或默认参数**，Python 侧**没有任何环境变量/配置文件读取入口**（全仓库 Python 仅两处 `os.environ`：`app.py:66` 上传大小、`app.py:82` 临时目录，见 §1.3）。这与 6-A §9.2 的记载一致，是可复现的现状。

### 1.2 Java 后端实现位置

| 能力 | 位置 | 现状 |
| --- | --- | --- |
| Java 自身健康 | `controller\HealthController.java:22` `GET /api/health` | 返回 `{service:"localrag-backend", status:"ok", version:"0.1.0"}`，**不含** Python / Ollama 信息 |
| Python 健康转发 | `controller\InternalAiController.java:29` `GET /api/internal/health` | 直接调 `internalAiClient.health()`，外层包 `{available:true, health:{...}}` |
| Python 健康 DTO | `client\InternalHealthResponse.java` | 记录 `status / service / embedding / index / ollama`；`OllamaInfo(reachable, version, error)` —— **只有可连接性与版本，没有模型列表** |
| 健康响应校验 | `client\InternalAiClient.java:209-232` `validateHealth` | 要求 `ollama.reachable != null`，缺失即抛 `InternalAiInvalidResponseException` |
| 问答调用 | `client\InternalAiClient.java:169` `answerQuestion` + `:38` `RAG_ANSWER_PATH` | 传输与结构校验；Python 502 原样上抛 |
| 问答响应 DTO | `client\RagAnswerResponse.java` | 含 `model` 字段（实际使用的模型名） |
| 业务就绪判定 | `service\ReadinessState.java` | `markReady/markDegraded/markNotReady`，**只由启动恢复驱动，与 Ollama 无关** |
| 就绪状态快照 | `service\IndexStatusService.java` `snapshot()` | 读 `readiness` + Python 索引状态；Python 不可用时 `indexAvailable=false`、统计置 null |
| 错误码 | `exception\InternalAiExceptionHandler.java:26-50` | `INTERNAL_AI_UNAVAILABLE`(502)、`INTERNAL_AI_CONNECT_TIMEOUT`(504)、`INTERNAL_AI_READ_TIMEOUT`(504)、`INTERNAL_AI_HTTP_ERROR`(502, 带 `upstreamStatus`)、`INTERNAL_AI_INVALID_RESPONSE`(502)；`DocumentExceptionHandler.java:79` `SERVICE_NOT_READY`(503) |
| 模型列表/模型选择/Ollama 生命周期 | —— | **完全不存在**（全部 Controller 路由见 §1.6） |

**关键结论**：Java 只是"转发容器健康"，**没有任何 `/api/ollama/*` 接口**，也没有模型列表、模型选择、Ollama 启停任何能力。`aiClient.health()` 全仓库只有 `InternalAiController` 一处调用（已用 `\.health\(\)` 全量检索确认），因此**Python 健康里的 `status=degraded` 不会影响 Java 就绪判定**。

### 1.3 Python AI 服务实现位置

| 能力 | 位置 | 现状 |
| --- | --- | --- |
| 服务实例构造 | `internal_api\app.py:194-196` `create_app()` → `InternalAIService()` | **无参数传入**，全部走默认值 |
| Ollama 客户端持有 | `service.py:112-119` | 构造时创建**一次** `OllamaChatClient(base_url, model, timeout)`，之后复用 |
| Ollama 探测 | `service.py:423-443` `check_ollama()` | `GET /api/version`，2 s 超时，返回 `{reachable, version, error}`；**只读取版本，不读模型列表** |
| 健康汇总 | `service.py:447-459` `health()` | `ready = embedding.loaded and ollama.reachable`；`status` = `ok` / `degraded` |
| 问答 | `service.py:408-419` → `RAGPipeline.answer()` | 每次请求新建轻量 Pipeline，复用同一 `_llm_client` |
| 生成调用 | `rag_pipeline.py:189-232` `OllamaChatClient.chat()` | `POST /api/chat`，`stream=false`；异常统一 `RuntimeError`（HTTP 错误 / 连接失败 / 超时 / 非法 JSON / 结构非法 / 空内容），**不伪装成拒答** |
| 问答路由 | `app.py:361` `POST /internal/rag/answer` | 生成阶段故障 → **502**（`app.py:370` 注释明确"不得伪装成拒答"） |
| 环境变量 | 全仓库仅 2 处业务相关 | `app.py:66` `LOCALRAG_INTERNAL_MAX_UPLOAD_BYTES`；`app.py:82` `LOCALRAG_INTERNAL_TMP_DIR`。`embedding.py:62-63` 仅设 HF 离线标志 |
| Python → Ollama 的关系声明 | `internal_api\__init__.py:5` | "不读写 SQLite 业务数据库，**不启动/停止 Ollama**" |

**关键结论**：Python 侧是唯一真正与 Ollama 通信的组件，但**只有 `/api/version` 探测 + `/api/chat` 生成两条路径**；没有 `/api/tags`（模型列表）、没有 `/api/show`（模型信息）、没有模型切换入口、没有配置读取。

### 1.4 前端现状

| 项 | 位置 | 现状 |
| --- | --- | --- |
| 状态接口封装 | `api\system.js:16-35` | 三个只读接口：`/api/health`、`/api/index/status`、`/api/internal/health` |
| Ollama 状态读取 | `composables\useReadiness.js:87-99` `probeInternal()` | `state.ollama = payload?.health?.ollama`（**只拿到 reachable/version/error**） |
| 状态展示 | `components\common\StatusBanner.vue:49-51` | `reachable === false` 时追加一句"本地模型（Ollama）当前不可达，问答请求可能失败" |
| 问答页 | `views\ChatView.vue` | 用 `readiness.ready`（Java 业务就绪）控制能否提问（`:49-52`）；**与 Ollama 无关** |
| 模型展示 | `ChatView.vue:124` | 只在回答元信息里显示 `lastMeta.model`（来自后端回答体的 `model` 字段） |
| 模型选择 | —— | **不存在**：无设置页、无下拉、无 API |
| 路由 | `router\index.js` | 仅 `/documents`、`/chat` 两条（hash 模式） |
| 问答错误文案 | `api\chat.js:85-131` | 6 个错误码 + 2 个上游状态码（503/422）文案；`INTERNAL_AI_HTTP_ERROR` 标题为"模型生成失败" |
| 冷启动提示 | `ChatView.vue:53-55, 209-213` | 等待 ≥20 s 时提示"首次提问可能正在加载模型（冷启动约 1 分钟）" |

**关键结论**：前端**已经能感知 "Ollama 不可达" 这一个布尔事实**，但没有模型列表、没有模型选择、没有 Q&A READY 概念、也没有"启动 Ollama"入口。

### 1.5 便携启动器现状

`LocalRAG-Portable\app\launcher\localrag.ps1`（36,290 B / 763 行 / `D87AEFBE273A337D…`）：

| 位置 | 内容 | 结论 |
| --- | --- | --- |
| `:18` | 注释"不探测、不启停、不管理 Ollama（属 PHASE 6-D）" | 有意不做 |
| `:302-306` | Python 就绪**只看** `embedding.loaded`；`status != ok` 仅告警 `Python 已就绪，但 Ollama 暂不可达` | 6-C 已把应用就绪与 Ollama 解耦 |
| `:602` | 停止输出"LocalRAG 已停止（未触碰 Ollama 及其他程序）" | 现状无 Ollama 逻辑 |
| 全文检索 | `ollama|Ollama|11434` 仅命中上述 4 处注释/文案 | **零实现** |

`netstat`/`Get-Process` 显示 11434 上 listener 为 PID 24180（用户在应用之外启动），启动器全程未触碰。

### 1.6 现有接口全清单（用于规划"新增最小集"）

**Java（`java-backend\src\main\java`）**

| 方法 | 路径 | 用途 |
| --- | --- | --- |
| GET | `/api/health` | Java 自身健康 |
| GET | `/api/index/status` | 业务就绪 + 索引统计 |
| GET | `/api/internal/health` | 转发 Python 健康（含 ollama 可达性） |
| POST | `/api/chat` | 一次问答 |
| GET | `/api/chat/conversations/{id}/messages` | 会话历史 |
| POST / GET / GET / DELETE | `/api/documents`、`/api/documents/{id}` | 文档增删查 |

**Python（`backend\internal_api\app.py`）**

| 方法 | 路径 | 行号 |
| --- | --- | --- |
| GET | `/internal/health` | 209 |
| GET | `/internal/index/status` | 214 |
| POST | `/internal/documents/process` | 219 |
| POST | `/internal/index/documents` | 316 |
| DELETE | `/internal/index/documents/{document_id}` | 332 |
| POST | `/internal/index/rebuild` | 342 |
| POST | `/internal/rag/answer` | 361 |

### 1.7 本机 Ollama 运行实测事实（只读采集）

| 项 | 实测值 |
| --- | --- |
| 安装路径 | `C:\Users\<用户名>\AppData\Local\Programs\Ollama\ollama.exe`（存在） |
| PATH | `where ollama` → 同上路径，**已在 PATH 中** |
| 进程 1 | `ollama` PID **24180**，路径 `...\Programs\Ollama\ollama.exe`，启动时间 `2026-12-13 14:31:59`（**服务进程**） |
| 进程 2 | `ollama app` PID **30916**（进程名含空格），路径 `...\Programs\Ollama\ollama app.exe`，启动时间 `2026-12-13 14:31:58`（**托盘 GUI**） |
| 监听 | `TCP 127.0.0.1:11434 LISTENING 24180` |
| `GET /api/version` | **200** `{"version":"0.40.21"}` |
| `GET /api/tags` | **200**，3 个模型：`nomic-embed-text:latest`(274 MB)、`qwen2.5:7b`(4.68 GB)、`deepseek-r1:7b`(4.68 GB) |
| `POST /api/show {"name":"qwen2.5:7b"}` | **200**，含 `details.family=qwen2`、`parameter_size=7.6B`、`quantization_level=Q4_K_M`、`model_info` 33 键、`capabilities=completion,tools` |
| `POST /api/show` 不存在模型 | **404 Not Found** → 可据此判定"模型未安装" |
| 本机 IPv4 | `10.178.235.209`、`192.168.229.1`、`192.168.101.1`（后两个为虚拟网卡，C-2 判定需注意） |
| 系统代理 | `ProxyEnable=1`，`ProxyServer=127.0.0.1:7897`，`ProxyOverride` 含 `localhost;127.*;192.168.*;10.*;172.16-31.*;<local>` |

> **重要推论（远程 Ollama 的风险，见 §10 R-1）**：Python `urllib` 会读取系统代理。实测
> `getproxies() = {'http': 'http://127.0.0.1:7897', ...}`，而 `proxy_bypass()` 对
> `127.0.0.1` / `localhost` / `10.178.235.209` / `192.168.1.50` 返回 **True**（不走代理），
> 对 `ollama.example.com` / `8.8.8.8` 返回 **False**（**走代理**）。
> 即：本机/内网 Ollama 不受影响，**远程 Ollama 会被系统代理接管**，在 6-D 必须显式处理。

### 1.8 能力缺口清单（G）

| 编号 | 缺口 | 现状证据 | 归属 |
| --- | --- | --- | --- |
| G-1 | Ollama 地址/模型不可配置 | `service.py:35-36` 硬编码；无 env/文件读取 | 6-D |
| G-2 | 无模型列表读取 | 无 `/api/tags` 调用；`OllamaInfo` 无 models 字段 | 6-D |
| G-3 | 无模型信息读取 | 无 `/api/show` 调用 | 6-D |
| G-4 | 无模型选择与持久化 | 无接口、无配置文件、`chat_messages` 无 model 列 | 6-D |
| G-5 | 无 Q&A READY 概念 | 前后端均无此状态；现有只有 Java 业务就绪 | 6-D（D-7） |
| G-6 | 无"是否启动 Ollama"询问 | 启动器零实现 | 6-D |
| G-7 | 无进程归属判定 | 启动器零实现 | 6-D（D-9） |
| G-8 | 无停止 OWNED Ollama 能力 | 启动器停止只处理 python/java | 6-D |
| G-9 | 无地址分类 | 无任何地址解析逻辑 | 6-D（D-9） |
| G-10 | 无"Ollama 未安装"检测 | 启动器无安装路径检查 | 6-D（§9.1-A） |
| G-11 | 问答失败文案不区分"Ollama 未连接" | 统一落到 `INTERNAL_AI_HTTP_ERROR`「模型生成失败」 | 6-D（可选改进） |
| G-12 | 6-C 的 Ollama 离线分支未实测 | 6-C L-1：`status != ok` 告警分支未触发 | 6-D 补测 |
| G-13 | 6-C 的收尾钩子未确认 | 6-C L-4：Python/Java 关闭日志未稳定观察到 | 6-D 补测 |

---

## 2. PHASE 6-A 约束符合性检查

### 2.1 D-5（Ollama 可配置与边界）

| 6-A 要求 | 当前实现 | 符合？ | 6-D 需做 |
| --- | --- | --- | --- |
| 允许自定义地址与模型 | 硬编码，无法自定义 | ❌ 不符合 | 新增配置读取（env/文件） |
| 默认地址 `127.0.0.1:11434`、默认模型 `qwen2.5:7b` | 一致 | ✅ | 保持为默认值 |
| 模型**只能从已安装模型中选择** | 无模型列表能力 | ❌ | 新增 `/api/tags` 读取 + 下拉 |
| **不自动下载模型** | 无任何拉取逻辑 | ✅ | 保持（禁止实现 pull） |
| **不修改 Ollama 自身配置** | 未触碰 | ✅ | 保持（只写我们自己的配置文件） |
| **不关闭用户原本启动的 Ollama** | 未触碰任何 Ollama 进程 | ✅ | 保持并显式实现 `USER_EXISTING` |
| **"能连接" ≠ "拥有进程"** | 无所有权概念 | ❌ | 新增三态判定 |
| **Ollama 不参与应用启动成功判定** | 启动器已解耦（`:302-306`）；Java `ReadinessState` 与 Ollama 无关；`health()` 仅被一个转发接口使用 | ✅ **已符合** | 6-D 新增能力后**必须继续保证**（回归项） |

### 2.2 D-7（Q&A READY 用 tags + show，禁 generate）

| 6-A 要求 | 当前 | 6-D 需做 |
| --- | --- | --- |
| 预检查 = `GET /api/tags` + `POST /api/show` | 均未实现（**本轮已实测两者在 Ollama 0.40.21 均可用**，`/api/show` 对缺失模型返回 404） | 新增两项检查 |
| **启动阶段禁止 `/api/generate`** | 当前全仓库无 `/api/generate` 调用（只有 `/api/chat` 与 `/api/version`） | 保持；预检查不得引入 generate |
| 预检查通过 ≠ 推理必然成功 | 无该语义 | 新增"预检查通过/首次生成失败"两态 |
| Q&A READY=false 不影响文档管理、不阻塞启动 | 当前天然满足（无耦合） | 新增后必须保持（回归项） |
| 现有 `/api/internal/health` 已具备大部分信息 | `ollama{reachable,version,error}` | 扩充为含 `models`/`precheck` |

### 2.3 D-9（地址五分类 + 所有权）

| 6-A 要求 | 当前 | 6-D 需做 |
| --- | --- | --- |
| 地址分类 C-1 回环 / C-2 本机非回环 / C-3 远程 / C-4 UNKNOWN | 无 | 新增分类器（DNS 解析 + 本机网卡比对） |
| 仅 C-1（必要时 C-2）可进 `OWNED` | 无 | 与所有权判定绑定 |
| C-3/C-4 永不管理 | 无 | 显式禁止分支 + 日志 |
| 地址非法 → 按 UNKNOWN 并报配置错误，不得回落默认静默继续 | 无 | 配置校验 |

### 2.4 D-10（遗留 READY 逐服务恢复）

| 6-A 要求 | 当前 | 结论 |
| --- | --- | --- |
| 禁止"READY 但探针不通就直接全量重启" | 6-C 实现的是"记录无法核验 → 忽略旧记录后重新启动"，**逐服务**判定（python/java 各自 `Test-OwnedRecord`），没有全量无条件重启 | ✅ 符合 |
| 逐个核验四项（PID / 启动时间 / 路径 / 项目专属健康） | 6-C 用五重核验（PID+名称+创建时间±2s+完整路径+路径在便携根内） | ✅ 更严 |
| 身份未知不关闭 | `Stop-RecordSafely` 返回 `failed` 且不停止 | ✅ |
| 端口被他人占用则重协商 | `Select-FreePort` 跳过他人端口 | ✅ |
| 无法安全恢复则报错停止、不循环重启 | 端口上已有本项目实例但无有效记录 → 中止并提示；候选耗尽 → 报错 | ✅ |
| **6-D 新增 Ollama 后** | —— | 须把 Ollama 纳入同一逐服务核验框架（**新增回归项**） |

### 2.5 与十项核心原则（用户本轮给定）的对照

| # | 原则 | 当前 | 6-D 落点 |
| --- | --- | --- | --- |
| 1 | 无 Ollama 仍能启动，文档管理可用 | ✅ 已满足（6-C 实测 61 项，Ollama 在线但无耦合） | 保持 + 新增离线实测 |
| 2 | 有 Ollama 时可连接、查状态、读模型、选模型 | ❌ 仅"查可达性" | §6 接口设计 |
| 3 | 启动时由用户决定是否启动，不得擅自 | ✅ 未实现也即不会擅自 | 询问流程（§4 场景 4） |
| 4 | 用户明确同意后才尝试启动 | ✅ | 显式同意 + 记录 |
| 5 | 只有 OWNED 可关闭 | ✅ 未关闭任何 Ollama | §5 三态 |
| 6 | 用户自行启动的永不自动关闭 | ✅ 现状符合 | §5 判定矩阵 |
| 7 | 远程只连接不管理 | ✅ 现状符合（无管理能力） | §5.4 / §6 |
| 8 | 不自动下载模型、不改 Ollama 配置 | ✅ | 保持（写入禁止清单） |
| 9 | Application READY 与 Q&A READY 独立 | ✅ 应用就绪已与 Ollama 解耦 | 新增独立状态（§6.5） |
| 10 | 预检查只用 tags/show，禁 generate | ✅ 现状无 generate | §2.2 + 验收项 |

**小结**：10 项原则中 **7 项当前已自然符合**（因为"什么都没做"），3 项（2、3/4 的交互、5 的实现）需要 6-D 实现；而"已符合"的 7 项在 6-D 实现后属于**必须在回归中守住**的红线（§9 单列回归验收）。

---

## 3. 用户交互流程设计（任务 B）

### 3.1 两条交互面的职责划分（先定边界）

| 交互面 | 时间点 | 能做什么 | 不能做什么 |
| --- | --- | --- | --- |
| **启动器**（`start.bat`/`stop.bat` → WinForms 窗口） | 启动前、启动中、停止时 | 检测安装/运行、**询问是否启动 Ollama**、捕获 PID 并判定归属、停止时按归属决定是否关闭 | 不能选择模型、不能读模型列表（不做业务） |
| **应用页面**（浏览器） | 应用就绪后持续 | 显示 Ollama 状态/版本/模型列表、选择模型并持久化、显示 Q&A READY、问答失败原因 | **不能启动/停止 Ollama**（浏览器无进程能力；不引入本地 IPC 服务） |

> **边界理由**：进程生命周期只能由能创建进程的组件负责（启动器）；浏览器的"启动 Ollama"需要额外本地 IPC（新组件），违反"不为本阶段引入不必要的新组件"。因此**"用户主动启动 Ollama"只在启动器窗口提供**；页面只显示"当前未运行，可通过重新双击 start.bat 由启动器启动"。

### 3.2 八个场景

约定：🟦 = 启动器窗口，🟩 = 应用页面。

---

#### 场景 1：本机没有安装 Ollama

| 阶段 | 用户看到 | 可做什么 | 系统行为 |
| --- | --- | --- | --- |
| 🟦 启动 | 窗口追加一行 `[WARN] 未检测到 Ollama（安装路径与 PATH 均未找到）`；**不弹出询问**；启动照常完成 | —— | 应用照常 READY；不阻断任何步骤 |
| 🟩 页面 | 顶部状态灯为"服务已就绪"（应用就绪与 Ollama 无关）；问答页显示"问答不可用：未检测到 Ollama" + 安装说明入口（文案，不含下载动作） | 可正常使用**文档管理**；可查看索引状态 | `GET /api/ollama/status` 返回 `installed=false`、`reachable=false`、`qaReady=false`、`reason=NONE_INSTALLED` |
| 停止 | 无 Ollama 相关动作 | —— | 不尝试任何 Ollama 操作 |

---

#### 场景 2：Ollama 已安装但没有运行

| 阶段 | 用户看到 | 可做什么 | 系统行为 |
| --- | --- | --- | --- |
| 🟦 启动 | 询问框（模态、**不阻塞后台启动**，与启动流程并行）：<br>"检测到 Ollama 已安装但未运行。<br>是否由 LocalRAG 启动它？<br>（不影响文档管理；可稍后手动启动）"<br>按钮：`启动 Ollama` / `不启动` | 二选一 | 无论选哪个，Python/Java 继续按原流程启动 |
| 选"启动 Ollama" | 进度：`正在启动 Ollama…` → 成功：`[OK] Ollama 已启动（PID xxxx，本应用管理）`／失败/超时：`[WARN] Ollama 启动失败/超时，应用继续运行，问答暂不可用` | —— | 见 §5.3；写入 `state.json` 的 ollama 记录 |
| 选"不启动" | 仅记录日志「用户选择不启动 Ollama」；窗口提示"问答需先启动 Ollama" | —— | 不创建任何进程；`ownedStatus=USER_EXISTING`（无）→ 记录为空 |
| 🟩 页面 | 若选了不启动："Ollama 未运行（未由本应用启动）" + `[重新检测]`；若刚启动：状态转为 Q&A READY（若模型就绪） | 文档管理、模型列表（启动后）、重新检测 | 轮询 `/api/ollama/status` |

---

#### 场景 3：Ollama 已由用户自行启动（本机最常见，当前实况）

| 阶段 | 用户看到 | 可做什么 | 系统行为 |
| --- | --- | --- | --- |
| 🟦 启动 | **不弹询问**（已运行）；窗口追加 `[OK] 检测到已在运行的 Ollama（PID 24180，版本 0.40.21）——用户已有实例，本应用不接管、不关闭` | —— | 启动前快照 + 启动后比对，判定 `USER_EXISTING` |
| 🟩 页面 | 状态卡：`Ollama 已连接 · v0.40.21 · 用户已有实例（不归本应用管理）`；模型下拉列出 3 个已装模型；当前模型高亮 | 可切换模型（写入配置） | `ownedStatus=USER_EXISTING` |
| 停止 | 窗口：`Ollama：用户已有实例，不停止` | —— | **不发送任何信号、不结束进程**；实测应能验证 PID 24180 与 30916 在停止后仍存活 |

---

#### 场景 4：用户选择由 LocalRAG 启动 Ollama

| 阶段 | 用户看到 | 系统行为 |
| --- | --- | --- |
| 询问（同场景 2） | 明确文案：**"由 LocalRAG 启动的 Ollama 会在停止 LocalRAG 时一并停止；若你已有自己的 Ollama，请选择『不启动』"** | 二次确认语义写在文案里，避免用户误以为"只是连一下" |
| 启动中 | `正在启动 Ollama…（最多等待 30 s）` | `Start-Process ollama.exe serve` → 捕获 PID → 三项核验 → 轮询 `/api/version`（2 s 超时，最多 30 s） |
| 成功 | `[OK] Ollama 已启动并连接（PID xxxx）· 退出 LocalRAG 时会一并停止`；页面状态卡标注 **"本应用管理（停止时关闭）"** | 写 `state.json`：`{role:"ollama", status:"OWNED", pid, name, path, startTicks, addressClass:"C-1"}` |
| 失败 | `[FAIL] Ollama 启动失败：<原因>` + 日志路径；**应用继续运行**（不判 FAILED） | 见 §5.3 失败处置 |

---

#### 场景 5：Ollama 正在运行，但没有可用模型（或没有选定模型）

| 阶段 | 用户看到 | 系统行为 |
| --- | --- | --- |
| 🟦 | 启动器**不检查模型**（业务归应用层），只提示"Ollama 已连接" | —— |
| 🟩 | 状态卡：`Ollama 已连接 · 但没有可用模型`；若配置的模型不在列表：`已连接，但没有模型 qwen2.5:7b（不会自动下载）` + 列出已装模型 + `[改选已装模型]` | `GET /api/ollama/status` 返回 `models=[]` 或 `selectedModelInstalled=false`、`qaReady=false`、`reason=MODEL_MISSING` |
| 可选操作 | 从下拉里选一个已装模型 → 立即生效并持久化；**不提供"下载模型"按钮**（原则 8） | `PUT /api/ollama/model` |

---

#### 场景 6：用户配置了远程 Ollama

| 阶段 | 用户看到 | 系统行为 |
| --- | --- | --- |
| 🟩 设置 | 地址输入框；保存时若为远程地址，显示**黄色警示条**："远程地址只用于连接使用；LocalRAG **永远不会**管理或关闭远程 Ollama 进程，也不会关闭本机任何 Ollama 进程。" | 地址分类 → `C-3 远程`（或 `C-4 UNKNOWN` 时提示"无法确认该地址归属，按不可管理处理"） |
| 连接 | `远程 Ollama 已连接 · v0.40.21 · 不可管理` | `ownedStatus` 恒为 `USER_EXISTING`/`UNKNOWN`，生命周期区块显示"该地址不纳入生命周期管理" |
| 停止 | 与远程 Ollama 无关；**不发送任何管理请求** | 日志记录"远程地址，不纳入生命周期管理" |
| 风险提示（页面） | 若开启系统代理且地址为公网，提示"当前系统使用代理 127.0.0.1:7897，远程地址的请求可能被代理转发；如连接异常请检查代理设置（本应用不修改系统代理）" | 见 §10 R-1；6-D 实现时应显式设置 `no_proxy` 或使用直连 opener（**需用户决策 Q3**） |

---

#### 场景 7：Ollama 在运行过程中意外退出

| 阶段 | 用户看到 | 系统行为 |
| --- | --- | --- |
| 🟩 检测 | 下一次轮询（READY 时 30 s，问答失败时可立即触发）→ 状态卡转为 `Ollama 已断开（连接失败）`；**顶部应用状态灯保持"服务已就绪"，不回退** | `/api/ollama/status` 的 `reachable=false`；`qaReady=false`；Application READY 不变 |
| 问答中退出 | 本次提问返回 502（现有 `INTERNAL_AI_HTTP_ERROR`），页面文案"模型侧没有返回可用结果…" + **追加**"检测到 Ollama 连接断开" + `[重新检测]` | 不改错误码体系（见 §6.6） |
| 若是 OWNED 实例退出 | 状态卡标注 `本应用管理的 Ollama 已退出（进程不存在）`；`state.json` 中标记 `status=EXITED`；**不自动重启**（原则：不擅自启动） | 需用户重新双击 start.bat 或显式点击"重新检测"/"再次启动"（若在启动器窗口） |

---

#### 场景 8：用户停止 LocalRAG

| 顺序 | 动作 | 约束 |
| --- | --- | --- |
| 1 | 先停 Java（现有） | 不变 |
| 2 | 再停 Python（现有） | 不变 |
| 3 | 最后处理 Ollama：**仅当 `ownedStatus=OWNED`** | 停止前**再次**三项核验（PID 存在 / startTicks 一致 / 路径一致且属于 Ollama 安装目录） |
| 3a | 核验通过 → 温和停止（复用 6-C 的控制台事件链路：CTRL_C → 关闭控制台会话 → 才强制），等待退出（15 s） | 输出 `[OK] Ollama：本应用启动的实例已停止（PID xxxx）` |
| 3b | 核验不通过 → `[WARN] Ollama：身份核验未通过（原因），不停止` | **绝不"按端口杀"或"按进程名杀"** |
| 3c | `USER_EXISTING` / `UNKNOWN` | `[OK] Ollama：用户已有/来源未知实例，不停止`；只记日志 |
| 4 | 状态文件写 `STOPPED` 并清空记录 | 与 6-C 现有语义一致（清空 python/java/url，另清 `ollama`） |

---

## 4. 进程归属与停止安全设计（任务 C）

### 4.1 证据分级（哪些能证明归属）

| 级别 | 证据 | 能否单独证明归属 | 说明 |
| --- | --- | --- | --- |
| E1 | **第一手 PID 捕获**（`Start-Process -PassThru` 返回的进程对象） | 强但不足 | 6-A §9.3.1-2"最强的第一手证据"，仍需三项核验防 PID 复用 |
| E2 | 进程**启动时间 ticks** | 不足 | 与 E1 组合后才能排除 PID 复用 |
| E3 | **完整可执行文件路径** | 不足 | 必须落位于 Ollama 安装目录（`%LOCALAPPDATA%\Programs\Ollama\` 或 PATH 解析结果），且与 E1 记录一致 |
| E4 | **父子进程关系**（只有当启动的是启动器型 exe 时才需要） | 辅助 | 本机实测存在 `ollama app.exe`(30916) → `ollama.exe`(24180) 的关系，因此**必须支持"启动的是 GUI，服务是子进程"**的判定 |
| E5 | 启动前后 `ollama*.exe` 快照差分 | **不能**证明归属 | 6-A §9.3.1-1 明确：只能说明"期间出现了新进程" |
| E6 | 端口 11434 归属、进程名匹配、"看起来像" | **不能** | 6-A §7.4.3 明确列为不足证据 |

**设计结论**：`OWNED` 判定 = E1 + E2 + E3（+ 若走 GUI 启动则加 E4）。E5 仅用于"启动前是否已有实例"的辅助判断，E6 一律不参与。

### 4.2 三态判定矩阵

| # | 启动前已有 11434 实例？ | 本次是否发起启动？ | 捕获 PID 核验 | 判定 | 停止时 |
| --- | --- | --- | --- | --- | --- |
| 1 | 否 | 否（用户选"不启动"） | —— | 无记录（不写 ollama 记录） | 不动作 |
| 2 | 否 | 是，成功 | 三项通过 | **OWNED** | 再次核验通过后停止 |
| 3 | 否 | 是，但捕获 PID 后三项任一不符 | 不通过 | **UNKNOWN** | 不停止 + 提示"归属未知" |
| 4 | 是 | 否 | —— | **USER_EXISTING** | 不停止 + 提示"用户已有实例" |
| 5 | 是 | 是（用户在已运行情况下仍点了启动） | 新进程出现且三项通过 | 新进程 **OWNED**；原进程 **USER_EXISTING** | 只停 OWNED |
| 6 | 是 | 是，但启动失败（端口被占/命令报错） | 无新进程或无法核验 | 保持 **USER_EXISTING** | 不停止 |
| 7 | 任意 | 任意，但**地址为 C-3/C-4** | 不可判定 | **USER_EXISTING/UNKNOWN**，并标注"该地址不纳入生命周期管理" | **永不停止** |

### 4.3 启动失败 / 超时 / 启动器异常退出

| 情况 | 处置 | 禁止 |
| --- | --- | --- |
| `ollama.exe serve` 启动失败（非零退出/进程立即消失） | 记录退出码与 stderr → 判定"未启动" → **应用继续**；页面问答不可用 | 不得重试超过 1 次；不得改用"关闭再启动" |
| 启动成功但 30 s 内 `/api/version` 不通 | 判定 `UNKNOWN`（进程存在但服务未就绪）→ 提示"Ollama 进程已启动但服务未响应"；**不停止该进程**（因为无法确认它是否会自行就绪，且它是我们启动的——设计选择：**若三项核验通过仍判 OWNED**，停止时按 OWNED 处理；若核验不通过判 UNKNOWN 不处理） | 不得盲目 kill 后重试 |
| 启动器自身异常退出（崩溃/被关闭） | 写 `state.json` 时已落 `STARTING/READY`；下次启动按 D-10 **逐服务**核验（含 ollama 记录） | 不得凭状态文件直接杀进程 |
| 用户在启动器窗口关闭（WinForms 关闭） | 6-C 语义不变：**关窗不停服**；Ollama 若已由本次启动则继续运行，下次 `stop.bat` 仍会在核验后关闭 | —— |

### 4.4 停止时再次核验的具体判据

停止前对 `state.json` 的 ollama 记录执行（顺序即失败短路顺序）：

1. `status == "OWNED"`？（非 OWNED 一律跳过）
2. 地址分类 ∈ {C-1, C-2}？（C-3/C-4 跳过并记日志）
3. `Get-Process -Id <pid>` 存在？否则 → `gone`（视为已退出，不报失败）
4. `ProcessName` 与记录一致（`ollama`；若记录的是 GUI 则 `ollama app`）？
5. `startTicks` 与记录偏差 ≤ 2 s（20,000,000 ticks）？
6. `Path` 与记录完全一致，且位于 Ollama 安装目录前缀内？
7. （若记录含 `parentPid`）父子关系仍成立？
8. **（新增）** 若启动的是 GUI，则同时核验其服务子进程（记录 `servicePid`）的三项

任一项不符 → `failed`，**不停止**，输出明确原因并保留记录供人工排查。

### 4.5 明确禁止的方案（写入实施约束）

| 禁止 | 原因 |
| --- | --- |
| 按端口 11434 找 PID 再结束 | 6-A §7.4.3 / §10 铁律；端口可能与用户实例共用 |
| 按进程名 `ollama*` 无条件结束 | 会杀掉用户实例与托盘程序 |
| `Get-Process ollama | Stop-Process` 之类批量操作 | 同上 |
| 关闭"所有 Ollama 实例"以实现"干净退出" | 直接违反原则 6 |
| 无法确认归属时"先杀了重来" | 违反原则 5、6 |
| 自动重启 Ollama（失败后循环重试） | 违反原则 3、4 |
| 调用 `/api/pull`、`/api/delete`、`/api/generate`（预检查） | 违反原则 8、10 |
| 修改 `%LOCALAPPDATA%\Ollama\` 下任何用户配置文件 | 违反原则 8 |

### 4.6 与 6-C 现有能力的复用

| 6-C 能力 | 复用方式 |
| --- | --- |
| `Get-ProcIdentity` / `Test-OwnedRecord`（五重核验） | 直接复用，`ollama` 记录沿用同一结构（额外加 `status`/`servicePid`/`addressClass`） |
| `Stop-RecordSafely` 三态（stopped/gone/failed） | 直接复用；`owned` 判断作为第 0 道门 |
| 控制台事件停止链路（`Invoke-ConsoleSignal`：CTRL_C → WM_CLOSE → 强制） | 直接复用——`ollama.exe serve` 是控制台程序，CTRL_C 可正常收尾 |
| `state.json` 原子写入 | 直接复用；新增字段向后兼容（旧文件无 ollama 键 → 视为无记录） |
| 端口协商（不杀占用者） | Ollama 端口**不做协商**（11434 是 Ollama 约定端口，若被占则报告"11434 已被占用，未启动"） |
| WinForms 窗口 | 复用；询问框作为启动阶段的可选模态，与状态窗口分离 |

---

## 5. 接口与数据流设计（任务 D）

### 5.1 职责边界矩阵（核心表）

| 职责 | 启动器 | Python | Java | 前端 |
| --- | --- | --- | --- | --- |
| 检测 Ollama 是否安装（路径/PATH） | ✅ 唯一 | ❌ | ❌ | ❌（显示启动器结果） |
| 询问/决定是否启动 Ollama | ✅ 唯一 | ❌ | ❌ | ❌ |
| 启动进程 + 捕获 PID + 归属判定 | ✅ 唯一 | ❌ | ❌ | ❌ |
| 停止 OWNED Ollama | ✅ 唯一 | ❌ | ❌ | ❌ |
| 地址分类（C-1…C-4） | ✅ 判定（写状态） | 只读使用 | 只读展示 | 展示 |
| 与 Ollama 通信（version/tags/show/chat） | ❌ | ✅ 唯一 | ❌（只转发） | ❌ |
| 模型列表读取 | ❌ | ✅ 调 `/api/tags` | ✅ 转发 | ✅ 展示 |
| Q&A READY 预检查（tags+show） | ❌ | ✅ 执行 | ✅ 转发 + 状态汇总 | ✅ 展示 |
| 模型选择与持久化 | ❌ | ✅ 运行时切换（内存） | ✅ 校验 + 写配置文件 | ✅ 交互 |
| 问答调用 | ❌ | ✅ | ✅ 转发 | ✅ 触发 |
| 应用就绪（Application READY） | ✅ 首页五项 + 服务就绪 | 提供 `/internal/health` | ✅ `ReadinessState` | 展示 |

> **一句话**：**进程归启动器，模型与连接归 Python，编排与持久化归 Java，展示与操作归前端**。

### 5.2 配置文件（新增）

| 项 | 设计 |
| --- | --- |
| 路径 | `<便携根>\config\localrag.properties`（6-A §9.2 指定）；开发环境用 `java-backend\src\main\resources\application.properties` 覆盖同名键 |
| 首次创建 | 由 **Java** 在"保存模型/地址"时创建（父目录自动建立）；启动器**只读** |
| 写入方式 | 先写 `.tmp` 再原子替换（与 `state.json` 同策略） |
| 键 | `localrag.ollama.base-url`（默认 `http://127.0.0.1:11434`）、`localrag.ollama.model`（默认 `qwen2.5:7b`）、`localrag.launcher.state-path`（默认 `<根>\logs\launcher-state.json`，供 Java 只读读取生命周期信息） |
| 校验 | 地址非法（空/非 http(s)/无法解析）→ 拒绝保存并给出明确错误；**不得回落默认地址静默继续**（6-A §9.3.5-4） |
| 生效时机 | 模型：即时（调 Python 切换）；地址：**需重启应用**（避免问答中途换上游），页面明确提示"地址修改将在下次启动生效" |

### 5.3 接口清单（新增最小集）

#### 5.3.1 Python 内部接口（新增 3 个）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/internal/ollama/status` | 汇总：`baseUrl`、`reachable`、`version`、`models[]`（来自 `/api/tags`：`name/size/modifiedAt`）、`selectedModel`、`selectedModelInstalled`、`precheck{tagsOk, showOk, reason}`、`addressClass`（若由 Java/启动器注入）、`error`。**短超时**（version 2 s、tags 5 s、show 5 s） |
| POST | `/internal/ollama/model` | body `{"model": "<name>"}`；校验：非空、在 `models` 中（不允许未安装模型，不下载）；成功后**替换 `_llm_client`**（同 base_url，新 model），返回 `{model, appliedAt}`；失败 400/422 说明原因 |
| GET | `/internal/ollama/precheck` | 只做 tags + show 两项（可被 status 复用；独立存在便于"重新检测"与日志区分）。**禁止**任何 generate |

同时在 `GET /internal/health` 的 `ollama` 段**追加**字段：`models[]`、`selectedModel`、`qaReady`、`precheck`（向后兼容：Java `InternalHealthResponse.OllamaInfo` 用 `@JsonIgnoreProperties(ignoreUnknown=true)`，新增字段不破坏现有解析）。

#### 5.3.2 Java 对外接口（新增 2 个）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/ollama/status` | 聚合返回：`installed`（来自启动器状态）、`lifecycle{ownedStatus, pid, addressClass, managedByLauncher}`（读 `launcher-state.json`，只读；文件缺失 → `managedByLauncher=false`）、`connection{reachable, version, models[], selectedModel, selectedModelInstalled}`（转 Python status）、`qaReady`、`reason`、`baseUrl` |
| PUT | `/api/ollama/model` | body `{"model": "..."}`；校验 → 调 Python → 写配置文件（原子）→ 返回最新 status。**不提供** `/api/ollama/start`、`/api/ollama/stop`（进程归启动器） |

> 为什么只有 2 个：`status` 一次拿全（避免前端多次往返），`model` 唯一写操作。**不新增** `/api/ollama/install-detect`（并入 status）、不新增 `/api/ollama/start`（违反边界）。

#### 5.3.3 前端（新增 1 个 API 模块 + 1 个组件 + 1 个页面区块）

| 项 | 内容 |
| --- | --- |
| `api\ollama.js` | `getOllamaStatus()`、`setOllamaModel(model)`；错误归一沿用 `chat.js` 的 `describeChatError` 风格 |
| `components\common\OllamaStatusCard.vue` | 状态卡：安装/连接/版本/模型数/当前模型/归属标注（`本应用管理` / `用户已有实例` / `来源未知` / `远程地址不可管理`）/Q&A READY 徽章/`[重新检测]` |
| `views\SettingsView.vue`（或 ChatView 顶部抽屉） | 模型下拉（只列已装）+ 地址输入 + 保存/恢复默认；**两处都需要用户决策（Q4）** |
| 复用 | `StatusBanner.vue` 增加一条"Q&A 不可用"提示（与现有 Ollama 不可达提示合并，避免重复两条） |

### 5.4 数据流

**A. 启动预检查（不阻塞启动）**

```
start.bat → 启动器
  ├─ 检测安装（路径/PATH）→ installed
  ├─ 启动前快照 ollama*.exe（E5，仅辅助）
  ├─ GET /api/version（2s）→ running?
  ├─ 若 installed && !running → 询问框（与后台启动并行）
  │     └─ 用户同意 → Start-Process ollama.exe serve -PassThru
  │            → 三项核验 → 写 state.json {role:ollama, status:OWNED|UNKNOWN}
  ├─ 启动 Python（现有）→ /internal/health（只看 embedding.loaded）
  ├─ 启动 Java（现有）→ /api/health + /api/index/status ready=true
  └─ 首页五项 → READY（**与 Ollama 无关**）
```

**B. 页面状态与 Q&A READY**

```
页面加载/轮询 → GET /api/ollama/status（Java 聚合）
  ├─ lifecycle ← 读 launcher-state.json（只读；缺失则 managedByLauncher=false）
  ├─ connection/qaReady ← Python /internal/ollama/status
  │     ├─ GET {base}/api/version （2s）
  │     ├─ GET {base}/api/tags    （5s）→ models[] + selectedModelInstalled
  │     └─ POST {base}/api/show   （5s，仅当 selectedModelInstalled）
  └─ 组合出 qaReady（两者皆 true）
        ├─ 显示"Q&A READY（预检查通过）"，并注明"预检查通过不代表推理必然成功"
        └─ 首次真实提问失败 → 只把问答标记"暂不可用"，Application READY 不变
```

**C. 模型切换**

```
页面下拉选择 → PUT /api/ollama/model
  → Java 校验（非空 / 在 models 中）
  → POST /internal/ollama/model（Python 替换 _llm_client）
  → Java 原子写 config/localrag.properties
  → 返回最新 status → 页面更新徽章；下一次提问即使用新模型
```

**D. 问答失败反馈（保持现有错误码体系）**

| 场景 | 现状链路 | 6-D 处理 |
| --- | --- | --- |
| Ollama 不可达 | `RuntimeError` → Python 502 → Java `INTERNAL_AI_HTTP_ERROR`(502) → 前端「模型生成失败」 | **不改错误码**；前端在收到该码时**额外**查询 `/api/ollama/status`，若 `reachable=false` 则追加"检测到 Ollama 连接断开"与 `[重新检测]` |
| 模型未装 | 同上（Ollama 返回 404） | 同上 + 状态卡显示"已连接但没有模型 X" |
| 生成超时 | 55 s → 502 | 不变 |

> **不新增错误码的理由**：新增码需同步改 Python 异常映射、Java 4 个异常处理器、前端 `ERROR_CODE_TEXT`/`UPSTREAM_TEXT`、以及 6 个既有测试类（`ChatApiFailureIsolationTest` 等），属"为阶段性功能扩大改动面"。改为"复用现有码 + 前端结合 status 补充解释"，改动可控且不破坏既有契约。此点列入需决策事项 Q5。

### 5.5 状态机（Application READY 与 Q&A READY 的独立性）

```
Application READY（现有，不受 Ollama 影响）
  STARTING → READY（Java 启动恢复完成 + 首页五项通过 + Python embedding.loaded）
           ↘ FAILED（逐服务核验后仍无法恢复）

Q&A READY（新增，独立维度）
  UNKNOWN ──检测中──► READY      （version 通 + tags 通 + 选定模型存在 + show 通）
        ↘ NOT_INSTALLED          （未检测到安装）
        ↘ NOT_RUNNING            （未安装运行 / 不可达）
        ↘ MODEL_MISSING          （已连接但选定模型不在列表）
        ↘ MODEL_BROKEN           （show 失败）
        ↘ CONNECTION_LOST        （曾在 READY，之后不可达）
  约束：Q&A READY 的任何变化都**不得**改变 Application READY，也不得使启动器判 FAILED。
```

### 5.6 兼容性与回归影响清单

| 改动 | 影响面 | 必须回归 |
| --- | --- | --- |
| Python `InternalAIService` 增加 env 读取 | `create_app()` 默认构造 | 现有 403 项 Python 测试（含 2 处 env 相关） |
| `/internal/health` 的 `ollama` 段新增字段 | Java `OllamaInfo`（`ignoreUnknown=true`，不破坏） | Java `InternalAiClientTest`、`InternalHealthResponse` 相关断言 |
| 新增 3 个 Python 接口 | 无（纯新增） | 新增单测；不影响存量 |
| 新增 2 个 Java 接口 | 需在 `BusinessReadinessConfig` 的拦截器白名单中确认（新接口应**不受** 503 门闸拦截） | `BusinessReadinessConfig` 相关测试 |
| 前端新增页面/卡片 | 路由/布局 | 5 个前端既有页面的手测 |
| 启动器新增 Ollama 逻辑 | 现有启动/停止流程 | **6-C 的 61 项动态测试全部重跑**（不得回归） |

---

## 6. 遗留问题处理计划（承接 PHASE 6-C）

| 6-C 遗留 | 内容 | 6-D 处理方式 | 落实到步骤 |
| --- | --- | --- | --- |
| **L-1** | 不管理 Ollama；`status != ok` 的告警分支未实测 | 6-D 实现后，**必然**需要实测该分支：主动在"Ollama 未运行"状态下启动 LocalRAG，验证启动器只告警、应用仍 READY、文档管理可用 | 6-D-7 |
| **L-4 / T-2** | Python/Java 收尾钩子未确认（未稳定观察到 `Shutting down` / `HikariPool Shutdown` 日志） | 在 6-D 的停止链路验证中**一并复核**：使用现有控制台事件停止，抓取两侧日志确认；若仍不稳定，明确记录为"未证实"并给出建议（不引入业务代码改动） | 6-D-7 |
| **L-5** | `msvcp140.dll` 依赖 | 不在 6-D 范围（属 6-E） | 6-E |
| **L-2** | 干净机验收 | 不在 6-D 范围 | 6-E |
| **D-10（6-A 决策）** | 遗留 READY 逐服务恢复 | 6-D 新增 ollama 记录后，**必须**把 ollama 纳入逐服务核验（不得凭记录直接杀） | 6-D-5 |
| **场景 1（§3.2）** | "无 Ollama 时应用可用" | 6-D-7 实测（当前环境有 Ollama，需构造"Ollama 停止"场景——**属需授权操作**：停止用户 Ollama 需用户同意，见 Q6） | 6-D-7 |

> **注意**：验证"Ollama 未运行"分支需要在测试期间停止 Ollama——这是**用户的原 Ollama 服务**。本轮不执行；正式实施时须先取得用户明确同意，并优先考虑"用 `OLLAMA_HOST` 指向一个不可达端口做隔离验证"（不改用户实例）作为首选方案。

---

## 7. 正式实施步骤与验收标准（任务 E）

> 通用约定：每步结束必须产出"步骤记录"（命令、输出、判定）；任一步的"停止条件"触发时**立即停止并报告**，不得继续下一步，不得为通过而放宽判据。

### 6-D-1 Python 侧配置读取与 Ollama 状态接口

| 项 | 内容 |
| --- | --- |
| 目标 | 让地址/模型可配置，并提供只读状态与预检查 |
| 涉及文件 | `backend\internal_api\service.py`、`backend\internal_api\app.py`、`backend\internal_api\schemas.py`（新增请求/响应模型）、`tests\internal_api\test_health.py` 等新增测试 |
| 预计修改 | ① `DEFAULT_OLLAMA_*` 改为"env 优先、默认兜底"（`LOCALRAG_OLLAMA_BASE_URL` / `LOCALRAG_OLLAMA_MODEL`），非法值**不静默回落**；② 新增 `list_models()`（`/api/tags`）、`model_info()`（`/api/show`）、`precheck()`；③ 新增 `set_model()`（替换 `_llm_client`，线程安全）；④ 新增 3 个接口；⑤ `/internal/health` 的 `ollama` 段追加字段 |
| 前置 | 6-C 已完成；Ollama 可达（用于正向测试）；无 Ollama 场景用"不可达端口"模拟 |
| 测试方法 | 单测（mock urlopen）：tags 正常/空/超时/非法 JSON；show 200/404；set_model 不存在模型；env 覆盖与非法值。真实联调：对现有 Ollama 调 status（**只读**） |
| 通过标准 | 单测全绿；真实 status 返回 version=0.40.21、models=3、`selectedModelInstalled=true`、`precheck` 两项均 true；**日志/抓包确认无 `/api/generate`** |
| 失败停止条件 | 需要修改既有问答契约（`/internal/rag/answer` 的字段/行为）才能实现 → 停止并报告（本步骤不允许改问答契约） |
| 触碰 | 用户数据：否；配置：读写我们自己的配置文件（本步骤仅读 env）；外部进程：**否**（只发 HTTP 只读请求） |

### 6-D-2 Java 侧 `/api/ollama/*` 接口与配置持久化

| 项 | 内容 |
| --- | --- |
| 目标 | 对外提供聚合状态与模型选择；持久化配置 |
| 涉及文件 | 新增 `controller\OllamaController.java`、`service\OllamaService.java`、`client\*`（DTO）、`config\`（配置路径注入）；`application.properties` 增加默认键 |
| 预计修改 | ① `GET /api/ollama/status`（聚合 Python status + 只读读 `launcher-state.json`）；② `PUT /api/ollama/model`（校验 → 调 Python → 原子写 properties）；③ 确认新接口在 `BusinessReadinessConfig` 白名单内（不受 503 拦截）；④ 配置路径默认值 `<jar 同级>/../config/localrag.properties`，可由 `--localrag.config.path` 覆盖 |
| 前置 | 6-D-1 完成 |
| 测试方法 | MockMvc：status 结构、model 校验失败、配置写入原子性（写后读一致）；集成：真实调 Python |
| 通过标准 | status 返回完整字段；模型切换后 Python 侧 `selectedModel` 变化；配置文件内容正确且有 `.tmp` 中间态；`launcher-state.json` 缺失时 `managedByLauncher=false` 且不报错 |
| 失败停止条件 | 需要改动 `/api/chat` 契约或 `ReadinessState` 语义 → 停止（不得让 Ollama 影响 Application READY） |
| 触碰 | 用户数据：否；配置：**写** `config\localrag.properties`（新增文件，不动既有配置）；外部进程：否 |

### 6-D-3 前端状态卡与模型选择

| 项 | 内容 |
| --- | --- |
| 目标 | 展示 Ollama 状态/归属/Q&A READY，提供模型选择 |
| 涉及文件 | 新增 `api\ollama.js`、`components\common\OllamaStatusCard.vue`、（可选）`views\SettingsView.vue`；修改 `components\common\StatusBanner.vue`、`views\ChatView.vue`（Q&A 不可用时禁用提问并给原因）、`router\index.js`（若新增页面） |
| 预计修改 | 状态卡：连接/版本/模型数/当前模型/归属标注/重检按钮；模型下拉只列已装；问答禁用条件从"仅 ready"改为"ready 且 qaReady"，并显示原因；避免与现有 Ollama 提示重复 |
| 前置 | 6-D-2 完成 |
| 测试方法 | 构建（`npm run build`）；三种状态手测（有模型/无模型/不可达）；确认 hash 路由刷新正常 |
| 通过标准 | 三种状态文案正确；切换模型后新提问使用新模型（回答元信息里的 model 变化）；`npm run build` 通过；首页五项不回归 |
| 失败停止条件 | 需要引入新的前端依赖（如状态管理库）→ 停止（本阶段不新增依赖） |
| 触碰 | 用户数据：否；配置：通过后端间接写；外部进程：否 |

### 6-D-4 启动器：安装/运行检测 + 询问 + OWNED 捕获

| 项 | 内容 |
| --- | --- |
| 目标 | 启动时检测并询问，用户同意后启动并可靠捕获归属 |
| 涉及文件 | `LocalRAG-Portable\app\launcher\localrag.ps1`（新增函数，不改既有启停逻辑）；`app\launcher\` 内不放新文件 |
| 预计修改 | ① `Get-OllamaInstall`（`%LOCALAPPDATA%\Programs\Ollama\ollama.exe` → PATH → 未安装）；② `Get-OllamaSnapshot`（仅辅助）；③ `Test-OllamaEndpoint`（`/api/version` 2 s）；④ `Ask-StartOllama`（WinForms 是/否，**不阻塞**主流程，默认"不启动"）；⑤ `Start-OllamaOwned`（`ollama.exe serve`，`-PassThru` 捕获 PID，30 s 就绪轮询，三项核验，写 state）；⑥ 主流程末尾追加 Ollama 结果行（含 addressClass） |
| 前置 | 6-D-1～3 不阻塞本步骤（可并行）；本步骤**不改**应用代码 |
| 测试方法 | 隔离测试根（junction 复用 runtime）；三组场景：(a) 已有运行实例→不询问、判 USER_EXISTING；(b) 用 `OLLAMA_HOST` 指向不可达端口的"伪未运行"场景（避免动用户实例）→ 验证询问与启动路径；(c) 用户选"不启动"→ 无进程、无记录 |
| 通过标准 | 三种场景行为与 §3.2 一致；OWNED 记录的 pid/name/path/startTicks 全部正确；**用户实例 PID 24180/30916 全程存活**；`state.json` 原子写入且旧文件可读 |
| 失败停止条件 | 无法在不影响用户实例的前提下验证"未运行"分支 → **停止并请求授权**（是否允许临时停止用户 Ollama，或用独立端口隔离） |
| 触碰 | 外部进程：**可能启动** Ollama（仅用户同意后）；用户数据：否；配置：读 `config\` |

### 6-D-5 启动器：停止时 OWNED 核验与关闭（含 D-10）

| 项 | 内容 |
| --- | --- |
| 目标 | 只关闭 OWNED，且再次核验；把 ollama 纳入 D-10 逐服务恢复 |
| 涉及文件 | `localrag.ps1` 的 `Invoke-Stop`、`Stop-RecordSafely`（复用）、`Invoke-Status`、遗留 READY 恢复分支 |
| 预计修改 | ① 停止顺序 Java → Python → Ollama；② 新增 `Stop-OllamaIfOwned`（状态门 + 地址分类门 + 三项核验 + 复用控制台事件停止 + 15 s 等待）；③ `Invoke-Status` 展示 ollama 记录与判定；④ 遗留 READY 恢复时对 ollama 记录同样"逐服务核验"：身份不符 → UNKNOWN 不处理 |
| 前置 | 6-D-4 完成 |
| 测试方法 | 隔离根：构造 OWNED 记录（真实启动）/USER_EXISTING（当前 24180）/UNKNOWN（伪造路径）；分别执行 stop 并验证结果；重复 stop 幂等 |
| 通过标准 | OWNED 被正确停止且端口释放；USER_EXISTING 与 UNKNOWN **分毫不动**（PID 与启动时间不变）；重复 stop 退出码 0；`state.json` 写 STOPPED 并清空记录 |
| 失败停止条件 | 出现"必须按端口/进程名才能停"的情形 → 停止（说明归属判定设计不成立，需重新设计） |
| 触碰 | 外部进程：**停止本次 OWNED 的 Ollama**（仅此）；用户数据：否 |

### 6-D-6 地址五分类

| 项 | 内容 |
| --- | --- |
| 目标 | C-1…C-4 分类并驱动管理权限 |
| 涉及文件 | `localrag.ps1`（`Resolve-OllamaAddressClass`）；Java `OllamaService`（只读展示）；Python 不需要分类（只用地址） |
| 预计修改 | 主机名提取 → 回环判定 → 本机网卡 IP 比对（`ipconfig` 解析，避免依赖 `Get-NetIPAddress`，本机实测该命令不可用）→ DNS 解析（`[System.Net.Dns]::GetHostAddresses`）→ 混杂/失败 → UNKNOWN；非法地址 → 配置错误且不回落 |
| 前置 | 6-D-4 至少完成判定框架 |
| 测试方法 | 六种输入实测：`127.0.0.1`、`localhost`、`::1`、`10.178.235.209`（本机网卡）、解析到本机的外部域名（可用 `localhost.localdomain` 或 hosts 构造）、纯外部 `8.8.8.8` |
| 通过标准 | 分别落位 C-1/C-1/C-1/C-2/按解析结果/C-3；C-3/C-4 **在任何路径下都不进入 OWNED**；非法地址报错且不回落 |
| 失败停止条件 | 无法在本机可靠区分 C-2 与 C-3 → 停止并报告（保守方案：一律按 UNKNOWN 不可管理） |
| 触碰 | 外部进程：否；网络：DNS 查询（只读） |

### 6-D-7 遗留补测（6-C L-1 离线分支 + L-4 收尾钩子）

| 项 | 内容 |
| --- | --- |
| 目标 | 补齐 6-C 两个未验证项 |
| 涉及文件 | 无源码改动（只做测试与记录） |
| 预计修改 | 无；仅新增测试脚本与证据 |
| 前置 | 6-D-4/5 完成；**需用户授权"如何制造 Ollama 不可用"**（见 Q6） |
| 测试方法 | ① 首选：启动器以 `--ollama-base-url=http://127.0.0.1:1` 之类不可达地址运行，验证"应用照常 READY + 文档管理可用 + 启动器只告警"；② 备选（需授权）：临时停止用户 Ollama；③ 收尾钩子：用控制台事件停止 python/java，抓日志确认 `Shutting down` / `HikariPool ... Shutdown` |
| 通过标准 | 不可用场景下：Application READY、文档上传/列表/删除可用、启动器退出码 0、日志含明确告警；收尾钩子有明确结论（有日志=证实；无日志=如实记录"未证实"） |
| 失败停止条件 | 需要改动业务代码才能通过 → 停止并报告 |
| 触碰 | 外部进程：视授权而定；用户数据：**不得删除/修改用户文档**（上传测试用隔离根） |

### 6-D-8 综合验收（含红线回归）

| 项 | 内容 |
| --- | --- |
| 目标 | 全链路验收 + 守住 6-A/6-C 红线 |
| 涉及文件 | 新增 `docs\PHASE-6\PHASE-6-D-*.md` 报告 |
| 测试方法 | 1) **6-C 的 61 项动态测试全量重跑**（不得回归）；2) 6-A §14 的 6-D 验收清单逐项；3) 八场景矩阵手测；4) 红线回归：无 Ollama 可用、Application READY 不受影响、不杀用户实例、不下载模型、预检查无 generate |
| 通过标准 | 61 项无回归 + 6-D 清单全通过；任何一项 FAIL 即整体 FAIL（不得部分通过） |
| 失败停止条件 | 任何红线回归失败 → 停止并回滚该步骤改动 |
| 触碰 | 视各步而定 |

### 步骤依赖图

```
6-D-1 (Python) ──► 6-D-2 (Java) ──► 6-D-3 (前端)
        │
        └──────────────► 6-D-7 (遗留补测，需 6-D-4/5)
6-D-4 (启动器检测/询问/OWNED) ──► 6-D-5 (停止/核验) ──► 6-D-6 (地址分类)
                                                       └──► 6-D-8 (综合验收)
```

> 6-D-1～3（应用侧）与 6-D-4～6（启动器侧）可**并行**推进，互不阻塞；6-D-8 必须最后。

---

## 8. 验收标准（映射 6-A §14 的 6-D 项）

| # | 验收项（6-A 原文要点） | 对应步骤 | 判定方式 |
| --- | --- | --- | --- |
| A1 | 无 Ollama 时应用照常启动，文档管理可用 | 6-D-7 | 隔离根实测 + 上传/列表/删除 |
| A2 | 用户已有 Ollama：识别 `USER_EXISTING`，不接管不关闭，退出后仍在运行 | 6-D-4/5 | PID + 启动时间前后对照 |
| A3 | 由启动器启动的 Ollama 判 `OWNED`，退出时能被正确关闭（且仅该类） | 6-D-4/5 | 真实启动 + 停止 |
| A4 | Q&A 预检查只调 `tags` + `show`，启动阶段**无** `/api/generate` | 6-D-1 | Python 日志/抓包 |
| A5 | 预检查通过但首次生成失败 → 提示"暂不可用"且应用仍 READY | 6-D-3/8 | 构造生成失败（不可达模型名） |
| A6 | 地址五分类落位；C-3/C-4 绝不进入 `OWNED` | 6-D-6 | 六种输入实测 |
| A7 | 本机非回环（C-2）+ 非 OWNED → 可问答、退出不关闭 | 6-D-6 | 局域网 IP 连接 |
| A8 | `tags` 模型列表页面可见；只能从已装模型选择；选择后新提问生效 | 6-D-2/3 | 下拉 + 回答元信息 model 变化 |
| A9 | 用户并发启动（启动器启动中/后用户再起一个）→ 判 `USER_EXISTING`/`UNKNOWN`，不关闭用户实例 | 6-D-5 | 并发构造 |
| A10 | 启动器判读不因 Ollama 而 FAILED | 6-D-4/7 | 退出码 + 状态文件 |
| A11 | 不下载模型、不改 Ollama 配置、不管理远程 | 全步 | 代码审查 + `%LOCALAPPDATA%\Ollama` 前后哈希 |
| A12 | `POST /api/show` 可用（A-12 假设） | 6-D-1 | **本轮已实测通过**（0.40.21，200/404 语义正确）；实施时复验 |
| A13 | 6-C 61 项无回归 | 6-D-8 | 全量重跑 |

---

## 9. 风险与限制

| # | 风险 | 说明 | 缓解 |
| --- | --- | --- | --- |
| R-1 | **远程 Ollama 被系统代理接管** | 实测 `urllib` 采用系统代理 `127.0.0.1:7897`；`proxy_bypass` 对本机/内网为 True，对公网域名为 **False** → 远程请求会走代理 | 6-D 为 Ollama 请求显式构造 `ProxyHandler({})`（直连）或按地址决定是否走代理；页面提示代理影响（**Q3 需决策**） |
| R-2 | `ollama app.exe` 与 `ollama.exe` 的父子关系 | 本机实测两者并存（30916 → 24180），若启动 GUI 则捕获的是 GUI PID，服务是子进程 | 优先 `ollama.exe serve`（PID 即服务）；必要时按 E4 验证子进程 |
| R-3 | `ollama.exe serve` 与用户托盘程序冲突 | 若用户托盘程序已在运行，再 `serve` 可能因端口占用失败 | 先检测 11434；已占用则只提示，不启动 |
| R-4 | 模型切换与进行中的问答竞争 | 替换 `_llm_client` 时正有请求在使用旧 client | 沿用现有 Pipeline 每次请求新建的做法；切换加锁；文档说明"切换后新提问生效" |
| R-5 | `chat_messages` 无 `model` 列 | 历史消息无法回溯当时使用的模型 | 6-D 不改造表结构（避免迁移）；在回答元信息中展示，历史仅显示内容（**Q2 决策是否加列**） |
| R-6 | 配置文件读方不一致风险 | 启动器（读 env 注入）与 Java（读写文件）都会读 | 约定：**Java 唯一写者**；启动器只读；启动器读到的值用于给 Python 设 env；冲突时以配置文件为准并记录 |
| R-7 | 首次提问冷启动 | 现有 55 s 超时 < 冷启动约 60 s 的可能 | 6-D 不改超时；保留前端"等待 ≥20 s 提示"，并在 status 中提示"模型首次加载较慢" |
| R-8 | 需要停止用户 Ollama 才能测"未运行"分支 | 会中断用户正在使用的服务 | 首选 `OLLAMA_HOST` 隔离方案；必须得到用户授权（Q6） |
| R-9 | 便携包体积 | 不随包 Ollama/模型（现状） | 保持；文档说明依赖 |
| R-10 | `Get-NetIPAddress` 在本机不可用 | 实测该命令失败（可能受约束语言限制） | 地址分类用 `ipconfig` 文本解析 + `Dns` 解析，不依赖该 cmdlet |

---

## 10. 需要用户决定的事项（Q1–Q6）

| # | 事项 | 选项 | 我的建议 |
| --- | --- | --- | --- |
| **Q1** | 由启动器启动 Ollama 时，启动哪个可执行文件？ | (a) `ollama.exe serve`（无托盘图标，PID 即服务进程，归属证据最干净）<br>(b) `ollama app.exe`（有托盘图标，但服务是子进程，需额外父子核验） | **(a)**：归属证据最强、停止最简单；代价是用户看不到托盘图标（可选做"提示用户可用托盘程序自启"的文案） |
| **Q2** | 是否给 `chat_messages` 增加 `model` 列？ | (a) 不加（现状：历史消息不记录模型）<br>(b) 加列 + 迁移（可回溯当时模型） | **(a) 本轮不加**：属数据表迁移，改造面大且非本阶段核心；在《已知限制》登记 |
| **Q3** | 远程 Ollama 是否绕过系统代理？ | (a) 显式直连（`ProxyHandler({})`）——远程连通性不受用户代理影响，但用户若必须经代理才能访问远程就会失败<br>(b) 沿用系统代理（现状）——会被 7897 接管<br>(c) 配置项让用户选 | **(c)**：默认沿用系统代理（尊重用户网络环境），在配置中提供 `localrag.ollama.use-proxy=true/false`，页面提示当前生效值 |
| **Q4** | 模型/地址配置界面放在哪里？ | (a) 新增"设置"路由页（`/settings`）<br>(b) 放在问答页顶部抽屉/卡片 | **(a)**：与"文档管理/智能问答"并列，改动小、不挤压问答版面 |
| **Q5** | Ollama 不可达时是否新增专用错误码？ | (a) 不新增（复用 502 `INTERNAL_AI_HTTP_ERROR` + 前端结合 status 补充解释）<br>(b) 新增 `OLLAMA_UNAVAILABLE`（需改 Python 映射、Java 处理器、前端文案、6 个测试类） | **(a)**：改动面最小、不破坏既有契约；文案足够清晰 |
| **Q6** | 如何验证"Ollama 未运行"分支？ | (a) 用不可达地址（`--ollama-base-url=http://127.0.0.1:1`）隔离验证，**不动用户实例**<br>(b) 临时停止用户 Ollama（需明确授权与恢复步骤） | **(a)**：安全且足够验证"应用不受影响"；"启动器询问+启动"路径另用 (b) 的受控变体验证，需你明确授权 |

---

## 11. 本轮未执行的操作与未验证事项

### 11.1 未执行（本轮严格只读）

| 类别 | 未执行项 |
| --- | --- |
| 代码/配置 | 未修改任何源码、配置、数据库、启动脚本、既有报告；未创建 6-D 实施代码；未新增 `config\` 目录 |
| 软件 | 未安装/升级/卸载任何软件或依赖；未 `pip install`；未 `npm install` |
| 进程 | 未启动/停止/重启 Ollama、Java、Python、Vite；**未对 Ollama 进程发送任何信号** |
| 模型 | 未下载、未删除、未修改任何模型 |
| 数据 | 未执行任何改变项目数据的测试；未上传/删除文档；未读写业务数据库 |

### 11.2 已执行但需明确其性质（只读查询）

| 动作 | 性质 | 结果 |
| --- | --- | --- |
| `GET http://127.0.0.1:11434/api/version` | 只读 | 200，`0.40.21` |
| `GET http://127.0.0.1:11434/api/tags` | 只读 | 200，3 个模型 |
| `POST http://127.0.0.1:11434/api/show {"name":"qwen2.5:7b"}` | 只读（读模型元信息，**不生成**） | 200，含 details/model_info/capabilities |
| `POST /api/show {"name":"definitely-not-installed:latest"}` | 只读（错误语义探测） | 404 |
| 读取系统代理注册表 + `urllib.getproxies()/proxy_bypass()` | 只读计算 | 见 §1.7 |

> 说明：`/api/show` 严格属只读查询（读取模型文件元信息，不加载模型、不生成 token）。若你认为该调用也应事先授权，请在回复中指出，我会在后续轮次把此动作也纳入"待授权"清单。

### 11.3 未验证（本轮无法验证，已登记为 6-D/6-E 待办）

| # | 未验证项 | 原因 | 归属 |
| --- | --- | --- | --- |
| U-1 | Ollama 未运行/未安装时的启动行为 | 当前 Ollama 正在运行；停止它属禁止操作 | 6-D-7（需 Q6 授权） |
| U-2 | 启动器能否可靠捕获 `ollama.exe serve` 的 PID 与三项核验 | 需要真实启动进程（禁止） | 6-D-4 |
| U-3 | OWNED 停止链路（控制台事件对 `ollama.exe` 是否有效） | 同上 | 6-D-5 |
| U-4 | Python/Java 收尾钩子是否执行 | 6-C L-4 遗留 | 6-D-7 |
| U-5 | 远程 Ollama 实际连通性与代理行为 | 无可用远程实例 | 6-D-6 / 6-E |
| U-6 | C-2（本机非回环）实例的可问答性 | 需在 10.178.235.209 上另起实例（禁止） | 6-D-6 |
| U-7 | 干净机（无 Ollama）验收、VC++ 运行库 | 属 6-E | 6-E |
| U-8 | 并发启动场景（用户同时起第二个 Ollama） | 需真实启动进程 | 6-D-5 验收 |
| U-9 | `/api/show` 在某些 Ollama 版本不可用时的降级路径（6-A A-12） | 本机 0.40.21 可用；其他版本不可得 | 6-D-1 实现"tags-only 降级 + 如实标注" |

---

## 12. 结论

1. **现状清晰**：Ollama 相关能力当前仅有"Python 探测 `/api/version` + 生成 `/api/chat`"与"Java 转发健康 + 前端显示一个布尔不可达提示"三处；地址与模型是硬编码，无模型列表、无模型选择、无 Q&A READY、启动器零实现（§1，附文件行号）。
2. **10 项核心原则中 7 项当前已自然符合**（因为未实现任何管理能力），6-D 实现后这 7 项转为**必须守住的回归红线**（§2.5、§8 A10/A11/A13）。
3. **D-5 / D-7 / D-9 全部未实现**，须新增；**D-10 已由 6-C 满足**，但必须把 Ollama 纳入逐服务核验（§2.4）。
4. 关键前置事实已实测：Ollama **0.40.21** 支持 `tags` 与 `show`（缺失模型 404），本机存在 **GUI+服务双进程**（30916→24180），**系统代理会接管远程地址**（§1.7、R-1）。
5. 设计与步骤已拆分到 **8 个可独立验收的步骤**（6-D-1…6-D-8），每步都有目标/文件/前置/测试/通过标准/失败停止条件/触碰面（§7）。
6. 有 **6 项需你决策**（Q1–Q6），其中 Q1（启动方式）与 Q6（如何验证离线分支）直接影响实施方式，建议先定这两项。
7. 本轮**未执行任何写操作、未操作任何进程、未开始正式实施**（§11）。

**请求授权**：等你审阅本文并回答 Q1–Q6 后，再开始 6-D-1（Python 侧配置与状态接口）的实现。
