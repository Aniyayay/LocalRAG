# PHASE 6-D-4 测试报告：启动器集成与便携包构建集成

- 测试日期：2026-12-15
- 测试环境：Windows + PowerShell 5.1（启动器与验证脚本）、Java 21.0.8 / Spring Boot 3.5.16、Python 3.13（便携运行时）、Ollama 0.40.21（**用户已有实例，PID 11388，全程未被启动/关闭/改配置**）
- 隔离方式：`.tmp\phase-6-d-4-test\` 作为「伪便携根」，`runtime` 与 `app\python` 采用目录联接（Junction）指向便携包，`app\java`、`app\launcher`、`config`、`data`、`logs`、`tmp` 为独立实体；**不触碰** `LocalRAG-Portable\data\localrag.db` 与仓库 `data\localrag.db`
- 结论：**范围内 PASS**；真实 Ollama 启动/关闭相关项：**NOT TESTED（未授权）**

---

## 1. 测试汇总

| 编号 | 测试集 | 结果 | 证据位置 |
| --- | --- | --- | --- |
| T-1 | `ollama-lifecycle.ps1` mock 单元测试 | **PASS** 72 / FAIL 0 | `.tmp\phase-6-d-4-tests\ollama-lifecycle-mock-tests.ps1` |
| T-2 | 场景一：真实 Ollama 已在运行（USER_EXISTING） | **PASS** 42 / FAIL 0 | `.tmp\phase-6-d-4-tests\verify-scenario1.ps1` |
| T-3 | 场景二：Ollama 不可达（127.0.0.1:1）+ 用户选择不启动 | **PASS** 43 / FAIL 0 | `.tmp\phase-6-d-4-tests\verify-scenario2.ps1` |
| T-4 | 场景三：进程身份保护（占位进程，4 条判定分支） | **PASS** 16 / FAIL 0 | `.tmp\phase-6-d-4-tests\verify-scenario3.ps1` |
| T-5 | Java 单元测试回归（`mvn -o -B test`） | **PASS** Tests run 352 / Failures 0 / Errors 0 / Skipped 1，BUILD SUCCESS | 本轮复跑 |
| T-6 | Python 单元测试回归（`unittest discover -s tests`） | **PASS** Ran 517 tests in 13.295s，OK | 本轮复跑 |
| T-7 | 前端单元测试回归（`node tests\run-all.mjs`） | **PASS** 52 pass / 0 fail | 本轮复跑 |
| T-8 | 便携包内容核对（jar 静态资源 + `.class` + Python 逐文件 SHA） | **PASS** | 本报告 §4 |
| T-9 | 真实 Ollama 启动（OWNED）/ 关闭端到端 | **NOT TESTED** | 任务书未授权 |

合计：**101 项场景/单测断言 + 72 项 mock 断言 + 921 项既有单元测试**全部通过（Java 352 + Python 517 + 前端 52）。

---

## 2. 验收矩阵（D 阶段，11 项）

| # | 验收项 | 判定 | 证据 |
| --- | --- | --- | --- |
| 1 | 启动器从 `<便携根>\config\localrag.properties` 读取 Ollama 地址 / 模型 / 代理，并把同一路径传给 Java（`--localrag.config.path`） | **PASS** | 场景一：`Ollama 配置：地址 http://127.0.0.1:11434（file）｜模型 deepseek-r1:7b（file）｜代理 direct（file）`；场景二：`地址 http://127.0.0.1:1（file）｜模型 qwen2.5:7b（file）｜代理 system（file）`；两场景 `/api/ollama/status` 的 `configPath` 均指向测试根 `config\localrag.properties`，`baseUrlSource/modelSource/proxySource` 均为 `file` |
| 2 | 启动器向 Python 子进程注入正确的 `LOCALRAG_OLLAMA_*`（**真实子进程**读回，而非只看源码字符串） | **PASS** | 场景一 Python `/internal/health` → `ollama.model=deepseek-r1:7b`、`proxyMode=direct`、`configValid=true`；场景二 → `model=qwen2.5:7b`、`proxyMode=system`、`configValid=true`。启动日志同步打印 `BASE_URL=… MODEL=… PROXY_MODE=… PROXY_ENABLED=…` |
| 3 | 不注入以 `_proxy` 结尾的变量（规避 CPython `getproxies()` 陷阱） | **PASS** | mock 单测「环境变量映射不含 `_proxy` 结尾键」；两个场景中 `/api/ollama/status` 的 `config.warnings` 均为 `[]`（若旧键 `LOCALRAG_OLLAMA_USE_PROXY` 存在，6-D-1 会产出「旧键已废弃」告警） |
| 4 | 最新前端进入便携包 | **PASS** | jar 内静态资源恰好 9 个，含 `assets/SettingsView-BK_yKnyL.js`（23,986 B）、`assets/SettingsView-DgiF0iLn.css`（3,647 B）；HTTP 实测两个资源均 200；首页入口 JS 为 `index-BswM-kc-.js`（D-8 五项校验通过） |
| 5 | 最新 Java 后端进入便携包 | **PASS** | 便携 jar 与 `java-backend\target\localrag-backend-0.1.0.jar` SHA 相同（`C6821B1B371ECE9C…`）；jar 内含 6-D-2 全部 40 个 Ollama / 内部健康相关类文件 |
| 6 | 最新 Python 后端进入便携包（**本轮补齐**） | **PASS** | 便携 `app\python\backend\` 19 文件与仓库 `backend\` 逐文件 SHA 比对 **0 差异**（同步前为 17 文件、缺 `ollama_config.py` / `ollama_client.py`，见测试报告 §5） |
| 7 | 便携版可访问 `/settings` | **PASS** | `/assets/SettingsView-BK_yKnyL.js` 200、`/assets/SettingsView-DgiF0iLn.css` 200（场景一、场景二各验一次） |
| 8 | 便携版可访问 `/api/ollama/*` | **PASS** | `GET /api/ollama/status` 200 且结构完整（场景一 `state=REACHABLE/version=0.40.21/count=3/qa.ready=true`；场景二 `state=UNREACHABLE/errorKind=timeout/qa.ready=false`）；`PUT /api/ollama/model` 空体返回 **400**（路由存在，非 404，且未触发任何模型切换） |
| 9 | 用户已有 Ollama 被正确分类为 `USER_EXISTING`，且**不被接管、不被关闭** | **PASS** | 场景一状态记录 `ollama.status=USER_EXISTING`、`ollama.pid=11388`（与真实监听 PID 一致）、`addressClass=C-1`；`stop` 日志「Ollama：记录状态为 USER_EXISTING，不归本应用管理，不停止」；停止后真实 PID 仍为 11388 且 `/api/version` 仍返回 0.40.21 |
| 10 | Ollama 生命周期具备可靠进程身份保护（拒绝停止 / 允许温和停止 / 无强制结束） | **PASS**（占位进程验证） | 场景三：3-A 进程名不符 → 拒绝、占位进程存活；3-C 地址分类 C-3 → 拒绝关闭、存活；3-D 记录 PID 不存在 → 视为已停止；3-B 身份完全一致 → 仅温和停止，本次结果为「温和停止未生效 → 保留进程、不强制结束」，状态仍为 STOPPED 且记录了 `ollama=OWNED`；真实 Ollama PID 全程不变 |
| 11 | 真实 Ollama 的启动（OWNED）与关闭端到端 | **NOT TESTED** | 任务书禁止启动/停止真实 Ollama；仅 mock + 占位进程覆盖判定逻辑 |

**补充验收（目标 6）**：Ollama 不可用时启动与文档管理不受影响。

| 项 | 判定 | 证据（场景二） |
| --- | --- | --- |
| 应用正常启动 | **PASS** | 状态文件 `status=READY`；启动日志 `[WARN] Python 已就绪，但 Ollama 暂不可达（status=degraded）；Ollama 不参与应用就绪判定，继续启动`；`/api/index/status` → `ready=true` |
| 文档管理可用 | **PASS** | `POST /api/documents`（`curl -F file=@ollama-down-check.txt`）→ `{"documentId":"b4facab8…","fileType":"txt","fileSize":144,"status":"READY","chunkCount":1,"indexSynced":true}`；`GET /api/documents` 列表命中该文档；`DELETE /api/documents/{id}` → 200；删除后列表为空 `[]` |
| 状态接口如实报告不可用 | **PASS** | `/api/ollama/status` → `connection.reachable=false`、`state=UNREACHABLE`、`errorKind=timeout`、`models.listAvailable=false`、`qa.ready=false`（reason 非空，4 项检查逐条 `ok=false`） |
| 停止不受影响 | **PASS** | `stop` → 状态 `STOPPED`，`python/java/ollama` 记录全部清空，端口 8001 / 8080 释放，真实 Ollama 未受影响 |

---

## 3. mock 单元测试覆盖（T-1，72 项）

- 配置读取：BOM 剥离、注释/空行忽略、键小写、值含 `=` 的切分、缺失文件返回空表
- 配置解析：默认值（`http://127.0.0.1:11434` / `qwen2.5:7b` / `system`）、合法地址/模型、尾部 `/` 自动裁剪、非法地址/模型产 Error、`proxy-mode` 与 `proxy-enabled` 冲突 → Error 并回退默认
- 环境变量映射：`system` → `PROXY_MODE=system, ENABLED=true`；`direct` → `direct, false`；**键名集合断言不含 `_proxy` 结尾键**
- 地址分类：C-1 回环 / C-2 本机非回环（按本机 IPv4 列表判定）/ C-3 远端 / C-4 未知
- 计划矩阵（`Resolve-OllamaPlan` 六种动作全覆盖，含 `Installed=false` 与 `Decision=skip/start` 交叉组合）
- 归属核验（`Test-OllamaOwnedRecord`）：无记录、进程不存在、进程名不符、创建时间差超限（PID 复用）、可执行文件路径不符、不在安装目录内、监听 PID 不符、全部一致
- 可停止判定（`Test-OllamaStoppable`）：状态非 OWNED、地址 C-2 / C-3 / UNKNOWN、进程已不存在（`gone`）、全部通过（`graceful`）

## 4. 便携包内容核对（T-8）

| 项 | 结果 |
| --- | --- |
| jar 内 `BOOT-INF/classes/static/` 静态文件数 | 9（与 `frontend\dist` 一致，无旧版本残留） |
| 隔离构建产物 vs 已发布 `frontend\dist` | 逐文件 SHA 比对：9 / 9 一致 |
| 便携 jar vs `target` jar | SHA 相同（`C6821B1B371ECE9C…`，36,989,757 B） |
| jar 内 6-D-2 类 | `OllamaController`、`OllamaExceptionHandler`、`OllamaStatusService`、`OllamaModelSwitchService`、`OllamaModelSyncService`、`OllamaConfigStore`、`OllamaStatusSnapshot`（含 5 个嵌套类）、`OllamaSettings`、`OllamaConfigProperties`、`InternalOllamaStatus`、`InternalOllamaPrecheck`、`InternalOllamaModelSwitchResult`、`OllamaModelSwitchRequest`、6 个异常类，共 40 个 `.class` |
| 便携 Python 后端 | 19 文件与仓库 `backend\` 逐文件 SHA 比对 0 差异；`__pycache__` 已清理 |

## 5. 测试过程中发现的问题与处理（如实记录）

| 序号 | 现象 | 根因 | 处理 |
| --- | --- | --- | --- |
| 1 | 首轮场景一：`/api/ollama/status` 的 `connection.state=UNKNOWN`、`errorKind=python_unavailable`、`reason=内部 AI 服务返回 HTTP 404`；直连 `:8001/internal/health` 也 404 | 便携包 Python 后端仍是 6-C 版本，缺 `internal_api` 的 6-D-1 路由 | 备份后从仓库同步 6 个文件（4 改 2 增），复跑场景一 → 42/0 |
| 2 | 首轮场景一 `[FAIL] 首页与静态资源 :: Cannot overwrite variable HOME because it is read-only or constant.` | 验证脚本误用只读变量 `$home` | 改名 `$homeResp`（脚本缺陷，与产品无关） |
| 3 | `start/stop 退出码` 读不到值（`$p.ExitCode` 为空） | PS `Start-Process` 未缓存 `.Handle` 时读取 `ExitCode` 为空 | 脚本改为先缓存 `.Handle`；并对空值如实标注「无法读取，以状态文件为准」，退出结果以状态文件 `READY` / `STOPPED` 与端口释放为准 |
| 4 | 环境变量证据最初取 Java `/api/internal/health` 的 `health.ollama.model`，取不到 | Java `InternalHealthResponse` DTO 为 6-B/6-C 期版本，`@JsonIgnoreProperties` 丢弃 6-D-1 新增字段 | 证据改取 Python 自身 `/internal/health`（同一进程读到的有效配置），并保留 Java `/api/internal/health available=true` 作为附加检查 |
| 5 | 场景二断言「`consistent=false`」失败 | `consistency.consistent` 表达的是「Java 配置模型 == Python 运行时模型」，与 Ollama 可达性无关（可达性由 `qa.ready` 表达） | 修正断言为 `consistent=true 且 syncState=SKIPPED`，并注明语义；复跑 → 43/0 |
| 6 | 首次 `mvn -DskipTests package` 后 jar 内出现 12 个静态文件（9 新 + 3 旧） | 未带 `clean`，`target\classes\static` 里留有上一版哈希文件名 | 改用 `clean package`，并把「jar 静态清单核对」列为验收步骤 |

## 6. 未测试项与已知限制

1. 真实 Ollama 的 `start-owned` 全流程与温和停止效果：**NOT TESTED**（未授权）。场景三 3-B 显示：对占位进程的温和停止未生效，启动器选择「保留进程、不强制结束，且不影响 Java/Python 停止结果」——这正是既定的安全策略，但对真实 `ollama serve` 是否同样温和退出，仍属未知。
2. 交互式弹窗（`Ask-OllamaStart`）在无头环境未人工点击验证。
3. 跨机器复核未做（沿用 6-B-2 关于 `msvcp140` 的 PARTIAL 结论）。
4. 非回环地址（C-2 / C-3 / C-4）无真实第二主机联调，仅 mock 覆盖。
5. `LocalRAG-Portable\config\` 仍未创建：便携包出厂不带 `localrag.properties`，全部走默认值（默认地址 `http://127.0.0.1:11434`、默认模型 `qwen2.5:7b`、默认代理 `system`）；本轮所有场景都在**隔离测试根**里放了配置文件，未在正式便携包内创建。
6. 场景三的占位进程（`powershell.exe -Command "Start-Sleep -Seconds 300"`）在测试结束后自然退出；本轮按「不做强制结束」原则未对其执行强制终止。
