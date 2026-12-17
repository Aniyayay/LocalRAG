> **【修订记录 · 2026-12-17】** 本文件 = 第一次核查（修复前，保留原文，见下方「原文（2026-12-15 第一次核查，修复前）」） + 第二次核查（修复后，见文末「八、D-1/D-2 修复后复核（2026-12-17）」）。
> 第一次核查判定：A=PASS、B=PARTIAL（B3 实测 FAIL = 缺陷 D-1；B5 = 缺陷 D-2）。
> 第二次核查判定：**A=PASS、B=PASS**（D-1、D-2 已修）→ 满足「A、B 全部 PASS 才继续 E-3」的闸门。
> 原始证据与问题记录全部保留，未覆盖、未删除。

---

# 原文（2026-12-15 第一次核查，修复前）
# PHASE 6-E-2 收尾只读核查报告（备份递归 + 升级前备份流程）

- 日期：2026-12-15 22:35–22:40
- 执行方式：**单代理顺序执行**，未创建子代理，未恢复旧工作流 B/C
- 核查方式：**只读**（阅读 `data-guard.ps1`、`VERSION.txt`、`backup-data.bat`、启动器备份动作）+ **隔离验证**（`.tmp\phase-6-e-2-final-check\`，未对正式数据做任何测试性备份或清理）
- 结论：**A = PASS**；**B = PARTIAL**（B3 实测 FAIL、B5 部分满足）→ 按"两项均 PASS 才继续 E-3"的闸门，**E-3 未开始**，等待确认后先做最小修复
- 隔离验证脚本：`.tmp\phase-6-e-2-final-check\check-e2-final.ps1`（8,862 B / 124 行，可重跑；结果 PASS=15 / FAIL=1，该 1 项 FAIL 即为下述缺陷 D-1 的证据）
- 保护复核：正式库 `5F68915E…` 未变、正式 uploads 2 文件未变、便携包 24,131 文件未变（jar `6CA78B50…`、启动器 `A4DAFBBA…`、`data-guard` `58227BE6…`、`VERSION.txt` `78371112…`、`backup-data.bat` `3EE5D43F…` 全部与 E-2 结束时一致）、无 LocalRAG 进程残留、8001/8002/8080/8081 空闲、Ollama PID 3960 存活（`/api/version`=0.40.21，**全程未操作**）

---

## 一、判定汇总

### A. 备份递归问题（`Invoke-DataBackup`）

| # | 检查项 | 判定 | 证据摘要 |
| --- | --- | :-: | --- |
| A1 | 备份源是否为整个 `data\` | **PASS** | 代码：`Get-ChildItem -LiteralPath $DataDir -Recurse -File`；实测隔离 data（`localrag.db` + `uploads\doc-a\note.txt`）每次均备份 2 个文件 |
| A2 | 备份目标是否为 `data\backup\<时间戳>\` | **PASS** | 实测 3 次目标：`data-a\backup\20261215-223740-run1`、`…223741-run2`、`…223742-run3` |
| A3 | 是否排除当前备份目标及历史 `backup` 目录 | **PASS** | 代码用前缀过滤 `data\backup\`；实测任一备份内均无 `backup` 子目录，manifest 中也不含 `backup\` 路径 |
| A4 | 第 2、3 次备份是否会复制之前的备份 | **PASS** | 实测 3 次文件数恒为 2；每份备份内容完全一致（`localrag.db` + `uploads\doc-a\note.txt` + `manifest.txt`） |
| A5 | manifest 是否只记录本次备份内容 | **PASS** | 每份 manifest 均为 `# 文件数: 2` + 2 条 SHA-256 记录，无历史备份条目 |
| A6 | 是否存在备份目录嵌套或体积不断膨胀风险 | **PASS（附注）** | 无嵌套；3 次备份体积完全相同（各 41,441 B，相差 0）；备份合计 124,323 B ≈ 3.03 × data（线性 = 3 份拷贝）。**属设计使然**：不自动删除旧备份，长期需用户自行清理（记为附注 N-1） |

