# PHASE 6-D-3 实施报告（前端 Ollama 设置页面与模型管理）

> 阶段：PHASE 6-D-3（正式实施）
> 结论：**PASS（范围内）**
> 自动化测试：前端 **52 项全部通过**（`npm test`，零新增依赖）
> 构建验证：`vite build` 成功（1636 模块，输出到临时目录，**未覆盖** `frontend\dist`）
> 浏览器冒烟：4 个状态场景 + 切换成功 + 切换失败（CONSISTENCY_BROKEN）全部符合预期
> 编写时间：2026-12-14

---

## 1. 目标与完成范围

| 编号 | 授权要求 | 实现 | 状态 |
| --- | --- | --- | --- |
| D-3-1 | `/settings` 独立设置页 + 主导航入口；展示连接/版本/配置模型/模型列表/模型存在性/Q&A READY/原因/最近刷新/手动刷新；区分 6 类场景 | `views\SettingsView.vue` + 两个卡片组件 + `composables\ollamaStatusView.js` + 路由与导航 | 完成 |
| D-3-2 | 用 `PUT /api/ollama/model` 实现选择→提交→过程→刷新→失败提示；`CONSISTENCY_BROKEN` 显著提示；防重复提交；不自动下载/删除/拉取 | `api\ollama.js` + 控制器 `submitModel` + `OllamaStatusCard.vue` | 完成 |
| D-3-3 | 轮询固定 30 秒；进入立即刷新、后台暂停、回前台立即刷新、切换后立即刷新、手动刷新、离开清理；其他页面不创建 Ollama 轮询 | `composables\ollamaStatusController.js` + `useOllamaStatus.js` | 完成 |
| D-3-4 | 复用既有 API 封装与样式；加载/成功/失败三态；慢请求不覆盖新结果；不堆积请求；卸载后不更新；不自行推断 Q&A READY | 控制器内建去重 + 序号守卫 + dispose 语义；展示映射只搬运后端字段 | 完成 |

**未做**（属后续阶段）：启动器注入环境变量（6-D-4）、重新打包 dist 与便携 jar（6-D-4/6-E）、真实后端联调（见 §9）。

---

## 2. 只读核查结论（实施前）

| 核查点 | 结论 |
| --- | --- |
| 路由与导航 | hash 路由；原有 `/documents`、`/chat` 两条 + 通配重定向；`App.vue` 的 `navItems` 数组是唯一导航来源 |
| 两个接口的真实契约 | 直接读 Java 源码确认（**不是**照抄报告）：`OllamaStatusSnapshot` 的 5 个区块 + `checkedAt`；`ModelSwitchResult` 的 9 个字段；`OllamaExceptionHandler` 的 6 个错误码与状态码 |
| 接口字段风格 | 两个接口都是 **camelCase**（与 `/api/index/status` 的 snake_case 不同）→ 不做归一化转换，直接消费 |
| `http` 封装 | 有 `get/post/del`，**缺 `put`** → 新增 1 行 `put` |
| 错误处理 | `ApiError{kind,status,code,upstreamStatus,data,path}`；`code` 取自响应体 `error`，`message` 取自 `message` → 足以支撑错误码分流 |
| 前端测试工具 | **不存在**（无 vitest/jest、无 test 脚本、`vite.config.js` 无 test 配置） |
| 已存在的设置页 | 无 |
| 便携产物现状 | `frontend\dist` 是 6-B-3 产物（7 个文件）；`java-backend\target\*.jar` 与便携 jar 仍是 6-B-3 产物 —— 本阶段**均未改动** |
| 环境状态 | 实施中途 Ollama 进程数 0（外部停止）、8080 被 `steamwebhelper` 占用；**收尾阶段** Ollama 恢复运行（PID 11388 / 0.40.21 / 3 模型）后补做了只读联调（见测试报告 §4.3） |

**结论**：接口契约与 PHASE 6-D-2 报告一致；**无**需要修改后端的缺陷。按授权范围实施前端。

