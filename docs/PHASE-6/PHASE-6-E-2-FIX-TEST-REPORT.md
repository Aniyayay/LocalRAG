# PHASE 6-E-2 最小缺陷修复测试报告（D-1 / D-2 验证 + E-2 A/B 复核）

- 日期：2026-12-17
- 结论：**PASS=41 / FAIL=0** → D-1 修复验证 PASS、D-2 文案验证 PASS、E-2 A=B=PASS（闸门满足）
- 环境：`.tmp\phase-6-e-2-fix-test\`（隔离目录；根名含中文与空格：`便携 根 空格\`、`故障 模拟 根\`、`无启动器 根\`）
- 验证脚本：`.tmp\phase-6-e-2-fix-test\fix-verify.ps1`（176 行，可重跑）；日志 `fix-verify.log`（9,020 B）
- 辅助件：runner `run-bat.ps1.bat`（同步 `call` 目标 bat，`< nul` 供 stdin 以越过 `pause`，把 `%errorlevel%` 写文件）、stub `stub\stub-fail.ps1`（记录参数后 `Start-Sleep 1500ms` 并 `exit 1`）
- 被测对象：`LocalRAG-Portable\backup-data.bat`（`9632DE6E…`）、`VERSION.txt`（`0F847493…`）、`app\launcher\{localrag.ps1, data-guard.ps1}`（未改）
- 未触碰：正式库 / 正式 uploads / `config\` / 便携 `data\`；未启动任何服务；未触碰 Ollama（现状 PID 18740，`/api/version`=0.40.21）

---

## 一、D-1 验证（18 项 PASS）

隔离根 `便携 根 空格\`：真实 `localrag.ps1` + `data-guard.ps1` + `ollama-lifecycle.ps1` + `data\localrag.db`（40,960 B，取自 E-2 备份）+ `data\uploads\测试文档\示例.txt`。

| 场景 | 实测 | 断言 |
| --- | --- | --- |
| **D1-1 正常备份**（真实启动器 + 真实 data-guard） | `$LASTEXITCODE=0`，耗时 0.73 s；输出含 `[OK] 数据备份完成…`、`注意：备份成功只代表数据已复制，不代表数据库结构已经迁移；本程序不执行自动数据库迁移`、`升级时只替换 app\ 与 runtime\…绝不覆盖 data\、config\、logs\`；生成 `data\backup\20261217-…\`（`localrag.db`、`uploads\测试文档\示例.txt`、`manifest.txt`），备份 db SHA 与源一致 | 8 项 PASS |
| **D1-2 备份失败**（stub 返回 1，`Start-Sleep 1.5s`） | bat 退出码 **1**（修复前为 0） | PASS |
| **D1-3 失败提示** | 输出 `[FAIL] 数据备份失败：请勿继续替换程序文件` + 排查/重试提示；**不含** `[OK] 数据备份完成` | 2 项 PASS |
| **D1-4 启动器不存在** | `[FAIL] 找不到启动器：…\无启动器 根\app\launcher\localrag.ps1`，退出码 **1** | 2 项 PASS |
| **D1-5 中文与空格路径** | stub 记录 `Action=backup`、`PSScriptRoot=<root>\app\launcher`、`Root=<root>`（`…\故障 模拟 根` 未被截断） | 3 项 PASS |
| **D1-6 无异步提前返回** | stub sleep 1.5 s 后 bat 才返回，实测耗时 **1.84 s**；stub 日志已落盘（修复前 `start ""` 会在 <0.2 s 内返回） | 2 项 PASS |

对照修复前（第一次核查）实测：同等条件下 bat 退出码为 **0**（缺陷 D-1）→ 本次为 **1**，**缺陷已消除**。

## 二、D-2 验证（10 项 PASS）

对 `VERSION.txt`（`0F847493…`，1,747 B）与 `backup-data.bat` 的文案断言：

| 项 | 判定 | 依据 |
| --- | :-: | --- |
| D2-1 升级步骤完整（①–⑤） | PASS | 文件含 ① 先备份 / ② 失败不得继续 / ③ 只替换 `app\`+`runtime\` / ④ 保留 `data\`、`config\`、`logs\` / ⑤ 启动验证 `status=READY` |
| D2-1 明确"升级前必须先运行 backup-data.bat" | PASS | 该句原文存在 |
| D2-2 备份失败不得继续替换 + 重试要求 | PASS | 「如果备份失败（提示 [FAIL] 或退出码非 0），不得继续替换任何程序文件；请先排查并重新备份成功后再升级」；bat 失败分支同义 |
| D2-3 备份 ≠ 迁移 | PASS | 「【重要区别：备份成功不等于数据库迁移成功】…不代表数据库已被升级到新版本的结构」；bat 成功提示「不代表数据库结构已经迁移」 |
| D2-4 必须保留 `data\`、`config\`、`logs\` | PASS | 原句存在 |
| D2-5 本程序不执行自动数据库迁移 | PASS | 原句存在（并说明会停止启动、不修改/覆盖/迁移数据库文件） |
| D2-5 旧备份不自动删除、用户自管 | PASS | 「不会自动删除，也不限制保留份数；请自行管理磁盘空间」 |
| D2-6 原键保留 | PASS | `app_version=0.3.0-e2`、`schema_user_version_max=1`、`built_at`、`launcher_rev`、`java_bom_fix` 均在 |

## 三、E-2 A 组复核（备份递归，8 项 PASS）

隔离 data（`data-a\`：`localrag.db` + `uploads\doc-a\note.txt`，源 40,981 B）连续备份 3 次：

| 断言 | 实测 |
| --- | --- |
| A1 源=整个 `data\` | 3 次均 `Files=2` |
| A2 目标=`data\backup\<时间戳>\` | 3 份均在 `data-a\backup\` 下 |
| A3/A6 无嵌套 | 任一备份内均无 `backup` 子目录 |
| A4 第 2、3 次不复制历史备份 | 3 份内容完全一致（`localrag.db` + `uploads\doc-a\note.txt` + `manifest.txt`） |
| A5 manifest 只记本次 | 每份 `# 文件数: 2` + 2 条 SHA-256 |
| A6 体积不膨胀 | 三次各 **41,438 B**（相同）；合计 124,314 B ≈ 3.03 × data |
| 源数据未被改动 | db / note SHA 与初始一致 |

