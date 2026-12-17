# PHASE 6-D-3 测试报告

> 阶段：PHASE 6-D-3
> 结论：**PASS（范围内）**
> 自动化：**52 项全部通过**（`npm test` → `node tests/run-all.mjs`，零新增依赖）
> 构建：`vite build` 成功（1636 模块，5.05 s，输出到 `.tmp\phase-6-d-3\dist`）
> 浏览器冒烟：4 个状态场景 + 切换成功 + 切换失败（CONSISTENCY_BROKEN）符合预期
> 编写时间：2026-12-14

---

## 1. 环境与测试方式

| 项 | 值 |
| --- | --- |
| Node | **v22.15.0**（`node:test` 内置可用） |
| npm | 10.9.2 |
| 新增依赖 | **0**（未安装 vitest/jest/jsdom；未改 `package-lock.json`） |
| 测试命令 | `npm test` → `node tests/run-all.mjs` |
| 前端构建 | `node node_modules/vite/bin/vite.js build --outDir <临时目录>`（**未覆盖** `frontend\dist`） |

### 1.1 为什么不用 `node --test` 默认模式

标准 `--test` 模式会为每个测试文件**派生独立子进程**；在本项目的构建沙箱里子进程派生被拒绝
（实测 `spawn EPERM`）。因此改为同进程入口 `tests\run-all.mjs`（依次 `import` 所有 `*.test.mjs`），
断言语义完全一致，且不依赖子进程派生。

**这不是"为了通过而换工具"**：失败与通过计数与标准 runner 一致（`# tests 52 / # pass 52 / # fail 0`），
且在普通机器上直接 `node --test tests/` 同样可以运行。

### 1.2 可控性（不碰真实服务）

- 所有网络调用由 `globalThis.fetch` 桩替代（`tests\ollamaApi.test.mjs`）；
- 轮询用**假调度器**（记录 `setInterval` 并可手动 tick），不使用真实定时器；
- 页面可见性用**假可见性源**（可手动触发前后台）；
- 浏览器冒烟使用本地**桩服务器**（`.tmp\phase-6-d-3\stub-server.mjs`，随机/指定端口 8899，只服务静态文件与 /api 桩），
  不连接 Ollama、Java、Python；测试结束已关闭（8899 已释放）。

---

## 2. 自动化测试（52 项）

| 测试文件 | 用例数 | 结果 | 覆盖 |
| --- | --- | --- | --- |
| `tests\ollamaStatusView.test.mjs` | **15** | PASS | 展示映射（7 场景 + 不推断 + 空/畸形快照 + canSwitchModel） |
| `tests\ollamaStatusController.test.mjs` | **17** | PASS | 轮询 / 去重 / 竞态 / 生命周期 / 切换提交 |
| `tests\ollamaApi.test.mjs` | **12** | PASS | 端点与请求形状、6 个错误码归一、网络/超时/取消/解析 |
| `tests\javaContract.test.mjs` | **8** | PASS | 与 Java 源码的静态契约交叉校验 |
| **合计** | **52** | **PASS** | 0 失败 |

### 2.1 逐项覆盖授权测试清单

#### （1）页面和路由

| 授权要求 | 覆盖方式 | 结果 |
| --- | --- | --- |
| `/settings` 可正常访问 | 浏览器冒烟：打开 `#/settings`，标题变为「系统设置 - 本地知识库智能问答系统」，页面渲染完整 | PASS |
| 主导航入口正常 | 浏览器冒烟：导航出现「文档管理 / 智能问答 / 系统设置」三项；静态断言 `App.vue` 含 `/settings` + 标签 | PASS |
| 页面刷新后路由可用 | 冒烟中多次整页加载 `#/settings`（含 cache-buster）均正常；hash 路由无需服务器回退 | PASS |
| 其他页面原有功能不回归 | 路由表保留 `/documents`、`/chat` 与通配重定向（静态断言）；两个页面的源码/产物文件未改动；`vite build` 仍产出 `DocumentsView`/`ChatView` chunk | PASS（构建级）；真实交互 NOT TESTED（见 §5） |

#### （2）状态展示（7 个场景）

