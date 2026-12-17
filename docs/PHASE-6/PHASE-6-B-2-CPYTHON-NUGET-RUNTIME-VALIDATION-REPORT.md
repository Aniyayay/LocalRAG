# PHASE 6-B-2 官方 CPython NuGet 3.13.17 x64 隔离运行时验证报告

- 项目：**LocalRAG 本地知识库智能问答系统**（`D:\GraduationProject\LocalRAG`）
- 阶段：**PHASE 6-B-2（CPython NuGet 3.13.17 x64 隔离验证）**
- 执行时间：**2026-12-13 16:19 – 16:36（+08:00）**
- 依据：PHASE 6-A v2.3 设计、PHASE 6-B-1 依赖基线（44 包）、PHASE 6 部署路线提案 v2
- 文档性质：验证实施报告。**不代表可进入正式打包，不构成 PHASE 6-B-3 授权**。

标记约定：`[actual test]` 实跑　`[read-only inspection]` 只读检查　`[not tested]` 未执行　`[unconfirmed]` 无法确认

---

## 1. 最终判定

| 验证项 | 判定 | 依据摘要 |
|---|---|---|
| T1 NuGet 包获取与核验 | **PASS** | 官方端点 200、SHA-256 记录、nuspec 身份为 PSF/CPython、含 NuGet 签名文件、ZIP 完整（签名加密验证为 `[unconfirmed]`） |
| T2 原始运行时检查 | **PASS** | 3.13.17 / 64-bit；prefix 指向包内；12/12 关键扩展模块原生通过；无 Anaconda 路径 |
| T3 候选副本与路径隔离 | **PASS** | 候选位于含中文+空格目录，`sys.path` 全为候选路径 |
| T4 44 个依赖复制与对账 | **PASS** | 44/44 齐全、版本零偏差、抽样哈希一致、无自动引入 Anaconda 依赖 |
| T5 基础依赖导入 | **PASS** | 26/26 通过，全部来自 candidate |
| T6 PyTorch | **PASS** | 2.15.0+cpu，矩阵乘/归一化正确 |
| T7 FAISS | **PASS** | 1.15.0，第 7 条自命中 rank1、分数 1.0000 |
| T8 PyMuPDF | **PASS** | 1.28.2，生成→重开→提取 74 字符，关键字命中 |
| T9 BGE Embedding | **PASS** | `(3,512) float32`，范数 1.0，相关 0.4241 > 无关 0.1613 |
| T10 DLL 与环境隔离 | **PARTIAL** | 来源已全部查明（Anaconda 0 / venv 0 / UNKNOWN 0），但 **`msvcp140.dll` 来自 `C:\WINDOWS\SYSTEM32`**，存在系统外部依赖 |
| T11 AI 服务启动 | **PASS** | 18002 起服务、`/internal/health` 200、按四项身份核验停止、端口释放 |
| **总判定** | **PARTIAL** | 9 项 PASS + T10 PARTIAL；T1 的签名加密验证未完成 |

> **不得由"多数项 PASS"推导"运行时整体已通过"**。PARTIAL 的两处缺口（T10 系统 DLL 依赖、T1 签名未加密验证）已明确记录，见 §14。

---

## 2. T1 官方 NuGet 包来源及哈希 `[actual test]`

| 项 | 值 |
|---|---|
| 包 ID / 版本 | **python / 3.13.17** |
| 下载地址 | `https://api.nuget.org/v3-flatcontainer/python/3.13.17/python.3.13.17.nupkg` |
| 页面 | `https://www.nuget.org/packages/python/3.13.17` |
| HTTP 状态 | **200**（4.62 s） |
| 本地文件 | `.tmp\phase-6-b-2\downloads\python.3.13.17.nupkg` |
| **字节数** | **14,826,465 B（14.1 MB）** |
| **SHA-256** | `dce409744b088f94c6e37ba41f8100c384c27e029e843237364c602d30d475e5` |
| 下载时间 | 2026-12-13T16:20:29+08:00 |
| ZIP 完整性 | **OK**（`testzip()` 无错误） |
| 包内条目数 | **1,340** |
| 解压后总量 | **39,613,524 B（37.8 MB）** |
| NuGet 签名文件 | **存在**（`.signature.p7s`） |
| 签名加密验证 | **`[unconfirmed]`** —— 系统仅有 .NET **运行时**、**无 .NET SDK**，`dotnet nuget verify` 返回 `No .NET SDKs were found`；按边界未安装任何工具 |