## 四、E-2 B 组复核（升级前备份流程，5 项 PASS）

| 项 | 判定 | 依据（本次实测/文案） |
| --- | :-: | --- |
| B1 先备份再替换 | PASS | `VERSION.txt` 步骤 ①（D2-1） |
| B2 保留 `config\` | PASS | 步骤 ④ / D2-4 |
| **B3 备份失败能阻止继续** | **PASS**（修复前 FAIL） | bat 返回 1（D1-2）+ `[FAIL] 请勿继续替换程序文件`（D1-3）+ `VERSION.txt` 明确"不得继续替换" |
| B4 双击能定位便携根 | PASS | `便携 根 空格\` 真实备份成功（exit 0，生成备份）；`故障 模拟 根\` 中文+空格路径 stub 记录正确 |
| **B5 备份 ≠ 迁移明确** | **PASS**（修复前 PARTIAL） | `VERSION.txt` + bat 两处文案 |
| B6 不误导自动迁移 | PASS | 明确"不执行自动数据库迁移""不会修改、覆盖或迁移数据库文件" |

**E-2 最终判定：A = PASS，B = PASS → 满足"两项全部 PASS 才继续 E-3"的闸门。**

## 五、保护核对（修复与测试全程）

| 对象 | 结果 |
| --- | --- |
| 正式库 `data\localrag.db` | 1,060,864 B / `5F68915ECBECBF1B726FD4EC7AD64C71E213D33262A3C025B883AD20887108CF` 未变 |
| 正式 `data\uploads\` | 2 个文件未变（未删除/未新增） |
| 正式 / 便携 `config\` | 均不存在（未创建） |
| 便携包 | 24,131 文件（仅 `backup-data.bat`、`VERSION.txt` 内容变化） |
| 便携 `data\` | 0 文件（未写入） |
| 其他受保护 SHA | `localrag.ps1` `A4DAFBBA…`、`data-guard.ps1` `58227BE6…`、jar `6CA78B50…`、`start.bat` `FFE3864A…`、`stop.bat` `BBE1A07A…` 均未变 |
| Ollama | 未被操作（现状 PID 18740）；本测试未对 Ollama 发出任何请求 |
| 进程 / 端口 | 无 java / 无 LocalRAG-python；8001、8002、8081 空闲；8080 仍为第三方 `steamwebhelper`（PID 21316）占用，未处理 |

## 六、历史证据 vs 本次执行

- **本次实际执行**：D-1 六项场景实测（真实备份 / stub 失败 / 缺启动器 / 中文空格路径 / 同步性 / 退出码传播）、D-2 十项文案断言、E-2 A 组 3 连备份 8 项、B 组 5 项；受保护对象复核。
- **复用的历史证据**：E-2 `data-guard` 单测 30 项与集成 61 项（仅作基线）；`data-guard.ps1`、`localrag.ps1` 未改动，其行为基线仍成立。
- **未执行**：真实 Ollama 生成/启停、干净 Windows 验收、自动迁移（未实现）→ 均标 NOT TESTED 或"未实现"。

## 七、遗留风险（修复后）

1. VC++ 运行库缺口（R-1，高）仍未解决 → 干净机 **NOT TESTED**（E-4；按要求不自行处理）。
2. 6-C 61 项未全量重跑（R-11）→ 已在 E-3 中按核心范围覆盖（见 E-3 报告）。
3. 真实模型生成、OWNED 启停、模型切换端到端未授权 → **NOT TESTED**。
4. 备份体积随份数线性增长（设计使然，已在 `VERSION.txt` 与交付文档说明）。
