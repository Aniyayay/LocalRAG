# PHASE 6-E-2 便携包清单与 SHA-256（更新后）

- 采集时间：2026-12-15 22:21（所有散列均为本轮实测；未沿用历史值作为当前值）
- 便携根：`D:\GraduationProject\LocalRAG\LocalRAG-Portable`
- 与 E-0 清单的差异：**24,173 → 24,131 文件**（移出 47 个测试残留文件，新增 3 个文件：`data-guard.ps1`、`VERSION.txt`、`backup-data.bat`）；总字节 **1,123,301,146 → 1,112,783,368**（约 1.04 GB）。

---

## 1. 顶层结构与体量（实测）

```
LocalRAG-Portable\                      24,131 文件 / 1,112,783,368 B
├─ start.bat                             546 B   FFE3864AFA6C4AA705C2F494A800A3BE0D1E7201ABBE373F4CCBACC0C5191AA3
├─ stop.bat                              404 B   BBE1A07A9833DFBEB1EFDFE72298DA0C3F14B9F0F520361294C1332008B70B78
├─ backup-data.bat                       421 B   3EE5D43FD4D1619FEBA7B12E9537B68F987DC3767725659CB3D80AF8BA9B0ADC   ← 新增
├─ VERSION.txt                           423 B   78371112A7A9655801407A4283A43C1D78A2FA15721CFD40C11E89E644602D4F   ← 新增
├─ app\                                   31 文件 / 133,621,933 B
│  ├─ java\localrag-backend-0.1.0.jar    36,989,638 B  6CA78B50B939ECBB51F7FA1502FEAAA8BE28599805FA6D10948A49CB69E770FF
│  ├─ launcher\                            3 文件 / 87,149 B
│  │  ├─ localrag.ps1                    59,416 B / 1,177 行  A4DAFBBAB1E3CE50AC9B0D406F452BD9C8803EB3777113E1897E000A232D65A9
│  │  ├─ data-guard.ps1                   8,637 B / 153 行   58227BE6C8A3D5503037EEF5311E35BA80630633547E6A4F1FD239A56FAFB079  ← 新增
│  │  └─ ollama-lifecycle.ps1            19,096 B / 424 行  5920D64B91CE7FC919F48F6BA16D7F1075B1185E393C2713F1F7FD2F3BB086F6（未变）
│  └─ python\                             27 文件 / 96,545,146 B
│     ├─ backend\                         19 文件 / 167,026 B（与仓库 backend\ 逐文件 SHA 全等；0 个 .pyc）
│     │  ├─ internal_api\                  5 文件（__init__, app, processing, schemas, service）
│     │  └─ parsers\                       5 文件（__init__, base, docx_parser, pdf_parser, txt_parser）
│     └─ models\bge-small-zh-v1.5\         8 文件 / 96,378,120 B（未变）
├─ data\                                   0 文件（仅空目录 uploads\）
├─ logs\                                   0 文件（空）
├─ runtime\                            24,096 文件 / 979,159,641 B（java 176 文件 50,601,639 B；python 23,920 文件 928,558,002 B）—— 本阶段未改
└─ tmp\                                    0 文件（空）
```

