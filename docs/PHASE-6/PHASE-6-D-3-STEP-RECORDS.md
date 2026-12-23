# PHASE 6-D-3 实施步骤记录

> 阶段：PHASE 6-D-3（正式实施）
> 用途：按**实际执行顺序**记录每一步动作、判定依据与中间结果；包含失败、返工与自我纠错。
> 原则：未真实执行的事项不写入；被推翻的中间结论明确标注。

---

## 0. 总览

| 序号 | 步骤 | 结果 |
| --- | --- | --- |
| S-0 | 只读核查：读 5 篇 6-D 文档 + 前端结构/API/路由 + Java 两个接口的真实字段 | 完成 |
| S-1 | 核查发现登记（契约来自 Java 源码；无前端测试工具；`http` 缺 `put`；无真实联调条件） | 完成 |
| S-2 | 设计：纯逻辑与 Vue 解耦（可 Node 单测）、轮询规则、状态分组 | 完成 |
| S-3 | 新增 `api/ollama.js` + 给 `http.js` 补 `put` | 完成 |
| S-4 | 新增展示映射 `ollamaStatusView.js`（纯函数） | 完成 |
| S-5 | 新增控制器 `ollamaStatusController.js`（纯逻辑，依赖注入） | 完成 |
| S-6 | 新增 Vue 接线 `useOllamaStatus.js` | 完成 |
| S-7 | 新增 `SettingsView.vue` + 两个卡片组件 | 完成 |
| S-8 | 路由 `/settings` + 主导航「系统设置」 | 完成 |
| S-9 | 编写 4 个测试文件 + `run-all.mjs` + `package.json` test 脚本 | 完成 |
| S-10 | 测试第一次运行：`spawn EPERM` → 改同进程入口 → 4 类失败逐一定位修正 | 通过（52 项） |
| S-11 | `vite build` 验证（需一次性放宽权限绕过 esbuild spawn 限制） | 通过 |
| S-12 | 浏览器冒烟（桩服务器）：首次不刷新 → 定位到缓存 + 响应式接线 → 修复后复验 | 通过 |
| S-13 | 场景文件 BOM 问题 → 修正桩 + 前端加"结构无法识别"防御 | 通过 |
| S-14 | 收尾：清理桩与临时文件、确认未改动范围、收集度量 | 完成 |
| S-15 | 撰写 3 篇报告 | 完成 |

---

## S-0 只读核查

### 已读文档

`PHASE-6-D-IMPLEMENTATION-PREPARATION.md`、`PHASE-6-D-1-IMPLEMENTATION-REPORT.md`、
`PHASE-6-D-2-IMPLEMENTATION-REPORT.md`、`PHASE-6-D-2-TEST-REPORT.md`、`PHASE-6-D-2-STEP-RECORDS.md`。

### 已读代码

| 类别 | 文件 |
| --- | --- |
| 前端入口与路由 | `main.js`、`App.vue`、`router/index.js`、`styles/index.css` |
| API 封装 | `api/http.js`、`api/system.js`、`api/chat.js`（错误归一风格） |
| 轮询约定 | `composables/useReadiness.js`（模块级单例、3/5/30 秒策略） |
| 页面与组件 | `views/DocumentsView.vue`、`views/ChatView.vue`、`components/common/StatusBanner.vue` |
| 构建配置 | `vite.config.js`、`package.json` |
| Java 接口（**契约来源**） | `controller/OllamaController.java`、`controller/OllamaExceptionHandler.java`、`service/OllamaStatusSnapshot.java`、`service/OllamaModelSwitchService.java` |

### 核查得到的硬事实

1. `http` 对象只有 `get/post/del`，**没有 `put`** → 需要补；
2. 两个 Ollama 接口字段为 **camelCase**（`/api/index/status` 是 snake_case，两者不同）；
3. 错误体为 `{error, message}`，`CONSISTENCY_BROKEN`/`CONFIG_PERSIST_FAILED` 额外带 `rolledBack`；
4. **前端没有任何测试工具**（无 vitest/jest、无 test 脚本）；
5. `frontend\dist` 是 6-B-3 产物（7 文件）；`target` jar 与便携 jar 也是 6-B-3 产物；
6. Ollama 进程数 0；Java/Python 未运行；8080 被 `steamwebhelper` 占用 → **不具备真实联调条件**。

