# LocalRAG Ollama 配置说明

> 状态：初稿（PHASE 6-E-5 准备阶段），尚未经 PHASE 6-E 最终验收。凡标「待验收」的条目，须待 E-4 干净 Windows 验收通过后方可宣称可用。

- 适用对象：需要改 Ollama 地址 / 模型 / 代理策略的最终用户（非开发者）
- 编写阶段：PHASE 6-E-5（只写文档；**本轮未启动/停止 Ollama、未改任何配置、未下载或删除模型、未改系统代理**）
- 事实来源（只读核对）：`LocalRAG-Portable\app\launcher\ollama-lifecycle.ps1`（常量段与 `Read-LauncherConfigFile` / `Get-OllamaSettingsFromConfig`）、`LocalRAG-Portable\app\launcher\localrag.ps1`（`Start-PythonService` 注入段、`Invoke-OllamaStartup`）、`java-backend\src\main\java\com\localrag\service\OllamaConfigStore.java`（键名与默认值）、`backend\ollama_config.py`（默认值与环境变量名）、`docs\PHASE-6\PHASE-6-D-1…6-D-4`、`PHASE-6-E-0-*`

**标注口径**：`已实测（开发机隔离环境）` = 开发机上用隔离目录跑过，**不是**干净 Windows 验收；`待验收` = 尚未在干净 Windows 验证；`未验证` = 未跑过。

---

## 一、Ollama 是"可选依赖"

| 情况 | 应用能不能启动 | 文档管理（上传/列表/删除） | 智能问答 |
| --- | --- | --- | --- |
| Ollama 未安装 | **能**（照常 READY） | 正常 | 不可用，页面明确提示原因 |
| Ollama 已安装但没运行，且你选了「不启动」 | **能**（照常 READY） | 正常 | 不可用，页面明确提示原因 |
| Ollama 在运行但配置的模型没装 | **能**（照常 READY） | 正常 | 不可用，提示"已连接，但配置的模型 X 不在已安装列表中（本应用不会自动下载模型）" |
| Ollama 正常运行且模型已装 | **能** | 正常 | 正常 |

**为什么可以这样**：启动器的就绪判定**只看**两件事——Python 的 `/internal/health` 里 `embedding.loaded=true`、Java 的 `/api/health` 200 且 `/api/index/status` 的 `ready=true`。Ollama 的可用性**完全不参与**启动成败判定（这就是"应用就绪 Application READY"与"问答就绪 Q&A READY"两个状态分开的原因）。

> 这条在开发机隔离环境实测过：6-D-4 场景二把 Ollama 地址指到不可达端口 `http://127.0.0.1:1` 并选择「不启动」，应用仍 `READY`，文档上传 / 列表 / 删除全部成功（`已实测（开发机隔离环境）`）；干净 Windows 上仍为 `待验收`。

---

## 二、默认值（三处实现完全一致）

| 项 | 默认值 | 启动器（`ollama-lifecycle.ps1`） | Java（`OllamaConfigStore`） | Python（`ollama_config.py`） |
| --- | --- | --- | --- | --- |
| 服务地址 | **`http://127.0.0.1:11434`** | `$script:OllamaDefaultBaseUrl` | `DEFAULT_BASE_URL` | `DEFAULT_OLLAMA_BASE_URL` |
| 模型 | **`qwen2.5:7b`** | `$script:OllamaDefaultModel` | `DEFAULT_MODEL` | `DEFAULT_OLLAMA_MODEL` |
| 代理模式 | **`system`**（沿用系统代理） | `$script:OllamaDefaultProxyMode` | 默认 `system` | `DEFAULT_OLLAMA_USE_PROXY = True`（等价 `system`） |

三处默认值经代码核对完全一致（6-E-0 §3 静态核对）。**所以你不创建任何配置文件，系统也能正常跑** —— 这就是"出厂无 `config\` 目录"的原因。

---

## 三、配置文件在哪、怎么写

### 3.1 位置

```
<便携根>\config\localrag.properties
```

例如 `<EXAMPLE_ROOT>\LocalRAG-Portable\config\localrag.properties`。

- **出厂时这个文件（和 `config\` 目录）都不存在**；
- 第一次出现有两种情况：① 你在 `/settings` 页面**改了一次模型**（Java 会自动创建目录和文件）；② 你自己手工创建（见下文模板）；
- 启动器通过 `--localrag.config.path=<该文件绝对路径>` 让 Java 与它读同一份配置。

### 3.2 格式

扁平 `key=value`，一行一项；`#` 或 `!` 开头的行与空行会被忽略；**只按第一个 `=` 分割**（值里可以含 `=`、`:`、`/`，所以 `http://127.0.0.1:11434` 不会被拆错）。键名大小写不敏感。

