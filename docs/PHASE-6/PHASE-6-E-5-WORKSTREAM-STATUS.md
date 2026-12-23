# PHASE 6-E-5 工作流 C 状态汇报（交付文档初稿）

- 工作流：**C（PHASE 6-E-5 交付文档初稿）**（三条并行工作流之一：A = 部署问题修复；B = 回归测试准备；C = 本工作流）
- 汇报时间：2026-12-15
- 写入范围（严格遵守）：仅新建 `docs\PHASE-6\PHASE-6-E-5-DRAFT\` 下 6 份初稿与本状态汇报文件
- **本轮没有执行任何测试，没有启动/停止任何服务，没有运行 `start.bat` / `stop.bat` / `localrag.ps1` / `mvn` / `npm` / `node` / `python` / `ollama` 子命令**

---

## 一、当前状态

**状态：BLOCKED（等待 E-1 修复结论、E-2/E-3 回归与 E-4 干净 Windows 验收结果回填）**

- 6 份交付文档**初稿已全部落盘**，共 125,812 字节；
- 全部条目已按 6-E-0 风险清单与验收口径标注：凡未经验证的判断一律写 `待验收` / `未验证` / `NOT TESTED`，**没有任何一处把开发机结果写成干净 Windows 验收结果**；
- 依赖他人结论的章节已留出"待回填"标记（见第五节）；
- 未改判任何历史结论（PHASE 5 = PARTIAL；6-B-1 = PARTIAL；6-B-2 = PARTIAL；6-B-3 = 范围内 PASS；6-C = 范围内 PASS（61 项）；6-D-1…6-D-4 = 范围内 PASS；6-E-0 = 只读核查完成）；
- **未进入 E-4 或任何执行动作，未清理任何目录，已完成即停止。**

---

## 二、已完成事项

| # | 事项 | 结果 |
| --- | --- | --- |
| 1 | 只读核对事实来源 | 已读：`PHASE-6-A`（D-1…D-10、§14、§15、§16）、`PHASE-6-C-IMPLEMENTATION-REPORT`、`PHASE-6-D-1 / D-2 / D-3 / D-4` 实施报告、`PHASE-6-E-0-PRE-RELEASE-READONLY-AUDIT`、`PHASE-6-E-0-ACCEPTANCE-PLAN`、`PHASE-6-E-0-KNOWN-LIMITATIONS-AND-RISKS`、`PHASE-6-E-0-PORTABLE-INVENTORY-AND-SHA256` |
| 2 | 只读核对代码侧事实 | 已读：`LocalRAG-Portable\app\launcher\localrag.ps1`（参数、端口候选、日志文案、状态文件、Ollama 询问窗与编排、停止链）、`ollama-lifecycle.ps1`（配置键名、默认值、地址分类、`Resolve-OllamaPlan`）、`LocalRAG-Portable\start.bat` / `stop.bat`、`java-backend\application.properties`（`max-file-size-bytes=52428800`、`max-chunks=2000`）、`OllamaConfigStore.java`（键名与默认值）、`DocumentService.java`（`ALLOWED_EXTENSIONS`）、`HealthController.java`、`ChatController.java`、`IndexStatusController.java`、`DocumentExceptionHandler.java`、`backend\ollama_config.py`（默认值与环境变量名）、`frontend\dist\index.html`（标题与 `application-name`）、`frontend\src`（`App.vue` 导航、`DocumentsView.vue`、`ChatView.vue`、`SettingsView.vue`、`OllamaStatusCard.vue`、`OllamaQaReadinessCard.vue`、`api\documents.js`、`api\chat.js`） |
| 3 | 产出 `01-用户使用说明.md` | 系统是什么 / 首次使用 5 步 / 三页面说明（含 `/settings` 两张卡片字段）/ 格式与限制（含出处）/ 数据位置与备份恢复 / 不要做的事 / 已实测-待验收汇总 |
| 4 | 产出 `02-启动与停止说明.md` | 双击 `start.bat` 的 10 阶段时间线（含原文提示）/ 怎么确认成功（状态文件 + 接口 + 页面）/ Ollama 询问窗逐字文案与两种选择的影响 / `stop.bat` 顺序与四级规则 / 日志位置 / **空格路径已知缺陷（R-4）专门提示** |
| 5 | 产出 `03-目录结构说明.md` | 以 6-E-0 实测为准的目录树（含"当前无 `config\`"）/ 每个目录的作用与能否删清 / 运行时关键文件 / 升级替换规则（含"6-A 替换清单漏了 `runtime\`"的纠正）/ 现行机制缺口（`VERSION.txt`、自动备份、迁移均未实现） |
| 6 | 产出 `04-Ollama配置说明.md` | 可选依赖语义 / 三处默认值一致的事实 / 配置位置与格式 / **UTF-8 无 BOM 要求（R-6）** / 四层优先级与环境变量名 / **不要设 `LOCALRAG_OLLAMA_USE_PROXY`（R-5）** / 代理模式语义 / 页面切模型流程与 6 类错误码 / 怎么看生效值与来源（`/api/ollama/status` 的 `config` 段）/ 不允许做的事 / 地址分类与三态归属 |
| 7 | 产出 `05-常见问题与故障排查.md` | 13 条问题，每条含"现象 → 可能原因 → 处理步骤 → 仍然失败要收集什么"，并标注 `已实测（开发机隔离环境）` / `待验收` / `未验证`；附只读排查命令速查 |
| 8 | 产出 `06-已知限制说明-模板.md` | 可复用模板（10 个必填字段）/ R-1…R-18 总览表 + 逐条全字段填表（严重程度与证据类型照抄 6-E-0，**全部写"未修复"**）/ 12 条未验证项清单 / 历史结论不改判表 / 定稿回填清单 |

---

## 三、修改文件（清单 + SHA-256）

**本轮只新建文件，未修改任何既有文件**（未改源码、未改 `LocalRAG-Portable\`、未改 `data\localrag.db`、未改 `docs\PHASE-6\` 下历史报告、未碰 `.tmp\`）。

### 3.1 新建：`docs\PHASE-6\PHASE-6-E-5-DRAFT\`（6 份，均为 UTF-8 文本）

| 文件 | 字节 | SHA-256 |
| --- | ---: | --- |
| `01-用户使用说明.md` | 15,261 | `873FF5D92947C6B0EA4A1346144E0E8360D891A4EA4C3EB019298CB843028478` |
| `02-启动与停止说明.md` | 19,073 | `129789B2D8C2E8B74D73CC18AA8D630BCC92762FCB30549D2986104E33E52E26` |
| `03-目录结构说明.md` | 13,616 | `3901FF4DF52559269D4D2EA0B0C6FD61FCD619583465BBAA1D7AB4BF0F139E98` |
| `04-Ollama配置说明.md` | 19,694 | `FB0E3A4A4A26824DE955988988055ADDBFD611041B8109A3452CEDF02DA010CD` |
| `05-常见问题与故障排查.md` | 28,926 | `28A39C6369D9ECCB9A11EE1FAD7F98450E7D53793410E0BB7B19213A0A741FC7` |
| `06-已知限制说明-模板.md` | 29,242 | `CD66902FFA9DDB826D2B23F7B40D82A7405E76ECD0B28C051A0956DB97DC278C` |

小计：6 文件 / 125,812 字节。

### 3.2 新建：本状态汇报

| 文件 | 说明 |
| --- | --- |
| `docs\PHASE-6\PHASE-6-E-5-WORKSTREAM-STATUS.md` | 本文件（不计算自身 SHA，避免自引用） |

### 3.3 明确未触碰清单（自证）

- 未修改：`backend\**`、`java-backend\**`、`frontend\**`、`LocalRAG-Portable\**`、`data\localrag.db`、`LocalRAG-Portable\data\**`
- 未修改：`docs\PHASE-6\` 下任何历史报告（含 6-A / 6-B / 6-C / 6-D / 6-E-0 全部）
- 未修改：`.tmp\phase-6-e-1-workspace\`（工作流 A）、`.tmp\phase-6-e-3-prep\`（工作流 B）及任何 `.tmp` 目录
- 未创建：`config\` 目录、`VERSION.txt`、任何备份目录
- 未执行：`mvn` / `npm` / `node` / `python` / `ollama` 任何子命令；`start.bat` / `stop.bat` / `localrag.ps1`
- 未触碰：用户正在运行的 Ollama（PID 11388 / 端口 11434）

---

## 四、测试结果

**本轮没有执行任何测试**（`NOT TESTED`）。

- 未运行单元测试（Python / Java / 前端）、未运行 mock 测试、未运行动态验收、未做干净机验收；
- 原因：本工作流的授权范围**仅限撰写交付文档初稿**，明确禁止运行脚本与启停服务；
- 因此本文档中引用的所有测试数字**全部来自既有报告**，引用时均已注明"开发机隔离环境实测，非干净 Windows 验收"：
  - 前端 **52 项**、Java **352 项**、Python **517 项**、mock **72 项**（6-D-1…6-D-4 报告，开发机）；
  - 6-D-4 三场景（USER_EXISTING 保护、Ollama 不可达时应用仍就绪、占位进程身份保护）（开发机隔离根，非干净机）；
  - 6-C 动态测试 **61 项**（开发机；**6-D 之后未全量重跑**，R-11）。
- 本轮**未新增任何 `PASS` 结论**。

---

## 五、未完成事项

| # | 未完成事项 | 说明 / 依赖 |
| --- | --- | --- |
| 1 | **最终定稿** | 待 **E-4 干净 Windows 验收**的真实结果回填；定稿前不得宣称任何"待验收"项可用 |
| 2 | `02-启动与停止说明.md` §5（空格路径 R-4） | 需 **工作流 A（E-1）修复结论**回填"已修复 / 未修复" |
| 3 | `04-Ollama配置说明.md` §3.3（配置 BOM，R-6） | 需 **工作流 A（E-1）修复结论**回填 |
| 4 | `03-目录结构说明.md` §2.4 / §3.3（发布残留 R-3、升级保护 R-2） | 需 **E-1 清理结果**与 **Q2 决策**回填；清理后需重算包哈希 |
| 5 | `06-已知限制说明-模板.md` §2.2 各条"是否已修复 / 验收状态" | 需 **E-1 / E-2 / L 类 / K 类 / A 类 / M-2** 的验收结果逐行回填 |
| 6 | 回归证据（R-11） | 需 **工作流 B（E-3 回归准备）** 的 61 项 + N-3 / N-4 / N-7 补测结果 |
| 7 | 真实 Ollama 生命周期（R-12） | 需 **单独授权**（Q3）执行 M-2 后才能定稿相关表述 |
| 8 | 模型切换端到端 | 需 **单独授权**（I-2 / J-2）执行 |
| 9 | 未验证项清单与最终验收报告首段 `NOT TESTED` 的逐条对齐 | 定稿时执行（本文档已留出对齐要求） |

---

## 六、对其他工作流的依赖

| 依赖对象 | 需要什么 | 影响哪份文档的哪一节 |
| --- | --- | --- |
| **工作流 A（部署问题修复 / E-1）** | ① R-4 空格路径引号缺陷的修复结论；② R-6 配置 BOM 的修复结论；③ R-3 发布残留清理结果（含清理后的包文件数/字节数/哈希）；④ 若做 R-2 升级保护，需机制落地结论 | `02` §5、`04` §3.3、`03` §2.4 / §3.3、`06` §2.2（R-2 / R-3 / R-4 / R-6） |
| **工作流 B（回归测试准备 / E-3）** | 6-C 61 项在 6-D 之后的全量回归结果 + N-3 / N-4 / N-7 补测结果（R-11） | `02` §7、`01` §7、`06` §2.2（R-11）与 §3（未验证项清单） |
| **PHASE 6-E-4（干净 Windows 验收）** | 真实干净机上的 A / B / D / F / G / I / J / K / L / M 类验收结果（含是否有 VC++ 运行库、中文与空格路径实际表现、真实 Ollama 表现） | **全部 6 份文档的定稿**；`01` §1.1 / §7、`02` §7、`04` §12、`05` 各条标注、`06` 全表 |
| 用户决策点 | Q1（R-1 VC++ 运行库处置）、Q2（R-2 升级保护是否实现）、Q3（是否授权真实 Ollama 启停）、Q4（是否授权空格/中文路径实测）、Q5（发布前清理范围） | `01` §1.1、`03` §3.3、`04` §11、`05` 第 5 条、`06` §2.2 与 §5 |

**本轮到此停止，不自动推进 E-4 或任何执行动作，不清理任何目录。**
