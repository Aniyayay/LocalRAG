# PHASE 6-D-1 测试报告

> 阶段：PHASE 6-D-1
> 结论：**PASS（范围内）**
> 自动化：**517 项全部通过**（新增 114 项 + 既有 403 项无回归），总耗时约 13 s（discover 口径）
> 真实只读联调：对 Ollama **0.40.21** 全部通过（仅 `/api/version`、`/api/tags`、`/api/show`）
> 证据目录：`.tmp\phase-6-d-1\`

---

## 1. 测试环境与口径

| 项 | 值 |
| --- | --- |
| 解释器（测试） | `.venv\Scripts\python.exe` — CPython **3.13.5** |
| 解释器（便携运行时，用于代理基线对照） | `LocalRAG-Portable\runtime\python\python.exe` — CPython **3.13.17** |
| 系统 | Windows；Windows PowerShell 5.1.26100.9818 |
| Ollama | **0.40.21**，PID 24180（`ollama.exe`）+ PID 30916（`ollama app.exe`），11434 监听 |
| 系统代理 | `ProxyEnable=1`，`ProxyServer=127.0.0.1:7897`，`ProxyOverride` 含 `localhost;127.*;10.*;192.168.*` |
| 测试命令 | `.venv\Scripts\python.exe -m unittest discover -s tests` |

**离线原则**：所有自动化测试都不连真实 Ollama（除 `test_health.py` 既有的"探测一个必然失败的端口"用例）；
真实 Ollama 只在 §4 的"只读联调"中接触，且**只发 3 个只读请求**。

---

## 2. 自动化测试结果（总计 517 项）

### 2.1 汇总

| # | 测试模块 | 用例数 | 结果 | 耗时 |
| --- | --- | --- | --- | --- |
| 1 | `tests\test_ollama_config.py`（新增） | **33** | PASS | 0.001 s |
| 2 | `tests\test_ollama_client.py`（新增） | **28** | PASS | 0.006 s |
| 3 | `tests\internal_api\test_ollama_state.py`（新增） | **34** | PASS | 0.565 s |
| 4 | `tests\internal_api\test_ollama_routes.py`（新增） | **19** | PASS | 1.832 s |
| | **新增小计** | **114** | **PASS** | |
| 5 | 全量 `discover -s tests` | **517** | **OK** | 13.2 s |
| | 其中既有基线 | 403 | OK（无回归） | |

> 517 = 403（既有基线）+ 114（本阶段新增：config 33 + client 28 + state 34 + routes 19）。
> 既有 403 项无一失败、无一被删改或跳过。

### 2.2 逐项覆盖授权要求（13 项）

| 授权要求 | 覆盖用例 | 结果 |
| --- | --- | --- |
| 默认配置 | `test_ollama_config.DefaultsTests`（2 项）、`ConfigWiringTests.test_env_is_used_when_nothing_explicit` 的反面 | PASS |
| 自定义 URL、模型和代理策略 | `CustomConfigTests`（4 项）、`ProxyEnvNamingTests`（7 项） | PASS |
| `USE_PROXY=true` 使用系统代理策略 | `ProxyPolicyTests.test_make_opener_returns_none_when_using_system_proxy`、`test_system_proxy_client_uses_urlopen` | PASS |
| `USE_PROXY=false` 明确直连 | `test_make_opener_builds_proxy_handler_when_direct`、`test_direct_client_bypasses_urlopen` | PASS |
| version / tags / show / chat 共用一致代理策略 | `test_all_readonly_endpoints_share_one_proxy_policy`、`test_chat_client_honours_injected_opener`、`test_chat_client_without_opener_still_uses_urlopen` | PASS |
| Ollama 不可达 | `ErrorClassificationTests`（4 项）、`OllamaStatusTests.test_unreachable_is_reported_with_kind`、`PrecheckTests.test_unreachable_fails_all_checks`、路由 `UnreachableRouteTests`（3 项） | PASS |
| 模型列表为空 / 目标模型不存在 | `test_empty_tags_list_is_distinct_from_failure`、`OllamaStatusTests.test_empty_model_list_is_not_a_failure`、`test_selected_model_missing_lists_reason`、`PrecheckTests.test_model_not_installed_is_not_qa_ready`、`test_empty_model_list_is_not_qa_ready` | PASS |
| tags 成功但 show 失败 | `PrecheckTests.test_show_404_marks_endpoint_unsupported`、`test_show_other_error_is_not_qa_ready`、路由 `ShowFailureRouteTests`（2 项） | PASS |
| 完整预检查成功 | `PrecheckTests.test_full_precheck_passes`、路由 `StatusRouteTests.test_precheck_route` | PASS |
| 模型切换成功 | `ModelSwitchTests.test_switch_success_updates_client_and_model`、`test_switch_twice_returns_previous_model`、路由 `ModelSwitchRouteTests.test_switch_success` | PASS |
| 模型切换失败保留旧模型 | `test_switch_rejects_uninstalled_model`、`test_switch_keeps_old_model_when_show_fails`、`test_switch_keeps_old_model_when_unreachable`、`test_switch_rejects_invalid_name`、`ShowFailureRouteTests` | PASS |
| 并发配置读取与切换一致性 | `ModelSwitchConcurrencyTests.test_concurrent_reads_and_switches_stay_consistent`（4 读者 + 1 切换者 ×10 次） | PASS |
| 既有健康接口与 `/internal/rag/answer` 契约兼容 | `HealthCompatibilityTests`（4 项）、路由 `ExistingContractCompatibilityTests`（3 项）、既有 `test_health.py` 7 项、`test_rag_answer_api.py` 全量 | PASS |

### 2.3 额外覆盖（授权未逐条要求但属必要防线）

| 用例 | 目的 |
| --- | --- |
| `PrecheckTests.test_no_generate_endpoint_is_ever_used` | 断言全部调用序列中不含 `generate` / `chat`（D-7 红线） |
| `StatusRouteTests.test_status_does_not_claim_installed_or_ownership` | 断言响应里**没有** `installed` / `owned` / `pid` 等本阶段无权判定的字段 |
| `DescribeAndRedactionTests`（3 项） | URL 凭据脱敏（不得泄漏敏感配置） |
| `ConfigInvalidTests`（2 项）、`InvalidConfigRouteTests`（2 项） | 配置非法时**零请求**（用"一被调用就 AssertionError"的替身验证） |
| `ProxyEnvNamingTests.test_legacy_name_still_works_but_warns` | 旧环境变量名兼容 + 风险提示 |
| `test_env_pollution_does_not_hide_system_proxy`、`test_system_proxy_mode_restores_proxy_when_env_polluted` | `*_proxy` 环境变量污染下仍能取到 / 恢复系统代理 |
| `test_show_uses_post_with_name_payload` | `/api/show` 确为 POST 且 body 为 `{"name": ...}` |
| `test_show_returns_compact_fields_only` | 不把 `license` / `modelfile` / `model_info` 等大字段透出 |

### 2.4 失败与修正记录

| # | 现象 | 原因 | 处理 |
| --- | --- | --- | --- |
| F-1 | `test_full_precheck_passes` 断言 `"不保证"` 失败 | 实现里 `note` 文案是"预检查通过只代表…首次真实提问决定"，不含"不保证" | 修正断言为 `"首次真实提问"`（**修正测试，不改实现**） |
| F-2 | `test_switch_returns_503_when_unreachable` 期望 503 实得 200 | 该替身只在 `version()` 抛错，而切换流程先调 `tags()`（成功）→ 切换真的成功了 | 修正用例：让 `tags()` 也抛"不可达"，与真实语义一致（**修正测试设计缺陷**） |
| F-3 | 联调中 `effective_proxy_for(远程)` 返回 `None` | 旧环境变量名 `*_USE_PROXY` 污染 urllib 代理探测（见实施报告 §4.1） | 修改环境变量命名 + 加警告 + 代码兜底（**修正实现**，并补 2 个回归用例） |

**没有任何"为了让测试变绿而放宽实现"的改动**：F-1/F-2 是测试自身错误，F-3 是实现层真实缺陷。

---

## 3. 既有测试回归

| 套件 | 用例数 | 结果 |
| --- | --- | --- |
| `tests.internal_api.test_health` | 7 | PASS |
| `tests.internal_api.test_rag_service` | 19 | PASS |
| `tests.test_rag_pipeline` | 56 | PASS |
| `tests.internal_api.test_rag_answer_api` | 含于全量 | PASS |
| 全量 `discover` | **517** | **OK** |

基线对照：本阶段开始前全量 **403 项 OK**（实施前实测），本阶段结束后 **517 项 OK**，
即"既有 403 项无一失败、无一项被跳过/删改"。

日志中的 `RuntimeError: FAISS 检索失败` 与 `Token indices sequence length is longer than …`
为**既有用例故意触发的路径**（异常传播测试与超长文本测试），不是失败。

---

## 4. 真实只读联调（对运行中的 Ollama）

### 4.1 允许的动作边界（本轮严格遵守）

只发送：`GET /api/version`、`GET /api/tags`、`POST /api/show`。
**未**调用 `/api/generate`、`/api/chat`、`/api/pull`、`/api/delete`；**未**启动/停止 Ollama；
**未**修改 Ollama 配置或系统代理；**未**下载/删除模型。

### 4.2 联调一：默认配置（系统代理模式）

证据文件：`.tmp\phase-6-d-1\live-readonly-check.out.txt`（5,840 B / 122 行 /
SHA-256 `3CC79EA9F2DD1A016FAC02492FA73EDF29038156A0A742BE689F9EB70437EC4A`）

| 观测项 | 实测值 |
| --- | --- |
| 配置 | `baseUrl=http://127.0.0.1:11434`，`model=qwen2.5:7b`，`useProxy=true`，`proxyMode=system`，`valid=true` |
| `state` | **REACHABLE** |
| `version` | **0.40.21** |
| `modelCount` | **3** |
| 模型列表 | `nomic-embed-text:latest`(274,302,450 B)、`qwen2.5:7b`(4,683,087,332 B)、`deepseek-r1:7b`(4,683,075,440 B) |
| `selectedModelInstalled` | **true** |
| `qaReady` | **true** |
| `showSupported` | **true**（`family=qwen2`） |
| 四项预检查 | reachable ✅ / tags ✅（3 个模型）/ modelInstalled ✅ / show ✅ |
| `health.ollama` | `reachable=true, version=0.40.21, error=null, state=REACHABLE, model=qwen2.5:7b, proxyMode=system, configValid=true` |