可用的三个键（键名以 Java `OllamaConfigStore` 为准）：

| 键 | 取值 | 默认 |
| --- | --- | --- |
| `localrag.ollama.base-url` | `http(s)://主机[:端口][/路径]` | `http://127.0.0.1:11434` |
| `localrag.ollama.model` | 非空、不含空白的模型名（长度上限 200） | `qwen2.5:7b` |
| `localrag.ollama.proxy-mode` | `system` 或 `direct` | `system` |

另有一个等价别名键 `localrag.ollama.proxy-enabled`（`true` / `false`）。**同一来源里同时写 `proxy-mode` 与 `proxy-enabled` 且互相矛盾时会报错并回退默认 `system`**，不会静默选择其中一个。

一个可直接照抄的最小示例（把地址或模型改成你要的即可）：

```properties
# LocalRAG 配置（手工创建的示例）
localrag.ollama.base-url=http://127.0.0.1:11434
localrag.ollama.model=qwen2.5:7b
localrag.ollama.proxy-mode=system
```

### 3.3 ⚠ 必须存成 **UTF-8 无 BOM**

**这是当前的一个已知问题（6-E-0 R-6，严重程度 中，证据类型 = 静态）：**

- Java 侧用 `Files.newBufferedReader(path, UTF_8)` + `Properties.load(Reader)` 读配置，而 `Properties.load` **不会剥掉 BOM**（U+FEFF 不属于 Java 的空白字符），于是**文件里的第一个键名会变成 `\ufefflocalrag.ollama.base-url`，这个键被忽略**。
- 启动器侧（PowerShell）会**主动剥 BOM**，所以会出现"启动器读到了、Java 没读到"的口径分叉。
- **典型触发方式**：用 PowerShell 5.1 的 `Set-Content -Encoding UTF8`（会带 BOM）或某些编辑器的"UTF-8 with BOM"选项保存。
- **规避办法**：用记事本"另存为"时选 **UTF-8**（不是"带 BOM 的 UTF-8"）；或用 VS Code 右下角把编码切成 **UTF-8**（不带 BOM）后再保存；用 `/settings` 页面改模型生成的文件由 Java 写出，天然是 UTF-8 无 BOM。
- **修复状态**：**E-1 正在修复，`待验收`——以修复结果为准**。修复之前请严格按上面规避。

---

## 四、三个来源的优先级

**逐字段独立判定**，优先级从高到低：

```
命令行 / Spring 属性（localrag.ollama.*）  >  环境变量（LOCALRAG_OLLAMA_*）  >  配置文件  >  内置默认值
```

- 例如你在启动命令里加 `--localrag.ollama.model=deepseek-r1:7b`，它会压过配置文件里的值。
- `application.properties` 里**故意没有**给 `localrag.ollama.*` 设默认值，否则 Spring 属性层永远有值，会把你配置文件里的选择永久压住。

### 4.1 环境变量名

| 环境变量 | 取值 | 默认 |
| --- | --- | --- |
| `LOCALRAG_OLLAMA_BASE_URL` | `http(s)://host[:port][/path]` | `http://127.0.0.1:11434` |
| `LOCALRAG_OLLAMA_MODEL` | 模型名 | `qwen2.5:7b` |
| `LOCALRAG_OLLAMA_PROXY_MODE` | `system` / `direct`（**推荐**） | `system` |
| `LOCALRAG_OLLAMA_PROXY_ENABLED` | `true` / `false`（等价别名） | `true` |

**正常使用不需要手工设这些变量**：启动器会读配置文件、再把这 4 个变量注入到 Python 子进程里（并且**只在子进程生效**，不会污染你的系统环境变量）。

### 4.2 ❌ 不要设置 `LOCALRAG_OLLAMA_USE_PROXY`

这是**已废弃的旧名**（6-E-0 R-5，严重程度 低-中）：

