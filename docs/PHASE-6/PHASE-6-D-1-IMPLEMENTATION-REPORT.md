# PHASE 6-D-1 实施报告（Python 侧配置读取与 Ollama 状态接口）

> 阶段：PHASE 6-D-1（正式实施）
> 结论：**PASS（范围内）**
> 自动化测试：**517 项全部通过**（其中本阶段新增 114 项；基线 403 项无回归）
> 真实只读联调：对运行中的 Ollama 0.40.21 全部通过（仅 `version` / `tags` / `show`）
> 编写时间：2026-12-13

---

## 1. 实施目标与实际完成范围

### 1.1 目标（授权任务原文要点）

在不改变现有 RAG 问答主流程的前提下，完成 Python AI 服务对 Ollama 的：可配置访问（地址/模型/代理策略）、
统一 HTTP 通信入口、只读状态接口、模型信息查询、Q&A 预检查接口、进程内模型切换，并保持健康接口与
`/internal/rag/answer` 契约兼容。

### 1.2 实际完成（8 项全部落地）

| # | 授权要求 | 实现位置 | 状态 |
| --- | --- | --- | --- |
| 1 | Ollama 配置读取（地址/模型/代理），缺省兼容既有默认 | `backend\ollama_config.py`（新增，329 行） | 完成 |
| 2 | 统一 Ollama HTTP 通信（version/tags/show/chat 同地址同代理） | `backend\ollama_client.py`（新增，404 行）+ `rag_pipeline.py` 增加 opener 支持 | 完成 |
| 3 | `GET /internal/ollama/status` 只读状态 | `service.ollama_status()` + `app.py` 路由 | 完成 |
| 4 | 模型列表与 `/api/show` 信息查询 | `OllamaHttpClient.tags()` / `.show()` | 完成 |
| 5 | `GET /internal/ollama/precheck` Q&A 预检查（禁用 generate） | `service.ollama_precheck()` + 路由 | 完成 |
| 6 | `PUT /internal/ollama/model` 进程内模型切换（不持久化/不下载） | `service.set_ollama_model()` + 路由 | 完成 |
| 7 | 健康接口兼容并扩展 Ollama 状态 | `service.health()` 的 `ollama` 段 | 完成 |
| 8 | 自动化测试覆盖 13 项要求 + 回归 | 4 个新测试文件（1,440 行 / 114 用例） | 完成 |

### 1.3 明确未做（守边界）

未修改 Java、Vue 前端、`start.bat`/`stop.bat`/`localrag.ps1`、SQLite 结构或数据、任何迁移文件；
未实现 Ollama 进程启动/停止/归属管理；未下载/删除/拉取模型；未改系统代理、Ollama 配置或系统环境变量；
未改变 `/internal/rag/answer` 契约；未引入新依赖（仅用标准库 + 既有依赖）；未顺手修无关问题。

---

## 2. 文件清单（修改前后度量与 SHA-256）

> 说明：实施前基线在动手前记录；其中"实施前"一列因当时仅记录前 16 位用于比对，故给出前 16 位，
> "实施后"给出完整 SHA-256。所有"实施后"值均可用 `Get-FileHash` 复算。

### 2.1 新增文件（4 个源码/测试 + 2 个联调脚本）

| 路径 | 大小 | 行数 | SHA-256 |
| --- | --- | --- | --- |
| `backend\ollama_config.py` | 15,505 B | 329 | `2FF603203F9898D743D4E37BFEAD2DFD19C6BE235AC56A76A79BE9FB673D5DD0` |
| `backend\ollama_client.py` | 18,160 B | 404 | `805D261B83A04A1EB7392B31F52A8CC70DA2F7498F309355C2391802C29F9427` |
| `tests\test_ollama_config.py` | 14,282 B | 299 | `51CAC01805863487DCB87A26074C8C848E076C10CE6C0BD331B1F6E12FA85596` |
| `tests\test_ollama_client.py` | 16,742 B | 339 | `C57C1EEF26A01FFAC5CC7B63C4C3831F7B5B3D86293739516A5F39C6B5F3658A` |
| `tests\internal_api\test_ollama_state.py` | 24,820 B | 533 | `4AB4AE1AC63D015F34149BEE4DDF65637DE2AEE8CF3E52D06F440C8DF5F2E242` |
| `tests\internal_api\test_ollama_routes.py` | 11,488 B | 269 | `9AE9486F5CCF6251BE5F217E0D812298E8BDB7F3C36CBFB265415C3A807BFB77` |
| `.tmp\phase-6-d-1\live-readonly-check.py` | 2,102 B | 56 | `44CBCB852F332736…`（临时证据脚本，非交付） |
| `.tmp\phase-6-d-1\live-proxy-and-env-check.py` | 4,829 B | 109 | `D578D0F8B36C8BC4…`（临时证据脚本，非交付） |