> 该次 `health.status=degraded` 属**预期**：联调脚本未加载 BGE 模型（`embedding.loaded=false`），
> `status` 仍由 embedding 与 ollama 共同决定，语义未变。

### 4.3 联调二：直连 / 环境变量注入 / 负向 / 代理判定 / 命名陷阱

证据文件：`.tmp\phase-6-d-1\live-proxy-and-env-check.out.txt`（5,772 B / 92 行 /
SHA-256 `08C51EBB7C4560A31B180C6AC4C54EE30A45C11D7BCF33034D97989B4AE6214B`）

| 分支 | 场景 | 实测结果 | 判定 |
| --- | --- | --- | --- |
| 一 | `use_proxy=False`（`ProxyHandler({})` 直连） | `state=REACHABLE`、`version=0.40.21`、`modelCount=3`、`qaReady=true`；`uses_system_proxy=False`；chat 客户端已注入 opener | **PASS**（直连真实可用） |
| 二 | 环境变量注入 `LOCALRAG_OLLAMA_BASE_URL` / `_MODEL` / `_PROXY_MODE=direct` | 配置生效且 `proxySource=LOCALRAG_OLLAMA_PROXY_MODE`；`state=REACHABLE`、`qaReady=true`；chat 客户端模型 `qwen2.5:7b` | **PASS**（启动器注入路径可用） |
| 三 | 不可达地址 `http://127.0.0.1:1`（0.5 s 超时） | `state=UNREACHABLE`、`version=null`、`models=null`、`errorKind=timeout`、`qaReady=false`；四项检查均已说明"未连接，跳过" | **PASS**（负向如实） |
| 四 | 远程地址 / 本机地址的代理生效判定（不发请求） | 远程 `http://ollama.example.com:11434` → 代理 `http://127.0.0.1:7897`；本机 `http://127.0.0.1:11434` → `None`（命中 bypass） | **PASS**（与系统 ProxyOverride 一致） |
| 五 | 旧命名 `LOCALRAG_OLLAMA_USE_PROXY` 的 urllib 陷阱 | 设置前 `getproxies()={'http':7897,'https':7897,'ftp':7897}` → 设置后 `{'localrag_ollama_use':'false'}`；旧名仍被识别（`use_proxy=False`）并给出 1 条 warning；`effective_proxy_for(远程)` 兜底后仍返回 `http://127.0.0.1:7897`；清理后恢复 | **PASS（并作为缺陷证据）** |