| 场景 | 用例/证据 | 结果 |
| --- | --- | --- |
| Ollama 正常连接（完整就绪） | `单测：完整就绪`；浏览器冒烟 ready 场景：`已连接 · v0.40.21`、`REACHABLE`、4 项预检查全"通过" | PASS |
| Ollama 不可达 | `单测：服务不可达`；浏览器冒烟 unreachable 场景：`未连接（UNREACHABLE）`、标题告警「Ollama 当前不可达」、`模型列表读取失败`、后端原因可见、`Q&A 未就绪` | PASS |
| 模型列表读取失败 | `单测：模型列表读取失败（与空列表区分）` | PASS |
| 当前模型不存在 | `单测：当前模型不存在（不替换配置值）`；冒烟 model-missing 场景：`当前配置模型 qwen2.5:7b · 不在已安装列表中`、下拉**不自动选中**、提交按钮禁用、提示文案出现 | PASS |
| show 预检查失败 | `单测：预检查失败（/api/show 未通过）` | PASS |
| Q&A READY | `单测：完整就绪`、`不自行推断（qa.ready=true 直接采用）`；冒烟 ready 场景徽章「Q&A 就绪」 | PASS |
| 配置一致性异常 | `单测：一致性异常（危险级别）`；冒烟 broken 场景：**error 级**告警「运行时与配置无法恢复一致」、`一致性异常 存在（问答已阻断）`、异常说明显示 | PASS |
| 额外：配置非法 / Python 不可用 / 空快照 / 畸形响应 | `单测：配置非法`、`Python 内部服务不可用`、`空快照`、`无法识别的响应 → UNRECOGNIZED` | PASS |

#### （3）模型切换

| 授权要求 | 覆盖方式 | 结果 |
| --- | --- | --- |
| 成功切换 | 控制器单测 `模型切换成功`；API 单测（PUT 形状 + 200）；浏览器冒烟：点击后出现成功告警（`已切换到 deepseek-r1:7b（原模型 qwen2.5:7b）…一致性已核验：是`），桩日志显示 `PUT /api/ollama/model` → `model-request=deepseek-r1:7b` → 立即 `GET /api/ollama/status` | PASS |
| 非法模型名称 | API 单测（400 `VALIDATION_ERROR` 归一 + 文案）；控制器单测仅覆盖失败保留证据（服务端校验在 6-D-2 已测） | PASS |
| 模型不存在 | API 单测（422 `MODEL_NOT_INSTALLED`）；控制器单测 `模型切换失败：保留错误、触发刷新` | PASS |
| Python 服务不可用 | API 单测（503 `OLLAMA_UNAVAILABLE`） | PASS |
| 配置持久化失败 | API 单测（500 `CONFIG_PERSIST_FAILED` + 可读 `rolledBack=true`） | PASS |
| `CONSISTENCY_BROKEN` | API 单测（`severe=true`）；控制器单测（`submitError.severe=true` 且 `submitResult=null`）；浏览器冒烟：真实点击触发 500 → error 级告警 + `CONSISTENCY_BROKEN` 错误码 + "该状态已阻止…"提示 + 页面仍显示 `Q&A 未就绪` | PASS |
| 重复提交被阻止 | 控制器单测 `重复提交被阻止：第二次返回 BUSY 且后端只被调用一次`；浏览器端按钮在 `submitting` 时 `disabled`（模板绑定） | PASS |

#### （4）轮询

| 授权要求 | 覆盖方式（`ollamaStatusController.test.mjs`，假调度器） | 结果 |
| --- | --- | --- |
| 首次进入立即刷新 | `首次进入（start）立即刷新一次，并注册 30 秒定时器`（断言 `fetchCalls=1`、`ms=30000`、`lastReason=initial`） | PASS |
| 30 秒周期刷新 | `定时器到点触发一次轮询请求`（`scheduler.tick()` → 再次请求、`lastReason=poll`） | PASS |
| 后台暂停 | `切到后台暂停轮询…`（`emit(false)` → 定时器数 0） | PASS |
| 前台恢复立即刷新 | 同上（`emit(true)` → 立即请求 + 恢复定时器） | PASS |
| 离开页面后停止 | `离开页面（dispose）`：定时器 0、可见性订阅已取消、之后 `refresh` 不再发请求 | PASS |
| 组件销毁后不再更新状态 | `组件销毁后在途请求返回时不再更新状态`（销毁后 resolve → `snapshot` 仍 null、`status` 未变、`lastLoadedAt` 仍 null） | PASS |
| 慢请求不覆盖较新结果 | `较慢的旧请求不会覆盖较新的结果（supersede 语义）`（旧请求后返回被丢弃，状态保持新值） | PASS |
| 不产生重复并发请求 | `轮询期间手动刷新不会并发重复请求`（在途期间 `fetch` 只调用 1 次，两个调用返回同一 Promise）；`start 幂等`（不会建第二个轮询） | PASS |
| 其他页面不建轮询 | 静态事实：只有 `SettingsView.vue` 导入 `useOllamaStatus`；`DocumentsView`/`ChatView`/`App.vue` 未引入 | PASS（静态） |

