# PHASE 6-C 文件清单与 SHA-256

> 阶段：PHASE 6-C
> 计算时间：2026-12-13
> 算法：SHA-256（`Get-FileHash`）；路径为仓库相对路径，根为 `D:\GraduationProject\LocalRAG\`

---

## 1. 交付文件（3 个，本阶段新增）

| 路径 | 大小 | 行数 | SHA-256 |
| --- | --- | --- | --- |
| `LocalRAG-Portable\start.bat` | 546 B | 19 | `FFE3864AFA6C4AA705C2F494A800A3BE0D1E7201ABBE373F4CCBACC0C5191AA3` |
| `LocalRAG-Portable\stop.bat` | 404 B | 13 | `BBE1A07A9833DFBEB1EFDFE72298DA0C3F14B9F0F520361294C1332008B70B78` |
| `LocalRAG-Portable\app\launcher\localrag.ps1` | 36,290 B | 763 | `D87AEFBE273A337DBF9B66787AFB53CC2D3E313883E31B300B0A84B112665CBF` |

目录结构（新增部分）：

```
LocalRAG-Portable\
├─ start.bat                     ← 新增
├─ stop.bat                      ← 新增
└─ app\
   ├─ java\localrag-backend-0.1.0.jar      （6-B-3 产物，未改）
   ├─ python\                               （6-B-3 产物，未改）
   └─ launcher\                    ← 新增目录
      └─ localrag.ps1              ← 新增