---

## S-1 核查发现登记（差异与约束）

| # | 发现 | 处理 |
| --- | --- | --- |
| A-1 | 后端 `PUT /api/ollama/model` 只接受 `model`；地址不可改 | 页面不提供地址修改，只展示 `config.baseUrl` |
| A-2 | 接口无 `lifecycle/ownedStatus` 字段（6-D-2 已登记为启动器职责） | 页面不展示进程归属，避免伪造 |
| A-3 | 无前端测试工具 | 采用 **Node 内置 `node:test`**（零新增依赖），把可测逻辑从 Vue 组件中抽离 |
| A-4 | 8 个检查项/字段名可能随后端演进 | 加 `tests\javaContract.test.mjs` 静态交叉校验（读 Java 源码比对） |
| A-5 | 8080 被第三方占用，无法跑 dev-server 代理联调 | 浏览器冒烟改用**自建桩服务器**（静态托管 + /api 桩） |

**没有需要越界修改后端的迹象**，继续实施。

---

## S-2 设计要点

| 决策 | 选择 | 理由 |
| --- | --- | --- |
| 逻辑与 Vue 解耦 | 展示映射、轮询控制器都是**纯模块**（不 import vue、不 import `@/`） | 可直接用 Node 内置测试运行器覆盖，无需引入测试框架 |
| 控制器状态承载 | 由调用方传入 `state`（Vue 场景传 reactive 代理，测试传普通对象） | 保证"写入经过代理"才能触发响应式（见 S-12） |
| 去重与竞态 | 轮询/手动刷新共享在途 Promise；切换后刷新用 `supersede` 越过在途请求 + 单调序号守卫 | 同时满足"不重复并发"与"慢请求不覆盖新结果" |
| 轮询归属 | 只有 `SettingsView` 调 `useOllamaStatus` | 全应用只有一处 30 秒轮询 |
| 不推断就绪 | `qaReady` 只取后端 `qa.ready`；分组仅决定文案与配色 | 满足"后端是最终判断依据" |
| 模型缺失 | 只提示缺失，不自动替换选择框 | 满足"不得擅自替换为其他模型" |
| 超时 | 状态 15 s / 切换 60 s | 切换需覆盖 Python 侧 tags+show |

---

## S-3 ~ S-8 实现

- `api/ollama.js`：`OLLAMA_ENDPOINTS`、`getOllamaStatus`、`putOllamaModel`、`OLLAMA_ERROR_TEXT`、`describeOllamaError`；
  `http.js` 补 `put`。
- `composables/ollamaStatusView.js`：`OLLAMA_VIEW_KIND`（11 种，含 `UNRECOGNIZED`）、`resolveOllamaKind`、
  `describeOllamaSnapshot`、`canSwitchModel`、`looksLikeOllamaSnapshot`。
- `composables/ollamaStatusController.js`：`POLL_INTERVAL_MS=30000`、`REFRESH_REASON`、`INITIAL_OLLAMA_STATE`、
  `createOllamaStatusController({state, fetchStatus, switchModel, describeError, scheduler, visibility, pollIntervalMs})`。
- `composables/useOllamaStatus.js`：建 `reactive({...INITIAL_OLLAMA_STATE})` → 交给控制器 → `onUnmounted` 里
  `dispose()`。
- `views/SettingsView.vue`、`components/settings/OllamaStatusCard.vue`、`OllamaQaReadinessCard.vue`。
- `router/index.js` 加 `/settings`；`App.vue` 的 `navItems` 加「系统设置」。

---

## S-9 测试与入口

新增 4 个测试文件 + `tests/run-all.mjs`，`package.json` 增 `"test": "node tests/run-all.mjs"`。

---

## S-10 第一次运行：`spawn EPERM` 与 4 类失败

