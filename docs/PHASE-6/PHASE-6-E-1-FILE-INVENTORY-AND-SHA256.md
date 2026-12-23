# PHASE 6-E-1 文件清单与 SHA-256

- 阶段：**PHASE 6-E-1（部署问题修复：R-4 启动器空格路径引用、R-6 配置 BOM、R-1 VC 运行库诊断）**
- 原始执行时间：**2026-12-15**（单代理顺序执行）
- 本报告编写时间：**2026-12-17**（文档工程补齐）
- **本报告性质（重要）**：**补写报告**。`PHASE-6-E-1-COORDINATOR-PAUSE-SNAPSHOT.md` §2.5 第 7 项曾计划产出 4 份 E-1 报告，实际只产出了实施报告与测试报告，**本文件补上计划中的文件清单**（第 4 份 `PHASE-6-E-1-WORKSTREAM-STATUS.md` 未单独成文，原因见 §6）。
- 数据来源与可信度说明：
  - 「E-1 报告记录值」一列来自 `PHASE-6-E-1-IMPLEMENTATION-REPORT.md` §六（2026-12-15 实测）；
  - 「本次只读复算值」一列是 **2026-12-17 13:5x 对现存文件重新计算的 SHA-256**（只读哈希，未执行、未修改任何文件）；
  - 两列一致 → 说明这些文件自 E-1 之后**没有再被改动**；
  - 已被覆盖的旧版本（如 `AC33D74B…` 原启动器、`C6821B1B…` 旧 jar）**不编造现存值**，只保留报告记录值，并在备注里注明"已被 E-2 覆盖"。

---

## 1. 正式产物（仓库内，E-1 修改 / 新建）

| 文件 | 改动前（E-1 记录） | E-1 改动后 | 本次只读复算 | 一致 |
| --- | --- | --- | --- | :--: |
| `java-backend\src\main\java\com\localrag\service\OllamaConfigStore.java` | 20,191 B / 457 行 / `48499805DEDE0D1BF3E5A576F6C71A900A433F7C0C78A0A1102C6F12A3AA070D` | **20,832 B / 473 行 / `D20CE9B91FD552D86A488EDFF14FD5DCA82861193626EAB41FD27BCE672AF6AE`** | 20,832 B / `D20CE9B91FD552D86A488EDFF14FD5DCA82861193626EAB41FD27BCE672AF6AE` | ✔ |
| `java-backend\src\test\java\com\localrag\service\OllamaConfigStoreBomTest.java`（新建） | — | **5,487 B / 121 行 / `FB7AF8FC98206D619D647EF7A51567D3E5F2FE5A7C4B9FD0C8F283F1F42337B2`** | 5,487 B / `FB7AF8FC98206D619D647EF7A51567D3E5F2FE5A7C4B9FD0C8F283F1F42337B2` | ✔ |

改动性质：`OllamaConfigStore` 在读取配置的三处入口剥掉 UTF-8 BOM（R-6 修复）；新增 5 项 JUnit 覆盖（`mvn -o -B test` → 357 / 0 失败 / 1 跳过）。

## 2. E-1 交付物（隔离工作副本内的启动器 → 后在 E-2 装入便携包）

| 文件 | 改动前 | E-1 产出 | 本次只读复算 | 一致 |
| --- | --- | --- | --- | :--: |
| `.tmp\phase-6-e-1-workspace\patched\localrag.ps1` | 55,338 B / 1,125 行 / `AC33D74BE11830A0FAD1C99DC7D47FF7E92BE3B98D4E9DEF4A925B0C94241B10` | **57,839 B / 1,144 行 / `6207D3D86A87A2BB33A5C74DEFDDD7E832053FE05532A2B943DD4247C096210F`** | 57,839 B / `6207D3D86A87A2BB33A5C74DEFDDD7E832053FE05532A2B943DD4247C096210F` | ✔ |
| `.tmp\phase-6-e-1-workspace\patched\localrag.ps1.orig`（原样备份） | — | 55,338 B / `AC33D74B…` | 55,338 B / `AC33D74BE11830A0FAD1C99DC7D47FF7E92BE3B98D4E9DEF4A925B0C94241B10` | ✔ |
| `.tmp\phase-6-e-1-workspace\patched\ollama-lifecycle.ps1`（原样副本，未改） | — | 19,096 B / `5920D64B…` | 19,096 B / `5920D64B91CE7FC919F48F6BA16D7F1075B1185E393C2713F1F7FD2F3BB086F6` | ✔ |

