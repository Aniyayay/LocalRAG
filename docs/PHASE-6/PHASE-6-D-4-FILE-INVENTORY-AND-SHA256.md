# PHASE 6-D-4 文件清单与 SHA-256

- 阶段：PHASE 6-D-4（启动器集成 + 便携包构建集成）
- 采集日期：2026-12-15（所有散列均为**本轮实际计算**，未做任何推算或补造）
- 说明：`改动前` 一列来自本轮实施前制作的备份文件（备份位于 `.tmp\phase-6-d-4-backup\`），因此是可复算的实测值；本轮未使用任何「推测的旧 SHA」。

---

## 1. 修改 / 新增的正式产物

### 1.1 启动器

| 文件 | 状态 | 改动前（6-C 备份实测） | 改动后（当前实测） |
| --- | --- | --- | --- |
| `LocalRAG-Portable\app\launcher\localrag.ps1` | 修改 | 36,290 B / 763 行 / `D87AEFBE273A337DBF9B66787AFB53CC2D3E313883E31B300B0A84B112665CBF` | **55,338 B / 1,125 行** / `AC33D74BE11830A0FAD1C99DC7D47FF7E92BE3B98D4E9DEF4A925B0C94241B10` |
| `LocalRAG-Portable\app\launcher\ollama-lifecycle.ps1` | **新增** | —（不存在） | **19,096 B / 424 行** / `5920D64B91CE7FC919F48F6BA16D7F1075B1185E393C2713F1F7FD2F3BB086F6` |

> 过程说明：`localrag.ps1` 在本轮有两个中间态（分别修正 `New-State` 缺 `ollama` 字段、以及补充 `Set-StateProperty`）；上表「改动后」为最终态。中间态的散列未留存，故不列出。

### 1.2 Java 后端（jar）

| 文件 | 状态 | 改动前（实测） | 改动后（实测） |
| --- | --- | --- | --- |
| `LocalRAG-Portable\app\java\localrag-backend-0.1.0.jar` | 替换 | 36,917,506 B / `C18CDC69B298E67947B406BFBD1D31F62ABDD9CC1FA203DD322153E9109A0D2C`（6-D-3 版） | **36,989,757 B** / `C6821B1B371ECE9CFB63812CDD2F7D46D2932B15A7521654646A01FCB70E0DDC` |
| `java-backend\target\localrag-backend-0.1.0.jar` | 重新构建 | 同上 `C18CDC69…`（备份 `.tmp\phase-6-d-4-backup\target-localrag-backend-0.1.0.jar.6d3`） | **36,989,757 B** / `C6821B1B371ECE9CFB63812CDD2F7D46D2932B15A7521654646A01FCB70E0DDC`（与便携包内 jar 完全一致） |

构建命令：`mvn -o -B -DskipTests clean package`（**必须带 `clean`**，否则 `target\classes\static` 会残留上一版哈希文件名并被一起打包）。

jar 内静态资源（`BOOT-INF/classes/static/`，**恰好 9 个**）：

| 资源 | 字节 |
| --- | --- |
| `index.html` | 935 |
| `assets/index-BswM-kc-.js` | 1,077,330 |
| `assets/index-DD2-PxeE.css` | 367,043 |
| `assets/ChatView-xACDHnZo.js` | 15,738 |
| `assets/ChatView-gONCrVZQ.css` | 4,023 |
| `assets/DocumentsView-BiD4baFJ.js` | 12,332 |
| `assets/DocumentsView-BaRCQege.css` | 1,601 |
| `assets/SettingsView-BK_yKnyL.js`（**新增**） | 23,986 |
| `assets/SettingsView-DgiF0iLn.css`（**新增**） | 3,647 |

### 1.3 前端构建产物 `frontend\dist`（7 → 9 文件）

| 文件 | 状态 | 改动前（6-D-3 备份实测） | 改动后（实测） |
| --- | --- | --- | --- |
| `index.html` | 替换 | 935 B / `5F382DE247DDA78B1E92C4D5AAF1C7BE6423F1ED0642A62F592168F4AE38E8DB` | 935 B / `EBC38F415EDA5F6B5FC1184E44A7C165EA2B0C0469C7214518C814BD69FC6A6B` |
| `assets/index-l5U3xEo_.js` → `assets/index-BswM-kc-.js` | 替换（文件名变化） | 1,077,028 B / `4939C2580943D90DFA15E61DC214889DF785F7D578C029EFDD5853C22E2AEEA0` | 1,077,330 B / `5D6E5AAA50F0177C49B138B59562E5C1D615505BB4EF9752825D6382D25A7625` |
| `assets/index-CuJrYIXA.css` → `assets/index-DD2-PxeE.css` | 替换（文件名变化） | 367,043 B / `8DE6DDD46A5E69F07CEDB34873353F6219AEBEA9B3B6F8CE5FFA50EC234A05B0` | 367,043 B / `5E2E29B94F89DEC50F9DD3097137EF745DD924D029AFB1C25E136E831DAFAEEC` |
| `assets/ChatView-CLthZINk.js` → `assets/ChatView-xACDHnZo.js` | 替换（文件名变化） | 15,738 B / `F8141536EFBF8F193AC52900ECBC0F3DCF41AED78F282E4A50C5FC5C0F681E26` | 15,738 B / `DB4AE8CC6E49AB2D1B914D945C6D5AAF48AD0BE4DE7F1106A7AD5B16DB48270C` |
| `assets/ChatView-gONCrVZQ.css` | 未变 | 4,023 B / `EDDF45C584DD715416F5C4C59BA955AE873B2D8F517B4BDAB647B955B4F05F94` | 4,023 B / `EDDF45C584DD715416F5C4C59BA955AE873B2D8F517B4BDAB647B955B4F05F94`（相同） |
| `assets/DocumentsView-YcxQI-V_.js` → `assets/DocumentsView-BiD4baFJ.js` | 替换（文件名变化） | 12,332 B / `4738943CAF1E7F2CB5E0ECC5E69D99591AB8322CA888667212F758D216D511AD` | 12,332 B / `4FD30D6F82BE9F50673947E37F9069F5D79C11366F79E1A609B225275D8DFCF0` |
| `assets/DocumentsView-BaRCQege.css` | 未变 | 1,601 B / `62FA2AF475AC4714B25AE8816C7F2E36DBF45B9543ECC0EB0D372C7BAD0E3D66` | 1,601 B / `62FA2AF475AC4714B25AE8816C7F2E36DBF45B9543ECC0EB0D372C7BAD0E3D66`（相同） |
| `assets/SettingsView-BK_yKnyL.js` | **新增** | — | 23,986 B / `0C42C30C309CA481F4EA883D87C5F05CE3F099FC9A83841F0A675578664799A4` |
| `assets/SettingsView-DgiF0iLn.css` | **新增** | — | 3,647 B / `6242E66096BC6C42E0D46582F77CCF46A4379E399150F766BE9B9CD9DF2708C4` |

隔离构建产物 `.tmp\phase-6-d-4-build\frontend-dist\`（9 文件）与已发布 `frontend\dist`（9 文件）逐文件 SHA 比对：**0 差异**。

### 1.4 便携 Python 后端 `LocalRAG-Portable\app\python\backend\`（17 → 19 文件，**本轮补齐**）

| 文件 | 状态 | 改动前（6-C 备份实测） | 改动后（实测） |
| --- | --- | --- | --- |
| `internal_api\app.py` | 替换 | 18,051 B / `F144BD3BF9DEACE83D3278DFE75367E054D720709C2712231CBFC831BE2333A9` | 21,839 B / `B62CAF7FB539402503CE61DBA3D9B95F2C11AAAE69CD4DB526C9B66A076F0778` |
| `internal_api\service.py` | 替换 | 20,672 B / `0E565F8E1A0CF77B5F94F1EC858CD7DE923BD285909A654D002C61A80A5ABF33` | 35,966 B / `D40556BF82B535C18E358FF1E45C58C902AD96B609CA00B031F0B87E2D8484D7` |
| `internal_api\schemas.py` | 替换 | 5,463 B / `5D5C197CC4C7BEDF7417E771526C2401C007889A4AC50B55640C98B9E53EBDFF` | 6,676 B / `267A57BC060D1F847204981823935520787FAFFA6A155615C44E2D3E13355FBF` |
| `rag_pipeline.py` | 替换 | 17,486 B / `DB9BD35541C29456BE56D8EDDD973EBBA7F91C0B6E006819EB34166CE988D3DD` | 18,094 B / `69B97277B467A9FAFBCEF6CFC5AF23CFEFCCE5C894A9CFBE644C3FF9298EE1A2` |
| `ollama_config.py` | **新增** | —（不存在） | 15,505 B / 370 行 / `2FF603203F9898D743D4E37BFEAD2DFD19C6BE235AC56A76A79BE9FB673D5DD0` |
| `ollama_client.py` | **新增** | —（不存在） | 18,160 B / 439 行 / `805D261B83A04A1EB7392B31F52A8CC70DA2F7498F309355C2391802C29F9427` |

其余 13 个文件（`__init__.py`、`bm25_retriever.py`、`chunking.py`、`embedding.py`、`hybrid_retriever.py`、`internal_api\__init__.py`、`internal_api\processing.py`、`parsers\__init__.py`、`parsers\base.py`、`parsers\docx_parser.py`、`parsers\pdf_parser.py`、`parsers\txt_parser.py`、`vector_store.py`）改动前后 SHA 完全一致。

**同步后一致性**：便携 `backend\`（19 文件）与仓库 `backend\`（19 文件）逐文件 SHA 比对 **0 差异**；便携 `backend\` 内 `__pycache__` 目录数 **0**（清理了 3 个过期缓存目录，Python 首次运行会自动重建）。

---

## 2. 未改动的关键文件（完整性核对）

| 文件 | 字节 | 行数 | SHA-256 | 结论 |
| --- | --- | --- | --- | --- |
| `data\localrag.db`（正式库） | 1,060,864 | — | `5F68915ECBECBF1B726FD4EC7AD64C71E213D33262A3C025B883AD20887108CF` | 未改动 |
| `LocalRAG-Portable\data\localrag.db`（便携库） | 40,960 | — | `5BB0AD1043DDCA24D7DED1EFE3E415F57BC10DECB9E413A81221F7DAFFFD1EB2` | 未改动 |
| `java-backend\src\main\resources\schema.sql` | 1,502 | 43 | `17AD25DA3FF4E816CEA1BC828D0DF84659672AA2EB855053DDBF35234392F9C2` | 未改动（表结构零变化） |
| `java-backend\pom.xml` | 3,275 | 83 | `12AF32ED4BDC2DF1240D4BC64B6E291319B23D2E76E0A66DC9E9BAB873B4A2FF` | 未改动 |
| `LocalRAG-Portable\start.bat` | 546 | 19 | `FFE3864AFA6C4AA705C2F494A800A3BE0D1E7201ABBE373F4CCBACC0C5191AA3` | 未改动 |
| `LocalRAG-Portable\stop.bat` | 404 | 13 | `BBE1A07A9833DFBEB1EFDFE72298DA0C3F14B9F0F520361294C1332008B70B78` | 未改动 |

便携包结构核对：`LocalRAG-Portable\` 下为 `app\`、`data\`（含 `localrag.db` + 空 `uploads\`）、`logs\`、`runtime\`、`tmp\`、`start.bat`、`stop.bat`；**`config\` 目录不存在**（本轮未创建；便携包出厂不带配置文件，全部走默认值）。

本轮**未修改**任何 Java 源码、Python 源码（仓库侧）、Vue 源码、`schema.sql`、Ollama 配置、模型清单、系统代理设置。

---

## 3. 测试与验证脚本（`.tmp\phase-6-d-4-tests\`）

| 文件 | 字节 | 行数 | SHA-256 | 用途 |
| --- | --- | --- | --- | --- |
| `ollama-lifecycle-mock-tests.ps1` | 13,106 | 233 | `F8FE05D8C459FFCF96D6531BB547F69523C41A2020F51037AE7C9812FC394FC1` | B 阶段 mock 单测（72 项） |
| `verify-scenario1.ps1` | 10,244 | 166 | `5BD0AD7A6AD65B34C6DE1EE15170EFB1A9CE70A40F7D55B816EAC848051B4B13` | 场景一（真实 Ollama 已在运行） |
| `verify-scenario2.ps1` | 11,880 | 193 | `7A6C03B4572E5D3B21F057EBE57472F3A8D27B6A542F0BF3F441AC8FB3F8B0D1` | 场景二（Ollama 不可达 + 用户选择不启动） |
| `verify-scenario3.ps1` | 9,467 | 162 | `0DB2A41FE6013F60FC61CBBEB3413E2630727D41F3FAA16A0198E9E29DC05830` | 场景三（身份保护，占位进程） |
| `diag-status.ps1` | 2,456 | 56 | `AE4265E5D39D498603B12101E7D14F2EF468F684E02153571226689FD994A353` | 诊断脚本（定位便携 Python 版本滞后），非验收项 |

---

## 4. 备份与临时产物（保留，未删除）

| 路径 | 内容 |
| --- | --- |
| `.tmp\phase-6-d-4-backup\localrag.ps1.6c` | 6-C 版启动器（36,290 B / 763 行 / `D87AEFBE273A337D…`） |
| `.tmp\phase-6-d-4-backup\localrag-backend-0.1.0.jar.6d3` | 6-D-3 版便携 jar（36,917,506 B / `C18CDC69B298E679…`） |
| `.tmp\phase-6-d-4-backup\target-localrag-backend-0.1.0.jar.6d3` | 6-D-3 版 `target` jar（同上 SHA） |
| `.tmp\phase-6-d-4-backup\frontend-dist-6d3\` | 6-D-3 版 `frontend\dist`（7 文件，SHA 见 §1.3「改动前」列） |
| `.tmp\phase-6-d-4-backup\portable-python-backend-6c\` | 6-C 版便携 Python 后端（17 文件，SHA 见 §1.4 与仓库同源文件的比对；4 个改动文件与上述「改动前」一致） |
| `.tmp\phase-6-d-4-build\frontend-dist\` | 隔离 vite 构建产物（9 文件，与已发布 dist 逐文件一致） |
| `.tmp\phase-6-d-4-test\` | 隔离测试根：`runtime\`（Junction → `LocalRAG-Portable\runtime`）、`app\python\`（Junction → `LocalRAG-Portable\app\python`）、`app\java\`（新 jar 拷贝）、`app\launcher\`（启动器拷贝）、`config\localrag.properties`、`data\`（独立库 40,960 B）、`logs\`、`tmp\`、`start.bat`、`stop.bat` |

隔离测试根的当前配置（场景二结束后已恢复为场景一配置）：

```
localrag.ollama.base-url=http://127.0.0.1:11434
localrag.ollama.model=deepseek-r1:7b
localrag.ollama.proxy-mode=direct
```

---

## 5. 本轮产出的报告

| 报告 | 路径 |
| --- | --- |
| 实施报告 | `docs\PHASE-6\PHASE-6-D-4-IMPLEMENTATION-REPORT.md` |
| 测试报告 | `docs\PHASE-6\PHASE-6-D-4-TEST-REPORT.md` |
| 步骤记录 | `docs\PHASE-6\PHASE-6-D-4-STEP-RECORDS.md` |
| 文件清单与 SHA-256 | `docs\PHASE-6\PHASE-6-D-4-FILE-INVENTORY-AND-SHA256.md`（本文件） |

---

## 6. SHA 记录缺口声明

- `localrag.ps1` 的**中间态**（修正 `New-State` 与 `Set-StateProperty` 之前、以及脚本缺陷修复之前的版本）未单独留存散列，故只列出 6-C 基线与最终态。
- `frontend\dist` 的 6-D-3 版散列是本轮从备份重新计算的实测值，可复算。
- 便携 Python 后端的 6-C 版散列为备份目录实测值，可复算。
- 无任何 SHA 为估算、拼接或补造；未记录之处一律标明「未留存」。
