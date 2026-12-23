# PHASE 6-D-1 实施步骤记录

> 阶段：PHASE 6-D-1（正式实施）
> 用途：按**实际执行顺序**记录每一步动作、判定依据与中间结果；包含失败、返工与自我纠错。
> 原则：未真实执行的事项不写入；被推翻的中间结论明确标注"已作废/已修正"。

---

## 0. 总览

| 序号 | 步骤 | 结果 |
| --- | --- | --- |
| S-0 | 实施前检查（工作区、拟改文件基线、授权边界确认） | 完成 |
| S-1 | 阅读现有实现（Python/Java/前端/启动器）与既有测试口径 | 完成 |
| S-2 | 设计：配置入口拆分、代理策略、错误分类、接口契约 | 完成 |
| S-3 | 新增 `backend\ollama_config.py` | 完成（329 行） |
| S-4 | 新增 `backend\ollama_client.py` | 完成（404 行） |
| S-5 | 改 `backend\rag_pipeline.py`（opener 通道，8 行） | 完成 |
| S-6 | 改 `backend\internal_api\service.py`（配置接线 + 状态 + 预检查 + 切换） | 完成（421 → 735 行） |
| S-7 | 改 `backend\internal_api\schemas.py`（`OllamaModelSwitchRequest`） | 完成（131 → 161 行） |
| S-8 | 改 `backend\internal_api\app.py`（3 个路由 + 错误码映射） | 完成（418 → 474 行） |
| S-9 | 语法/导入自检 + 首次回归（403 项） | PASS |
| S-10 | 新增 4 个测试文件（114 用例） | 完成 |
| S-11 | 首轮新测试：2 项失败 → 修正测试（F-1/F-2） | 已修正 |
| S-12 | 真实只读联调第一轮 → 发现虚拟代理判定异常 | 触发 S-13 |
| S-13 | 定位 `*_proxy` 环境变量污染（F-3），改命名 + 告警 + 兜底 | 已修正 |
| S-14 | 全量回归 516 → 补充污染兜底用例 → 517 PASS | PASS |
| S-15 | 联调复跑（5 个分支）+ 环境前后对照 | PASS |
| S-16 | 交付度量与报告 | 完成 |

---

## S-0 实施前检查