### 2.2 修改文件（4 个）

| 路径 | 实施前 | 实施后 | 变化 | 实施后 SHA-256 |
| --- | --- | --- | --- | --- |
| `backend\internal_api\service.py` | 20,672 B / 421 行 / `0E565F8E1A0CF77B…` | 35,966 B / 735 行 | +15,294 B / +314 行 | `D40556BF82B535C18E358FF1E45C58C902AD96B609CA00B031F0B87E2D8484D7` |
| `backend\internal_api\app.py` | 18,051 B / 418 行 / `F144BD3BF9DEACE8…` | 21,839 B / 474 行 | +3,788 B / +56 行 | `B62CAF7FB539402503CE61DBA3D9B95F2C11AAAE69CD4DB526C9B66A076F0778` |
| `backend\internal_api\schemas.py` | 5,463 B / 131 行 / `5D5C197CC4C7BEDF…` | 6,676 B / 161 行 | +1,213 B / +30 行 | `267A57BC060D1F847204981823935520787FAFFA6A155615C44E2D3E13355FBF` |
| `backend\rag_pipeline.py` | 17,486 B / 369 行 / `DB9BD35541C29456…` | 18,094 B / 377 行 | +608 B / +8 行 | `69B97277B467A9FAFBCEF6CFC5AF23CFEFCCE5C894A9CFBE644C3FF9298EE1A2` |

**`rag_pipeline.py` 的改动范围（仅 8 行，不动问答逻辑）**：`OllamaChatClient.__init__` 增加
`self._opener = None`（默认沿用 urllib 行为）；`chat()` 的 `try` 内改为
"`_opener is None` 时走 `urllib.request.urlopen`，否则走 `self._opener.open`"。
**所有异常文案、请求体、`num_predict`/`temperature`、返回值均未改动**（见 §5 兼容性证据）。

### 2.3 未修改确认（关键既有文件）

| 文件 | SHA-256（前 16 位） | 说明 |
| --- | --- | --- |
| `backend\internal_api\__init__.py` | `980A6A5074CBD955` | 未改 |
| `backend\internal_api\processing.py` | `0A407E6C0F2ACEF2` | 未改 |
| `backend\embedding.py` | `6BE94D6542915BEE` | 未改 |
| `java-backend\pom.xml` | `12AF32ED4BDC2DF1` | 未改（与 6-C 记录一致） |
| `java-backend\src\main\resources\application.properties` | `135992A53BD54148` | 未改 |
| `java-backend\src\main\resources\schema.sql` | `17AD25DA3FF4E816` | 未改 |
| `frontend\index.html` | `8A4B62323A53BFF2` | 未改 |
| `LocalRAG-Portable\app\launcher\localrag.ps1` | `D87AEFBE273A337D` | 未改（6-C 交付物） |
| `LocalRAG-Portable\start.bat` / `stop.bat` | `FFE3864AFA6C4AA7` / `BBE1A07A9833DFBE` | 未改 |
| `data\localrag.db` | `5F68915ECBECBF1B…`（1,060,864 B） | 未改、未访问 |
| `LocalRAG-Portable\data\localrag.db` | `5BB0AD1043DDCA24…` | 未改（6-B-3 证据） |

本轮**未修改** `java-backend\src`、`frontend\src`、`LocalRAG-Portable` 下任何文件（按修改时间筛查，
阈值 22:40 之后零命中）。

---

## 3. 核心设计

### 3.1 配置统一入口（`backend\ollama_config.py`）

`OllamaConfig` 是**不可变快照**：一次构造、到处只读，包含"生效值 + 原始值 + 错误 + 提示"四类信息。

**最终环境变量命名（Java 与启动器按此对接）**

| 环境变量 | 取值 | 默认 | 说明 |
| --- | --- | --- | --- |
| `LOCALRAG_OLLAMA_BASE_URL` | `http(s)://host[:port][/path]` | `http://127.0.0.1:11434` | 尾部斜杠自动归一 |
| `LOCALRAG_OLLAMA_MODEL` | 非空、无空白的模型名 | `qwen2.5:7b` | 长度上限 200 |
| `LOCALRAG_OLLAMA_PROXY_MODE` | `system` / `direct` | `system` | **推荐**的代理开关 |
| `LOCALRAG_OLLAMA_PROXY_ENABLED` | `true` / `false` | `true` | 等价别名（布尔式表达） |
| `LOCALRAG_OLLAMA_USE_PROXY` | `true` / `false` | —— | **兼容旧名**：仍生效，但产生 1 条 warning（见 §4 原因） |