### 4.4 联调结论

- 三个只读接口在真实 Ollama 0.40.21 上均按契约返回；`/api/show` 可用（对应 6-A A-12 假设成立）。
- 直连与系统代理两种策略都真实可用；远程地址确实会走系统代理（`127.0.0.1:7897`）。
- 预检查判定与真实事实一致（3 个模型、选定模型已安装、show 可读）。

---

## 5. 现场状态前后对照（证明未触碰用户环境）

| 项 | 实施/测试前 | 实施/测试后 | 判定 |
| --- | --- | --- | --- |
| Ollama 服务进程 | `ollama` PID 24180，启动 14:31:59 | 同 PID、同启动时间 | 未变 |
| Ollama 托盘进程 | `ollama app` PID 30916，启动 14:31:58 | 同 PID、同启动时间 | 未变 |
| `ollama.exe` 大小 | 42,237,320 B | 42,237,320 B | 未变 |
| `/api/tags` 模型数 | 3 | 3 | 未变（无下载/无删除） |
| 11434 | LISTENING 24180 | LISTENING 24180 | 未变 |
| 8001 / 8002 / 8080 / 8081 / 8088 / 5173 | 均未监听 | 均未监听（本轮未启动任何服务） | 未变 |
| `data\localrag.db` | 1,060,864 B / `5F68915E…` | 同 | 未变（未访问业务库） |