---

## 3. 静态契约交叉校验（`javaContract.test.mjs`，8 项）

不启动后端也能验证前端与 Java 实现是否一致：直接解析 Java 源码并与前端使用的集合比对。

| 用例 | 断言 | 结果 |
| --- | --- | --- |
| `OllamaStatusSnapshot` record 可解析 | 解析出 7 个 record（含嵌套） | PASS |
| 前端读取的字段都存在 | 7 个 record 共 39 个字段全部存在（`config/connection/models/qa/consistency/checkedAt/checks[].name,ok,detail` 等） | PASS |
| 切换结果证据字段存在 | `model/previousModel/runtimeModel/runtimeObservedBy/persistedModel/persisted/verified/configPath` | PASS |
| 错误码表与后端一致 | `OLLAMA_ERROR_TEXT` 的 6 个 code 全部出现在 `OllamaExceptionHandler.java` | PASS |
| 严重错误带 `rolledBack=false` | 源码含 `body.put("rolledBack", false)` 与 `body.put("rolledBack", ex.isRolledBack())` | PASS |
| 错误体字段 `error`/`message` | 与 `http.js` 的解析一致 | PASS |
| 路由与端点常量一致 | `@RequestMapping("/api/ollama")` + `@GetMapping("/status")` + `@PutMapping("/model")` ↔ `OLLAMA_ENDPOINTS` | PASS |
| 路由/导航保留既有 | `router` 仍有 `/documents`、`/chat`；`App.vue` 有 `/settings` + 「系统设置」 | PASS |

---

## 4. 构建与浏览器冒烟

### 4.1 构建（`vite build`）

```
✓ 1636 modules transformed.
dist/index.html                             0.87 kB
dist/assets/SettingsView-DgiF0iLn.css       3.65 kB │ gzip: 0.91 kB
dist/assets/SettingsView-BK_yKnyL.js       20.87 kB │ gzip: 8.67 kB
dist/assets/DocumentsView-*.js / ChatView-*.js / index-*.js  （既有 chunk 照常产出）
✓ built in 5.05s
```

> 构建需要 esbuild 派生服务子进程，本沙箱拒绝 `spawn EPERM`，已按流程**一次性放宽权限**（3 次：首次验证 +
> 响应式修复后 + 防御性改动后）完成；构建只写到 `.tmp\phase-6-d-3\dist`，**未覆盖** `frontend\dist`。

### 4.2 浏览器冒烟（桩服务器 + 无头 Chromium）

| 步骤 | 观测 | 结果 |
| --- | --- | --- |
| 打开 `#/settings` | 标题=「系统设置 - 本地知识库智能问答系统」；导航含三项 | PASS |
| ready 场景 | `Q&A 就绪`、`已连接 · v0.40.21`、`REACHABLE`、`当前配置模型 qwen2.5:7b 已安装`、`2 个已安装模型`、4 项预检查全"通过"、一致性"一致"、`当前状态： success` | PASS |
| 选择模型并提交 | 桩日志：`PUT /api/ollama/model` → `model-request=deepseek-r1:7b` → 立即 `GET /api/ollama/status`；页面出现「模型切换成功…一致性已核验：是（证据来源 status）」 | PASS |
| unreachable 场景 + 点击「重新检测」 | `Q&A 未就绪`、标题告警「Ollama 当前不可达」、`未连接（UNREACHABLE）`、`模型列表读取失败`、后端原因显示 | PASS |
| model-missing 场景 | 标题告警「当前配置的模型不在已安装列表中」；配置值仍为 `qwen2.5:7b`（**未被替换**）；下拉为空（placeholder）；提交按钮 `disabled=true` | PASS |
| broken 场景 | error 级告警「运行时与配置无法恢复一致」；`一致性异常 存在（问答已阻断）`；异常说明 `配置文件回滚失败` | PASS |
| broken 场景下提交切换（后端 500） | error 级告警 + 错误码 `CONSISTENCY_BROKEN` 可见 + "该状态已阻止…"提示 + 页面仍为 `Q&A 未就绪`（**没有显示为成功**） | PASS |