优先级：显式构造参数 > 传入的 `OllamaConfig` > 环境变量 > 模块默认值。

**非法值的处理（不静默形成不明确状态）**

| 情况 | 处理 |
| --- | --- |
| 未设置 | 用默认值，`valid=True`，无错误 |
| 设置为空/纯空白 | 记 `errors`，`valid=False`，生效值回退默认，`raw_*` 保留原始值 |
| URL 非 http(s)/无主机/含空白/端口非法 | 同上 |
| 模型名为空/含空白/超长 | 同上 |
| 代理值非法 | 同上 |

`valid=False` 时：**不发起任何 Ollama 请求**（状态为 `UNKNOWN`、预检查四项全 false、模型切换返回 503、
问答使用"明确报错"的占位客户端），并在响应中给出 `errors` 明文原因。

**URL 脱敏**：`redact_url()` 去掉 userinfo，`describe()["baseUrl"]` 永远是脱敏值——
即使有人把 `http://user:pass@host` 写进配置，也不会出现在响应或日志里（有测试覆盖）。

### 3.2 通信统一入口与代理策略（`backend\ollama_client.py`）

```
OllamaHttpClient(config, version_timeout=2s, tags_timeout=5s, show_timeout=5s, opener=make_opener(config.use_proxy))
   ├─ version()  GET  /api/version  → str
   ├─ tags()     GET  /api/tags     → [{name,size,modifiedAt}]  （[] 表示成功但为空）
   └─ show(name) POST /api/show     → {name,family,parameterSize,quantizationLevel,capabilities,modifiedAt,hasModelInfo}
```

**代理策略**（三档语义，可测量）

| 配置 | opener | 实际行为 | 验证方式 |
| --- | --- | --- | --- |
| `use_proxy=True`（system） | `None` | 走 `urllib.request.urlopen`，即沿用 urllib 的系统代理解析 | patch `urlopen` 断言被调用；实测远程地址取到 `127.0.0.1:7897` |
| `use_proxy=False`（direct） | `build_opener(ProxyHandler({}))` | 显式清空代理表，直连 | 断言 `build_opener` 收到 `ProxyHandler`、且 `urlopen` **未被调用** |
| `use_proxy=True` 但环境被 `*_proxy` 污染 | `build_opener(ProxyHandler(真实系统代理))` | 恢复系统代理，避免"选了代理却静默直连" | 有专项测试（patch `getproxies`/`getproxies_registry`） |

`/api/chat` 复用同一策略：`apply_opener(client, opener)` 以**属性注入**方式把 opener 交给
`OllamaChatClient`，因此**不改变其构造签名**（既有测试用三参数替身替换该客户端，未受影响）。

**错误分类（供上层分流，不必解析中文文案）**

| 类别 `kind` | 触发条件 | 异常类型 |
| --- | --- | --- |
| `config_invalid` | 配置非法（不发请求） | `OllamaConfigInvalidError` |
| `proxy_unreachable` | 系统代理模式且该主机命中代理时连接失败 | `OllamaProxyError`（消息含代理地址） |
| `unreachable` | 直连失败 / 主机在 bypass 列表内失败 | `OllamaUnreachableError` |
| `timeout` | `socket.timeout` / `URLError(timeout)` | `OllamaTimeoutError` |
| `http_error` | 非 2xx（含 404） | `OllamaHttpStatusError`（带 `status_code`） |
| `invalid_response` | 非 JSON / 结构不符 / 缺 `version` | `OllamaResponseFormatError` |
| `model_missing` | 模型不在 `/api/tags` 列表 | `OllamaModelNotFoundError` |
| `not_supported` | 注入客户端时请求运行时切换 | `OllamaError(kind=not_supported)` |

### 3.3 服务层（`service.InternalAIService`）

- 构造参数向后兼容：`ollama_base_url` / `ollama_model` / `ollama_chat_timeout` / `ollama_version_timeout`
  语义不变（`_ollama_version_timeout` 属性仍存在，既有测试断言通过）；新增 `ollama_use_proxy`、
  `ollama_config`、`ollama_tags_timeout`、`ollama_show_timeout`。
- `ollama_model` 属性 + `_ollama_lock`：模型标识与 LLM 客户端**成对替换**，不存在"配置改了、客户端没改"的中间态；
  单次问答只使用一个客户端对象（`RAGPipeline` 用 `client.model` 填 `model` 字段，天然一致）。