**nuspec 元数据（包内原文）** `[read-only inspection]`：

```
id          : python
version     : 3.13.17
authors     : Python Software Foundation
title       : Python
description : Installs 64-bit Python for use in build scenarios.
projectUrl  : https://www.python.org/
repository  : github.com/Python/CPython.git
```

**页面所有者核验**：`nuget.org` 包页 HTML 中 `steve.dower` 命中 8 次、`CPython` 命中 9 次、`profiles/` 链接 6 处 `[actual test]`。页面采用前端渲染，**未能以纯文本方式稳定提取 Owners 段落**（`[unconfirmed]`：页面 owner 列表的逐行原文）；但**包内 nuspec 的 authors 与 repository 已足以确认这是 Python 官方（PSF / CPython 仓库）发布的包**。

> 结论：**来源身份可确认**（PSF 作者 + CPython 仓库 + 官方 nuget.org 端点 + 包内含签名），**签名有效性的密码学验证未完成**。

### 2.1 版本状态：3.13.17 vs 3.13.18 `[actual test]`

| 渠道 | 3.13.18 是否存在 | 3.13.x 最新 |
|---|---|---|
| **python.org FTP** | **存在**（`GET /ftp/python/3.13.18/` → 200） | 3.13.18 |
| **NuGet `python` 包** | **不存在**（3.13.x 共 31 个版本，末位为 3.13.17） | **3.13.17** |

**因此**：本轮固定的 **3.13.17 就是 NuGet 渠道当前最新的 3.13.x 可用版本**；"已被 3.13.18 取代"在 **python.org 侧成立**，但在 **NuGet 侧尚未跟进**。这削弱了"用旧版本"的风险，但**不改变"本轮结论只适用于 3.13.17"**的边界。

---

## 3. 实际包目录结构 `[read-only inspection]`

nupkg 解包到 `official-original\`（1,377 文件 / 38.6 MB），保留 NuGet 原始布局：

```
official-original\
├─ python.nuspec
├─ [Content_Types].xml, _rels\, package\, images\, build\
├─ .signature.p7s
└─ tools\                       ← 运行时全部内容在 tools\ 下
   ├─ python.exe            105,696 B
   ├─ pythonw.exe           104,160 B
   ├─ python313.dll       6,142,688 B
   ├─ python3.dll            72,416 B
   ├─ vcruntime140.dll      178,616 B
   ├─ vcruntime140_1.dll     50,112 B
   ├─ LICENSE.txt            33,861 B
   ├─ Lib\                  （标准库，含 Lib\site-packages\ = pip 26.2.2）
   ├─ DLLs\                 （20 个 .pyd + libssl-3.dll、libcrypto-3.dll、libffi-8.dll 等）
   ├─ libs\、include\
   └─ （无 Scripts\、无 *_pth、无 python313.zip 实体文件）