| 检查项 | 结果 |
| --- | --- |
| 工作区版本控制 | 无 `.git`（项目未初始化），不存在"未提交改动"冲突 |
| 拟改文件基线 | `service.py` 20,672 B/421 行/`0E565F8E…`；`app.py` 18,051 B/418 行/`F144BD3B…`；`schemas.py` 5,463 B/131 行/`5D5C197C…`；`rag_pipeline.py` 17,486 B/369 行/`DB9BD355…` |
| 近 3 小时是否有第三方改动 | `backend\` 下无近 3 小时修改（未被其他工具占用） |
| 测试解释器 | `.venv\Scripts\python.exe` 存在（CPython 3.13.5） |
| 是否需要启停服务 | **不需要**：测试用随机端口 uvicorn 与进程内调用，不碰 8001/8080/5173/11434 |
| 授权边界确认 | 不碰 Java/前端/启动器/数据库/迁移；不下载模型；不改系统代理与 Ollama 配置 |

**基线回归**（改动前实测）：`discover -s tests` → **403 项 OK**（19.75 s）。

---

## S-1 阅读现有实现

| # | 事实 | 依据 |
| --- | --- | --- |
| 1 | 地址/模型为硬编码默认参数，无 env/文件读取 | `service.py:35-36`、`rag_pipeline.py:171-173` |
| 2 | 既有探测只读 `GET /api/version`（2 s） | `service.py:423-443`（改动前） |
| 3 | `health()` 的 `status` 由 `embedding.loaded and ollama.reachable` 决定 | `service.py:447-459`（改动前） |
| 4 | 问答契约：成功/拒答 200、未就绪 503、生成故障 502、超长 422 | `app.py:361-425` |
| 5 | `OllamaChatClient` 用 `urllib.request.urlopen`，异常统一 `RuntimeError` | `rag_pipeline.py:189-232` |
| 6 | 既有测试用 `InternalAIService(ollama_base_url=..., ollama_version_timeout=...)` | `tests\internal_api\test_health.py:22-25` |
| 7 | 既有测试用三参数替身 `CapturingChatClient(base_url, model, timeout)` 替换客户端 | `tests\internal_api\test_rag_service.py:114-126` |
| 8 | 既有测试用 `patch("urllib.request.urlopen")` 拦截 chat | `tests\test_rag_pipeline.py:118` 等 |
| 9 | 前端从 `/api/internal/health` 读 `ollama.reachable/version/error` | `useReadiness.js:87-99` |
| 10 | Java `OllamaInfo(reachable, version, error)` + `ignoreUnknown=true` | `InternalHealthResponse.java` |

**由 #6/#7/#8 得出三条硬约束**：
① 构造参数名与 `_ollama_version_timeout` 属性不能变；
② 不能给 `OllamaChatClient` 增加必填构造参数（否则替身类会 TypeError）；
③ 默认路径必须仍然调用 `urllib.request.urlopen`（否则既有 patch 失效）。
→ 因此采用"**属性注入 opener**"而非改构造签名。

---

## S-2 设计要点（决策与其理由）

| 决策 | 选择 | 理由 |
| --- | --- | --- |
| 配置入口位置 | 新建 `backend\ollama_config.py`（顶层，不在 `internal_api` 内） | 与 `embedding.py` 等同级，供 service 与将来的启动器约定共享；不引入循环依赖 |
| 通信入口位置 | 新建 `backend\ollama_client.py` | 与 config 分离：一个纯计算、一个有 I/O，便于分别测试 |
| 非法配置 | `valid=False` + `errors`，生效值回退默认，**但不发请求** | 既保住"缺省兼容既有行为"，又避免"带着不确定地址请求" |
| 非法配置时代码路径 | 用 `InvalidOllamaClient` 占位，调用即报错 | 不静默用默认模型冒充用户配置 |
| 代理策略载体 | opener（`None` = urllib 默认；`ProxyHandler({})` = 直连） | 与 urllib 语义一致、可被 patch 观测 |
| chat 与只读查询共享策略 | `apply_opener()` 属性注入 | 不改构造签名（见 S-1 约束②） |
| 状态字段 | `state` 三态 + `errorKind` + `models=None/[]` 区分 | 满足"未知/不可达/可达"与"读取失败 vs 空列表" |
| 预检查 | 服务层实现四项，路由只转发 | 复用既有 urllib 代码，避免 Java 侧重复实现 Ollama 协议 |
| 模型切换 | `PUT`，先 tags 再 show，最后原子替换 | 与授权任务指定的方法与语义一致 |
| health 扩展 | 只加廉价字段，不内联 tags/show | 前端 3–30 s 轮询，不能让健康检查变慢 |

---

## S-3 / S-4 新增两个模块

- `backend\ollama_config.py`：`DEFAULT_*`、`ENV_*`、`normalize_*`、`redact_url`、`OllamaConfig`
  （`from_env` / `with_overrides` / `with_model` / `describe`）。
- `backend\ollama_client.py`：`KIND_*`、`OllamaError` 及 7 个子类、`make_opener`、`apply_opener`、
  `effective_proxy_for`、`OllamaHttpClient`（`version`/`tags`/`show`）、`InvalidOllamaClient`。

设计时的三条红线写进注释：不调用 `/api/generate`、不启停 Ollama、不泄漏凭据。

---

## S-5 改 `rag_pipeline.py`（最小改动）

```python
# __init__ 末尾
self._opener = None   # PHASE 6-D-1：None = 沿用 urllib 默认（系统代理）

# chat() 的 try 内
if self._opener is None:
    with urllib.request.urlopen(request, timeout=self._timeout) as response:
        raw = response.read()
else:
    with self._opener.open(request, timeout=self._timeout) as response:
        raw = response.read()