- `set_ollama_model()`：名称校验 → `/api/tags` 存在性 → `/api/show` → 原子替换；
  任一步失败**保留旧模型**；注入自定义客户端时明确拒绝（`not_supported`）。
- `health()`：保持既有 `status/reachable/version/error` 语义，仅在 `ollama` 段追加
  `state / errorKind / model / proxyMode / configValid`；**健康检查不调用 tags/show**（前端高频轮询，
  不能让两次额外 HTTP 拖慢它；Q&A 预检查由独立接口提供）。

### 3.4 接口契约（三新增接口）

| 方法 | 路径 | 状态码 | 说明 |
| --- | --- | --- | --- |
| GET | `/internal/ollama/status` | 200 | 只读状态（version + tags，不调用 show/generate） |
| GET | `/internal/ollama/precheck` | 200 | Q&A 预检查（version → tags → 模型存在 → show 四项） |
| PUT | `/internal/ollama/model` | 200 / 422 / 409 / 503 / 502 | 进程内切换模型 |

---

## 4. 实施过程中发现并处理的问题

### 4.1 【重要】代理开关环境变量名与 CPython urllib 的陷阱（已修正并实测）

- **现象**：按任务建议使用 `LOCALRAG_OLLAMA_USE_PROXY` 后，联调脚本中
  `effective_proxy_for("http://ollama.example.com")` 意外返回 `None`（本应为 `127.0.0.1:7897`）。
- **定位**：CPython `urllib.request.getproxies()` 的实现是
  `getproxies_environment() or getproxies_registry()`，而 `getproxies_environment()` 会把**任何**
  以小写 `_proxy` 结尾的环境变量当作代理配置。实测（两个解释器一致）：

  ```
  设置前 getproxies() = {'http': 'http://127.0.0.1:7897', 'https': ..., 'ftp': ...}
  设置 LOCALRAG_OLLAMA_USE_PROXY=false 后
           getproxies() = {'localrag_ollama_use': 'false'}     ← 系统代理从视野中消失
  ```

  即该名字会**在进程内静默屏蔽系统代理探测**，属于"不明确的运行状态"。
- **处理（三步）**：
  1. 正式名称改为 `LOCALRAG_OLLAMA_PROXY_MODE`（`system|direct`）/ `LOCALRAG_OLLAMA_PROXY_ENABLED`（`true|false`）；
  2. 旧名 `LOCALRAG_OLLAMA_USE_PROXY` **仍然读取并生效**（兼容），但追加 1 条 `warnings` 明确提示风险；
  3. 代码层兜底：`resolve_system_proxies()` 在环境结果缺 http/https 时补读注册表；
     `make_opener(True)` 在检测到污染时用真实系统代理构造 opener，保证"系统代理模式"不静默直连。
- **证据**：`.tmp\phase-6-d-1\live-proxy-and-env-check.out.txt` 的"分支五"实测输出 + 单元测试
  `tests.test_ollama_config.ProxyEnvNamingTests`（6 项）与
  `tests.test_ollama_client.ProxyPolicyTests.test_system_proxy_mode_restores_proxy_when_env_polluted`。

> 该命名调整属于任务允许的范围（"如项目现有命名规范更适合其他名称，可以调整，但必须在报告中记录最终名称"）。

### 4.2 404 无法区分"不支持 /api/show"与"模型不存在"（如实标注，不猜）

Ollama 对 `/api/show` 的 404 没有可区分的错误码，因此实现采用**可判定的事实推断**：
只有"模型确实在 `/api/tags` 列表中，但 `/api/show` 返回 404"才判定为"该版本可能不支持 `/api/show`"
（对应 6-A A-12 的降级路径），并返回 `showSupported=false` 且 `qaReady=false`；
模型不在列表中时**根本不会请求** `/api/show`。两者都不标记 Q&A READY。

### 4.3 健康检查不内联 qaReady（有意取舍）

`/internal/health` 被前端按 3–30 s 轮询。若在其中内联 tags+show（最坏 10 s），会把健康检查拖成慢接口，
并放大对 Ollama 的请求频度。故 qaReady 只在 `/internal/ollama/precheck` 与 `/internal/ollama/status` 体现，
`health` 只增加廉价字段。**这是"按需要增加"的实现选择，已在本报告与测试中明确**。

---

## 5. 与既有契约的兼容性证据