| # | 现象 | 定位 | 处理 |
| --- | --- | --- | --- |
| F-1a | `node --test tests/` → `spawn EPERM` | 标准 runner 为每个文件派生进程，沙箱拒绝 | 改同进程入口 `run-all.mjs`（依次 `import`）；`--experimental-test-isolation=none` 亦验证可用但目录即报错，故不采用 |
| F-1b | `run-all.mjs` 超时未退出 | ① 两个断言错（见 F-1c）；② 一个用例未注入假调度器 → 创建了**真实 30 秒定时器** | 该用例补传假调度器 + `dispose()` |
| F-1c | 2 项断言失败 | `start()` 后我又调了一次 `refresh(supersede)` 导致 `fetchCalls=2`（应为 1 等待首次落地）；销毁后 `status` 被断言为 `idle`（实现是"不写入、保持原值"） | 改测试：等待首次请求落地再断言；销毁后断言"未被改写" |
| F-2 | `ERR_MODULE_NOT_FOUND .../src/api/http` | 新文件用 `from './http'`，Node ESM 不解析无扩展名 | 改 `from './http.js'`（Vite/Node 均可用）；既有文件未动 |

修后：**52 项全过**，进程正常退出。

---

## S-11 构建验证

```
node node_modules/vite/bin/vite.js build --outDir ..\.tmp\phase-6-d-3\dist --emptyOutDir
```

- 首次失败：`esbuild ... spawn EPERM`（与 6-B-3 相同）→ **一次性放宽权限**重试成功；
- 输出：1636 模块、`SettingsView-*.js` 20.87 kB / `SettingsView-*.css` 3.65 kB、`built in 5.05s`；
- `frontend\dist` **未被覆盖**（仍是 6-B-3 的 7 个文件）。

---

## S-12 浏览器冒烟：首次不刷新 → 双原因定位

### 现象

打开桩服务器上的 `#/settings`，页面渲染正常但状态区停在 `当前状态： idle`、无快照；
桩日志显示 `GET /api/ollama/status` **已到达**。

### 排查

1. 检查接线：`useOllamaStatus` 原本 `const state = reactive(controller.state)` —— 控制器持有**普通对象**，
   写入不经代理 → Vue 收不到依赖通知。按 Vue 语义这是确定性缺陷 → **修正为"先建 reactive 对象再交给控制器"**，
   并在控制器测试中加断言锁定"控制器写入调用方传入的 state 对象"。
2. 重新构建后仍不刷新 → 怀疑浏览器缓存：改用带 cache-buster 的 URL
   `index.html?cb=20261214a#/settings` → **页面立即正常显示完整就绪状态**。

### 结论（如实记录）

- 直接原因是**浏览器缓存了旧 `index.html`**（同 URL 命中缓存，而资产文件名已变）；
- 响应式接线的改动属于**正确性加固**（旧写法确实会导致"状态变了但页面不刷新"），已由单测固定约定；
- 之后所有冒烟均带 cache-buster。

---

## S-13 场景文件 BOM 问题与前端防御

| # | 现象 | 定位 | 处理 |
| --- | --- | --- | --- |
| F-4 | 切到 unreachable 场景后显示 `未连接（UNKNOWN）`、字段全 `—`、分组显示"模型预检查未通过" | PowerShell `Set-Content -Encoding UTF8` 写出**带 BOM** 的场景 JSON；桩 `JSON.parse` 失败 → 返回 `{error:...}` → 前端拿到缺字段对象，按"全 false"分组误报 | ① 场景文件改为**无 BOM** 写入并 `JSON.parse` 校验；② 前端加 `looksLikeOllamaSnapshot` + `UNRECOGNIZED` 分组：结构无法识别时显示"状态响应结构无法识别"，不再误报 |

修正后重新构建并复验：unreachable / model-missing / broken 三个场景与两种切换路径均符合预期。

---

## S-14 收尾

- 关闭桩服务器（`job_kill`，确认 8899 已释放）；
- 关闭浏览器；清理临时输出文件（保留 `.tmp\phase-6-d-3` 下的 dist、场景 JSON、桩脚本、截图作为证据）；
- 核对未改动：`pom.xml` `12AF32ED…`、`backend\internal_api\service.py` `D40556BF…`、
  `java-backend\...\OllamaStatusService.java` `9CF49F73…`、启动器 `D87AEFBE…`、`start.bat`/`stop.bat`、
  `data\localrag.db` `5F68915E…`；`frontend\dist` 7 个文件大小与 6-B-3 一致；
- 用修改时间筛查确认本轮只动了 `frontend\src`、`frontend\tests`、`frontend\package.json`。

---

## S-15 交付度量

