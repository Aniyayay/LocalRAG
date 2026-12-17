# PHASE 6-E-0 便携包清单与 SHA-256（只读盘点）

- 采集日期：2026-12-15
- 采集方式：只读目录列举 + GET 文件哈希（`Get-FileHash -Algorithm SHA256`）+ 只读 PE 导入表解析（未执行任何可执行文件）
- 说明：**所有散列均为本轮实际计算**；未沿用任何历史报告中的哈希作为"当前值"。历史值仅出现在文末"历史对照"一节，且注明来源。
- 便携根：`D:\GraduationProject\LocalRAG\LocalRAG-Portable`

---

## 1. 顶层结构与体量（`实测`）

| 相对路径 | 文件数 | 总字节 |
| --- | ---: | ---: |
| `app\`（含 `java` / `launcher` / `python`） | 49 | 133,813,149 |
| ├ `app\java\` | 1 | 36,989,757 |
| ├ `app\launcher\` | 2 | 74,434 |
| └ `app\python\` | 46 | 96,748,958 |
| 　├ `app\python\backend\` | 38（19 源文件 + 19 `.pyc`） | 370,838 |
| 　└ `app\python\models\` | 8 | 96,378,120 |
| `runtime\`（含 `java` / `python`） | 24,096 | 979,159,641 |
| ├ `runtime\java\` | 176 | 50,601,639 |
| └ `runtime\python\` | 23,920 | 928,558,002 |
| `data\` | 2 | 41,233 |
| `logs\` | 19 | 37,467 |
| `tmp\` | 5（+5 个空目录） | 10,248,706 |
| `start.bat` / `stop.bat` | 2 | 950 |
| **合计** | **24,173** | **1,123,301,146（≈1.05 GB）** |

文件时间范围：最早 2026-12-05 12:53:29，最新 2026-12-15 13:53:42（`实测`）。
**`config\` 目录不存在**（`实测`）；**`LocalRAG-Portable\` 下无 `VERSION.txt`、无 `LocalRAG.bat`、无 `data\backup\`**（`实测`）。

### 1.1 完整一级/二级目录树（`实测`）

```
LocalRAG-Portable\
├─ start.bat                                   546 B
├─ stop.bat                                    404 B
├─ app\
│  ├─ java\localrag-backend-0.1.0.jar          36,989,757 B
│  ├─ launcher\localrag.ps1                    55,338 B / 1,125 行
│  ├─ launcher\ollama-lifecycle.ps1            19,096 B / 424 行
│  └─ python\
│     ├─ backend\{__init__,bm25_retriever,chunking,embedding,hybrid_retriever,
│     │            ollama_client,ollama_config,rag_pipeline,vector_store}.py
│     │           backend\internal_api\{__init__,app,processing,schemas,service}.py
│     │           backend\parsers\{__init__,base,docx_parser,pdf_parser,txt_parser}.py
│     │           （19 源文件 + 19 个 __pycache__/*.pyc，203,812 B）
│     └─ models\bge-small-zh-v1.5\（8 文件）
├─ data\
│  ├─ localrag.db                              40,960 B
│  └─ uploads\e6abf1b6cef64bf28e005dea056b2b40\s4-upload-test.txt   273 B
├─ logs\（19 个 s1–s4 验证文件，37,467 B）
├─ runtime\
│  ├─ java\{bin,conf,legal,lib,release}        176 文件 / 50,601,639 B
│  └─ python\{DLLs,Lib,include,libs,python.exe,pythonw.exe,python3.dll,
│            python313.dll,vcruntime140.dll,vcruntime140_1.dll,LICENSE.txt}
│                                              23,920 文件 / 928,558,002 B
└─ tmp\
   ├─ hsperfdata_<用户名>\（空）
   ├─ svc\（空）
   ├─ tomcat-docbase.18084.3772014630282558500\（空）
   ├─ tomcat.18084.15378839791907509461\（空）
   ├─ torchinductor_<用户名>\（空）
   ├─ jieba.cache                             9,254,935 B
   ├─ s1_verify.py                            3,802 B
   ├─ s4-upload-test.txt                      273 B
   ├─ sqlite-3.49.1.0-…-sqlitejdbc.dll        989,696 B
   └─ sqlite-3.49.1.0-…-sqlitejdbc.dll.lck    0 B
```

---

## 2. 关键产物 SHA-256（`实测`）

### 2.1 程序与入口

| 文件 | 字节 | 行数 | SHA-256 |
| --- | ---: | ---: | --- |
| `app\java\localrag-backend-0.1.0.jar` | 36,989,757 | — | `C6821B1B371ECE9CFB63812CDD2F7D46D2932B15A7521654646A01FCB70E0DDC` |
| `app\launcher\localrag.ps1` | 55,338 | 1,125 | `AC33D74BE11830A0FAD1C99DC7D47FF7E92BE3B98D4E9DEF4A925B0C94241B10` |
| `app\launcher\ollama-lifecycle.ps1` | 19,096 | 424 | `5920D64B91CE7FC919F48F6BA16D7F1075B1185E393C2713F1F7FD2F3BB086F6` |
| `start.bat` | 546 | 19 | `FFE3864AFA6C4AA705C2F494A800A3BE0D1E7201ABBE373F4CCBACC0C5191AA3` |
| `stop.bat` | 404 | 13 | `BBE1A07A9833DFBEB1EFDFE72298DA0C3F14B9F0F520361294C1332008B70B78` |

编码核对：两个 `.ps1` 文件头 `EF BB BF`（UTF-8 **BOM**，PS 5.1 必需，正确）；两个 `.bat` 文件头 `40 65 63 68`（`@ech`，UTF-8 **无 BOM**，配合 `chcp 65001`）。

### 2.2 开发仓库侧对应产物（用于一致性比对）

| 文件 | 字节 | SHA-256 | 与便携包一致 |
| --- | ---: | --- | --- |
| `java-backend\target\localrag-backend-0.1.0.jar` | 36,989,757 | `C6821B1B371ECE9CFB63812CDD2F7D46D2932B15A7521654646A01FCB70E0DDC` | **相同** |
| `java-backend\pom.xml` | 3,275 | `12AF32ED4BDC2DF1240D4BC64B6E291319B23D2E76E0A66DC9E9BAB873B4A2FF` | — |
| `java-backend\src\main\resources\application.properties` | 500 | （内容见 §5，jar 内 `BOOT-INF/classes/application.properties` 逐字相同） | **相同** |
| `java-backend\src\main\resources\schema.sql` | 1,502 / 43 行 | `17AD25DA3FF4E816CEA1BC828D0DF84659672AA2EB855053DDBF35234392F9C2` | — |
| `data\localrag.db`（**正式库，本轮未触碰**） | 1,060,864 | `5F68915ECBECBF1B726FD4EC7AD64C71E213D33262A3C025B883AD20887108CF` | — |

### 2.3 前端静态资源（jar 内 9 个 = `frontend\dist` 9 个，逐文件 SHA 全等）

| 资源（`BOOT-INF/classes/static/`） | 字节 | SHA-256 |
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

旧版本残留核对：`index-l5U3xEo_.js`、`ChatView-CLthZINk.js`、`DocumentsView-YcxQI-V_.js`、`index-CuJrYIXA.css` 在**便携包全树**中均**不存在**（`实测`）。

### 2.4 便携 Python backend 源文件（19 个，与仓库 `backend\` 逐文件 SHA 全等）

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

`app\python\backend\**\__pycache__\*.pyc`：**19 个文件 / 203,812 B**（mtime 2026-12-15 13:53，6-D-4 测试期间生成，与当前源码一致；**属包卫生项**）。

### 2.5 BGE 模型文件（8 个 / 96,378,120 B）

| 文件 | 字节 | SHA-256 |
| --- | ---: | --- |
| `bge-small-zh-v1.5\model.safetensors` | 95,827,648 | `354763B9B1357BC9C44F62C6BE2276321081ED2567773608C0D0785B61D5A026` |
| `bge-small-zh-v1.5\tokenizer.json` | 439,125 | `48CEA5D44424912A6FD1EA647BF4FE50B55AB8B1E5879C3275F80E339E8FAE26` |
| `bge-small-zh-v1.5\vocab.txt` | 109,540 | `45BBAC6B341C319ADC98A532532882E91A9CEFC0329AA57BAC9AE761C27B291C` |
| `bge-small-zh-v1.5\config.json` | 776 | `3853A7979202C348751B753E36F579C41D8DA7D36AF617D3D907E1FC9B441F2A` |
| `bge-small-zh-v1.5\tokenizer_config.json` | 367 | `E6F3B96DB926A37D4039995FBF5AD17DE158DFB8F6343D607E4DBAAD18D75F5A` |
| `bge-small-zh-v1.5\modules.json` | 349 | `84E40C8E006C9B1D6C122E02CBA9B02458120B5FB0C87B746C41E0207CF642CF` |
| `bge-small-zh-v1.5\1_Pooling\config.json` | 190 | `AAA8861589F80C961A03CC86C7EEAEF7605C1676B9AB55329D33A304738769C6` |
| `bge-small-zh-v1.5\special_tokens_map.json` | 125 | `B6D346BE366A7D1D48332DBC9FDF3BF8960B5D879522B7799DDBA59E76237EE0` |

模型解析基准：`backend\embedding.py` L26-27 `_PROJECT_ROOT = Path(__file__).resolve().parent.parent` → `app\python\models\bge-small-zh-v1.5`（与 cwd 无关，`实测`静态核对）。

### 2.6 运行时关键文件

| 文件 | 字节 | SHA-256 |
| --- | ---: | --- |
| `runtime\python\python.exe` | 105,696 | `7C2FC2B303A4EE3CC14CC17B47BC6E8BCA98C78792EDD123B846A560DA44B203` |
| `runtime\python\python313.dll` | 6,142,688 | `26026530507A7389E7892CE130E7C1753B32A2DF03EC3721D45AD8C1705D40EB` |
| `runtime\python\vcruntime140.dll` | 178,616 | `D1F4225DF2CD877DBF130D5668A021DCE3F94118455FF5EC952061C30AFC9CE7` |
| `runtime\python\vcruntime140_1.dll` | 50,112 | `A7146C08F89FE5B04541AB507CDB59FF7B44534D4BA3C668A426C6450A03434E` |
| `runtime\python\DLLs\_ssl.pyd` | 190,688 | `74BFE7A396737CF5910CF4A789D9CF4263BA6BA93C994CE8D5E2F61FA972097D` |
| `runtime\java\bin\java.exe` | 54,376 | `F3D26E4F17C45DA613A4676B5B0C6A387BF36D990BE0835D60A177234B2F28BA` |
| `runtime\java\bin\msvcp140.dll` | 578,384 | `74892D9B4028C05DEBAF0B9B5D9DC6D22F7956FA7D7EEE00C681318C26792823` |
| `runtime\java\lib\modules` | 26,835,439 | `FA023106286D18BD7712670C84EB52A6A3CBB9D0EE1C0FFC52BDDE6B95EFEF34` |
| `runtime\java\release` | 325 | `2F29FACD76A6C28F3520536516E47D52D90465074AF5D888788BFEA5FC58475B` |
| `runtime\java\lib\jvm.cfg` | 29 | `AA9EFB969444C1484E29ADECAB55A122458090616E766B2F1230EF05BC3867E0` |
| `…\torch\lib\torch_cpu.dll` | 309,509,120 | `B8EC43A4FF24435C93A8A7710F9CF3FE1F246D923ABBD7549064C8BA26AFC642` |
| `…\faiss_cpu.libs\msvcp140.dll` | 575,056 | `A4C2229BDC2A2A630ACDC095B4D86008E5C3E3BC7773174354F3DA4F5BEB9CDE` |
| `…\pymupdf\mupdfcpp64.dll` | 26,295,808 | `998184DCE298F24A4C2B080A9173594C96C6F78796732BDD8E95CA0E557557CB` |

`runtime\java\release`（`实测`）：`JAVA_VERSION="21.0.8"`；`MODULES="java.base java.compiler java.datatransfer java.xml java.prefs java.desktop java.instrument java.logging java.management java.security.sasl java.naming java.net.http java.rmi java.scripting java.security.jgss java.transaction.xa java.sql java.sql.rowset jdk.crypto.ec jdk.jfr jdk.unsupported"`。

### 2.7 site-packages（98 个顶层目录，`实测` 体量前 10）

| 包目录 | 字节 |
| --- | ---: |
| `torch` | 507,000,531 |
| `transformers` | 55,660,850 |
| `pymupdf` | 55,353,166 |
| `faiss_cpu.libs` | 51,864,616 |
| `jieba` | 42,956,719 |
| `sympy` | 38,958,287 |
| `numpy` | 23,190,602 |
| `numpy.libs` | 20,854,952 |
| `faiss` | 15,286,188 |
| `networkx` | 11,604,033 |

版本证据（`dist-info` 目录名，`实测`）：`torch-2.15.0+cpu`、`transformers-4.57.6`、`faiss_cpu-1.15.0`、`pymupdf-1.28.2`、`python_docx-1.2.0`、`lxml-6.2.1`、`fastapi-0.165.2`、`uvicorn-0.55.0`、`rank_bm25-0.2.2`、`jieba-0.42.1`、`numpy-2.1.3`、`pydantic-2.14.4`、`pydantic_core-2.50.5`、`tokenizers-0.22.2`、`safetensors-0.8.0`、`huggingface_hub-0.36.2`、`pyyaml-6.0.4`、`requests-2.34.2`、`certifi-2026.11.20`、`urllib3-2.8.0`、`starlette-1.10.0`、`anyio-4.16.0`、`multipart-0.0.34`、`pip-26.2.2`。

### 2.8 VC 运行时 DLL 存在性矩阵（`实测`）

| DLL | `runtime\java\bin` | `runtime\python` | `faiss_cpu.libs` | `numpy.libs` | `torch\lib` | `pymupdf` | 全树 |
| --- | :--: | :--: | :--: | :--: | :--: | :--: | --- |
| `msvcp140.dll` | 有 | **无** | 有（575,056 B） | 有（改名 `msvcp140-d64049c6….dll`） | **无** | **无** | 2 处 |
| `vcruntime140.dll` | 有 | 有 | — | — | **无** | **无** | 2 处 |
| `vcruntime140_1.dll` | 有 | 有 | — | — | **无** | **无** | 2 处 |
| `vcruntime140_threads.dll` | — | **无** | — | — | **无** | — | **0 处** |
| `msvcp140_1.dll` / `msvcp140_2.dll` / `concrt140.dll` | — | — | — | — | — | — | **0 处** |

PE 导入表（`实测`，只读解析）：

| 二进制 | 导入 | 缺失的依赖 |
| --- | --- | --- |
| `torch\lib\torch_cpu.dll` | 21 个 DLL | **`MSVCP140.dll`**、**`VCRUNTIME140_THREADS.dll`**（另有 `VCRUNTIME140.dll`/`_1`，包内有） |
| `torch\lib\c10.dll` | 15 个 | **`MSVCP140.dll`** |
| `pymupdf\mupdfcpp64.dll` | 15 个 | **`MSVCP140.dll`** |
| `torch\lib\libiomp5md.dll` | 12 个 | 无（仅 `VCRUNTIME140.dll`，包内有） |
| `java\bin\java.dll`、`zip.dll` | 12 / 8 个 | 无（仅 `VCRUNTIME140.dll` + `jvm.dll`） |

开发机对照（`实测`）：`C:\Windows\System32\` 存在 `msvcp140.dll`（643,512 B）、`vcruntime140.dll`、`vcruntime140_1.dll`、`vcruntime140_threads.dll`。

### 2.9 jar 内结构（`实测`）

- `BOOT-INF/classes/static/`：9 个文件（见 §2.3），与 `frontend\dist` 逐文件 SHA 全等。
- `BOOT-INF/classes/application.properties`：500 B，与仓库文件逐字相同（见 §5 内容）。
- 6-D-2 新增类（37 个 `.class`）：`controller\OllamaController`、`controller\OllamaExceptionHandler`、`service\OllamaStatusService`、`service\OllamaModelSwitchService`(+`$ModelSwitchRequest`/`$ModelSwitchResult`/`$RollbackResult`)、`service\OllamaModelSyncService`(+`$SyncOutcome`)、`service\OllamaConfigStore`(+`$Field`/`$FileSnapshot`/`$ProxyResolution`)、`service\OllamaSettings`、`service\OllamaStatusSnapshot`(+`$CheckView`/`$ConfigView`/`$ConnectionView`/`$ConsistencyView`/`$ModelsView`/`$QaView`)、`config\OllamaConfigProperties`、`client\InternalOllamaStatus`(+2 嵌套)、`client\InternalOllamaPrecheck`(+`$PrecheckItem`)、`client\InternalOllamaModelSwitchResult`、`client\OllamaModelSwitchRequest`、`client\InternalHealthResponse`(+4 嵌套)、`service\exception\OllamaConsistencyException`/`OllamaModelNotFoundException`/`OllamaModelValidationException`/`OllamaPersistenceException`/`OllamaSwitchBusyException`/`OllamaUnavailableException`。

---

## 3. 打包残留清单（`实测`，本轮**未清理**）

### 3.1 `data\`（**随包发布的数据库含测试数据**）

| 路径 | 字节 | SHA-256 | 说明 |
| --- | ---: | --- | --- |
| `data\localrag.db` | 40,960 | `5BB0AD1043DDCA24D7DED1EFE3E415F57BC10DECB9E413A81221F7DAFFFD1EB2` | 原始字节中 `s4-upload-test` 出现 **3 次**（`实测`）→ 6-C 上传测试文档的记录仍在库内 |
| `data\uploads\e6abf1b6cef64bf28e005dea056b2b40\s4-upload-test.txt` | 273 | `6A85F7739EA947161AA5A55B0C3AA626DA65DAA629A5E21269D4F6F4E7F5B7E7` | 对应上传文件仍在盘上 |

对照：`tmp\s4-upload-test.txt` 与之 **SHA 相同**（同一份 6-C 测试文件，位于 `tmp\`）。

### 3.2 `tmp\`（10,248,706 B）

| 项 | 字节 | SHA-256 | 说明 |
| --- | ---: | --- | --- |
| `tmp\jieba.cache` | 9,254,935 | `94DD7AC7210667800791CB5CED1F6C0744AE1806BA5B7FDADFD7973CC4BDACF3` | jieba 词典缓存（首次运行会自动重建） |
| `tmp\sqlite-3.49.1.0-31615a5f-…-sqlitejdbc.dll` | 989,696 | （临时解包副本） | sqlite-jdbc 运行时解包产物 |
| `tmp\…sqlitejdbc.dll.lck` | 0 | — | 该 DLL 的锁文件 |
| `tmp\s1_verify.py` | 3,802 | `ED95A40CA90E76E1E88B3C6245E555172407D3E087FE3D593E8D2733C0C8CD7E` | 6-C S1 验证脚本 |
| `tmp\s4-upload-test.txt` | 273 | `6A85F7739EA947161AA5A55B0C3AA626DA65DAA629A5E21269D4F6F4E7F5B7E7` | 6-C S4 上传测试文件 |
| `tmp\hsperfdata_<用户名>\`、`tmp\svc\`、`tmp\tomcat-docbase.18084.3772014630282558500\`、`tmp\tomcat.18084.15378839791907509461\`、`tmp\torchinductor_<用户名>\` | 0 | — | 5 个空目录（6-C 验证时创建） |

### 3.3 `logs\`（19 文件 / 37,467 B，全部 2026-12-13，6-C 阶段产物）

`s1-console.log`(6,424)、`s1-health.json`(338)、`s1-service.log`(5,884)、`s1-service-identity.txt`(145)、`s1-verify.json`(854)、`s2-index.html`(1,039)、`s2-java.log`(7,034)、`s2-java-cmdline.txt`(380)、`s2-java-identity.txt`(65)、`s2-npm-build.log`(2,574)、`s3-java.log`(7,032)、`s3-java-cmdline.txt`(380)、`s3-java-identity.txt`(141)、`s3-jlink-modules.txt`(229)、`s4-db-sha-after-stop.txt`(66)、`s4-documents.json`(254)、`s4-java-restart.log`(3,625)、`s4-python-restart.log`(957)、`s4-restart-jobs.json`(46)。

**无 `launcher-state.json`**（`实测`）→ 不会有 D-10 遗留 READY 恢复分支被误触发。

### 3.4 `app\python\backend\__pycache__`（19 个 `.pyc` / 203,812 B，mtime 2026-12-15 13:53）

由 6-D-4 在隔离测试根（`app\python` 为 Junction 指向便携包）运行时生成；内容与当前源码匹配（Python 会自动重建，不影响功能，但属包卫生项）。

---

## 4. 开发仓库侧本轮核对过的文件（只读）

| 文件 | 字节 | 行数 | SHA-256 |
| --- | ---: | ---: | --- |
| `backend\internal_api\app.py` | 21,839 | 516 | `B62CAF7FB539402503CE61DBA3D9B95F2C11AAAE69CD4DB526C9B66A076F0778` |
| `backend\internal_api\service.py` | 35,966 | 809 | `D40556BF82B535C18E358FF1E45C58C902AD96B609CA00B031F0B87E2D8484D7` |
| `backend\ollama_config.py` | 15,505 | 370 | `2FF603203F9898D743D4E37BFEAD2DFD19C6BE235AC56A76A79BE9FB673D5DD0` |
| `backend\ollama_client.py` | 18,160 | 439 | `805D261B83A04A1EB7392B31F52A8CC70DA2F7498F309355C2391802C29F9427` |
| `java-backend\src\main\java\com\localrag\service\OllamaConfigStore.java` | — | 457 | （静态审查对象；未计算散列，本轮不在文件清单要求内） |
| `java-backend\src\main\java\com\localrag\config\OllamaConfigProperties.java` | — | — | 同上 |
| `LocalRAG-Portable\data\localrag.db` | 40,960 | — | `5BB0AD1043DDCA24D7DED1EFE3E415F57BC10DECB9E413A81221F7DAFFFD1EB2` |

仓库 `backend\` 与便携 `app\python\backend\`：19 vs 19 文件，**0 差异**（`实测`）。

---

## 5. `application.properties` 实测内容（jar 内与仓库一致）

```properties
spring.application.name=localrag-backend
server.port=8080
server.address=127.0.0.1
localrag.database.path=data/localrag.db
localrag.internal-ai.base-url=http://127.0.0.1:8001
localrag.internal-ai.connect-timeout=2s
localrag.internal-ai.read-timeout=60s
localrag.documents.storage-path=data/uploads
localrag.documents.max-file-size-bytes=52428800
localrag.documents.max-chunks=2000
spring.servlet.multipart.max-file-size=50MB
spring.servlet.multipart.max-request-size=55MB
spring.sql.init.mode=always
```

注：**未**在此文件中为 `localrag.ollama.*` 设默认值（设计上有意：否则会压住配置文件与用户在 `/settings` 的选择，依据 `OllamaConfigProperties` 注释）。

---

## 6. 历史对照（仅作参考，不作为当前值）

| 项 | 历史值 | 当前实测 | 结论 |
| --- | --- | --- | --- |
| 便携 jar | 6-D-3 版 `C18CDC69B298E679…`（36,917,506 B） | `C6821B1B371ECE9C…`（36,989,757 B） | 已被 6-D-4 替换（符合预期） |
| 启动器 | 6-C 版 `D87AEFBE273A337D…`（36,290 B / 763 行） | `AC33D74BE11830A0…`（55,338 B / 1,125 行） | 已被 6-D-4 替换（符合预期） |
| 便携 Python backend | 6-C 版（17 文件，缺 `ollama_config.py`/`ollama_client.py`） | 19 文件，与仓库一致 | 已在 6-D-4 补齐（符合预期） |
| `frontend\dist` | 6-D-3 版 7 文件 | 9 文件（含 2 个 SettingsView 资源） | 已被 6-D-4 替换（符合预期） |
| `data\localrag.db` | 6-B-3/6-C 阶段 40,960 B `5BB0AD10…` | 相同 | **未变**（含 6-C 测试残留，见 §3.1） |
| 正式库 `data\localrag.db` | `5F68915ECBECBF1B…` | 相同 | **未变** |
| `schema.sql` | `17AD25DA…` | 相同 | **未变** |

---

## 7. 清单缺口声明

- `runtime\python\`（23,920 文件）与 `runtime\java\`（176 文件）**未逐文件列散列**（体积原因）；仅给出关键可执行/库文件的 SHA 与目录级文件数/字节数。如需完整清单，建议在 6-E 用脚本一次性导出到 `docs\PHASE-6\checksums-runtime.txt`。
- 未计算 `logs\`、`tmp\` 内各文件的散列（除 §3.2 中列出的 3 个外），因为它们属于待清理残留，逐个立档价值低。
- 无任何哈希为推算、拼接或沿用；未测量项一律在本节声明。