- 它以 `_proxy` 结尾，CPython 的 `urllib.request.getproxies()` 会把**任何**以小写 `_proxy` 结尾的环境变量当成代理配置项，导致**系统代理探测在进程内被静默屏蔽**（6-D-1 实测：设置 `LOCALRAG_OLLAMA_USE_PROXY=false` 之后 `getproxies()` 只剩 `{'localrag_ollama_use': 'false'}`）。
- Python 仍会读它（兼容旧值）并给出 1 条告警；**Java 不读这个名字** —— 于是你手工在系统环境变量里设了它，就会出现"Python 按它走、Java 报告 system"的口径分叉。
- 启动器在派生 Python 子进程**之前**会主动把它清空（派生后恢复原值），所以经 `start.bat` 启动时这个危险名不会传给 Python。
- **请改用** `LOCALRAG_OLLAMA_PROXY_MODE=system|direct` 或 `LOCALRAG_OLLAMA_PROXY_ENABLED=true|false`。

---

## 五、代理模式是什么

| 值 | 含义 | 行为 |
| --- | --- | --- |
| `system`（默认） | **沿用系统代理** | 走 urllib 的系统代理解析；如果系统里配了代理（例如本机 `127.0.0.1:7897`），访问远程 Ollama 地址时会走它 |
| `direct` | **直连** | 显式清空代理表，不走任何代理 |

补充规则：

- **同一层**同时给出 `MODE` 与 `ENABLED` 且互相矛盾（例如 `proxy-mode=direct` 与 `proxy-enabled=true`）→ 记为错误、**回退默认 `system`**，并在状态接口的 `config.errors` 与 `config.valid=false` 里明文说明，不会静默选一个。
- 非法取值（例如 `proxy-mode=maybe`）→ 同样记错误并回退默认。
- 本应用**不修改系统代理**，也不改 Ollama 自身的配置。
- 连本机 `127.0.0.1:11434` 通常命中代理的 bypass 规则；若你发现"本机 Ollama 连不上但 Ollama 明明在跑"，可以先试 `direct`。
- 如果系统代理模式且该主机命中代理时连接失败，Python 会返回一个可区分的错误类别（`proxy_unreachable`），状态里 `connection.errorKind` 会体现。

---

## 六、怎么在页面里切换模型

1. 打开 `/settings`（顶部导航「系统设置」）。
2. 在「Ollama 服务与模型」卡片里看「已安装模型」列表——**下拉框里的选项就是本机已装的模型**（来自 Ollama 的 `/api/tags`），**不能手输不存在的模型名**。
3. 在「选择已安装模型」下拉里选一个模型，点切换按钮。
4. 系统会做这些事：校验模型名 → 调 Python 让运行时切到新模型（Python 会再确认该模型确实在已安装列表里、且模型信息可读）→ 原子写入配置文件（只改 `localrag.ollama.model` 这一个键，**保留你手工加的其他键**）→ 双重复核（回读磁盘 + 独立查运行时）。
5. 成功后页面给出「已切换到模型 X」；失败按错误码分类提示：

| 提示 | 含义 |
| --- | --- |
| 模型名不合法（400 `VALIDATION_ERROR`） | 请求本身不合法 |
| 已有切换进行中（409 `SWITCH_BUSY`） | 上一个切换没结束，稍等再试 |
| 模型未安装（422 `MODEL_NOT_INSTALLED`） | 本应用**不会**自动下载模型 |
| Ollama 不可用（503 `OLLAMA_UNAVAILABLE`） | 运行时模型保持旧值，配置没改 |
| 持久化失败**已回滚**（500 `CONFIG_PERSIST_FAILED`） | 运行时与配置文件都已回到旧模型 |
| **一致性异常**（500 `CONSISTENCY_BROKEN`） | 严重错误，页面用红色告警；该状态会**阻止问答就绪判定**，需要人工处理（见下） |

6. 切换后重启应用，模型选择**会保持**（启动时 Java 会把运行时模型对齐到配置文件里的模型，见 `OllamaModelSyncService`）。

> ⚠ **这条端到端链路从未在真实便携包上验证：模型切换与持久化标注 `待验收`，需要单独授权**（因为在你的机器上真实切换会改你的配置、触发一次模型加载）。开发机上验证过的是：Java 352 项、Python 517 项单测、前端 52 项，以及 6-D-4 里便携服务上 `PUT /api/ollama/model` 空请求体返回 400（**没有**真正切换）。
>
> 若出现 `CONSISTENCY_BROKEN`：不要继续切换，先在 `/settings` 的「智能问答就绪状态」卡片看「一致性异常」的说明；最简单的处理是双击 `stop.bat` 再 `start.bat`，让启动时的对齐逻辑重新拉平（**当前该恢复路径未实测，同样 `待验收`**）。