**A 组结论：PASS**（12 项断言全部通过）。

### B. 升级前备份流程（`VERSION.txt` + `backup-data.bat` + 启动器）

| # | 检查项 | 判定 | 证据摘要 |
| --- | --- | :-: | --- |
| B1 | 是否明确要求替换便携包文件前备份 `data\` | **PASS** | `VERSION.txt`：「升级流程：① 先运行 backup-data.bat 备份 data\（备份到 data\backup\<时间戳>\）；② 只替换 app\ 与 runtime\（必要时替换入口 bat）；③ 绝不覆盖 data\、config\、logs\。」 |
| B2 | 是否说明 `config\` 需要保留 | **PASS** | 同上第 ③ 条明确列出 `config\`；启动器本身从不写配置（只 Java 写） |
| B3 | 备份失败时是否能阻止后续升级覆盖 | **FAIL（缺陷 D-1）** | 实测：让 stub 启动器以退出码 1 结束（模拟备份失败），`backup-data.bat` 的 `$LASTEXITCODE` 仍为 **0**（bat 内为 `start "" … backup` + `exit /b 0`，退出码被丢弃、无 `errorlevel` 检查、无暂停提示）。启动器侧虽有 `return 1` 与「数据备份失败，已停止」文案，但**双击入口不传播失败信号，也无任何机制阻止操作者继续覆盖程序文件** |
| B4 | 双击 `backup-data.bat` 是否能正确定位便携根目录 | **PASS** | 隔离根路径含**空格与中文**（`.tmp\phase-6-e-2-final-check\便携 测试 根\`）实测：stub 记录 `Action=backup`、`PSScriptRoot=…\便携 测试 根\app\launcher`、`Root=…\便携 测试 根`（未截断）；缺少启动器分支输出 `[FAIL] 找不到启动器：…` 且 `$LASTEXITCODE=1`（该分支可阻止后续动作） |
| B5 | 是否明确说明备份成功不等于数据库迁移成功 | **PARTIAL（缺陷 D-2）** | 包内三处文案（`VERSION.txt`、bat 注释、启动器成功提示「已备份 N 个文件（逐文件 SHA-256 校验通过，含 manifest.txt）；旧备份未被删除」）**均未**出现"备份成功 ≠ 数据库迁移成功"的明确表述；不过**没有任何误导**（见 B6） |
| B6 | 是否避免误导用户认为软件具有自动迁移或自动回滚能力 | **PASS** | 包内文案只描述"备份 + 替换 app\/runtime\"，未声称自动迁移；启动器 `too-new`/`invalid` 分支明确打印「本程序不会自动迁移数据库，已停止启动」「本程序不会覆盖或迁移该文件」；代码里的"回滚"仅指启动失败时回收本次启动的进程，不面向用户宣称数据回滚 |

**B 组结论：PARTIAL**（B1/B2/B4/B6 PASS，B3 FAIL，B5 PARTIAL）。

---

## 二、缺陷与最小修复方案（**未实施，等待确认**）

> 两处缺陷都只涉"失败信号传播"与"文案完整性"，**不影响备份数据本身的正确性**（A 组 12 项全过），也不涉及用户数据风险。修复范围仅 2 个文件（`backup-data.bat`、`VERSION.txt`），可选再加启动器 1 行提示。

### D-1（对应 B3，实测 FAIL）：`backup-data.bat` 不传播备份失败的退出码

**实际问题**：`backup-data.bat` 用 `start "" powershell.exe … -File "%PS1%" backup` 异步启动后立刻 `exit /b 0`。后果：
1. 备份失败时，批处理退出码仍为 0，脚本/自动升级流程无法察觉；
2. 没有 `errorlevel` 检查与暂停提示，操作者若没看到状态窗口里的红色 `[FAIL]` 就可能继续覆盖程序文件。

**最小修复（只改 `LocalRAG-Portable\backup-data.bat`，保持其余分支/编码一致）**：改为同步执行并传播退出码：

```bat
@echo off
chcp 65001 >nul
setlocal
title LocalRAG
set "PS1=%~dp0app\launcher\localrag.ps1"
if not exist "%PS1%" (
  echo [FAIL] 找不到启动器：%PS1%
  pause
  exit /b 1
)
rem 升级前备份 data\ 到 data\backup\<时间戳>\（逐个文件 SHA-256 校验，不删除任何旧备份）
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%PS1%" backup -Headless
if errorlevel 1 (
  echo [FAIL] 数据备份失败：请勿继续替换程序文件（详见上面输出与 logs\ 目录）
  pause
  exit /b 1
)
echo [OK] 数据备份完成；注意：备份成功只代表数据已复制，不代表数据库结构已迁移（本程序不做自动迁移）
pause
exit /b 0
```

说明：`-Headless` 使启动器把状态行直接打印到本控制台（不再弹 WinForms 窗口），批处理因此能拿到真实退出码（`Invoke-DataBackupAction` 失败返回 1、成功返回 0）。影响面：仅双击体验从"弹窗"变为"控制台输出 + 按任意键退出"；`start.bat`/`stop.bat` 不受影响。

### D-2（对应 B5，PARTIAL）：缺少"备份成功 ≠ 数据库迁移成功"的明确表述

**最小修复（只改文案，2 处）**：
1. `LocalRAG-Portable\VERSION.txt` 增加一行注释：
   `# 注意：备份成功只代表 data\ 已复制，不代表数据库结构已迁移；本程序不做自动迁移，也不做自动回滚`