---

## 3. 文件清单

### 3.1 新增（12 个）

| 路径（相对 `frontend\`） | 字节 | 行数 | SHA-256 |
| --- | --- | --- | --- |
| `src\api\ollama.js` | 6,332 | 194 | `10BEE130832615D816E01AAE1FF5662672C20A55CDF1C4320C908C4C87AE64EC` |
| `src\composables\ollamaStatusView.js` | 10,692 | 258 | `2C11C26AECD570F7669E8A1CB9CA80463BE9F85FCF33D18397E680BFF571C7A9` |
| `src\composables\ollamaStatusController.js` | 10,247 | 294 | `A15F88C8A61934D1EE8FFEBCAA2230A5CE14AA766CDB5EB1DE1C0C1F5E8DD557` |
| `src\composables\useOllamaStatus.js` | 2,899 | 79 | `2A358E1AF0B1005CF41252C9A4723F53E7B8621D1CB407ECEFFADD98975FEAA1` |
| `src\views\SettingsView.vue` | 3,953 | 132 | `A82A8FB85D2F27A2B11C9A394162C536103C8FC52FFBE8ABB3151AF86085592E` |
| `src\components\settings\OllamaStatusCard.vue` | 9,736 | 319 | `A6F9AF8CF8B0EF033785BCFB4C8385D7A17DA04906ED5E893B3EDB38A72A02B3` |
| `src\components\settings\OllamaQaReadinessCard.vue` | 7,491 | 268 | `EFB8CE367F7CA754B38E4FD53A7E1C331F3458B5BAA9D0D0066410675F7C3E7E` |
| `tests\run-all.mjs` | 949 | 27 | `FE325645D4985E8C5F4AA44A511E3A73833A5004743F82091DE016D8FF050B14` |
| `tests\ollamaStatusView.test.mjs` | 14,483 | 417 | `DC7DD55932E653D39C7A027A809494CE60BBE8DF1630E3F2612FDC6194A797DE` |
| `tests\ollamaStatusController.test.mjs` | 15,810 | 416 | `7900C4B488678BD35795A6BB27D9B4399C7A7C0920DE2B60233648D7EBC2B2C4` |
| `tests\ollamaApi.test.mjs` | 8,602 | 264 | `678A35BF60DC45214532C1364445E04277262238CAF51D968C9BFFDA71997F8A` |
| `tests\javaContract.test.mjs` | 7,904 | 218 | `AB05F45D9C40B623DC3632D331344CC095472A28D7B3E7AB1EC99103919C438D` |

### 3.2 修改（4 个）

| 路径 | 改动前 | 改动后 | 变化 |
| --- | --- | --- | --- |
| `package.json` | 463 B / 21 行（改动前 SHA **未记录**） | 501 B / 22 行<br>`1307EDDB65476DCB6D18C69BECE269319C73B1981402B457329E6FF6F776D35D` | +1 行 `"test": "node tests/run-all.mjs"` |
| `src\App.vue` | 5,598 B / 273 行（SHA **未记录**） | 5,697 B / 275 行<br>`1C00272098F141ACB5AAD3BB69E48705D8AB7959A8BC59AA61C4FEE2423AA746` | +2 行：`navItems` 增 `{ path:'/settings', label:'系统设置' }` |
| `src\api\http.js` | 7,747 B / 245 行（SHA **未记录**） | 7,824 B / 246 行<br>`E8CD4CFB7CB05BA0DB8461FA1033BA903A815A41FEC257A843E3E392F3FEE0B4` | +1 行：`http.put` |
| `src\router\index.js` | 1,213 B / 40 行（SHA **未记录**） | 1,463 B / 47 行<br>`97C4B5AB87B3FD85A36BD25FEECE74485A5D54BA31ADC9CE4E989D48A452981E` | +7 行：`/settings` 路由 |

> **如实说明**：这 4 个文件的"改动前 SHA-256"在动手前**没有记录**（只记录了字节数与行数），
> 故此处留空说明，不做事后推算。改动内容极小且完全可审计（表内已列出）。
> 后续阶段会在动手前统一记录完整 SHA。

---

## 4. 页面结构、路由与导航

### 4.1 路由

`src\router\index.js` 新增：

```js
{
  path: '/settings',
  name: 'settings',
  component: () => import('@/views/SettingsView.vue'),
  meta: { title: '系统设置' }
}
```

- 仍为 **hash 模式**（`createWebHashHistory`），因此刷新 `/settings#/...` 不需要服务器 history 回退；
- `router.afterEach` 沿用既有逻辑，页面标题自动变为「系统设置 - 本地知识库智能问答系统」；
- 通配路由仍重定向到 `/documents`，不影响原有两条路由。

