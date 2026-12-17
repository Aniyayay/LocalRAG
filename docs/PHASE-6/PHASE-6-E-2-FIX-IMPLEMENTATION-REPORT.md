# PHASE 6-E-2 最小缺陷修复实施报告（D-1 / D-2）

- 日期：2026-12-17
- 方式：**单代理顺序执行**，未创建子代理，未恢复旧工作流 B/C
- 授权范围：仅修 D-1（`backup-data.bat` 丢失备份失败退出码）与 D-2（升级文档缺少"备份成功 ≠ 数据库迁移成功"说明）
- 结论：**两项均已修复 → E-2 A/B 复核均为 PASS → 满足闸门，已继续 PHASE 6-E-3**（详见 E-3 两份报告）
- 未触碰：`localrag.ps1`（未改启动器）、`data-guard.ps1`、jar、`start.bat`/`stop.bat`、`runtime\`、`backend\`、`models\`、正式数据、`config\`、Ollama

---

## 一、修复前检查（与核查报告一致，无冲突）

| 文件 | 期望 SHA（核查报告） | 实测 SHA | 一致 |
| --- | --- | --- | :-: |
| `backup-data.bat` | `3EE5D43F…` | `3EE5D43FD4D1619FEBA7B12E9537B68F987DC3767725659CB3D80AF8BA9B0ADC` | ✔ |
| `VERSION.txt` | `78371112…` | `78371112A7A9655801407A4283A43C1D78A2FA15721CFD40C11E89E644602D4F` | ✔ |
| `app\launcher\localrag.ps1` | `A4DAFBBA…` | `A4DAFBBAB1E3CE50AC9B0D406F452BD9C8803EB3777113E1897E000A232D65A9` | ✔ |
| `app\launcher\data-guard.ps1` | `58227BE6…` | `58227BE6C8A3D5503037EEF5311E35BA80630633547E6A4F1FD239A56FAFB079` | ✔ |
| `app\java\localrag-backend-0.1.0.jar` | `6CA78B50…` | `6CA78B50B939ECBB51F7FA1502FEAAA8BE28599805FA6D10948A49CB69E770FF` | ✔ |

- 便携包文件数：24,131（与 E-2 结束时一致）；无 java / 无 LocalRAG-python 进程占用待修改文件；8001、8002、8081 空闲（**8080 被第三方 `steamwebhelper` PID 21316 占用**，与本项目无关，未处理）。
- 修复前备份：`.tmp\phase-6-e-2-fix-backup\backup-data.bat.orig`、`VERSION.txt.orig`（与修复前 SHA 一致）。

---

## 二、D-1 修复：`backup-data.bat` 退出码传播

| 项 | 值 |
| --- | --- |
| 文件 | `LocalRAG-Portable\backup-data.bat` |
| 修复前 | 421 B / 12 行 / `3EE5D43FD4D1619FEBA7B12E9537B68F987DC3767725659CB3D80AF8BA9B0ADC` |
| 修复后 | **1,226 B / 26 行 / `9632DE6E23CE38F74A5BC5901B03B7D8C648BEDE0780D616726E1068D77547EF`** |
| 编码 | UTF-8 **无 BOM**、**CRLF**（与 `start.bat`/`stop.bat` 一致；`chcp 65001`） |

改动要点（对照原实现）：
1. 去掉 `start "" powershell.exe … backup` 的**异步**启动 → 改为同步 `powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%PS1%" backup -Headless`；
2. 新增 `if errorlevel 1` 分支：`echo [FAIL] 数据备份失败：请勿继续替换程序文件` → 补充排查/重试提示 → `pause` → `exit /b 1`；
3. 成功分支：`echo [OK] 数据备份完成：data\ 已复制到 data\backup\时间戳目录\…` + 「注意：备份成功只代表数据已复制，不代表数据库结构已经迁移；本程序不执行自动数据库迁移。」+ 「升级时只替换 app\ 与 runtime\（必要时替换入口 bat），绝不覆盖 data\、config\、logs\。」+ `pause` + `exit /b 0`；
4. 保留原有 `%~dp0` 路径定位、`if not exist "%PS1%"` 分支（`[FAIL] 找不到启动器` + `pause` + `exit /b 1`）、中文提示与双击体验（`pause` 便于查看结果）。
5. 未使用 `<`/`>` 等 cmd 重定向字符出现在 echo 文本中（避免被 cmd 解析为重定向），`<时间戳>` 改写为「时间戳目录」。