```

**与 6-B-1 代理运行时的结构差异**：NuGet 包是"完整安装布局"，**不需要 `._pth`**、**自带 pip**、**自带 `libssl`/`libcrypto`/`libffi`** 等原生 DLL。

---

## 4. T2 原始解释器检查 `[actual test]`

| 项 | 结果 |
|---|---|
| 版本 / 实现 / 位数 | **3.13.17 / cpython / 64-bit（AMD64）** |
| `sys.executable` | `...\official-original\tools\python.exe` |
| `sys.prefix` = `sys.base_prefix` | 均为 `...\official-original\tools` |
| `sys.flags.isolated` / `no_site` | False / False（标准模式，非隔离模式） |
| stdlib | `tools\Lib` |
| purelib | `tools\Lib\site-packages` |
| `sys.path` | `''`、`tools\python313.zip`、`tools\DLLs`、`tools\Lib`、`tools`、`tools\Lib\site-packages` |
| Anaconda / `.venv` 路径 | **无** |
| `DLLs` 下 `.pyd` | **20 个** |
| **是否含 pip** | **是**（site-packages 内置 `pip 26.2.2` + `pip-26.2.2.dist-info`；`Lib\ensurepip` 亦在） |
| 是否含 site-packages | 是（仅 pip） |

**12 项关键扩展模块导入（官方包原生，未额外补 DLL）**：

| 模块 | 结果 | 来源文件 |
|---|---|---|
| `_socket` | OK | `tools\DLLs\_socket.pyd` |
| `_ssl` | OK | `tools\DLLs\_ssl.pyd` |
| `_hashlib` | OK | `tools\DLLs\_hashlib.pyd` |
| `_ctypes` | OK | `tools\DLLs\_ctypes.pyd` |
| `_bz2` | OK | `tools\DLLs\_bz2.pyd` |
| `_lzma` | OK | `tools\DLLs\_lzma.pyd` |
| `_sqlite3` | OK | `tools\DLLs\_sqlite3.pyd` |
| `unicodedata` | OK | `tools\DLLs\unicodedata.pyd` |
| `zlib` | OK | 内建 |
| `pyexpat` | OK | `tools\DLLs\pyexpat.pyd` |
| `hashlib` | OK | `tools\Lib\hashlib.py` |
| `sqlite3` | OK | `tools\Lib\sqlite3\__init__.py` |

> **对比 6-B-1**：代理运行时最初 16 个模块失败、需补 14 个原生 DLL；**NuGet 包开箱即通过 12/12**，因为包内自带 `libffi-8.dll`、`libssl-3.dll`、`libcrypto-3.dll` 等。

**PYTHONHOME / PYTHONPATH 影响** `[actual test]`：故意设置错误的 `PYTHONHOME=D:\should_not_be_used` 后，解释器**直接崩溃**：

```
Fatal Python error: Failed to import encodings module
ModuleNotFoundError: No module named 'encodings'
```

→ **重要结论**：启动器**绝不能设置 `PYTHONHOME`**；`PYTHONPATH` 会被追加到 `sys.path`（可控）。

---

## 5. T3/T4 候选副本与依赖对账

### 5.1 T3 候选副本 `[actual test]`

| 项 | 值 |
|---|---|
| 候选路径（含中文+空格） | `.tmp\phase-6-b-2\路径 兼容 测试\candidate\` |
| 来源 | `official-original\tools\*`（扁平复制，**未改动原始目录**） |
| 文件数 / 容量 | **1,370 文件 / 40,462,328 B（38.6 MB）**，复制 0.8 s |
| 顶层 | `DLLs, LICENSE.txt, Lib, include, libs, python.exe, python3.dll, python313.dll, pythonw.exe, vcruntime140.dll, vcruntime140_1.dll` |
| 布局说明 | 官方原始为 `tools\` 前缀；候选**扁平化**，使 `candidate\Lib\site-packages` 正好是 purelib 位置（**未修改任何 `._pth`/配置文件**——本包无此类文件，无需配置） |

**路径隔离验证**（候选内运行，`[actual test]`）：`sys.executable`、`sys.prefix`、`sys.path` 全部指向 `路径 兼容 测试\candidate\...`，**Anaconda / .venv 路径 0 条**。

### 5.2 T4 44 个依赖复制与对账 `[actual test]`

| 项 | 源（6-B-1 基线，只读） | 目标（候选） |
|---|---|---|
| 路径 | `.tmp\phase-6-b-1\runtime\Lib\site-packages` | `...\candidate\Lib\site-packages` |
| 文件数 | 22,362 | **22,843**（+481，含 pip 官方文件） |
| 容量 | 883,265,258 B（842.3 MB） | **888,935,979 B（847.8 MB）** |
| 复制耗时 | —— | 19.0 s（**独立复制，未用硬链接**） |

**44 包对账**（`requirements-lock.txt` 43 项 + `jieba 0.42.1`）：

| 检查 | 结果 |
|---|---|
| 锁定项 | **43**（`requirements-lock.txt`，未修改） |
| 加 jieba | **44** |
| 候选 dist-info 总数 | **45**（44 + 官方自带 `pip 26.2.2`） |
| **缺失** | **无** |
| **版本不符** | **无**（逐项 name==version 与 dist-info 实际版本完全一致） |
| **额外项** | `pip 26.2.2`（**官方包自带**，非本轮安装；未删除官方文件） |

**抽样哈希（源 vs 目标）**：`torch/version.py`、`faiss/__init__.py`、`pymupdf/__init__.py`、`numpy/version.py` **4/4 完全一致**。

> 本轮**未下载新 wheel、未升级任何依赖、未执行 pip install**（候选中的 pip 只是官方自带，仅记录未使用）。

---

## 6. T5～T9 功能验证（全部在候选运行时内执行）`[actual test]`

运行身份：`executable = 路径 兼容 测试\candidate\python.exe`，`version = 3.13.17`，cwd = 项目根（通过 `sys.path` 只引入 `backend` 包，不含开发环境路径）。

| 项 | 结果 | 关键数据 |
|---|---|---|
| **T5 导入** | **26/26 PASS**（28.9 s） | 全部 26 个模块 `__file__` 均位于 `candidate\Lib\site-packages\...`；**模块来源分类：candidate 26 / 其他 0** |
| **T6 PyTorch** | **PASS** | `torch 2.15.0+cpu`、14 线程、CUDA False；`[[1,2],[3,4]]@[[5,6],[7,8]]=[[19,22],[43,50]]`；归一化后行范数 `[1.0, 1.0]` |
| **T7 FAISS** | **PASS** | `faiss 1.15.0`、`ntotal=100`、top3 = `[7,45,73]`、分数 `[1.0000, 0.1045, 0.0877]`、**第 7 条自命中 rank1 = True** |
| **T8 PyMuPDF** | **PASS** | `pymupdf 1.28.2`；生成 1 页 PDF → 重开 → 提取 **74 字符**、命中 `LocalRAG`；样本在 `tmp\t8-nuget-sample.pdf`（未触碰正式文档） |
| **T9 BGE** | **PASS** | 模型 `models\bge-small-zh-v1.5`（只读、离线）；输出 **`(3,512)` float32**、L2 范数 `[1.0,1.0,1.0]`；相关句 **0.4241** > 无关句 **0.1613**；加载 0.08 s、编码 0.048 s |

> T9 加载仅 0.08 s 是因为模型文件已在 OS 文件缓存（同一台机器刚跑过），**不代表冷机表现**。

---

## 7. T10 Windows DLL 与环境隔离 `[actual test]` + 证据

**方法**：`ctypes` 调用系统自带 `psapi.EnumProcessModulesEx` 枚举**本进程实际加载的模块**并取绝对路径（**未安装任何新工具**）。

| 分类 | 模块数 |
|---|---|
| candidate（候选目录） | **44** |
| windows（`C:\WINDOWS\...`） | **40** |
| other（非上述） | **1** —— `C:\ProgramData\Microsoft\Windows Defender\Platform\...\MpOav.dll`（安全软件注入，系统级） |
| **Anaconda** | **0** |
| **.venv** | **0** |
| **UNKNOWN（无法取得路径）** | **0** |

**关键第三方 DLL 实际路径** `[actual test]`：

| DLL | 来源分类 | 实际路径 |
|---|---|---|
| `torch_cpu.dll` | candidate | `...\candidate\Lib\site-packages\torch\lib\torch_cpu.dll` |
| `c10.dll` | candidate | `...\torch\lib\c10.dll` |
| `libiomp5md.dll` | candidate | `...\torch\lib\libiomp5md.dll` |
| `_swigfaiss.pyd` | candidate | `...\faiss\_swigfaiss.pyd` |
| `faiss.dll` | candidate | `...\faiss\faiss.dll` |
| `VCOMP140.DLL`、`libopenblas.dll` | candidate | `...\faiss_cpu.libs\...` |
| `mupdfcpp64.dll`、`_mupdf.pyd` | candidate | `...\pymupdf\...` |
| `python313.dll` | candidate | `...\candidate\python313.dll` |
| `libssl-3.dll` / `libcrypto-3.dll` | candidate | `...\candidate\DLLs\...` |
| `libffi-8.dll` | candidate | `...\candidate\DLLs\libffi-8.dll` |
| `VCRUNTIME140.dll` / `VCRUNTIME140_1.dll` | candidate | `...\candidate\...`（官方包自带） |
| **`msvcp140.dll`** | **windows** | **`C:\WINDOWS\SYSTEM32\msvcp140.dll`** |
| `numpy.libs\msvcp140-*.dll` | candidate | `...\numpy.libs\msvcp140-d64049c6...dll`（torch/numpy 自带的私有副本） |

**环境变量**：`PATH` 未包含 Anaconda/.venv 条目（记录于 `manifests\t10-dll-sources.json`）；`PYTHONHOME`/`PYTHONPATH` 在本次运行中未设置。

### 7.1 判定：**PARTIAL**

- ✅ **开发环境依赖已消除**：Anaconda 0、`.venv` 0、UNKNOWN 0，所有第三方 DLL 均来自候选目录或 Windows 系统目录；
- ⚠ **仍存在 1 个系统外部依赖**：`msvcp140.dll` 由 `C:\WINDOWS\SYSTEM32` 提供。**当前机器装了 VC++ 运行库所以能过；干净 Windows 上若无该运行库，torch 加载可能失败**。
- 因此**不能宣称"完全自包含"或"完全隔离"**；准确表述为：**"已查明全部加载来源，无开发环境依赖；但仍依赖 1 个系统级 MSVC C++ 运行库 DLL。"**

---

## 8. 中文与空格路径验证 `[actual test]`

候选运行时本身位于 `.tmp\phase-6-b-2\路径 兼容 测试\candidate\`（**同时含中文字符与空格**），T5–T9、T10、T11 **全部在该路径下执行并通过**：

- `sys.executable` / `sys.prefix` / `sys.path` 均正确反映中文+空格路径；
- torch/faiss/pymupdf/BGE 无路径解析错误；
- AI 服务从该路径启动成功（T11）。

→ **中文与空格路径可用（本轮范围内）**。仍需 6-E 在干净机器、不同盘符与更深层级路径下复验。

---

## 9. T11 AI 服务启动与安全退出 `[actual test]`

**启动前只读检查**（确认不影响正式数据）：

- `backend/` 内 **无 `sqlite3`、无数据库路径、无数据库写入代码**；
- `service.py` 无文件写入、无索引持久化；`app.py` 仅在处理上传时写临时目录（本次未上传）；
- → Python AI 服务**不接触正式数据库与索引**，可安全启动。

| 项 | 值 |
|---|---|
| 启动命令 | `candidate\python.exe -m uvicorn backend.internal_api.app:app --host 127.0.0.1 --port 18002` |
| 工作目录 | 项目根（仅用于导入 `backend` 包） |
| 隔离环境变量 | `TEMP/TMP`、`HF_HOME`、`TORCH_HOME`、`LOCALRAG_INTERNAL_TMP_DIR` 全部指向 `.tmp\phase-6-b-2\tmp\...` |
| PID / 路径 | **25588** / `...\路径 兼容 测试\candidate\python.exe` |
| 启动时间 | 2026-12-13 16:26:07.114（ticks `639327471671143611`） |
| `/internal/health` | **HTTP 200**，`status=ok`、`embedding.loaded=true`、`index.embedding_loaded=true`、`ollama.reachable=true`（仅 `/api/version` 只读探测，**未调用 generate/chat**） |
| `/internal/index/status` | **HTTP 200**，`document_count=0、chunk_count=0、faiss_ready=false`（空索引，未触碰正式数据） |
| 停止方式 | **四项身份核验**（PID 存在 ✔ / 名称 python ✔ / 路径属本阶段候选 ✔ / 启动时间 ticks 一致 ✔）后 `Stop-Process` |
| 停止结果 | 进程已退出、**18002 已释放** |

> 未启动 Java/前端；未修改正式数据库、索引、用户文档；未调用 Ollama 生成接口。

---

## 10. 正式环境完整性核查 `[read-only inspection]`

| 项 | 结果 |
|---|---|
| 12 个正式文件 SHA-256（源码 7 + 配置 1 + 前端 1 + 文档 3） | **12/12 未变** |
| `.venv` site-packages 子目录数 | **97**（与 6-B-1 一致） |
| `.venv` 体积 | 985.8 MB（未变） |
| PHASE 6-B-1 代理运行时 | **888.3 MB / 23,921 文件，未删除未修改**（`python.exe` SHA-256 前缀 `388fe2cf…`） |
| 正式数据库 | `data\localrag.db` 1,060,864 B，mtime **2026-12-11 23:55:34**（未变） |
| `data\uploads` | 2 个文件（未变） |
| `official-original\`（NuGet 原始解包） | **未被修改**（所有改动只发生在 `candidate\`） |
| 端口 | 8001/5173/18001/18002 **空闲**；8080 被 `steamwebhelper.exe` 占用（第三方）；11434 为**你的 Ollama**，全程未启停、未改配置 |

> 说明：本轮验证脚本曾出现**自身缺陷**（用小写 `hexdigest` 与大写短前缀比较，误报 11 个文件"变更"）。已用 PowerShell `Get-FileHash` **独立复核**：**12/12 未变**，并修正了 `manifests\final-integrity.json` 的判定。该缺陷属**检查方法问题，不涉及文件真实变化**。

---

## 11. 与 PHASE 6-B-1 代理运行时对照

| 维度 | 6-B-1 代理运行时（Anaconda 文件重建） | 6-B-2 NuGet 运行时 | 差异结论 |
|---|---|---|---|
| 版本 | 3.13.5 | **3.13.17** | NuGet 更新 |
| 来源 | Anaconda 二进制 | **python.org/NuGet（PSF 作者）** | 来源更清晰、许可更简单 |
| 结构 | `._pth` 模拟 embeddable 布局 | **完整安装布局，无 `._pth`** | NuGet 更省心 |
| 原生扩展模块 | 需补 **14 个 DLL**（6 组）才 12/12 通过 | **开箱 12/12 通过**（自带 libssl/libcrypto/libffi） | NuGet 显著更省事 |
| pip | 无 | **自带 26.2.2** | 构建期可用 pip |
| 依赖体积 | site-packages 842.3 MB | 同源复制 842.3 MB | 一致 |
| 运行时本体 | 约 46 MB（根+标准库+DLLs） | **38.6 MB**（tools 全量） | NuGet 略小 |
| DLL 来源追踪 | 未做 | **已做**（85 模块逐一定位） | 本轮补齐 |
| Anaconda 依赖 | 二进制即来自 Anaconda | **0 条 Anaconda 路径、0 个 Anaconda DLL** | 本轮明显更干净 |
| 系统依赖 | 未评估 | **`msvcp140.dll` 来自系统** | 新增待验证项 |
| 中文+空格路径 | 通过（复制副本） | **通过（候选本身即在该路径）** | 一致 |

---

## 12. 3.13.17 相对于 3.13.18 的版本状态与剩余风险

| 项 | 状态 |
|---|---|
| python.org 侧 | **3.13.18 已发布**（FTP 目录 200） |
| NuGet 侧 | **3.13.17 是最新可用** 3.13.x（31 个版本，无 3.13.18） |
| 本轮结论适用范围 | **仅 3.13.17**；不得写成"生产版本已选定" |
| 升级风险 | 若官方后续发布 NuGet 3.13.18，需重跑 T1–T11（预期差异小，但 ABI/依赖仍须实测） |
| 安全使用风险 | 3.13.17 相对 3.13.18 缺少最新安全补丁；**本项目为本地单机应用、不对外暴露服务**，风险可接受；若未来对外发布，建议跟进 |
| 是否需停止本轮 | **否** —— 未发现影响本候选安全使用的关键问题 |

---

## 13. 本阶段新增文件清单（含字节数/行数/SHA-256）

| 文件 | 字节数 | 行数 | SHA-256 |
|---|---:|---:|---|
| `downloads\python.3.13.17.nupkg` | 14,826,465 | — | `DCE409744B088F94…`（全值见 §2） |
| `scripts\t1_fetch_verify.py` | 5,554 | 144 | `4D82039B3EF67E1B…` |
| `scripts\t1b_supplement.py` | 4,889 | 127 | `2018EBE8E0A9E8F8…` |
| `scripts\t2_original_check.py` | 6,721 | 162 | `38CE262E8BC4151F…` |
| `scripts\t3_t4_candidate.py` | 6,375 | 167 | `C27B14C1F4091D0A…` |
| `scripts\t5_t9_functional.py` | 8,627 | 209 | `7D29D1C376E22010…` |
| `scripts\t10_dll_sources.py` | 4,768 | 132 | `263F9FA63E2A42B4…` |
| `scripts\final_integrity.py` | 5,866 | 133 | `CDFBE758963AF376…` |
| `scripts\fix_integrity.py` | 821 | 15 | `6FFBFF3D327037EC…` |
| `manifests\t1-package.json` | 3,017 | 85 | `6B659ADC354938F7…` |
| `manifests\t1-entries.txt` | 74,959 | 1,340 | `6683778ECB3B11CA…` |
| `manifests\t1-supplement.json` | 1,943 | 56 | `E2E7053A04411087…` |
| `manifests\t2-original-runtime.json` | 4,823 | 113 | `D47EF05360D47F3B…` |
| `manifests\t3_t4-candidate.json` | 1,746 | 50 | `A02D9C24289EB17A…` |
| `manifests\t4-dependencies.txt` | 1,497 | 45 | `2C8846D63B484E1D…` |
| `manifests\t5_t9-results.json` | 8,852 | 251 | `3F08B05FA99DFFA1…` |
| `manifests\t10-dll-sources.json` | 11,406 | 156 | `7D81977FA1EBE396…` |
| `manifests\t11-service.json` | 582 | 13 | `27EFB20927B18624…` |
| `manifests\final-integrity.json` | 9,241 | 145 | `B9B55F38E2A7670D…` |
| `manifests\created-files.json` | —— | —— | （本次汇总清单） |
| `logs\nuget-page.html` | 67,599 | — | `21D079EDA0C36FB6…` |
| `logs\t5_t9_console.log` | 13,918 | 86 | `D74FF7378EA3A056…` |
| `logs\t10_console.log` | 10,176 | 63 | `14E5E21D38150D19…` |
| `logs\t11-service.log` | 1,392 | 12 | `B8CB066D5623380C…` |
| `tmp\t8-nuget-sample.pdf` | 1,064 | — | `B03EAA84428013A1…` |

**目录占用**：`official-original\` 1,377 文件 / 38.6 MB；`路径 兼容 测试\candidate\` 23,919 文件 / **885.5 MB**；`phase-6-b-2\` 总计 **938.5 MB**。全部保留未清理，供审核复核。

---

## 14. 未解决问题及证据缺口

| # | 项 | 状态 | 说明 |
|---|---|---|---|
| G-1 | NuGet 包签名**密码学验证** | `[unconfirmed]` | 系统无 .NET SDK，`dotnet nuget verify` 不可用；只确认 `.signature.p7s` 存在。验证需安装 SDK 或 nuget.exe → **需授权** |
| G-2 | 包页 Owners 段落的逐行原文 | `[unconfirmed]` | 页面前端渲染，HTML 中确认 `steve.dower`×8、`CPython`×9、`profiles/`×6，但未能提取结构化 owners 文本；**nuspec authors=PSF 已可佐证官方身份** |
| G-3 | `msvcp140.dll` 的系统依赖 | **PARTIAL 根因** | 需在无 VC++ 运行库的干净机器实测；或评估随包携带（注意微软再分发条款） |
| G-4 | 干净 Windows 10/11 全量运行 | `[not tested]` | 本轮仅在本机验证；6-E 必做 |
| G-5 | NuGet 3.13.18 未出现 | 观察项 | 需持续跟进官方发布，出现后重跑验证 |
| G-6 | 未覆盖模块/可选依赖路径 | `[not tested]` | 仅验证 26 个顶层模块与 V3–V9 业务路径 |
| G-7 | 候选 site-packages 中含官方 pip（45 个 dist-info） | 记录项 | 未使用 pip、未在候选中安装任何包；正式打包时是否保留 pip 属 6-B-3 决策 |

---

## 15. 下一步建议

1. **6-B-3 可基于本候选推进**：Java 运行时（Temurin 21 JRE）+ `dist` 打进 jar `static\` + 路径锚定 + `application-name`（D-8）；
2. **补齐 G-3**：优先在干净机器上验证是否缺 `msvcp140`；若缺，评估随包携带 VC++ 运行库（需核对微软再分发条款）；
3. **补齐 G-1**（可选）：若需签名强验证，需安装 .NET SDK 或 nuget.exe（**需单独授权**）；
4. **启动器约束**（来自 T2）：**绝不可设置 `PYTHONHOME`**；`PYTHONPATH` 仅在需要导入 `app\python` 业务包时设置；
5. **正式打包时须决策**：候选 runtime 内的 `pip 26.2.2` 是否保留（保留更灵活、但增加攻击面与许可清单项）；
6. **版本跟进**：NuGet 发布 3.13.18 后重跑 T1–T11，再决定是否升级。

---

## 16. 本次执行边界与未执行事项

| 项 | 状态 |
|---|---|
| 下载来源 | **仅** `api.nuget.org` 官方端点（沙箱阻断 schannel，改用项目 Python 的 OpenSSL 栈完成 HTTPS；未安装任何工具） |
| 修改正式源码/配置/依赖/数据库/模型 | **未修改**（12 个文件 SHA 全部未变） |
| `.venv` / Anaconda / 系统 PATH | **未修改** |
| PHASE 6-B-1 代理运行时 | **未删除、未修改**（888.3 MB，23,921 文件） |
| PHASE 6-A / 6-B-1 / 部署提案文档 | **未修改** |
| 全局安装 Python/.NET/NuGet/诊断工具 | **未安装** |
| 启停现有 LocalRAG 服务 | **未执行**（仅启动/停止了本阶段 18002 服务，且按四项身份核验后停止） |
| Ollama | **未启停、未改配置**；仅由现有代码做 `/api/version` 只读探测；**未调用 `/api/generate`、`/api/chat`** |
| 创建 `LocalRAG-Portable\` | **未创建** |
| Git / GitHub | **未初始化、未创建、未上传** |
| 进入 PHASE 6-B-3 | **未进入** |
| 切换其他 Python 方案（完整安装器 / PBS） | **未执行** |

---

**报告结束。本轮结果不自动授权完整安装器方案、PBS、Java 运行时集成、正式便携打包或 PHASE 6-B-3。**