```

净变更 +8 行；异常分支、请求体、返回值一字未改。

---

## S-6 改 `service.py`

1. 头部：删除本地 `DEFAULT_OLLAMA_BASE_URL/MODEL` 定义，改为从 `ollama_config` 导入并**再导出**
   （`tests\internal_api\test_rag_service.py:19-21` 依赖 `service.DEFAULT_OLLAMA_*`）。
2. 构造函数：参数默认值由具体值改为 `None`，按"显式参数 > 传入 config > env > 默认"解析；
   保留 `_ollama_base_url`、`_ollama_version_timeout` 属性。
3. 新增 `_build_llm_client()`、`ollama_model`、`ollama_config`、`set_ollama_model()`、
   `ollama_status()`、`ollama_precheck()`；`check_ollama()` 改为经统一 HTTP 客户端并扩展字段。
4. `health()` 字段与判定逻辑不变，仅 `ollama` 段自然带上新增字段。
5. 清理因改造而失效的导入（`json`、`urllib.error`、`urllib.request`）——先确认每处仅剩 import 行
   （各出现 1 次）后再删除，避免误删仍在使用的符号。

---

## S-7 / S-8 schemas 与路由

- `OllamaModelSwitchRequest`：`extra="forbid"` + `model` 非空/无空白/≤200 字符。
- 路由错误映射（顺序敏感：具体异常在前）：

  | 异常 | 状态码 |
  | --- | --- |
  | `OllamaModelNotFoundError` | 422 |
  | `OllamaConfigInvalidError` | 503 |
  | `ValueError`（名称非法） | 422 |
  | `OllamaError(kind=not_supported)` | 409 |
  | `OllamaError(kind in {unreachable, proxy_unreachable, timeout})` | 503 |
  | 其他 `OllamaError` | 502 |

- 追加后的一次风格修正：`schemas.py` 类间空行由 1 行补齐为 2 行（PEP 8）。

---

## S-9 首次自检与回归

| 检查 | 结果 |
| --- | --- |
| `py_compile` 六个文件 | 通过（exit 0） |
| 导入 + 路由注册 | 通过（`/internal/ollama/status`、`/internal/ollama/precheck`、`PUT /internal/ollama/model` 均注册成功） |
| 既有相关模块回归 | `test_health` + `test_rag_service` + `test_rag_pipeline` = **82 项 OK** |
| 全量回归 | **403 项 OK**（无回归） |

> 期间出现过两次"我的检查表达式写错"（`import backend.internal_api.app as a` 实际拿到的是 FastAPI 实例，
> 因为 `__init__.py` 里 `from .app import app`）。这属于检查脚本笔误，与实现无关，已改用 `a.routes`。

---

## S-10 新增测试（114 用例）

| 文件 | 用例 | 覆盖重点 |
| --- | --- | --- |
| `tests\test_ollama_config.py` | 33 | 默认/自定义/非法/覆盖/归一化/脱敏/命名规则 |
| `tests\test_ollama_client.py` | 28 | 代理两档行为、四类错误、tags/show 归一化、污染兜底 |
| `tests\internal_api\test_ollama_state.py` | 34 | 三态、models None vs []、四项预检查、切换成败、并发、health |
| `tests\internal_api\test_ollama_routes.py` | 19 | 路由结构与状态码 200/422/409/503/502、既有契约 |

---

## S-11 首轮新测试的两处失败（修正测试，不改实现）

| # | 失败 | 判定 | 处理 |
| --- | --- | --- | --- |
| F-1 | `test_full_precheck_passes` 断言 `note` 含"不保证" | **测试写法错误**：实现文案是"…只代表可连接且模型信息可读，是否真的能推理由首次真实提问决定" | 改断言为 `"首次真实提问"` |
| F-2 | `test_switch_returns_503_when_unreachable` 期望 503 实得 200 | **测试设计错误**：替身只在 `version()` 抛错，而切换流程先调 `tags()`（成功）→ 切换本来就该成功；是断言错了，不是实现错了 | 让该替身的 `tags()` 也抛"不可达" |

修正后 `test_ollama_state + test_ollama_routes` = **53 项 OK**。

---

## S-12 / S-13 联调发现真实缺陷 F-3（`*_proxy` 环境变量污染）

### 现象

联调脚本"分支四"打印：

```
远程地址 http://ollama.example.com:11434 将使用的代理：None      ← 不符合预期
本机地址 http://127.0.0.1:11434 将使用的代理：None
```

按 6-D 准备文档的结论，远程地址应命中系统代理 `127.0.0.1:7897`。

### 定位过程（每一步都可复算）

| # | 动作 | 观测 |
| --- | --- | --- |
| 1 | 独立进程重跑 `proxy_bypass` / `getproxies` | 两个解释器（3.13.5 / 3.13.17）均：`bypass(ollama.example.com)=False`、`getproxies()` 含 `http:7897` |
| 2 | 单独调用 `effective_proxy_for` | 返回 `http://127.0.0.1:7897`（正确）→ 说明函数本身没错 |
| 3 | 对比"脚本内 vs 独立进程"的差异 | 脚本内先前设置过 `os.environ['LOCALRAG_OLLAMA_USE_PROXY']='false'` |
| 4 | 直接验证 | `设置后 getproxies() = {'localrag_ollama_use': 'false'}` |

### 根因（实测确认）

CPython `urllib.request.getproxies()` 的实现是
`getproxies_environment() or getproxies_registry()`；而 `getproxies_environment()` 会把**任何**
小写后以 `_proxy` 结尾的环境变量当成代理项。于是 `LOCALRAG_OLLAMA_USE_PROXY` 被解析为
`{'localrag_ollama_use': 'false'}`，非空 → **注册表里的系统代理被跳过**。
结果：整个 Python 进程的代理探测被静默改变（`getproxies()` 不再返回 7897）。