证据：`.tmp\phase-6-d-3\screenshot-settings-ready.png`（1280×800 全页截图，ready 场景）、
`stub-server.mjs`（桩服务器，含 `/__log` 请求日志）、4 个 `scenario-*.json`。

---

### 4.3 真实后端只读联调（实施过程中 Ollama 恢复运行后补做）

**背景**：实施中途 Ollama 由外部停止（进程数 0）；收尾阶段再次观测到它恢复运行
（`ollama` PID 11388 + `ollama app` PID 6364，11434 监听，`/api/version` → `0.40.21`，3 个模型）。
趁着条件具备，补做了一次**只读**链路验证（仅状态查询，**未执行任何模型切换**）。

| 步骤 | 做法 | 结果 |
| --- | --- | --- |
| 启动 Python 内部服务 | `.venv\Scripts\python.exe -m uvicorn backend.internal_api.app:app --port 8002` | `/internal/health` → `status=ok`、`embedding.loaded=true`、`ollama.reachable=true`、`version=0.40.21` |
| 启动 Java 后端（**6-D-2 源码**，用 `mvn spring-boot:run`，不打包 jar） | `--server.port=8081`、`--localrag.internal-ai.base-url=http://127.0.0.1:8002`、临时 DB/上传/配置路径（`.tmp\phase-6-d-3\javatest\`） | `/api/health` 200 |
| 真实 `GET /api/8081/api/ollama/status` | 只读 | HTTP **200**，长度 1,385 B（存 `.tmp\phase-6-d-3\real-status.json`） |
| 真实响应关键字段 | —— | `config.model=qwen2.5:7b（default）`；`connection.state=REACHABLE`、`version=0.40.21`、`pythonAvailable=true`；`models.listAvailable=true`、`count=3`、`installed=[nomic-embed-text:latest, qwen2.5:7b, deepseek-r1:7b]`、`configuredModelExists=true`；`qa.ready=true`、`showOk=true`、`runtimeMatchesConfig=true`；`consistency.consistent=true`、`syncState=SKIPPED`、`consistencyBroken=false`；`checks` 四项全 true |
| 真实 `GET /api/index/status` | 只读 | `ready=true`、`status=READY`（应用就绪与 Ollama 无关，再次验证） |
| 用**真实响应**驱动前端展示映射 | Node 里 `describeOllamaSnapshot(realStatus)` | `kind=READY`、`tone=success`、`qaLabel=Q&A 就绪`、`connectionLabel=已连接 · v0.40.21`、`configuredModelLabel=已安装`、`modelsLabel=3 个已安装模型`、checks 四项 true |
| 收尾 | 关闭两个测试进程 | 8081/8002 已释放、无残留 java 进程；Ollama 仍为 2 进程 / 0.40.21 / 3 个模型（**未受影响**） |

**意义**：① 证明 6-D-2 的后端聚合与真实 Ollama 0.40.21 的契约一致；② 证明本阶段前端字段映射能正确消费**真实**响应
（不是只有桩数据能跑）；③ 全过程只发 `GET`，**没有**执行 `PUT /api/ollama/model`（不擅自改用户模型）、
没有调用任何生成接口、没有启停 Ollama。

未做：真实**模型切换**（`PUT`）与切换后页面刷新 —— 因为那会改变用户正在使用的 Ollama 模型，授权明确禁止擅自修改。

---

## 5. 失败与修正记录

| # | 现象 | 定位 | 处理 |
| --- | --- | --- | --- |
| F-1 | `node tests/run-all.mjs` **超时未退出** | ① 两个用例断言错（首次刷新把 `start()` 后的再次 `refresh` 算成第 2 次请求；销毁后 `status` 应为"保持原值"而非 `idle`）；② 一个用例直接 `createOllamaStatusController()` 未注入假调度器 → 建了**真实 30 秒定时器**，进程无法退出 | 改测试：断言改为等待首次请求落地、销毁后断言"状态未被改写"；该用例补传假调度器并 `dispose()`。修后 51→52 项全过且进程正常退出 |
| F-2 | `ERR_MODULE_NOT_FOUND: .../src/api/http` | 新文件用 `from './http'`（无扩展名），Vite 能解析但 **Node ESM 不能** | 改为 `from './http.js'`（Vite 与 Node 都接受）；既有文件未改 |
| F-3 | 第一次浏览器加载后页面停在 `当前状态： idle`、无状态数据（但桩日志显示 `GET /api/ollama/status` 已到达） | 两手原因：① **响应式接线错误**——控制器持普通对象、composable 用 `reactive()` 包装，写入不经代理 → Vue 收不到通知（确定的 Vue 语义问题）；② 浏览器**缓存了旧 `index.html`**（同 URL 命中缓存，资产文件名已变） | ① 改为"先建 `reactive({...INITIAL})` 再交给控制器写入"（`deps.state`），并加单测锁定该约定；② 冒烟改用带 cache-buster 的 URL 复验 → 页面正常。**注**：实测不刷新的直接原因是缓存，接线问题属按语义修正的正确性加固 |
| F-4 | 切到 unreachable 场景后页面显示 `连接状态 未连接（UNKNOWN）`、字段全为空 | 场景 JSON 用 PowerShell `Set-Content -Encoding UTF8` 写出带 **BOM**，桩服务器 `JSON.parse` 失败 → 返回 `{error:...}` → 前端拿到缺字段对象 | 三个场景文件改为**无 BOM** 写入并校验解析；**同时在前端补防御**：`looksLikeOllamaSnapshot` + `UNRECOGNIZED` 分组，结构无法识别时显示"状态响应结构无法识别"（原因 A 时会误报"预检查未通过"） |

**F-3/F-4 的价值**：前者暴露了"响应式必须写代理"的接线约束（已用单测锁定），后者把"外来畸形响应"从"误报为预检查失败"改成了明确提示。

---

## 6. 未测试项目（如实声明）

| # | 项 | 原因 | 归属 |
| --- | --- | --- | --- |
| N-1 | ~~真实 Java 后端联调~~ | **已补做只读部分**（见 §4.3）：真实 `GET /api/ollama/status` + `/api/index/status` + 真实响应驱动映射均通过；**未做** `PUT /api/ollama/model`（见 N-3） | 6-D-4 验收时若允许可补 |
| N-2 | 浏览器中的 30 秒周期与 `visibilitychange` 前后台切换 | 无头浏览器切后台不稳定；已由控制器单测（假调度器/假可见性源）覆盖 | 记录 |
| N-3 | 真实模型切换（会改动用户 Ollama 模型） | 授权禁止"擅自修改用户正在使用的 Ollama 模型"；因此真实链路只做只读 | 由用户决定是否在验收时手工切换一次 |
| N-4 | 组件级渲染测试（挂载 SFC、断言 DOM 动作） | 未引入 vitest/jsdom（避免新增依赖）；由构建 + 浏览器冒烟替代 | 6-D-4 若引入测试框架可补 |
| N-5 | 文档管理页 / 问答页的真实交互回归 | 两页代码未改（按修改时间与文件清单确认）；只做了构建级与路由级验证 | 环境可用后手工回归 |
| N-6 | 便携包（内含新版前端的 jar）行为 | jar 与 `frontend\dist` 均未重新打包 | 6-D-4 / 6-E |

---

## 7. 复现方式

```powershell
cd D:\GraduationProject\LocalRAG\frontend

# 1) 自动化测试（52 项，无需新依赖）
npm test

# 2) 构建到临时目录（不覆盖 frontend\dist）
node node_modules/vite/bin/vite.js build --outDir ..\.tmp\phase-6-d-3\dist --emptyOutDir

# 3) 浏览器冒烟（桩服务器 + 场景文件）
node ..\.tmp\phase-6-d-3\stub-server.mjs ..\.tmp\phase-6-d-3\dist ..\.tmp\phase-6-d-3\scenario.json 8899
# 然后访问 http://127.0.0.1:8899/index.html?cb=1#/settings
# 换场景：Copy-Item scenario-<x>.json scenario.json 后点击「重新检测」
```