**安装到正式便携包的版本（由 6-E-2 完成）**：

| 文件 | E-1 时的便携包版本 | E-2 安装后（当前） | 本次只读复算 | 一致 |
| --- | --- | --- | --- | :--: |
| `LocalRAG-Portable\app\launcher\localrag.ps1` | 55,338 B / `AC33D74B…`（6-D-4 版） | **59,416 B / 1,177 行 / `A4DAFBBAB1E3CE50AC9B0D406F452BD9C8803EB3777113E1897E000A232D65A9`**（E-1 引用修复 + E-2 数据保护钩子） | 59,416 B / `A4DAFBBAB1E3CE50AC9B0D406F452BD9C8803EB3777113E1897E000A232D65A9` | ✔ |
| `LocalRAG-Portable\app\java\localrag-backend-0.1.0.jar` | 36,989,757 B / `C6821B1B…`（6-D-4 版，不含 BOM 修复） | **36,989,638 B / `6CA78B50B939ECBB51F7FA1502FEAAA8BE28599805FA6D10948A49CB69E770FF`**（含 BOM 修复的 `clean package` 重打包） | 36,989,638 B / `6CA78B50B939ECBB51F7FA1502FEAAA8BE28599805FA6D10948A49CB69E770FF` | ✔ |

> 说明：**E-1 自身没有覆盖正式便携包**（授权要求全部修改在隔离工作副本进行），`AC33D74B…` 与 `C6821B1B…` 这两个旧版本文件已被 E-2 覆盖，故不存在现存文件可复算。

## 3. 隔离工作区（`.tmp\phase-6-e-1-workspace\`，E-1 证据，保留未清理）

**验证脚本与证据（E-1 新建 / 修改）**

| 文件 | 字节 | 本次只读复算 SHA-256 | 说明 |
| --- | ---: | --- | --- |
| `scripts\01-setup-workspace.ps1` | 4,418 | `97F6496C74A1E8D95F4531EBE52EF7D7EA4DB1F10DFAD14B7071E1FE041FC3BF` | 工作区搭建（幂等） |
| `scripts\02-launcher-cycle.ps1` | 14,754 | `03E03D6BE992850193D853B57AABB2CD285463A9D8F21F23B1870D0C0504922D` | 启动→检查→停止驱动脚本（E-1 内修正 `$home` 只读变量与 HTML 读取） |
| `scripts\run-launcher-wrapper.ps1` | 776 | `5557E99B34B61592ACDBF1781F3F1D6A881FF08EB6B0ADA8498572DB08CFCF4B` | 取真实退出码的包装脚本 |
| `evidence\baseline-hashes.txt` | 304 | `C97E743EF6675A38D4B940E5639AFD4ECAE83A9EF587D8EEEAFBE20771AB9486` | 基线哈希留档 |
| `tests\ollama-lifecycle-mock-tests.ps1` | 13,168 | `8F71144CB84076A9A7003A96318E6C844DA81D72B0FB59290800A57A3BF7697D` | mock 单测副本（改路径） |
| `tests\verify-ownership-scenario3.ps1` | 9,492 | `8525F565CC3A8214B19CDCC50196EE71B328BCED777EF2905D2A625523F748B6` | 占位进程归属验证副本（改路径） |
| `test-output\repro-orig-space-summary.txt` | 1,971 | `D14D175267A9731F6CD70E3B82A6D8D8C0B8266A53347A28BFC37C90ABD24888` | **R-4 复现证据**（`FAILED` / `lastError=Java 未就绪`） |

**隔离测试根**（两个根各 4 件与修复后验证产物，未逐一立档，均可复算）：