---

## 七、怎么确认当前生效值

### 7.1 在页面上看

打开 `/settings`，卡片里直接显示：连接状态、Ollama 版本、**服务地址**、**代理策略**、**当前配置模型**（以及该模型是否已安装）、已安装模型列表、问答就绪与否及原因。页面无法显示"值来自哪里"（来源），要看来源信息请用下面的接口。

### 7.2 用接口看（推荐，能看出"来源"）

浏览器直接打开（把端口换成你的实际端口）：

```
http://127.0.0.1:<Java端口>/api/ollama/status
```

返回里 **`config`** 段就是当前生效的配置与来源：

```json
{
  "config": {
    "baseUrl": "http://127.0.0.1:11434",
    "model": "qwen2.5:7b",
    "proxyMode": "system",
    "baseUrlSource": "default",      // file / env / default
    "modelSource": "default",        // file / env / default
    "proxySource": "default",        // file / env / default
    "configPath": "…\\config\\localrag.properties",
    "fileExists": false,
    "valid": true,
    "errors": [],
    "warnings": []
  },
  "connection": { "reachable": false, "state": "UNREACHABLE", "version": null, "reason": "…", … },
  "models": { "listAvailable": false, "count": 0, "installed": [], "configuredModelExists": false },
  "qa": { "ready": false, "reason": "…", "checks": [ … ], … },
  "consistency": { "configuredModel": "qwen2.5:7b", "runtimeModel": null, "consistent": false, … },
  "checkedAt": "2026-12-14T05:22:23Z"
}
```

- 三个 `*Source` 字段就是"这个值从哪来"：`default` = 你什么都没配；`file` = 来自配置文件；`env` = 来自环境变量。
- `fileExists=false` 说明配置文件还不存在（完全用默认值）。
- `errors` 非空说明你的配置写错了（值已回退默认，应用仍会正常启动）。
- **该接口恒返回 200**：HTTP 200 只代表"查询成功"，Ollama 是否可用看 `connection.reachable` / `qa.ready`。

### 7.3 启动时的日志也会打印生效值

状态窗口和日志里有一行（原文）：

```
Ollama 配置：地址 http://127.0.0.1:11434（default）｜模型 qwen2.5:7b（default）｜代理 system（default）｜地址类别 C-1
```

以及注入给 Python 的环境变量：

```
Python 的 Ollama 环境变量：BASE_URL=http://127.0.0.1:11434 MODEL=qwen2.5:7b PROXY_MODE=system PROXY_ENABLED=true
```

---

## 八、改了配置怎么生效

| 改了什么 | 怎么生效 |
| --- | --- |
| `localrag.ollama.model`（手工改或页面切换） | **重启应用**（`stop.bat` → `start.bat`）。页面切换时 Java 会立即把运行时模型对齐，同时写文件；手工改文件则要重启 |
| `localrag.ollama.base-url`（地址） | **必须重启应用**。接口层不接受改地址（`PUT /api/ollama/model` 只接受模型），Python 的地址来自启动器注入的环境变量 |
| `localrag.ollama.proxy-mode` / `proxy-enabled` | **必须重启应用**（Python 侧按环境变量决定代理策略） |

**为什么"改了要重启"**：便携版的地址与代理策略来自启动器读配置后注入给 Python 的环境变量；`start.bat` 只在启动那一刻读一次配置。这是当前实现的设计（6-E-0 R-7 记录：Python 后端只读环境变量，不读配置文件），**`待验收`**。

---

## 九、不改会怎样（默认配置下的行为）

1. 应用照常启动，状态 `READY`。
2. `/settings` 里三项来源都显示 `default`，`fileExists=false`，`configPath` 指向一个还不存在的文件。
3. 如果你本机 Ollama 在 `127.0.0.1:11434` 上跑着且装了 `qwen2.5:7b` → 问答可用（Q&A READY 为 true）。
4. 如果没装 `qwen2.5:7b` 但装了别的模型 → 问答不可用，提示"配置的模型不在已安装列表中"；此时到 `/settings` 选一个已装模型即可（这一步会创建 `config\localrag.properties`）。
5. 如果 Ollama 没运行 → 问答不可用，提示原因；文档管理照常。

---

## 十、不允许做的事