### 4.2 导航

`src\App.vue` 的 `navItems` 增加第三项（文档管理 / 智能问答 / **系统设置**），
复用既有 `.app-nav__link` 样式与 `active-class`。

### 4.3 页面组成

```
SettingsView.vue（页面壳：标题、Q&A 徽章、轮询提示；唯一持有轮询）
├─ OllamaStatusCard.vue     连接状态 / 版本 / 服务地址 / 代理策略 / 当前配置模型(+存在性)
│                            已安装模型数量 / 模型下拉 / 切换按钮 / 切换结果与失败提示
└─ OllamaQaReadinessCard.vue Q&A READY 徽章 / 阻断原因 / 四项预检查明细 / 一致性区块 / 采集时间
```

子组件**只接收 props 并抛出 `refresh` / `submit` 事件**，不各自发请求、不各自建立轮询；
样式沿用既有 `.page-card`/卡片风格与 Element Plus 组件（`el-alert/el-descriptions/el-tag/el-select/el-button/el-empty`），
**未引入任何新的 UI 框架或依赖**。

---

## 5. 两个后端接口的实际消费方式

### 5.1 `GET /api/ollama/status`（`api/ollama.js::getOllamaStatus`）

- 超时 15 s；恒 200，因此"能否拿到数据"与"Ollama 是否可用"是两件事：网络/超时/解析失败走 `ApiError`，
  Python 或 Ollama 不可用则体现在响应字段里。
- 字段使用（全部来自 Java `OllamaStatusSnapshot`，已由 `tests\javaContract.test.mjs` 静态校验存在性）：

| 页面位置 | 消费字段 |
| --- | --- |
| 连接状态/版本 | `connection.reachable / state / version / pythonAvailable / reason / errorKind` |
| 当前配置模型 + 存在性 | `config.model`、`models.configuredModelExists`、`config.modelLabel`（本地由前者映射） |
| 已安装模型 | `models.listAvailable / count / installed` |
| 代理策略 | `config.proxyMode / proxySource`；服务地址 `config.baseUrl` |
| Q&A READY + 原因 | `qa.ready`（**唯一判断依据**）、`qa.reason`、`qa.showOk / showSupported / note` |
| 预检查明细 | `qa.checks[].{name, ok, detail}` |
| 一致性 | `consistency.configuredModel / runtimeModel / consistent / syncState / syncError / consistencyBroken / consistencyError / switchPending` |
| 采集时间 | `checkedAt` |

### 5.2 `PUT /api/ollama/model`（`api/ollama.js::putOllamaModel`）

- 请求体 `{"model": "<已安装模型名>"}`；超时 **60 s**（需要覆盖 Python 侧 `/api/tags` + `/api/show` 校验耗时，
  与 Java 侧读超时一致；状态查询仍为 15 s）。
- 成功响应直接展示 `model / previousModel / runtimeModel / runtimeObservedBy / persistedModel / persisted / verified` 作为一致性证据。
- 失败按 `error` 码分流（`OLLAMA_ERROR_TEXT` 表）：