变更后语义：bat 的退出码 == PowerShell 备份动作的退出码（成功 0 / 失败 1），可供人工与脚本判断。

---

## 三、D-2 修复：`VERSION.txt` 升级须知

| 项 | 值 |
| --- | --- |
| 文件 | `LocalRAG-Portable\VERSION.txt` |
| 修复前 | 423 B / 10 行 / `78371112A7A9655801407A4283A43C1D78A2FA15721CFD40C11E89E644602D4F` |
| 修复后 | **1,747 B / 22 行 / `0F847493B88959E8C35FE14FD1F7DE002A016CC1FF6C4E4B86C4E1E95534706F`** |
| 编码 | UTF-8 无 BOM、CRLF |

新增三段说明（原键值全部保留）：
1. **升级步骤 ①–⑤**：① 必须先运行 `backup-data.bat`；② 备份失败（`[FAIL]` 或退出码非 0）**不得继续替换任何程序文件**，需重新备份成功后再升级；③ 只替换 `app\` 与 `runtime\`（必要时替换入口 bat）；④ 必须保留原有 `data\`、`config\`、`logs\`；⑤ 升级后可启动验证 `logs\launcher-state.json` 中 `status=READY`。
2. **重要区别：备份成功不等于数据库迁移成功** —— 备份只是复制 `data\`，不修改数据库结构；**本程序不执行自动数据库迁移**；若 schema `user_version` 高于 `schema_user_version_max`，启动器会停止启动并给出提示，**不会修改、覆盖或迁移数据库文件**；不兼容时应改用匹配版本的程序或人工处理，不要删除数据库文件。
3. **旧备份管理** —— `data\backup\` 下旧备份**不会自动删除、不限量**，需用户自行管理磁盘空间。

**未改启动器**：核查确认启动器 `backup` 成功提示「已备份 N 个文件（逐文件 SHA-256 校验通过，含 manifest.txt）；旧备份未被删除」不存在误导（未宣称迁移/回滚），故按授权不修改 `localrag.ps1`；D-2 文案由 `VERSION.txt` + `backup-data.bat` 两处承载。

---

## 四、未改动文件与保护核对

| 对象 | 结果 |
| --- | --- |
| `app\launcher\localrag.ps1` | `A4DAFBBAB1E3CE50AC9B0D406F452BD9C8803EB3777113E1897E000A232D65A9`（未变） |
| `app\launcher\data-guard.ps1` | `58227BE6C8A3D5503037EEF5311E35BA80630633547E6A4F1FD239A56FAFB079`（未变） |
| `app\java\localrag-backend-0.1.0.jar` | `6CA78B50B939ECBB51F7FA1502FEAAA8BE28599805FA6D10948A49CB69E770FF`（未变） |
| `start.bat` / `stop.bat` | `FFE3864A…` / `BBE1A07A…`（未变） |
| 便携包文件数 | 24,131（未增未减；仅 2 个文件内容变化） |
| 便携 `data\` / `logs\` / `tmp\` / `config\` | 0 文件 / 0 / 0 / 不存在（未写入） |
| 正式库 / 正式 uploads / `config\` | `5F68915E…` 未变；2 个文件未变；不存在 |
| Ollama | 当前 PID 18740（`ollama app` 13000，启动于 2026-12-17 12:35，**用户侧重启**），全程未被操作 |

---

## 五、未执行 / 局限

| 项 | 状态 | 说明 |
| --- | --- | --- |
| 修改 `localrag.ps1` | **未做**（按授权） | 现有成功提示无误导，无需改 |
| 真实模型生成 / Ollama 启停 | **未做**（未授权） | — |
| 干净 Windows 验收（VC++ 运行库） | **NOT TESTED** | 属 E-4；R-1 未处理（按要求"不得自行处理 VC++ Runtime"） |
| 自动数据库迁移 / 回滚 | **未实现**（按要求） | 本阶段仅文案与备份信号修复 |