见《PHASE-6-D-3-IMPLEMENTATION-REPORT.md》§3（新增 12 个、修改 4 个，逐文件字节/行数/SHA-256）。

---

## S-16 真实只读联调（补做）

### 触发

收尾核对现场时发现 **Ollama 又处于运行状态**（`ollama` PID 11388 + `ollama app` PID 6364，11434 监听，
`/api/version` → `0.40.21`，3 个模型）。这是**外部行为**（本阶段命令只有 Node 测试、Vite 构建、桩服务器、
浏览器操作，均不触碰 Ollama）。8080 仍被 `steamwebhelper`（第三方）占用，因此改用空闲端口做验证。

### 做法（全程只读，不打包 jar、不改后端源码）

1. `.venv\Scripts\python.exe -m uvicorn backend.internal_api.app:app --port 8002`
   → `/internal/health`：`status=ok`、`embedding.loaded=true`、`ollama.reachable=true`、`version=0.40.21`；
2. `mvn -o spring-boot:run`（**6-D-2 源码直接跑**，不重新打包）：
   `--server.port=8081`、`--localrag.internal-ai.base-url=http://127.0.0.1:8002`、
   临时 DB/上传/配置目录 `.tmp\phase-6-d-3\javatest\`；`/api/health` → 200；
3. `GET http://127.0.0.1:8081/api/ollama/status` → **HTTP 200 / 1,385 B**（存 `.tmp\phase-6-d-3\real-status.json`）：
   `qa.ready=true`、`showOk=true`、`connection.state=REACHABLE`、`version=0.40.21`、
   `models.count=3`、`configuredModelExists=true`、四项 checks 全 true、`consistency.consistent=true`、`syncState=SKIPPED`；
4. `GET /api/index/status` → `ready=true`（应用就绪与 Ollama 无关的又一次实测）；
5. 把**真实响应**喂给前端 `describeOllamaSnapshot` → `kind=READY`、`Q&A 就绪`、`已连接 · v0.40.21`、
   `3 个已安装模型`、checks 四项 true；
6. 关闭两个测试进程：8081/8002 已释放，无残留 java 进程；Ollama 仍为 2 进程 / 0.40.21 / **3 个模型**（未受影响）。

### 明确未做

- **未**执行 `PUT /api/ollama/model`（会改变用户当前使用的模型 → 授权禁止擅自修改）；
- **未**调用任何生成接口（`/api/chat`、`/api/generate`）；
- **未**启停 Ollama、未下载/删除/拉取模型、**未**重新打包 jar。

### 对报告的影响

测试报告新增 §4.3；实施报告 §2、§9 的 L-1/L-2 已同步更新（原"不具备联调条件/未做"改为"只读已补做，
切换未做"）。

---

## 16. 自我纠错清单

| # | 问题 | 说明 |
| --- | --- | --- |
| 1 | 4 个被修改文件（`package.json`、`App.vue`、`http.js`、`router/index.js`）**改动前 SHA 未记录** | 实施前只记了字节/行数；已在实施报告 §3.2 明确说明，不做事后推算 |
| 2 | 测试初稿 2 处断言写错 + 1 处忘传假调度器 | 由"进程不退出"暴露，均已修正（见 F-1b/F-1c） |
| 3 | 报告初稿一个词出现乱码（`切换结果`） | 已改正 |
| 4 | 浏览器首次"不刷新"的结论一度归因于响应式 | 复核后确认直接原因是缓存；响应式修正仍保留并单测锁定（F-3） |
| 5 | 前端"畸形响应"曾误报为"预检查未通过" | 加 `UNRECOGNIZED` 分组修正（F-4） |

---

## 17. 未执行 / 未验证

| 项 | 说明 |
| --- | --- |
| 未修改 | Python 后端、Java 后端、`pom.xml`、启动器 BAT/PS、SQLite 结构与数据、Ollama 配置、`frontend\dist` |
| 未执行 | 启停 Ollama；下载/删除/拉取模型；调用生成接口；重新打包 jar；进入 6-D-4 |
| 未验证 | 真实**模型切换**（`PUT`，会改用户模型，按授权未执行）；浏览器内 30 秒周期与前后台事件；组件级渲染测试；文档/问答页真实交互回归（真实后端**只读**联调已在 S-16 补做） |