| 后端 | 页面表现 | severe |
| --- | --- | --- |
| 400 `VALIDATION_ERROR` | 警告条：模型名不合法 | 否 |
| 409 `SWITCH_BUSY` | 警告条：已有切换进行中 | 否 |
| 422 `MODEL_NOT_INSTALLED` | 警告条：模型未安装（不会自动下载） | 否 |
| 503 `OLLAMA_UNAVAILABLE` | 警告条：Ollama 不可用，运行时未改动 | 否 |
| 500 `CONFIG_PERSIST_FAILED`（`rolledBack=true`） | 警告条：持久化失败**已回滚** | 否 |
| 500 `CONSISTENCY_BROKEN`（`rolledBack=false`） | **错误级**告警 + "该状态已阻止问答可用判定"提示 + `ElMessage.error` | **是** |
| 网络/超时/解析 | 分别给出"无法连接后端/请求超时/响应格式异常" | 否 |

- **不提供**下载/删除/拉取入口；下拉只列 `models.installed`；提交后无论成败都触发一次刷新，以**后端状态为准**。

---

## 6. 轮询与生命周期（`ollamaStatusController.js`）

| 规则 | 实现 |
| --- | --- |
| 固定 30 秒 | `POLL_INTERVAL_MS = 30000`，不可配置、不自适应 |
| 首次进入立即刷新 | `SettingsView` 的 `onMounted` → `start()` → 立刻 `refresh({reason:'initial'})` |
| 周期刷新 | `scheduler.setInterval(..., 30000)` → `refresh({reason:'poll'})` |
| 后台暂停 | 订阅 `visibilitychange`；`hidden` 时 `clearInterval`，定时器数归零 |
| 前台恢复 | 立即 `refresh({reason:'visible'})` 并重新 `setInterval` |
| 切换成功/失败后刷新 | `submitModel` 结束后 `refresh({reason:'after-switch', supersede:true})` |
| 手动刷新 | 按钮 → `refresh({reason:'manual'})`；刷新中按钮 loading 且不重复触发 |
| 离开页面清理 | `onUnmounted` → `dispose()`：清定时器 + 取消可见性订阅 + 拒收在途结果 |
| 不重复并发 | 轮询与手动刷新**共用同一个在途 Promise**（`if (inflight && !supersede) return inflight`） |
| 慢请求不覆盖新结果 | 单调序号 `seq` + `appliedSeq`：仅当 `mySeq >= appliedSeq` 才写入状态；切换后的 `supersede` 刷新可越过在途请求，旧结果更晚返回时被丢弃 |
| 销毁后不更新 | `dispose()` 后所有写入路径前置 `state.disposed` 检查 |
| 只有一处轮询 | 仅 `SettingsView` 调用 `useOllamaStatus()`；子组件不调用；其他页面不引入任何 Ollama 轮询 |

**状态承载**：`useOllamaStatus` 先建 `reactive({...INITIAL_OLLAMA_STATE})`，再把该对象交给控制器写入
（`deps.state`）。若反过来（控制器持普通对象、外部 `reactive()` 包装），写入不经代理 → Vue 收不到通知 →
页面不刷新。该约定由单测 `控制器写入调用方传入的 state 对象` 锁定。

---

## 7. "不自行推断 Q&A READY" 的证据

| 措施 | 证据 |
| --- | --- |
| `qaReady` 只取后端 `qa.ready` | `ollamaStatusView.js::describeOllamaSnapshot` 中 `qaReady: qa.ready === true`，无任何其他条件参与 |
| 展示分组只用于文案/配色 | `resolveOllamaKind` 仅在选择标题与配色；当 `qa.ready===true` 时直接归为 READY，不为 READY 时**不**把任何组合改写成 READY |
| 单测固定两条反向用例 | ①"所有字段都看起来正常但 `qa.ready=false`" → 仍未就绪；②"`qa.ready=true`" → 直接采用（不叠加前端条件） |
| 页面文案声明 | 卡片副标题写明"Q&A READY 只由后端判定…本页不做任何自行推断" |

---

## 8. 对既有功能的影响与回归