| 不要做 | 原因 |
| --- | --- |
| **不下载模型** | 本应用不提供 `pull`、下载、删除、拉取模型的任何入口（D-5 决策）。要用别的模型请自己在 Ollama 里装好，再在 `/settings` 里选 |
| **不改 Ollama 自身的配置与环境变量** | 启动器只做"启动 `ollama serve`"与"温和停止"，不碰 `%LOCALAPPDATA%\Ollama` 的配置 |
| **不升级或降级 Ollama** | 超出本应用范围 |
| **不关闭你自己启动的 Ollama** | 用户已有实例一律判为 `USER_EXISTING`，退出时**不关闭**（6-D-4 场景一实测：真实 PID 11388 停止后仍在运行、`/api/version` 仍通） |
| 不把地址配成远程主机后又期待它能被自动关闭 | 远程地址（C-3）与无法确认的地址（C-4）**永远不进入 OWNED**，只连接使用 |
| 不用 `LOCALRAG_OLLAMA_USE_PROXY` | 见 §4.2 |
| 不在应用**运行时**手工改模型键 | Java 是配置文件唯一写入者；运行时改会与运行时模型不一致（要改请先 `stop.bat`） |
| 不绕过 `start.bat` 直接起 Python | 配置一致性完全依赖启动器注入（6-E-0 R-7） |

---

## 十一、启动器怎么判断"能不能管这个 Ollama 进程"

这部分不需要你操作，但理解它有助于看懂日志与状态文件。

**先看地址落在哪一类**（6-A D-9 / 6-E-0）：`C-1` 本机回环（`127.0.0.1` / `localhost` / `::1`）/ `C-2` 本机非回环（本机网卡 IP）/ `C-3` 远程 / `C-4` 无法确认。

**再看进程归属**，只有三态：

| 状态 | 怎么判定 | 停止应用时会怎样 |
| --- | --- | --- |
| `OWNED` | 由**本次**启动器启动，且"PID + 进程名 + 创建时间（±2 秒）+ 完整路径 + 监听归属"五重核验通过；且地址是 C-1 | 再次核验通过后**只做温和停止**；温和停止不生效则保留进程并提示 |
| `USER_EXISTING` | 启动前地址上就已有实例 | **不关闭** |
| `UNKNOWN` | 有新进程但无法与本次启动建立可靠关联，或核验任一项不符 | **不关闭** |

另外：`C-3`（远程）与 `C-4`（无法确认）**绝不进入 OWNED**，退出时不尝试关闭任何进程。

> 真实 `OWNED` 启动与温和停止**未验证**（6-E-0 R-12，`未验证`）。已知负面证据：对占位进程的温和停止没有生效。所以**最稳妥的用法始终是：自己先打开 Ollama，启动 LocalRAG 时在询问里选「不启动」**。

---

## 十二、本节汇总：哪些已实测、哪些待验收

| 项 | 现状 | 标签 |
| --- | --- | --- |
| 三处默认值一致（地址 / 模型 / 代理） | 代码静态核对一致（6-E-0） | `已实测`（静态） |
| 首次启动不需要配置文件、缺文件时全用默认值 | 6-D-4 mock 场景的 `fileExists` / `*Source=default` 记录 | `已实测（开发机隔离环境）` |
| 启动器读配置 → 注入 4 个环境变量 → Python 真实读到 | 6-D-4 场景一/二（Python `/internal/health` 回读 `ollama.model` / `proxyMode` / `configValid` 一致） | `已实测（开发机隔离环境）` |
| 旧名 `LOCALRAG_OLLAMA_USE_PROXY` 被启动器清除 | 6-D-4 实现 + mock 覆盖 | `已实测（开发机隔离环境）` |
| 代理模式 `system` / `direct` 生效 | 6-D-4 场景一（`direct`）与场景二（`system`）在隔离根下一致 | `已实测（开发机隔离环境）` |
| 不改配置文件时问答可用（真实 Ollama + 已装模型） | 6-D-3 收尾做过只读联调（`/api/ollama/status` 200、3 个模型、`qa.ready=true`），但用的是 `mvn spring-boot:run` 的源码服务、**不是**便携包 | `待验收`（便携包端到端未复验） |
| 页面切换模型 + 持久化（端到端） | 未授权、未执行 | `待验收`（需单独授权） |
| 配置文件带 BOM 时 Java 忽略首键（R-6） | 静态推断，未实测 | `待验收`（E-1 修复中，以修复结果为准） |
| 真实 `OWNED` 启动与温和停止 | 仅 mock + 占位进程 | `未验证` |
| 地址分类 C-2 / C-3 / C-4 的真实联调 | 仅 mock | `未验证` |