---

## 6. 未测试项目（如实声明）

| # | 未测试项 | 原因 | 归属 |
| --- | --- | --- | --- |
| N-1 | "Ollama 真实未运行"下的端到端行为（应用仍 READY、文档管理可用） | 需要停止用户正在使用的 Ollama（本轮禁止） | 6-D-4 / 6-D-7（需授权） |
| N-2 | 真实 Ollama 下的"生成失败"（`/api/chat` 失败）路径 | 调用 `/api/chat` 属于生成请求，本轮禁止 | 6-D-3 联调 / 6-E |
| N-3 | 某版本不支持 `/api/show` 的真实表现 | 本机只有 0.40.21 且支持；用合成 404 模拟 | 6-E（其他版本） |
| N-4 | 模型切换后真实生成使用新模型 | 同上（需 `/api/chat`） | 6-D-2/6-D-3 联调 |
| N-5 | 远程 Ollama 实际连通 | 无可用远程实例 | 6-D-2 / 6-E |
| N-6 | 高并发（>5 线程）+ 真实切换的压力表现 | 属于性能范畴，本阶段用 4 读者 + 10 次切换验证一致性 | 未纳入本阶段 |
| N-7 | Java 侧对新接口的消费 | 本阶段禁止修改 Java | 6-D-2 |
| N-8 | 前端展示 | 本阶段禁止修改前端 | 6-D-3 |

---

## 7. 复现方式

```powershell
cd D:\GraduationProject\LocalRAG

# 1) 全量自动化（517 项）
.venv\Scripts\python.exe -m unittest discover -s tests

# 2) 本阶段新增用例
.venv\Scripts\python.exe -m unittest tests.test_ollama_config tests.test_ollama_client `
    tests.internal_api.test_ollama_state tests.internal_api.test_ollama_routes

# 3) 真实只读联调（只发 version/tags/show，不启停 Ollama）
$env:PYTHONIOENCODING='utf-8'
.venv\Scripts\python.exe .tmp\phase-6-d-1\live-readonly-check.py
.venv\Scripts\python.exe .tmp\phase-6-d-1\live-proxy-and-env-check.py
```