### 修正（三步）

1. 正式命名 `LOCALRAG_OLLAMA_PROXY_MODE`（`system|direct`）/ `LOCALRAG_OLLAMA_PROXY_ENABLED`（`true|false`）；
2. 旧名 `LOCALRAG_OLLAMA_USE_PROXY` 继续读取生效，但 `warnings` 追加 1 条风险提示（不阻断）；
3. 代码兜底：
   - `resolve_system_proxies()`：`getproxies()` 缺 http/https 时补读注册表；
   - `make_opener(True)`：检测到污染 → 用真实系统代理构造 `ProxyHandler`，避免"系统代理模式静默直连"；
   - `effective_proxy_for()`：同样补读注册表（错误归类不再误判为"不可达"）。
4. 补 2 个回归用例（`test_env_pollution_does_not_hide_system_proxy`、
   `test_system_proxy_mode_restores_proxy_when_env_polluted`）+ `ProxyEnvNamingTests` 7 项。

### 影响面声明

- 该缺陷**只影响"系统代理模式"下游离本应用的 `*_proxy` 变量存在时的行为**，不影响本机 Ollama（命中 bypass）。
- 未探测到既有代码使用同类命名（全仓库仅本轮引入的 3 个 `LOCALRAG_OLLAMA_*`）。

---

## S-14 全量回归

| 轮次 | 用例数 | 结果 |
| --- | --- | --- |
| 命名/兜底改造后 | 516 | OK |
| 补污染兜底用例后（最终） | **517** | **OK** |

---

## S-15 联调复跑与环境对照

- 联调一（默认系统代理模式）：`state=REACHABLE`、`version=0.40.21`、`modelCount=3`、
  `selectedModelInstalled=true`、`qaReady=true`、`showSupported=true`。
- 联调二（5 个分支）：直连可用、env 注入可用、不可达如实、远程走代理 / 本机 bypass、
  旧命名陷阱可复现且已兜底。
- 环境对照：Ollama 两进程 PID 与启动时间未变；`ollama.exe` 42,237,320 B 未变；模型仍 3 个；
  8001/8002/8080/8081/8088/5173 全部未监听；`data\localrag.db` SHA 未变。

---

## S-16 交付度量

| 文件 | 大小 | 行数 | SHA-256（前 16 位） |
| --- | --- | --- | --- |
| `backend\ollama_config.py` | 15,505 B | 329 | `2FF603203F9898D7` |
| `backend\ollama_client.py` | 18,160 B | 404 | `805D261B83A04A1E` |
| `backend\internal_api\service.py` | 35,966 B | 735 | `D40556BF82B535C1` |
| `backend\internal_api\app.py` | 21,839 B | 474 | `B62CAF7FB5394025` |
| `backend\internal_api\schemas.py` | 6,676 B | 161 | `267A57BC060D1F84` |
| `backend\rag_pipeline.py` | 18,094 B | 377 | `69B97277B467A9FA` |
| `tests\test_ollama_config.py` | 14,282 B | 299 | `51CAC01805863487` |
| `tests\test_ollama_client.py` | 16,742 B | 339 | `C57C1EEF26A01FFA` |
| `tests\internal_api\test_ollama_state.py` | 24,820 B | 533 | `4AB4AE1AC63D015F` |
| `tests\internal_api\test_ollama_routes.py` | 11,488 B | 269 | `9AE9486F5CCF6251` |

---

## 17. 自我纠错与未执行事项

| 项 | 说明 |
| --- | --- |
| 自查-1 | 首次写 `effective_proxy_for` 时未考虑 `getproxies()` 的"环境优先"语义 → 由联调暴露并修正（S-13） |
| 自查-2 | 测试报告初稿把新增用例数写成 113、并把一个测试名写错 → 复核实测计数后修正为 114、修正名称 |
| 自查-3 | 两处检查脚本的模块导入写法有误（`import ... as a` 得到 FastAPI 实例）→ 属检查脚本笔误，已改正 |
| 未执行 | 未修改 Java / 前端 / 启动器 / 数据库 / 迁移 / 系统代理 / Ollama 配置；未启停任何服务；未下载或删除模型；未调用 `/api/generate`、`/api/chat`、`/api/pull`、`/api/delete` |
| 未验证 | 见《测试报告》§6 的 N-1…N-8（真实"Ollama 未运行"端到端、真实生成失败、其他 Ollama 版本的 show 缺失、Java/前端消费等），均属后续阶段 |
