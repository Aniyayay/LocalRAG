# PHASE 6-E-0 已知限制与风险清单

- 编制日期：2026-12-15（只读核查产物；**本阶段未修复任何问题**）
- 严重程度：`高`（可能导致最终验收失败）/ `中`（影响发布质量或需范围决策）/ `低`（记录项）/ `信息`
- 证据类型：`实测`（本轮只读测量）/ `历史`（引自已验收报告）/ `静态`（代码与文件静态审查、PE 导入表解析）/ `未确认`
- 处置建议只写"建议"，不在本阶段执行

---

## 一、风险总览（按严重程度排序）

| 编号 | 风险 | 严重 | 证据类型 | 一句话结论 |
| --- | --- | :--: | --- | --- |
| **R-1** | VC++ 运行库缺口：`msvcp140.dll`、`vcruntime140_threads.dll` 未随包 | **高** | 实测（PE 导入表）+ 历史 | 干净 Windows 上 `import torch` / `import pymupdf` 很可能失败 → Python 不就绪、PDF 解析失败 |
| **R-4** | 启动器 `Start-Process -ArgumentList` 未给路径加引号 | **高** | 静态 | 便携路径**含空格**时 Java 极可能启动失败 |
| **R-2** | 升级保护机制未实现（无 `VERSION.txt` / 备份 / 迁移） | 中 | 实测 | 6-A §14.4 的"迁移""升级模拟"两项目前无法执行 |
| **R-3** | 便携包内含 6-C 验证残留（DB 测试文档、uploads、tmp 10.2 MB、logs 19 个、`__pycache__` 19 个） | 中 | 实测 | 发布对象不干净；包哈希需在清理后重算 |
| **R-6** | 配置文件带 BOM 时 Java 侧首个键被忽略（启动器会剥 BOM） | 中 | 静态 | 两侧读取口径可能不一致 |
| **R-7** | Python 后端只读环境变量、不读配置文件 | 中 | 静态 | 绕过启动器启动会与 Java 配置分叉 |
| **R-12** | Ollama `OWNED` 启动与温和停止未验证（已有负面证据） | 中 | 历史 + 实测 | 占位进程的温和停止**未生效**；真实 `ollama serve` 行为未知 |
| **R-11** | 6-C 的 61 项动态验收在 6-D 改动后未全量重跑（6-D-8 未执行） | 中 | 历史 | 回归证据缺口 |
| **R-13** | 6-A 的关键假设 A-3 / A-4 / A-7 / A-9 仍未实测 | 中 | 历史 + 未确认 | 干净机、中文空格路径、低配机器、并发启动 |
| R-5 | 旧代理环境变量 `LOCALRAG_OLLAMA_USE_PROXY` 命名残留 | 低-中 | 实测 + 静态 | Python 读、Java 不读 → 手工设置会造成口径分叉 |
| R-8 | 单实例靠状态文件 + 健康校验，无 OS 互斥体 | 低 | 静态 | 同时双击有窄竞态窗口 |
| R-9 | Java/Python 停止有强制结束回退，Ollama 没有；收尾钩子未证实 | 低 | 静态 + 历史 | 文档需明确区分；6-C L-4 仍为"未证实" |
| R-14 | 中文路径从未实测（仅间接证据） | 低-中 | 未确认 | 不得写成已通过 |
| R-10 | 手工 `java -jar` 时相对数据路径落到 cwd | 低 | 静态 | 只影响非启动器启动方式 |
| R-16 | `tmp\` / `logs\` 无清理与轮转策略 | 低 | 实测 | 长期运行会持续增长（`jieba.cache` 已 9.25 MB） |
| R-18 | `start.bat` 中文提示依赖 `chcp 65001` | 低 | 静态 | 旧系统/特殊代码页下可能显示乱码（未实测） |
| R-15 | 包体 1.05 GB / 24,173 文件（含 `include`、`libs`、`pip` 等运行期不需要的开发件） | 信息 | 实测 | 可评估精简，不影响功能 |

---

## 二、逐项说明

### R-1（高）VC++ 运行库缺口

- **现象（`实测`）**：
  - `torch\lib\torch_cpu.dll` 导入 `MSVCP140.dll`、`VCRUNTIME140_THREADS.dll`（以及包内已有的 `VCRUNTIME140.dll`/`VCRUNTIME140_1.dll`）；
  - `torch\lib\c10.dll`、`pymupdf\mupdfcpp64.dll` 导入 `MSVCP140.dll`；
  - 便携包全树：`msvcp140.dll` 仅存在于 `runtime\java\bin\`（578,384 B）与 `faiss_cpu.libs\`（575,056 B）；**`vcruntime140_threads.dll`、`msvcp140_1.dll`、`msvcp140_2.dll`、`concrt140.dll` 全树不存在**；
  - 开发机 `<WINDIR>\SYSTEM32\` 四个 DLL 全部存在 → 这就是"开发机能跑"的原因。
- **影响**：干净 Windows（无 VC++ 2015-2022 x64 运行库）上，导入 `torch`（→ BGE 加载 → `embedding.loaded=false` → 启动器等不到 Python 就绪）与 `import pymupdf`（→ PDF 解析）很可能直接抛 `ImportError: DLL load failed while importing …`。
- **与历史结论的关系**：6-B-2 T10 已判 `PARTIAL`（`msvcp140.dll` 来自 `SYSTEM32`）；**该 PARTIAL 不得改判为 PASS**，本轮进一步把"谁需要它"精确到三个具体二进制，并新增 `vcruntime140_threads.dll` 这一项。
- **6-A 假设**：**A-3**（"torch/faiss 在干净机器上无需额外 VC++ 运行库"）当前证据指向**不成立**。
- **建议**（需用户决策 Q1）：① 在发布说明中把"安装 VC++ 2015-2022 x64 运行库"写成前置；② 后续阶段把 `msvcp140.dll` + `vcruntime140_threads.dll` 复制进 `runtime\python\`（需评估许可证与是否还需 `msvcp140_1.dll`）后重跑 6-B-2 的 T10 与干净机验收；③ 先做干净机实测再定。

### R-4（高）含空格路径的启动器引号缺陷

- **现象（`静态`）**：`localrag.ps1` 用 `Start-Process -ArgumentList $args`（数组）传 Java 参数，数组元素**未加引号**：
  - L316-327：`-jar <jar>`、`--localrag.database.path=<绝对路径>`、`--localrag.documents.storage-path=<绝对路径>`、`--localrag.config.path=<绝对路径>`；
  - L417-419 与 L738-740：温和停止助手 `powershell.exe … -File <localrag.ps1 绝对路径> signal -TargetPid N`。
  PowerShell 的 `Start-Process -ArgumentList`（数组）会把元素以空格拼接后原样交给子进程，**不做任何引号包裹**。因此只要 `<root>` 含空格，`java` 收到的将是 `-jar <EXAMPLE_DRIVE>\My` + `Programs\LocalRAG-Portable\app\java\…jar`，报 `Error: Unable to access jarfile <EXAMPLE_DRIVE>\My`。
- **不受影响的路径**：`Start-Process -FilePath`（可执行文件路径本身）不受影响；Python 侧参数不含路径（`PYTHONPATH` 走环境变量）；`-WorkingDirectory` 不受影响；`start.bat`/`stop.bat` 已对 `"%PS1%"` 加引号。
- **影响**：K-2/K-4（空格路径）验收**预期 FAIL**；中文路径（无空格）不受此影响。
- **未实测**：本阶段禁止启动服务，结论为静态推断（高置信）。
- **建议**：后续阶段给所有含路径的数组元素显式加双引号（或改用 `-ArgumentList` 单字符串 + 手工引号），并重跑 6-D-4 的三场景。

### R-2（中）升级保护机制未实现

- `实测`：便携包**无** `VERSION.txt`、**无** `LocalRAG.bat`（现为 `start.bat`/`stop.bat`）、**无** `data\backup\`、**无**备份/迁移脚本；`schema.sql` 仅 `CREATE TABLE IF NOT EXISTS`（`spring.sql.init.mode=always` 每次启动执行）。
- `历史`：6-A §6.2③ 要求升级前复制 `data\localrag.db` 为 `data\backup\localrag.db.<版本>-<时间戳>` 并 SHA-256 校验；§14.4 要求"数据库结构迁移""升级模拟"两项验收；6-A 也自述"当前 `schema.sql` 对已有库的结构升级无能为力，迁移机制属于 6-E 必做项"。
- **影响**：6-A §14.4 两项验收无法执行（只能标 NOT TESTED/BLOCKED）；"替换清单"与实际包结构不一致（`runtime\` 必须一并替换但 6-A 清单未列；`LocalRAG.bat` 名不符）。
- **建议**：用户决策 Q2 —— 6-E 只验收（迁移项 NOT TESTED），或先做 6-E-1 实现升级保护（版本文件 + 备份脚本 + 迁移脚本）再验收。

### R-3（中）便携包内含 6-C 验证残留

- `实测`：`data\localrag.db` 原始字节中 `s4-upload-test` 出现 3 次；`data\uploads\e6abf1b6cef64bf28e005dea056b2b40\s4-upload-test.txt`（273 B）仍在；`tmp\` 10,248,706 B（`jieba.cache` 9.25 MB、`sqlitejdbc.dll` + `.lck`、`s1_verify.py`、`s4-upload-test.txt`、5 个空目录）；`logs\` 19 个 `s1`–`s4` 文件；`app\python\backend\__pycache__` 19 个 `.pyc`（203,812 B）。
- **影响**：① 用户首次打开会看到一条 6-C 测试文档（若库中记录未删）；② 包体积多出约 10.3 MB；③ 包哈希不稳定，验收清单必须与发布对象一致。
- **建议**（Q5）：发布前统一清理并重算全部哈希；清理动作需授权。

### R-6（中）配置文件 BOM 兼容性

- `静态`：Java `OllamaConfigStore` 用 `Files.newBufferedReader(configPath, UTF_8)` + `Properties.load(Reader)` 读配置；`Properties.load` **不剥 BOM**（U+FEFF 不属于 Java 的空白字符），首键名会变成 `\ufefflocalrag.ollama.base-url` → 该键被忽略；而启动器 `Read-LauncherConfigFile` 明确剥 BOM（6-D-4 mock 测试覆盖）。→ 用 PowerShell 5.1 `Set-Content -Encoding UTF8` 或某些编辑器（带 BOM）创建的配置文件，会出现"启动器读到、Java 读不到"的口径分叉。
- **影响**：用户手工改配置后，`/api/ollama/status` 显示的来源与生效值可能与启动器实际注入给 Python 的值不同。
- **建议**：发布说明写明"配置文件必须是 UTF-8 **无 BOM**"；或后续让 Java 侧先剥 BOM。验收用 J-3 三形态测试确认实际表现。

### R-7（中）Python 后端只读环境变量

- `静态`：`backend\ollama_config.py` 只有 `from_env()`，没有任何读取 `config\localrag.properties` 的代码。便携包的 Ollama 配置一致性**完全依赖启动器**（读文件 → 注入 4 个环境变量）。
- **影响**：若用户绕过 `start.bat` 直接运行 `python -m uvicorn backend.internal_api.app:app`（或自行改配置后没重启），Python 与 Java 的配置会分叉；`/settings` 上的状态也会失真。
- **建议**：文档强调"只能通过 `start.bat` / `localrag.ps1` 启动"；在 `/settings` 或文档中给出该约束。

### R-12（中）Ollama `OWNED` 启动与温和停止未验证

- `历史`：6-D-4 未获授权启停真实 Ollama，只做了 mock（72 项）与占位进程（16 项）。
- `历史`（负面证据）：场景三 3-B 显示，对占位进程的温和停止（CTRL_C / 关闭控制台会话）**未生效**，逻辑按策略返回 `kept`（保留进程、不强制结束、不影响 Java/Python 停止结果）。
- **影响**：`OWNED` 路径能否真的"启动成功并记录身份"、退出时能否"温和停止"均未知；6-A 的 A-3 验收项（OWNED + 退出关闭）无法关闭。
- **建议**：M-2 单独授权验证；若温和停止不生效，需在报告与文档中如实写"退出后需用户手动关闭 Ollama"。

### R-11（中）6-C 的 61 项未在 6-D 之后全量重跑

- `历史`：6-D 实施准备 §6-D-8 明确要求"6-C 的 61 项动态测试全量重跑（不得回归）"作为 6-D 综合验收。
- `现状`：6-D-1…6-D-4 各自跑了单测与场景（Java 352 / Python 517 / 前端 52 / mock 72 / 场景 101），但**未做 61 项全量重跑**；6-C N-3（端口已有本项目实例但无状态记录）、N-4（启动中途失败回滚）、N-7（收尾钩子）也未补测。
- **建议**：在 6-E 的前置回归中补做（可作为 E-2 的一部分），并把结果并入最终验收报告。

### R-13（中）6-A 假设未验证

| 假设 | 内容 | 现状 |
| --- | --- | --- |
| A-3 | torch/faiss 干净机无需额外 VC++ 运行库 | **证据指向不成立**（R-1） |
| A-4 | 含空格与中文路径下 Java/Python/模型加载正常 | 未验证（Python 运行时曾在中文+空格路径通过 T5–T11 `历史`，但启动器+整包未验证；且 R-4 对空格路径构成实质威胁） |
| A-7 | 约 1.05–1.2 GB 包在低配机器可解压运行 | 未验证 |
| A-9 | 启动器能可靠捕获其拉起的 Ollama PID，使 OWNED 成立 | 未验证（仅 mock/占位） |

### R-5（低-中）旧代理环境变量命名残留

- `实测`：Java 源码中 `USE_PROXY` **零命中**（不读旧名）；Python `ollama_config.py` 仍读 `LOCALRAG_OLLAMA_USE_PROXY`（L59、L245-266，命中时记录告警 `LEGACY_PROXY_ENV_WARNING`）。
- `静态`：启动器在派生前清空该变量（仅作用于 Python 子进程，结束后恢复原值）。
- **影响**：若用户在**系统环境变量**里手工设置了 `LOCALRAG_OLLAMA_USE_PROXY`，Python 会用它、Java 报告 `system` → 口径分叉；同时该名字以 `_proxy` 结尾会触发 CPython `urllib.getproxies()` 陷阱（会屏蔽系统代理探测）。
- **建议**：发布说明写明"不要设置 `LOCALRAG_OLLAMA_USE_PROXY`，请用 `LOCALRAG_OLLAMA_PROXY_MODE`"。

### R-8（低）单实例非 OS 互斥

- `静态`：`Invoke-Start` 通过"读状态文件 → 四项身份核验 → 健康检查 → 首页五项"决定是否复用；`Select-FreePort` 若发现候选端口已有 LocalRAG 实例且无有效记录则报错退出。**没有** OS 级互斥体（Mutex）。
- **影响**：两次几乎同时的双击可能都看不到对方的状态（窄竞态窗口）；后果是第二个实例可能因端口被占而报错退出（可接受），也可能在下一次端口协商中拿到另一套端口（需实测确认）。
- **建议**：C-2 专项测试；如需彻底消除，后续加 Mutex。

### R-9（低）停止策略差异与收尾钩子

- `静态`：`Stop-RecordSafely`（Java/Python）在温和停止失败后**会**回退到 `CloseMainWindow` + `Stop-Process` 强制结束；`Invoke-OllamaShutdown` **没有**强制结束分支（只返回 `kept`）。这是有意的安全设计，但必须在文档中写清差异。
- `历史`：6-C L-4（未见 Java/Python 关闭日志）仍为"未证实"；本轮未测试。
- **建议**：D-2 专项确认；报告中不得写成"已验证优雅收尾"。

### R-14（低-中）中文路径未实测

- `实测`（间接）：便携包 `tmp\hsperfdata_<用户名>`、`tmp\torchinductor_<用户名>` 证明非 ASCII **用户名**下的临时目录可创建；`history` 6-B-2 曾在 `.tmp\phase-6-b-2\路径 兼容 测试\candidate\` 下通过 Python 运行时 T5–T11。
- **未确认**：启动器 + 整包在中文路径下的完整行为（`localrag.ps1` 本身为 UTF-8 BOM、`[Console]::OutputEncoding=UTF8`、`start.bat` 有 `chcp 65001`，静态看是支持的）。

### R-10（低）手工启动时的相对路径

- `静态`：`application.properties` 中 `localrag.database.path=data/localrag.db`、`localrag.documents.storage-path=data/uploads` 是**相对路径**；启动器已用绝对参数覆盖。若有人手工 `java -jar`（不走启动器），数据会落到当前工作目录。记录即可。

### R-16（低）`tmp\` / `logs\` 无清理与轮转

- `实测`：便携包 `tmp\` 已累积 10.2 MB（`jieba.cache` 9.25 MB 会随词库增长）；`logs\` 每次启动新建 `python-<stamp>.log`、`java-<stamp>.log`，无轮转/上限。
- **说明**：这是设计选择（便于排障），长期使用需人工清理；建议在发布说明写明"`logs\`、`tmp\` 可安全清空（应用停止后）"。

### R-18（低）`start.bat` 中文提示的编码依赖

- `实测`：`start.bat`/`stop.bat` 为 UTF-8 **无 BOM**，首行 `chcp 65001` 后再输出中文提示。在中文 Windows 的传统控制台/旧代码页场景下是否始终正确显示未实测；失败行（如"找不到启动器"）是首个用户可见错误信息，值得在干净机实机看一次。

### R-15（信息）包体与可精简项

- `实测`：`runtime\python` 928.6 MB，其中 `include\`（C 头文件，约 1.8 MB 目录级）、`libs\`（`python3.lib`/`python313.lib`）、`Lib\site-packages\pip`、`Lib\ensurepip`（含 1.8 MB 的 pip wheel）、`Lib\venv`、`Lib\test`（不存在）等属**运行期不需要**的开发件；`torch` 目录 507 MB。
- **不影响功能**；若后续要压缩包体（D-2 包体积决策），可评估删除这些目录（需重跑回归）。

---

## 三、本轮明确**没有**做也没有声称的事

| 项 | 状态 |
| --- | --- |
| 干净 Windows 10/11 验收（D-6） | **未执行**（无干净机） |
| 真实 Ollama 启动 / 停止 / 模型切换 | **未执行**（未授权） |
| 启动 / 停止任何 Java、Python、Vite 服务 | **未执行**（本阶段禁止） |
| 构建前端 / 重打包 JAR / 改依赖 / 改运行时 | **未执行**（本阶段禁止） |
| 修改或创建配置文件、数据库、便携包内任何文件 | **未执行**（只读；本报告 4 个文件写在 `docs\PHASE-6\`） |
| 清理 `tmp\`、`logs\`、`__pycache__`、`data\` 残留 | **未执行**（记录为 R-3） |
| 修复 R-1 / R-4 / R-6 等任何问题 | **未执行**（记录并给出建议） |
| 修改系统代理、下载或删除模型、改 Ollama 配置 | **未执行** |

---

## 四、沿用且未改判的历史结论

| 阶段 | 结论 | 本轮是否改判 |
| --- | --- | --- |
| PHASE 5 | PARTIAL | 否 |
| 6-B-1 | PARTIAL | 否 |
| 6-B-2 | PARTIAL（T10 `msvcp140`、T1 签名未加密验证） | 否（R-1 进一步细化了 T10，并新增 `vcruntime140_threads.dll`） |
| 6-B-3 | 范围内 PASS | 否 |
| 6-C | 范围内 PASS（61 项） | 否（但 R-11：6-D 之后未全量重跑） |
| 6-D-1 / 6-D-2 / 6-D-3 | 范围内 PASS | 否 |
| 6-D-4 | 范围内 PASS；真实 Ollama 生命周期 NOT TESTED | 否 |
| 6-E | **未开始** | — |

---

## 五、下一步建议（按优先级，均待用户授权）

1. **决策 Q1（R-1）**：VC++ 运行库的处置方式（写前置 / 随包补齐 / 先实测）。
2. **决策 Q2（R-2）**：6-E 是否包含升级保护与迁移机制实现。
3. **决策 Q5（R-3）**：发布前清理范围（清理后需重算清单与哈希）。
4. **若同意修 R-4**：修 `Start-Process` 参数引号 → 重跑 6-D-4 三场景 → 再做空格路径验收。
5. **补回归（R-11）**：6-C 61 项全量重跑 + N-3/N-4/N-7 补测。
6. **准备干净机（A-1…A-3）**：建立 L3 环境并采集 6-A §14.5 记录清单。
7. **单独授权项（M-2/M-3/M-4/G-4/I-2）**：集中在一个"需授权"批次里做，避免多次中断。