**状态**：`config\` **不存在**（出厂不带配置，用户改模型或手工创建才会出现）；`data\localrag.db` **不存在**（首次启动按 `schema.sql` 自动建空库，T2 已实测）；`logs\`、`tmp\` 为空。

---

## 2. 本次更新/新增文件（更新前后 SHA）

| 文件 | 更新前 | 更新后 |
| --- | --- | --- |
| `app\launcher\localrag.ps1` | 55,338 B / 1,125 行 / `AC33D74BE11830A0FAD1C99DC7D47FF7E92BE3B98D4E9DEF4A925B0C94241B10` | **59,416 B / 1,177 行 / `A4DAFBBAB1E3CE50AC9B0D406F452BD9C8803EB3777113E1897E000A232D65A9`** |
| `app\launcher\data-guard.ps1` | — | **8,637 B / 153 行 / `58227BE6C8A3D5503037EEF5311E35BA80630633547E6A4F1FD239A56FAFB079`** |
| `app\java\localrag-backend-0.1.0.jar` | 36,989,757 B / `C6821B1B371ECE9CFB63812CDD2F7D46D2932B15A7521654646A01FCB70E0DDC` | **36,989,638 B / `6CA78B50B939ECBB51F7FA1502FEAAA8BE28599805FA6D10948A49CB69E770FF`** |
| `VERSION.txt` | — | **423 B / `78371112A7A9655801407A4283A43C1D78A2FA15721CFD40C11E89E644602D4F`** |
| `backup-data.bat` | — | **421 B / `3EE5D43FD4D1619FEBA7B12E9537B68F987DC3767725659CB3D80AF8BA9B0ADC`** |

未变：`app\launcher\ollama-lifecycle.ps1`（`5920D64B…`）、`start.bat`、`stop.bat`、`backend\` 19 文件、`models\` 8 文件、`runtime\` 全部。

---

## 3. JAR 内容（`6CA78B50…`，36,989,638 B）

### 3.1 前端静态资源（`BOOT-INF/classes/static/`，恰好 9 个；与 `frontend\dist` 逐文件 SHA 全等）

| 资源 | 字节 | SHA-256 |
| --- | ---: | --- |
| `index.html` | 935 | `EBC38F415EDA5F6B5FC1184E44A7C165EA2B0C0469C7214518C814BD69FC6A6B` |
| `assets/index-BswM-kc-.js` | 1,077,330 | `5D6E5AAA50F0177C49B138B59562E5C1D615505BB4EF9752825D6382D25A7625` |
| `assets/index-DD2-PxeE.css` | 367,043 | `5E2E29B94F89DEC50F9DD3097137EF745DD924D029AFB1C25E136E831DAFAEEC` |
| `assets/ChatView-xACDHnZo.js` | 15,738 | `DB4AE8CC6E49AB2D1B914D945C6D5AAF48AD0BE4DE7F1106A7AD5B16DB48270C` |
| `assets/ChatView-gONCrVZQ.css` | 4,023 | `EDDF45C584DD715416F5C4C59BA955AE873B2D8F517B4BDAB647B955B4F05F94` |
| `assets/DocumentsView-BiD4baFJ.js` | 12,332 | `4FD30D6F82BE9F50673947E37F9069F5D79C11366F79E1A609B225275D8DFCF0` |
| `assets/DocumentsView-BaRCQege.css` | 1,601 | `62FA2AF475AC4714B25AE8816C7F2E36DBF45B9543ECC0EB0D372C7BAD0E3D66` |
| `assets/SettingsView-BK_yKnyL.js` | 23,986 | `0C42C30C309CA481F4EA883D87C5F05CE3F099FC9A83841F0A675578664799A4` |
| `assets/SettingsView-DgiF0iLn.css` | 3,647 | `6242E66096BC6C42E0D46582F77CCF46A4379E399150F766BE9B9CD9DF2708C4` |

旧哈希残留（`index-l5U3xEo_.js`、`ChatView-CLthZINk.js`、`DocumentsView-YcxQI-V_.js`、`index-CuJrYIXA.css`）：**均不存在**。

### 3.2 其它

| 项 | 值 |
| --- | --- |
| `BOOT-INF/classes/application.properties` | 500 B，与仓库文件逐字一致 |
| `BOOT-INF/classes/com/localrag/service/OllamaConfigStore.class` | 18,795 B；含 `readConfigText`、引用 `StringReader`、**不再引用 `java/io/Reader`**（BOM 修复已入包） |
| `BOOT-INF/classes/*.class` 总数 | 118（含 `OllamaController`/`OllamaExceptionHandler`/`OllamaStatusService`/`OllamaModelSwitchService`/`OllamaModelSyncService`/`OllamaConfigStore` 等） |
| 与 `java-backend\target\localrag-backend-0.1.0.jar` | **SHA 相同**（`6CA78B50…`） |

---

## 4. 便携 Python backend（19 源文件，与仓库逐文件 SHA 全等，本阶段未变）

| 文件 | 字节 | SHA-256 |
| --- | ---: | --- |
| `__init__.py` | 28 | `3ED24E4977F3E898342BB586F9D74EF1EB55DC4328DA54AF7B4B65627B63320E` |
| `bm25_retriever.py` | 4,553 | `F84BE94D9399DA26B0C51CED32E0365A57AA20C1B95320575C8305F1A69D99F8` |
| `chunking.py` | 9,461 | `8DED499C1EDE808764372FD11444816645603EE0BE0BC56FA2BA9AFA18A00ECB` |
| `embedding.py` | 7,165 | `6BE94D6542915BEE27FFFEE153C09FD3438FBEA2FEAC7EDD4CADF83E302E6052` |
| `hybrid_retriever.py` | 4,119 | `70439740BEF3808AD489DB09024E40CD6CC38E87A9BDB2987473E6E14CD9ABE2` |
| `internal_api\__init__.py` | 559 | `980A6A5074CBD9557077D4E2AB483DF411221ED1EE2D2DED3C3F4BAA651F221D` |
| `internal_api\app.py` | 21,839 | `B62CAF7FB539402503CE61DBA3D9B95F2C11AAAE69CD4DB526C9B66A076F0778` |
| `internal_api\processing.py` | 2,180 | `0A407E6C0F2ACEF272DA3EFDBA5AA2E7073E6363E3CC4487F2876161F6F21E13` |
| `internal_api\schemas.py` | 6,676 | `267A57BC060D1F847204981823935520787FAFFA6A155615C44E2D3E13355FBF` |
| `internal_api\service.py` | 35,966 | `D40556BF82B535C18E358FF1E45C58C902AD96B609CA00B031F0B87E2D8484D7` |
| `ollama_client.py` | 18,160 | `805D261B83A04A1EB7392B31F52A8CC70DA2F7498F309355C2391802C29F9427` |
| `ollama_config.py` | 15,505 | `2FF603203F9898D743D4E37BFEAD2DFD19C6BE235AC56A76A79BE9FB673D5DD0` |
| `parsers\__init__.py` | 420 | `C41D96374B4584403C25C0F6DDF95B56DC6A658177EDC1702F711DAC04CE1842` |
| `parsers\base.py` | 1,711 | `E43D36AFB234036AD5A84B8C8AFE34F7DF0F4873FA0C06D754D6130B1AA85405` |
| `parsers\docx_parser.py` | 5,311 | `3D5C7928073877046F5A07A227456C908E301D4F25E7B5D1DADEF7F4E83D76F9` |
| `parsers\pdf_parser.py` | 4,988 | `6F2893B5517A7F6D08777EB2D4CEE9964BC03A89F5624D4CC349AFDDBE31BDF9` |
| `parsers\txt_parser.py` | 4,133 | `4B109C4BE9708322284A6E660DA4D9153311A2A5E7C8A587E2FA6B112F34A52D` |
| `rag_pipeline.py` | 18,094 | `69B97277B467A9FAFBCEF6CFC5AF23CFEFCCE5C894A9CFBE644C3FF9298EE1A2` |
| `vector_store.py` | 6,158 | `98B930912B6E1A74C47223E64728578F8489A0568F76E24257C10FAD983F7FA5` |

---

## 5. 已移出便携包的内容（移入 `.tmp\phase-6-e-2-backup\cleaned\`，**未删除**）

| 原位置 | 数量 / 字节 | 归属依据 | 备份去向 |
| --- | --- | --- | --- |
| `tmp\jieba.cache` | 9,254,935 B | 6-C 验证期 jieba 缓存 | `cleaned\tmp\` |
| `tmp\sqlite-3.49.1.0-31615a5f-…-sqlitejdbc.dll` + `.lck` | 989,696 + 0 B | sqlite-jdbc 运行期解包产物（6-C） | `cleaned\tmp\` |
| `tmp\s1_verify.py` / `tmp\s4-upload-test.txt` | 3,802 / 273 B | 6-C S1/S4 验证脚本与样本 | `cleaned\tmp\` |
| `tmp\hsperfdata_<用户名>\`、`tmp\svc\`、`tmp\tomcat-docbase.18084.*\`、`tmp\tomcat.18084.*\`、`tmp\torchinductor_<用户名>\` | 5 个空目录 | JVM/Tomcat/torch 临时目录（运行时自动重建） | `cleaned\tmp\` |
| `logs\s1-*`…`s4-*` | 19 文件 / 37,467 B | 6-C 四个场景验证日志 | `cleaned\logs\` |
| `app\python\backend\{,internal_api,parsers}\__pycache__` | 3 目录 / 19 文件 / 203,812 B | 6-D-4 测试期生成的字节码缓存 | `cleaned\pycache\` |
| `data\localrag.db` | 40,960 B / `5BB0AD1043DDCA24D7DED1EFE3E415F57BC10DECB9E413A81221F7DAFFFD1EB2` | 只读检查：documents=1（`s4-upload-test.txt`）、chunks=1、chat_messages=0，无业务数据 | `cleaned\data\localrag.db` |
| `data\uploads\e6abf1b6cef64bf28e005dea056b2b40\s4-upload-test.txt` | 273 B / `6A85F7739EA947161AA5A55B0C3AA626DA65DAA629A5E21269D4F6F4E7F5B7E7` | 与 6-C S4 上传样本同名同 SHA | `cleaned\data\s4-upload-dir\` |
| `app\python\backend\**\__pycache__`（本阶段验证再生） | 3 目录 / 19 文件 / 204,230 B | 隔离根经目录联接运行便携 Python 时重新生成（mtime=本次） | `cleaned\pycache-run\` |

`cleaned\` 合计：73 个文件（含 2 次 pycache 共 38 个 `.pyc`）。

---

## 6. 更新前备份（`.tmp\phase-6-e-2-backup\pre-update\`，5 文件 / 37,105,424 B）

| 文件 | 字节 | SHA-256 |
| --- | ---: | --- |
| `localrag.ps1`（旧便携启动器，6-D-4 版） | 55,338 | `AC33D74BE11830A0FAD1C99DC7D47FF7E92BE3B98D4E9DEF4A925B0C94241B10` |
| `ollama-lifecycle.ps1` | 19,096 | `5920D64B91CE7FC919F48F6BA16D7F1075B1185E393C2713F1F7FD2F3BB086F6` |
| `localrag-backend-0.1.0.jar`（旧便携 jar） | 36,989,757 | `C6821B1B371ECE9CFB63812CDD2F7D46D2932B15A7521654646A01FCB70E0DDC` |
| `data-localrag.db` | 40,960 | `5BB0AD1043DDCA24D7DED1EFE3E415F57BC10DECB9E413A81221F7DAFFFD1EB2` |
| `data-uploads-s4-upload-test.txt` | 273 | `6A85F7739EA947161AA5A55B0C3AA626DA65DAA629A5E21269D4F6F4E7F5B7E7` |

---

## 7. 未改动的受保护对象（复核，实测）

| 对象 | 字节 | SHA-256 / 状态 |
| --- | ---: | --- |
| `data\localrag.db`（**正式库**） | 1,060,864 | `5F68915ECBECBF1B726FD4EC7AD64C71E213D33262A3C025B883AD20887108CF`（**未变**；只读 `integrity_check=ok`、`user_version=0`、documents=2、chunks=232、chat_messages=16） |
| `data\uploads\`（正式上传） | — | 2 个文件，未触碰 |
| `java-backend\src\main\resources\schema.sql` | 1,502 | `17AD25DA3FF4E816CEA1BC828D0DF84659672AA2EB855053DDBF35234392F9C2`（未变） |
| `java-backend\src\main\resources\application.properties` | 500 | `135992A53BD5414851EA5070CDE8DAD421EE773F430D0378ED60C85A0753E3EE`（未变） |
| `java-backend\pom.xml` | 3,275 | `12AF32ED4BDC2DF1240D4BC64B6E291319B23D2E76E0A66DC9E9BAB873B4A2FF`（未变） |
| `java-backend\src\main\java\com\localrag\service\OllamaConfigStore.java` | 20,832 | `D20CE9B91FD552D86A488EDFF14FD5DCA82861193626EAB41FD27BCE672AF6AE`（E-1 改动后本阶段未再改） |
| `frontend\dist\`（9 文件） | — | 未变（见 §3.1 的 9 条 SHA） |
| `java-backend\target\localrag-backend-0.1.0.jar` | 36,989,638 | `6CA78B50…`（本轮 `clean package` 重新构建，与便携 jar 相同） |

---

## 8. 本轮新增的测试/证据产物（不在便携包内）

| 路径 | 内容 |
| --- | --- |
| `.tmp\phase-6-e-2-work\launcher\` | E-2 版启动器 + `data-guard.ps1` + `ollama-lifecycle.ps1`（构建/测试副本） |
| `.tmp\phase-6-e-2-work\tests\data-guard-unit-tests.ps1` | 30 项单测脚本（可重跑） |
| `.tmp\phase-6-e-2-verify\` | `test root 空格\`（含空格 + BOM 配置 + 样本数据）、`test-root-plain\`、`test-root-v99\`、`test-root-baddb\` 四个隔离根；`scripts\verify-e2.ps1`（61 项）、`scripts\run-launcher-wrapper.ps1`；`out\` 下 `verify-e2-full.log` 与各用例 stdout/stderr/code 文件 |
| `.tmp\phase-6-e-2-backup\` | `pre-update\`（更新前备份）+ `cleaned\`（移出物） |
| `.tmp\phase-6-e-1-workspace\patched\localrag.ps1` | E-1 交付物（`6207D3D8…`），保留未删 |

---

## 9. 缺口声明

- `runtime\`（24,096 文件）**未逐文件列散列**（体积原因，与 E-0 一致；本阶段未改动该目录）。
- `models\` 8 个文件的 SHA 与 E-0 清单一致（未改），本清单不重复列出（见 `PHASE-6-E-0-PORTABLE-INVENTORY-AND-SHA256.md` §2.5）。
- `cleaned\` 内 73 个文件的散列未逐一立档（其中 `localrag.db`、`s4-upload-test.txt` 已在上表给出 SHA；其余为日志/缓存/字节码）。
- 无任何哈希为推算、拼接或沿用旧值；未测量项一律在本节声明。