2. `LocalRAG-Portable\app\launcher\localrag.ps1` 的 `Invoke-DataBackupAction` 成功提示追加一句（约 1 行）：
   `Say '提示：备份成功只代表数据已复制，不代表数据库结构已迁移；本程序不做自动迁移' 'warn'`

> 若希望**完全不动启动器**，只做 1) + D-1 中的 bat 提示行，也能满足 B5（两处明确说明）。

---

## 三、核查用隔离证据（可复现）

| 证据 | 位置 | 说明 |
| --- | --- | --- |
| 核查脚本 | `.tmp\phase-6-e-2-final-check\check-e2-final.ps1` | 124 行；A 组 12 项 + B 组 4 项断言；结果 **PASS=15 / FAIL=1**（FAIL 项即 D-1） |
| A 组数据目录 | `.tmp\phase-6-e-2-final-check\data-a\` | 隔离 data：`localrag.db`（40,960 B，取自 E-2 备份）+ `uploads\doc-a\note.txt`（21 B）；备份 3 份位于 `data-a\backup\` |
| B 组隔离根 | `.tmp\phase-6-e-2-final-check\便携 测试 根\` | `backup-data.bat`（便携包原件拷贝）+ stub 启动器；路径含空格与中文 |
| 缺启动器分支根 | `.tmp\phase-6-e-2-final-check\无启动器 根\` | 仅 `backup-data.bat`；输出 `bat-out3.txt`（284 B） |
| stub 启动器模板 | `.tmp\phase-6-e-2-final-check\stub-template.ps1` | 记录 `Action/PSScriptRoot/Root/ExtraArgs` 并按其 `stub-exitcode.txt` 返回退出码 |

隔离说明：以上均不触及 `LocalRAG-Portable\data\`（该目录当前 0 文件）、正式库 `data\localrag.db`、正式 uploads、`config\`（两个位置均不存在）。

---

## 四、闸门判定与下一步

| 检查 | 判定 | 是否满足"继续 E-3"的前置 |
| --- | :-: | :-: |
| A 备份递归问题 | **PASS** | 满足 |
| B 升级前备份流程 | **PARTIAL**（D-1 FAIL、D-2 PARTIAL） | **不满足** |

按指令「若发现缺陷：先报告实际问题和最小修复方案；不擅自修改正式便携包；等待我确认后再修复。若两项均 PASS，继续 E-3」：
- **本次未修改** `LocalRAG-Portable\` 下任何文件（`backup-data.bat` `3EE5D43F…`、`VERSION.txt` `78371112…`、`localrag.ps1` `A4DAFBBA…` 与核查前一致）；
- **E-3 核心功能回归未开始**（未启动任何 Java/Python 服务，未上传/删除任何文档，未调用 `/api/ollama/*`，未触碰 Ollama）。

**等待确认（二选一）**：
1. **同意按上文最小修复**（改 `backup-data.bat`；`VERSION.txt` 加 1 行；可选：启动器加 1 行提示）→ 修完复测 A/B 两组（预计 A 仍 PASS、B 全 PASS）→ 立刻继续 E-3 核心功能回归并产出 E-3 两份报告；
2. **判定该缺陷可接受（不改包）**，直接开始 E-3（我会在 E-3 报告中把 B3/B5 如实记为已知缺口）。

---

## 五、附注（非缺陷，但建议知晓）

- **N-1（备份体积线性增长）**：每份备份 ≈ 一份 `data\`（当前 40 KB 级；若用户上传大量文档则同步放大）。按 E-2-4 要求"不删除旧备份、不限制份数"，此行为是有意设计；建议在交付文档提醒"长期使用需自行清理 `data\backup\` 旧份"（工作流 C 的草稿已有"可清空 `logs\`/`tmp\`"提示，可补 `data\backup\` 说明）。
- **N-2（`Invoke-DataBackup` 的遍历成本）**：`Get-ChildItem -Recurse` 会先遍历 `data\backup\` 再过滤，备份份数很多时略增耗时（功能不受影响）。
- **N-3（`$_.FullName -ieq $backupRoot` 冗余判断）**：该子句永假（文件路径 vs 目录路径），无害；真正生效的是 `data\backup\` 前缀过滤（A3 已实测）。
- **N-4（B4 缺启动器分支的 `pause`）**：在非交互场景（stdin 重定向）下立即返回，实测 `$LASTEXITCODE=1`；面向用户双击时会等待按键，符合预期。

---

## 六、本次实际执行 vs 历史证据 vs 未执行

| 类别 | 内容 |
| --- | --- |
| **本次实际执行（新证据）** | 阅读 `data-guard.ps1`/`VERSION.txt`/`backup-data.bat`/启动器备份动作；隔离 data 连续 3 次备份（12 项断言）；stub 启动器 + 隔离根 3 次 `backup-data.bat` 调用（4 项断言，含退出码实测）；受保护对象与环境复核 |
| **复用的历史证据** | E-2 的 `data-guard` 单测 30 项与集成验证 61 项（作为基线，不当作本次通过证据）、E-2 报告中的文件 SHA（本次全部重新测量核对） |
| **本轮未执行（NOT TESTED）** | E-3 核心功能回归的全部测试项（启动/停止、文档管理、问答、设置页面、数据保护集成）；真实 Ollama 生成；中文路径启动；干净 Windows 验收 |

---

## 七、遗留风险（截至本报告）

1. **D-1**：备份失败信号不可被脚本捕获（本报告已给最小修复）。
2. **D-2**：缺少"备份成功 ≠ 迁移成功"明确文案。
3. VC++ 运行库缺口（R-1，高）仍未解决，干净机行为 **NOT TESTED**。
4. 6-C 61 项未全量重跑（R-11），中文路径未实测（R-14）。
5. 真实 Ollama OWNED 启停、模型切换端到端未获授权 → **NOT TESTED**。

---

## 八、D-1/D-2 修复后复核（2026-12-17，第二次核查）

### 8.1 修复内容与 SHA（仅修改 2 个文件；未改启动器）

| 文件 | 修复前 | 修复后 | 改动 |
| --- | --- | --- | --- |
| `LocalRAG-Portable\backup-data.bat` | 421 B / `3EE5D43FD4D1619FEBA7B12E9537B68F987DC3767725659CB3D80AF8BA9B0ADC` | **1,226 B / 26 行 / `9632DE6E23CE38F74A5BC5901B03B7D8C648BEDE0780D616726E1068D77547EF`** | 去掉 `start ""` 异步启动；改为同步 `powershell.exe … -File "%PS1%" backup -Headless`；新增 `if errorlevel 1` 分支（`echo [FAIL] 数据备份失败：请勿继续替换程序文件` + `pause` + `exit /b 1`）；成功分支 `[OK]` + 「备份成功只代表数据已复制，不代表数据库结构已经迁移；本程序不执行自动数据库迁移」+ `pause` + `exit /b 0` |
| `LocalRAG-Portable\VERSION.txt` | 423 B / `78371112A7A9655801407A4283A43C1D78A2FA15721CFD40C11E89E644602D4F` | **1,747 B / 22 行 / `0F847493B88959E8C35FE14FD1F7DE002A016CC1FF6C4E4B86C4E1E95534706F`** | 新增「升级步骤 ①–⑤」「重要区别：备份成功不等于数据库迁移成功」「旧备份管理」三段说明；原有键 `app_version`/`schema_user_version_max` 等**保持不变** |

未改动：`localrag.ps1` `A4DAFBBA…`、`data-guard.ps1` `58227BE6…`、`jar` `6CA78B50…`、`start.bat`/`stop.bat`、`runtime\`、`backend\`、`models\`。修复前两个文件已备份到 `.tmp\phase-6-e-2-fix-backup\`（`backup-data.bat.orig`、`VERSION.txt.orig`）。

### 8.2 D-1 复核（`backup-data.bat` 退出码传播）

验证脚本 `.tmp\phase-6-e-2-fix-test\fix-verify.ps1`（隔离根：`便携 根 空格\`、`故障 模拟 根\`、`无启动器 根\`，含中文与空格；用 runner `run-bat.ps1.bat` 同步 `call` 并把 `%errorlevel%` 写入文件；不触碰正式数据）：

| 项 | 修复前（第一次核查） | 修复后（本次实测） | 判定 |
| --- | --- | --- | --- |
| D1-1 正常备份 | 未单测 bat 正常路径 | `$LASTEXITCODE=0`；输出 `[OK] 数据备份完成…`；生成 `data\backup\<时间戳>\`（含 `localrag.db`、`uploads\测试文档\示例.txt`、`manifest.txt`，db SHA 与源一致） | **PASS** |
| D1-2 备份失败（stub 返回 1） | bat 返回 **0**（缺陷 D-1） | bat 返回 **1** | **PASS** |
| D1-3 失败提示 | 异步启动，bat 控制台无提示 | 输出 `[FAIL] 数据备份失败：请勿继续替换程序文件`，且**不含** `[OK]` | **PASS** |
| D1-4 启动器缺失 | — | 输出 `[FAIL] 找不到启动器：…`，返回 **1** | **PASS** |
| D1-5 中文与空格路径 | 已验证（旧 bat） | stub 记录 `Action=backup`、`PSScriptRoot=<root>\app\launcher`、`Root=<root>`（路径含「故障 模拟 根」未截断） | **PASS** |
| D1-6 无异步提前返回 | **FAIL**（`start ""` 立即返回） | stub 内 `Start-Sleep 1.5s`；bat 实测耗时 **1.84 s** 才返回 → 确认为同步执行 | **PASS** |

### 8.3 D-2 复核（`VERSION.txt` 文案）

| 项 | 判定 | 证据（文件原文关键词） |
| --- | :-: | --- |
| D2-1 升级步骤完整 | **PASS** | 含 ①–⑤：`① 升级前必须先运行 backup-data.bat…` / `② 备份失败…不得继续替换任何程序文件…` / `③ 只替换 app\ 与 runtime\…` / `④ 必须保留原有的 data\ 与 config\ 与 logs\…` / `⑤ 升级后可启动验证…status=READY` |
| D2-2 备份失败停止升级明确 | **PASS** | 「如果备份失败（提示 [FAIL] 或退出码非 0），不得继续替换任何程序文件；请先排查并重新备份成功后再升级」；bat 失败分支同义 |
| D2-3 备份≠迁移明确 | **PASS** | 「【重要区别：备份成功不等于数据库迁移成功】…它不会修改数据库结构，也不代表数据库已被升级到新版本的结构」；bat 成功提示「不代表数据库结构已经迁移」 |
| D2-4 data/config 保留明确 | **PASS** | 「必须保留原有的 data\ 与 config\ 与 logs\，绝不覆盖、不删除」 |
| D2-5 不自动迁移 & 旧备份自管 | **PASS** | 「本程序不执行自动数据库迁移…不会修改、覆盖或迁移数据库文件」；「data\backup\ 下的旧备份不会自动删除，也不限制保留份数；请自行管理磁盘空间」 |
| D2-6 原键保留 | **PASS** | `app_version=0.3.0-e2`、`schema_user_version_max=1`、`built_at`、`launcher_rev`、`java_bom_fix` 均在 |

### 8.4 E-2 A/B 最终判定（第二次核查）

| 检查 | 修复前 | 修复后（本次实测） | 最终判定 |
| --- | :-: | --- | :-: |
| A 备份递归问题（`Invoke-DataBackup`） | PASS | 在隔离 data 重新连续备份 3 次：每次 `Files=2`、三份体积完全相同（各 41,438 B）、无 `backup` 嵌套、manifest 均只记 2 个文件、源数据 SHA 未变 → 8 项断言全过 | **PASS** |
| B 升级前备份流程（`VERSION.txt`+`backup-data.bat`+启动器） | PARTIAL（B3 FAIL、B5 PARTIAL） | B1/B2 由 D2-1/D2-4 覆盖；**B3** bat 返回非零 + 明确提示 + VERSION.txt 要求停止升级；**B4** 含中文空格路径定位正确；**B5** 两处文案明确"备份≠迁移"；**B6** 明确不执行自动迁移 | **PASS** |

**验证结果汇总：`fix-verify.ps1` → PASS=41 / FAIL=0**（D-1 18 项、D-2 10 项、A 组 8 项、B 组 5 项）。日志：`.tmp\phase-6-e-2-fix-test\fix-verify.log`（9,020 B）。

### 8.5 保护复核（修复与测试全程）

| 对象 | 结果 |
| --- | --- |
| 正式库 `data\localrag.db` | 1,060,864 B / `5F68915ECBECBF1B…` **未变** |
| 正式 `data\uploads\` | 2 个文件（`<示例文档A>.docx`、`<示例文档B>.docx`）**未变** |
| 正式配置 / 便携配置 | 两处 `config\` 均**不存在**（未被创建） |
| 便携包 | 24,131 → **24,131 文件**（仅 2 个文件内容变更：`backup-data.bat`、`VERSION.txt`） |
| 便携 `data\` | 仍为 0 文件（未写入） |
| `localrag.ps1` / `data-guard.ps1` / jar | `A4DAFBBA…` / `58227BE6…` / `6CA78B50…` **未变**（本次未改启动器） |
| Ollama | 当前 PID **18740**（`ollama app` 13000，启动时间 2026-12-17 12:35，属**用户侧重启**，非本任务触发；`/api/version`=0.40.21）；**本次未对 Ollama 发出任何请求之外的写操作**，未启停、未改配置 |
| 端口 / 进程 | 8001、8002、8081 空闲；**8080 被第三方 `steamwebhelper`（PID 21316，启动 09:45）占用**（与本项目无关，未处理）；无 LocalRAG 的 java/python 残留进程 |

> 说明：第一次核查记录的 Ollama PID 为 3960，本次为 18740（进程重启所致），两者均只作"用户已有实例"的现状记录，不参与任何判定。

### 8.6 修订后结论

- **A = PASS、B = PASS** → 满足闸门，**允许并已继续 PHASE 6-E-3**（见 `PHASE-6-E-3-IMPLEMENTATION-REPORT.md` / `PHASE-6-E-3-TEST-REPORT.md`）。
- D-1、D-2 均已在**只改 2 个文件**的最小范围内修复，未修改启动器，未触碰任何用户数据。