| 目录 | 关键文件 | 字节 | SHA-256 |
| --- | --- | ---: | --- |
| `test root 含空格\` | `app\launcher\localrag.ps1` | 57,839 | `6207D3D8…`（修复版） |
| `test root 含空格\` | `config\localrag.properties` | 114 | `E0EE1F6828D81A5D0530CC64521FC2D7B6DD484CA527846D99AD885B5B6DCDAA` |
| `test root 含空格\` | `data\localrag.db` | 40,960 | `07CFC2B2172631244C6E05B0CF6C3062B77ACC54E9374E05C6A141C3B0B7BAF4` |
| `test-root-plain\` | `app\launcher\localrag.ps1` | 57,839 | `6207D3D8…`（同修复版） |
| `test-output\fix-space-summary.txt` | 修复后含空格路径一轮汇总 | 4,071 | `3CFF0B78C4C1B79FFA9D1AE295AE06A20F7D49522FC1656E25CFE0D6C073D036` |
| `test-output\fix-plain-summary.txt` | 修复后无空格路径一轮汇总 | 4,043 | `EF29DD31CA49AB9195CA357E37AF3A1240AF1A8F6570CE2ADDA9CC7A596E131D` |

> 上述两个测试根是**隔离根**（`runtime\` / `app\java\` / `app\python\` 用目录联接指向便携包），其 `data\localrag.db` 为 40,960 B 的测试库，**与正式库（1,060,864 B）无关**。

## 4. E-1 未改动清单（复核一致）

| 对象 | E-1 记录值 | 本次只读复算 | 一致 |
| --- | --- | --- | :--: |
| `LocalRAG-Portable\app\launcher\localrag.ps1` | E-1 期间未改（`AC33D74B…`） | 现为 E-2 安装后的 `A4DAFBBA…`（非 E-1 改动） | — |
| `LocalRAG-Portable\app\launcher\ollama-lifecycle.ps1` | `5920D64B…` | `5920D64B91CE7FC919F48F6BA16D7F1075B1185E393C2713F1F7FD2F3BB086F6` | ✔ |
| `java-backend\src\main\resources\schema.sql` | `17AD25DA…` | 1,502 B / `17AD25DA3FF4E816CEA1BC828D0DF84659672AA2EB855053DDBF35234392F9C2` | ✔ |
| 正式数据库 `data\localrag.db` | `5F68915E…` | 1,060,864 B / `5F68915ECBECBF1B726FD4EC7AD64C71E213D33262A3C025B883AD20887108CF` | ✔ |
| 便携 `config\` | 不存在 | 仍不存在 | ✔ |
| `backend\`、`frontend\src\`、`java-backend` 其它源码 | 未改 | 未改（本清单范围内未发现差异） | ✔ |

## 5. 与 E-0 / E-2 清单的关系

- `PHASE-6-E-0-PORTABLE-INVENTORY-AND-SHA256.md`（2026-12-15）记录的是 **E-1 / E-2 之前**的便携包状态（启动器 `AC33D74B…`、jar `C6821B1B…`）；
- `PHASE-6-E-2-PORTABLE-INVENTORY-AND-SHA256.md`（2026-12-15 22:21）记录的是 **E-1 修复装入后**的状态（启动器 `A4DAFBBA…`、`data-guard.ps1` `58227BE6…`、jar `6CA78B50…`）；
- 本清单补的是 **E-1 这个阶段自身**的产物边界（改了什么、没改什么、证据在哪），三者是同一时间线的三个采样点，**数值差异均有解释，不构成矛盾**。

## 6. 关于计划中的第 4 份 E-1 报告

`PHASE-6-E-1-COORDINATOR-PAUSE-SNAPSHOT.md`（2026-12-15 21:10）曾列出 4 份待写报告：
`-IMPLEMENTATION-REPORT.md`、`-TEST-REPORT.md`、`-FILE-INVENTORY-AND-SHA256.md`、`-WORKSTREAM-STATUS.md`。

实际情况：

| 计划报告 | 现状 | 说明 |
| --- | --- | --- |
| `-IMPLEMENTATION-REPORT.md` | 已产出 | 2026-12-15 |
| `-TEST-REPORT.md` | 已产出 | 2026-12-15 |
| `-FILE-INVENTORY-AND-SHA256.md` | **本次补齐（本文件）** | 2026-12-17 |
| `-WORKSTREAM-STATUS.md` | **不单独成文** | 暂停快照之后 6-E 改为**单代理顺序执行**，"并行工作流 A/B/C" 的协调关系已结束，E-1 的完成状态由 `-IMPLEMENTATION-REPORT.md` §一"结论摘要"直接承载；再补一份工作流状态汇报只会重复该表 |

## 7. 结论

- E-1 的正式产物只有 **2 个文件**（1 个源码修改 + 1 个新增测试），其余全部为隔离工作区内的验证脚本与证据；
- 正式便携包在 E-1 期间**未被修改**，E-1 的启动器交付物经 E-2 装入后成为 `A4DAFBBA…`；
- 本次只读复算逐个核对了 §1 / §2 / §3 / §4 中**全部现存文件**（2 个源码/测试文件、5 个工作区脚本与证据、整个工作区 83 个文件、便携包 2 个产物、`schema.sql` 与正式库），**SHA-256 全部与报告记录一致，无不一致项**。

`© 2026 Aniyayay | LocalRAG`