| 契约 | 证据 |
| --- | --- |
| `/internal/health` 既有字段与语义 | `test_health.py` 7 项全通过（`status=degraded`、`ollama.reachable=false`、`version=null`、`error` 存在）；新增 `test_ollama_routes.ExistingContractCompatibilityTests.test_health_keeps_legacy_fields` 断言三键仍在且新增字段存在 |
| `/internal/rag/answer` 契约 | 未改动请求/响应模型与状态码映射；`test_rag_answer_api.py` 全通过；新增路由测试断言"索引未构建 → 503 + 固定文案"未变 |
| `OllamaChatClient` 异常文案 | `test_rag_pipeline.py` 56 项全通过（含 HTTP 错误/连接失败/超时/非法 JSON/结构非法/空内容六类文案断言） |
| `InternalAIService` 既有构造参数 | `test_rag_service.py` 19 项全通过（含 `_ollama_version_timeout`、`DEFAULT_OLLAMA_*` 常量、注入 factory 等断言） |
| 既有 Ollama 调用行为 | 默认（`use_proxy=True`、无污染）时仍走 `urllib.request.urlopen`，与改动前完全一致（既有测试用 patch `urlopen` 全部命中） |
| Java 侧 DTO | `InternalHealthResponse.OllamaInfo` 为 `@JsonIgnoreProperties(ignoreUnknown=true)`，新增字段不破坏解析；Java 本轮未改动、未运行 |

---

## 6. 限制与后续对接事项

| # | 事项 | 说明 / 后续 |
| --- | --- | --- |
| L-1 | 旧名 `*_USE_PROXY` 会让进程内的 urllib 代理探测失真 | 已兜底 + 告警；**启动器（6-D-4）必须注入新名**（`PROXY_MODE`/`PROXY_ENABLED`），不得注入旧名 |
| L-2 | 模型切换只在内存，重启回到环境变量值 | 持久化由 Java（6-D-2）写配置文件、启动器读取后注入实现 |
| L-3 | 地址变更需重启应用 | 接口层不接受 `base_url`（`extra="forbid"` 会拒绝），由 Java 配置管理 + 重启实现 |
| L-4 | `404 = 不支持 show` 为推断 | 若未来 Ollama 提供更明确错误码，再收紧判定（已在本报告 §4.2 标注） |
| L-5 | 健康检查不含 qaReady | 见 §4.3；Java（6-D-2）聚合 status/precheck 后一次性提供前端 |
| L-6 | 远程 Ollama 走系统代理 | 实测远程地址命中 `127.0.0.1:7897`；代理策略已可配置（`PROXY_MODE`），是否需要"仅 Ollama 绕过代理"的独立开关留待 6-D-2 与用户确认 |
| L-7 | 未做"真实 Ollama 未运行"的端到端启动验证 | 属 6-D-4/6-D-7（会涉及启停用户 Ollama，需单独授权）；本阶段用不可达地址 + mock 隔离验证 |
| L-8 | 并发一致性为"对象级一致"而非"全局快照" | 客户端与模型标识成对替换；读到的 `(model, client)` 组合不是同一把锁下的快照，但单次问答只用一个客户端对象，因此不会出现"答案标注 A、实际用 B" |

---

## 7. 关键代码位置索引（便于复核）

| 功能 | 位置 |
| --- | --- |
| 环境变量名与默认值 | `backend\ollama_config.py` 文件头 `ENV_OLLAMA_*` / `DEFAULT_OLLAMA_*` |
| 校验函数 | `backend\ollama_config.py::normalize_base_url / normalize_model / normalize_use_proxy / normalize_proxy_mode` |
| 配置快照与描述 | `backend\ollama_config.py::OllamaConfig.from_env / with_overrides / with_model / describe` |
| URL 脱敏 | `backend\ollama_config.py::redact_url` |
| 代理策略 | `backend\ollama_client.py::make_opener / resolve_system_proxies / effective_proxy_for / apply_opener` |
| 错误类型 | `backend\ollama_client.py::OllamaError` 及 7 个子类 + `KIND_*` 常量 |
| 只读查询 | `backend\ollama_client.py::OllamaHttpClient.version / tags / show` |
| 客户端构造与切换 | `backend\internal_api\service.py::_build_llm_client / ollama_model / set_ollama_model` |
| 状态 / 预检查 | `backend\internal_api\service.py::ollama_status / ollama_precheck / check_ollama` |
| 路由 | `backend\internal_api\app.py::ollama_status / ollama_precheck / switch_ollama_model` |
| 请求模型 | `backend\internal_api\schemas.py::OllamaModelSwitchRequest` |
| chat 代理通道 | `backend\rag_pipeline.py::OllamaChatClient.__init__`（`_opener`）与 `chat()` |