```

---

## 2. 本阶段新增报告（6 个，另加本文件共 7 个）

| 路径 | 大小 | 行数 | SHA-256 |
| --- | --- | --- | --- |
| `docs\PHASE-6\PHASE-6-C-PREPARATION-AND-SCRIPT-AUDIT.md` | 8,634 B | 118 | `D51CF0A21E7DBBCA5D15074213A1ABBDF2237784B575D084F64DDC55DEE90E40` |
| `docs\PHASE-6\PHASE-6-C-IMPLEMENTATION-REPORT.md` | 13,094 B | 188 | `709B5A1DAFDA56BC051D3C05985B8F6829004E29BB4106525F73E5BD7A08EE93` |
| `docs\PHASE-6\PHASE-6-C-STEP-RECORDS.md` | 18,021 B | 223 | `2A1D0AB624C22E77AB5E43D6A9F340439076277455E24BB9DA77C5A2658E3F6D` |
| `docs\PHASE-6\PHASE-6-C-DYNAMIC-TEST-REPORT.md` | 11,840 B | 213 | `D3B5D80B90882DEF2AD6B9F30593C9B4922C54F2CB41A93D5B15255FE281AC4C` |
| `docs\PHASE-6\PHASE-6-C-FILE-INVENTORY-AND-SHA256.md`（本文件） | — | — | 本文件在写入后其内容即固定，SHA 需在定稿后由读者复算（自指不可行，不做编造） |
| `docs\PHASE-6\PHASE-6-C-ACCEPTANCE-MAPPING.md` | 7,977 B | 96 | `EF6819DFCECDAFA3AA36B7807DD6A8CA17C5CE34E0A6FB00F475CF880D2A6725` |
| `docs\PHASE-6\PHASE-6-C-KNOWN-LIMITATIONS-AND-NEXT-PHASES.md` | 9,415 B | 93 | `24CD73245AAA9A1E576BE7EC84209943411DF6B3AC014715807F65339B409C1F` |

---

## 3. 测试证据文件（临时目录，非交付）

| 路径 | 大小 | 行数 | SHA-256 | 内容 |
| --- | --- | --- | --- | --- |
| `.tmp\phase-6-c-test\logs\phase-6-c-dynamic-test.txt` | 9,681 B | 155 | `3326FC1FA18B99C215A71AA3E43FDB109C323BD5CDB26D6C7CDC704B67F32F9A` | C-1…C-6 + 安全 + C-3 加强 共 47 项结果（含启动器原始输出） |
| `.tmp\phase-6-c-test\logs\phase-6-c-ui-test.txt` | 1,376 B | 29 | `94AA6BC37078D2F837A63B83B441BE8FFED47E0FD03E3B3E9F51BED7ECA1C6A6` | start.bat / stop.bat 双击等价的 14 项结果 |

---

## 4. 测试脚本（`.tmp\phase-6-c-test\`，非交付，可复现用）

| 文件 | 大小 | SHA-256（前 16 位） | 用途 |
| --- | --- | --- | --- |
| `run-formal.ps1` | 13,592 B | `8B53E0FEA5596A07` | 正式生命周期测试（C-1…C-6 + 安全 + C-3 加强） |
| `run-ui.ps1` | 5,256 B | `692B8145D1A47833` | 界面与批处理真实路径测试 |
| `run-s1.ps1` | 6,483 B | `28F3F14284327C1A` | 阶段 S1 联调脚本（早期用途） |
| `run-s2.ps1` | 6,293 B | `8C04BA93C2141BF2` | 阶段 S2 联调脚本（早期用途） |
| `run-stop-test.ps1` | 3,085 B | `9335D85A00BD5293` | 停止能力专项脚本（早期用途） |
| `run.bat` | 399 B | `BF628E8209619887` | 测试包装：把动作与输出文件分开、退出码透传 |
| `start.bat` / `stop.bat` | 546 B / 404 B | `FFE3864A…` / `BBE1A07A…` | 与交付文件逐字节相同（用于真实路径测试） |
| `ctx-probe.ps1` | 1,555 B | `3D14525076A4C727` | 子上下文权限探针（缺陷 D-4 定位） |
| `cc-a.ps1` / `cc-b.ps1` | 462 B / 1,465 B | `31DB0681…` / `9DD28E18…` | 控制台事件停止可行性探针 |
| `mid.ps1` | 212 B | `0357691B…` | 中间层进程启动探针 |

> 说明：以上脚本仅用于本轮取证与问题定位，不属于交付物；测试根通过**目录联接**复用便携根的 `runtime\`、`app\python\`、`app\java\`，因此这些脚本可对便携根零拷贝复现。

---

## 5. 便携根未被修改的既有制品（一致性核对）

| 路径 | 大小 | SHA-256 | 与 PHASE 6-B-3 对比 |
| --- | --- | --- | --- |
| `LocalRAG-Portable\app\java\localrag-backend-0.1.0.jar` | 36,917,506 B | `C18CDC69B298E67947B406BFBD1D31F62ABDD9CC1FA203DD322153E9109A0D2C` | 一致 |
| `LocalRAG-Portable\data\localrag.db` | 40,960 B | `5BB0AD1043DDCA24D7DED1EFE3E415F57BC10DECB9E413A81221F7DAFFFD1EB2` | 一致（本轮未访问） |
| `frontend\index.html` | 836 B | `8A4B62323A53BFF229BAC4F2131F51480D2D63AF839C97EDCBAE667C6FF74C22` | 一致 |
| `java-backend\pom.xml` | 3,275 B | `12AF32ED4BDC2DF1240D4BC64B6E291319B23D2E76E0A66DC9E9BAB873B4A2FF` | 一致 |
| `java-backend\target\localrag-backend-0.1.0.jar` | 36,917,506 B | `C18CDC69B298E67947B406BFBD1D31F62ABDD9CC1FA203DD322153E9109A0D2C` | 一致 |
| `scripts\localrag.ps1`（开发环境控制脚本） | 28,742 B | `1EFA999EAD20E29D2DDC5D943327474795F43241D139793394011EB9140190B7` | 一致（零改动） |

`runtime\python\`（23,919 文件）与 `runtime\java\`（176 文件）本轮未增删任何文件；便携根整体仍为 **24,168 文件 / 1,071.0 MB**。

---

## 6. 本轮未修改的代码目录（声明）

以下目录/文件在本阶段**逐字节未变**（未做任何 `edit`/`write`/构建）：

- `backend\**`（Python 业务代码）
- `tests\**`（Python 测试）
- `java-backend\src\**`（Java 业务代码与配置）
- `frontend\src\**`（前端业务代码）
- `models\**`、`data\**`（仓库级）
- `scripts\**`（含开发环境控制脚本）
- `docs\PHASE-5\**`、`docs\PHASE-6\PHASE-6-A/B-1/B-2/B-3/ROUTE-REVISION` 既有文档

---

## 7. 备份与回滚

本阶段**未修改任何既有文件**，因此无需回滚；新增文件如不需要，直接删除即可：

| 回滚对象 | 操作 |
| --- | --- |
| `LocalRAG-Portable\start.bat` | 删除 |
| `LocalRAG-Portable\stop.bat` | 删除 |
| `LocalRAG-Portable\app\launcher\`（整个目录） | 删除 |
| `docs\PHASE-6\PHASE-6-C-*.md`（7 个） | 删除 |
| `.tmp\phase-6-c-test\`（测试根） | 删除（注意先删除三个 junction：`runtime`、`app\python`、`app\java`，否则 `rmdir /s` 可能穿透联接） |

> 删除测试根时，务必用 `rmdir`（非递归联接删除）逐个摘除 junction，再删除目录本体，避免误删便携根的真实运行时。