| 既有能力 | 影响 | 证据 |
| --- | --- | --- |
| 文档管理页 | 代码未改 | 仅构建验证 + 未改文件按 SHA 对比（`DocumentsView.vue` 未在本轮改动列表内） |
| 智能问答页 | 代码未改 | 同上（`ChatView.vue` 未改动） |
| 就绪横幅 `StatusBanner` / `useReadiness` | 未改 | 仍按原 3/5/30 秒策略轮询 `/api/index/status` 与 `/api/internal/health` |
| 全局 `api/http.js` | 仅新增 `put` 方法 | 既有 `get/post/del/request` 未改；`tests\ollamaApi.test.mjs` 覆盖错误归一与既有行为 |
| 路由表 | 新增一条 + 保留原两条与通配重定向 | `tests\javaContract.test.mjs` 断言 `/documents`、`/chat` 仍在 |
| 构建体积 | 新增 `SettingsView` 独立 chunk（20.87 kB / gzip 8.67 kB） | `vite build` 输出 |

---

## 9. 未测试项目、已知限制与后续依赖

| # | 项 | 说明 | 归属 |
| --- | --- | --- | --- |
| L-1 | **真实后端联调：只读部分已补做** | 收尾阶段 Ollama 恢复后，用 `mvn spring-boot:run`（6-D-2 源码，未打包）在 8081 + Python 8002 上做了真实 `GET /api/ollama/status`：HTTP 200、`qa.ready=true`、3 个模型、四项检查全 true；并用**真实响应**驱动前端展示映射 → `kind=READY`。**未做** `PUT /api/ollama/model`（不擅自改用户模型，见 L-2） | 6-D-4 验收如需可补切换 |
| L-2 | **便携 jar 未重新打包 / 真实模型切换未执行** | `java-backend\target\localrag-backend-0.1.0.jar` 与 `LocalRAG-Portable\app\java\*.jar` 仍是 6-B-3 产物 `C18CDC69…`（不含 6-D-2 后端接口）；真实 `PUT /api/ollama/model` 会改变用户当前模型，按授权未执行 | 6-D-4 / 6-E |
| L-3 | **`frontend\dist` 未更新** | 6-B-3 产物保持原样（7 个文件，SHA 未变）；本阶段构建输出到 `.tmp\phase-6-d-3\dist` | 6-D-4 / 6-E（与 jar 一起打包） |
| L-4 | 浏览器中未实测 30 秒周期与 `visibilitychange` | 自动化测试用假调度器/假可见性源覆盖；浏览器冒烟只验证立即刷新、手动刷新、切换后刷新 | 可接受（逻辑已单测） |
| L-5 | 前端测试不渲染 Vue 组件（无 DOM 环境） | 未引入 vitest/jsdom（避免新增依赖）；组件层由"构建通过 + 浏览器冒烟"覆盖 | 记录 |
| L-6 | 状态接口无缓存 | 每次刷新打 2 次 Java→Python、最多 5 次 Ollama 只读请求；本页轮询 30 秒 | 6-D-4 可评估缓存 |
| L-7 | 首次渲染前的一瞬显示"未就绪/尚未获取" | 属正常加载态；`status` 字段区分 idle/loading/success/error | 记录 |
| L-8 | 未实现"地址（base-url）修改" | 后端 `PUT /api/ollama/model` 只接受模型；地址变更需重启 | 后续如需要 |

---

## 10. 范围确认（明确未做）

未修改：Python 后端（`backend\**`，SHA `D40556BF…` 等未变）、Java 后端（`OllamaStatusService.java` `9CF49F73…` 未变）、
`java-backend\pom.xml`（`12AF32ED…`）、启动器 `localrag.ps1`（`D87AEFBE…`）/`start.bat`/`stop.bat`、
SQLite 结构与数据（`data\localrag.db` `5F68915E…` 未变）、Ollama 配置、未启停 Ollama、未下载/删除/拉取模型、
未调用生成接口、未重新打包 jar、未修改 `frontend\dist`、未引入新依赖、未进入 6-D-4。
