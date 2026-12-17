# PHASE 6-B-1 独立 Python 运行时兼容性验证报告（修订版 v2）

- 项目：**LocalRAG 本地知识库智能问答系统**（`D:\GraduationProject\LocalRAG`）
- 阶段：**PHASE 6-B-1（独立 Python 运行时兼容性验证）**
- 依据文档：`docs/PHASE-6/PHASE-6-A-DEPLOYMENT-ARCHITECTURE-AND-PRECHECK.md`（v2.3 最终设计版）
- 首次执行：**2026-12-13 15:19 – 15:52（+08:00）**
- 报告修订：**2026-12-13**（依据审核意见做证据一致性修订；**未重跑任何验证**）
- 文档性质：验证实施报告。**本报告不代表 PHASE 6-B-2 已获授权**，也不代表任何运行环境已替换。

---

## 0. 最终判定

| 判定对象 | 结果 | 证据状态 |
|---|---|---|
| **官方 python.org Embeddable 发行版能否承载本项目依赖** | **BLOCKED（未能验证）** | 未取得官方发行版：沙箱阻断所有 TLS/HTTP 出站（§3.1），本机全盘检索无 `python3*._pth`（embeddable 发行版特征文件）命中 |
| **代理隔离 Python 3.13.5 运行时能否承载本项目依赖** | **PASS（V1–V8 通过）** | 见 §2；依赖数量对账见 §4 |
| **本阶段总判定** | **PARTIAL** | 依据：一项通过（代理）、一项阻塞（官方） |

### 0.1 判定用语边界（本次修订重点）

- 「代理运行时 **PASS**」= **在该代理运行时中，本次测试覆盖到的模块导入与功能调用全部通过**；**不等于** "隔离运行时已被证明可替代正式运行时"。
- 「官方 Embeddable **BLOCKED**」= **未取得官方发行版，因此没有任何官方包的实际验证证据**；不得表述为"官方 embeddable 不可行"（不可行与否尚未测到）。
- 二者的关系：**代理运行时使用的是 Anaconda 分发的 CPython 3.13.5 二进制**（`python.exe`、`python313.dll`、标准库、`DLLs\*.pyd` 以及 14 个原生 DLL 均复制自 `D:\develop\Anaconda3`），只是被搬到一个新目录并配以 `._pth`。因此它可以证明"**路径搬移后可用**"，**不能证明"与 Anaconda 在供应链上无关"**。

---

## 1. 隔离验证环境说明

| 项 | 值 |
|---|---|
| 验证根目录 | `D:\GraduationProject\LocalRAG\.tmp\phase-6-b-1\`（项目内临时目录） |
| 隔离运行时 | `.tmp\phase-6-b-1\runtime\`（**888.3 MB**） |
| 解释器来源 | **只读复制**自 `D:\develop\Anaconda3`：`python.exe`、`pythonw.exe`、`python313.dll`、`python3.dll`、4 个 MSVC 运行库 DLL、`DLLs\*.pyd`（**34 个**）、`Lib\` 标准库（**27.1 MB**）；**未修改 Anaconda 任何文件** |
| 路径隔离方式 | 写入 `python313._pth`：`python313.zip` / `.` / `DLLs` / `Lib` / `Lib\site-packages` / `import site` |
| 依赖部署方式 | **离线 wheel 解包**（详见 §4 对账表）；**未使用 pip 安装**（原因见 §3.2） |
| 版本策略 | 全部按正式 `.venv` 的 `pip list` 精确锁定，**未替换任何版本** |
| TEMP/TMP | 重定向到 `.tmp\phase-6-b-1\tmp` |
| 服务端口 | V7 使用 **18001**，**未占用** 8001/8080/5173 |
| 网络 | **全程无网络**（也不可用） |

### 1.1 与任务要求的偏差（如实登记）

| # | 偏差 | 原因 | 影响 |
|---|---|---|---|
| D-1 | 未使用官方 embeddable 包，改用本地 CPython 二进制重建 | 沙箱阻断 TLS/HTTP（§3.1）；本机无 embeddable 发行版 | **V1 的官方口径未验证**；代理结论不能套用到官方包 |
| D-2 | 依赖用 **wheel 解包**而非 `pip install` | `pip install --target` 收尾移动目录被拒（`WinError 5`）；`ensurepip` 失败（§3.2） | 安装动作与标准 pip 流程不等价（**包内容一致**，但元数据/入口点/卸载记录等未经验证，见 §3.2 边界说明） |
| D-3 | `jieba` 从正式 venv **复制已安装包**而非 wheel 安装 | jieba wheel 仅存在于工作区外的 pip 缓存，沙箱拒绝读取（`Permission denied`） | 单包部署方式不同；版本一致（0.42.1），dist-info 一并复制 |

---

## 2. V1～V8 逐项测试结果

| 编号 | 验证项 | 结果 | 关键证据 |
|---|---|---|---|
| **V1** | Python 运行（隔离解释器独立启动） | **PASS（代理口径）** | 3.13.5 / 64bit；`sys.prefix == sys.base_prefix == 隔离目录`；`sys.flags.isolated=1`；`sys.path` 仅 4 项隔离路径 |
| **V2** | 基础依赖导入 | **PASS** | 26 个模块 **26/26** 导入成功，0 失败（§2.2） |
| **V3** | PyTorch | **PASS** | torch 2.15.0+cpu；矩阵乘结果 `[[19,22],[43,50]]` 正确；L2 归一化后每行范数 = 1.0；`cuda_available=False`；耗时 1.78 s |
| **V4** | FAISS | **PASS** | faiss 1.15.0；100 条 512 维索引；查询第 7 条自命中 rank1，分数 1.0000；0.27 s |
| **V5** | PyMuPDF | **PASS** | pymupdf 1.28.2；生成 1 页 PDF → 重开 → 提取 68 字符，关键字命中；0.10 s |
| **V6** | BGE 真实 Embedding | **PASS** | 模型目录 `models\bge-small-zh-v1.5`；输出 `(3,512) float32`，每行 L2 范数 = 1.0；相关句相似度 **0.4241** > 无关句 **0.1613**；加载 11.67 s，编码 0.047 s |
| **V7** | AI 服务启动 + 健康检查 | **PASS** | `uvicorn backend.internal_api.app:app --port 18001`；`/internal/health` **200**、`embedding.loaded=true`；`/internal/index/status` 200；PID 23368，停止前核验路径属隔离运行时，停止后端口释放 |
| **V8** | 兼容性评估 | **PASS（有证据边界）** | 中文+空格路径整目录复制后复测通过（§2.4）；DLL 依赖识别结果见 §2.3，**闭包未穷尽** |

### 2.1 V1 实际输出与**证据边界**

```
VERSION=3.13.5
ARCH=64bit
EXEC=D:\GraduationProject\LocalRAG\.tmp\phase-6-b-1\runtime\python.exe
PREFIX=D:\GraduationProject\LocalRAG\.tmp\phase-6-b-1\runtime
BASE_PREFIX=D:\GraduationProject\LocalRAG\.tmp\phase-6-b-1\runtime
ISOLATED_FLAG=1
sys.path: [runtime\python313.zip, runtime, runtime\Lib, runtime\Lib\site-packages]
```

**本次修订明确区分四个层次**：

| 层次 | 本次证据 | 结论边界 |
|---|---|---|
| ① Python **模块搜索路径**（`sys.path`） | 已记录，仅 4 项隔离路径，无 Anaconda 路径 | ✅ **可以确认**：模块搜索路径已与 Anaconda 安装路径隔离 |
| ② Python 扩展模块（`.pyd`） | 34 个 `.pyd` 复制自 Anaconda `DLLs\`，且能正常导入 | ⚠ 仅说明"这些 `.pyd` 在新目录下加载成功" |
| ③ **Windows 原生 DLL 的加载来源** | **未记录**（未使用 Process Monitor / `GetModuleFileName` 等工具追踪实际加载路径） | ❌ **不能确认**：无法证明运行时只加载了包内 DLL、未回落系统目录或 Anaconda 目录 |
| ④ 环境变量与系统运行库 | `PATH` 等未清理；系统 VC++ 运行库是否参与未验证 | ❌ **不能确认** |

因此，本报告**不再使用**"完全不依赖 Anaconda"这类绝对表述。当前可支持的准确表述是：

> **代理运行时的 Python 模块搜索路径已与 Anaconda 安装路径隔离；在整体复制到另一目录（含中文与空格）后，V3/V4/V6 相关导入与功能测试仍通过。**

DLL 来源问题已列入 §11 待确认事项，需在干净 Windows 环境中复查。

### 2.2 V2 导入清单（26 个模块，26/26 PASS）

该计数是 **Python 顶层模块导入数**，**不等于依赖包数（44 个，见 §4）**：多个包对应同一顶层模块（如 `PyYAML`→`yaml`、`python-docx`→`docx`、`pymupdf`→`fitz`），也有包不单独成模块（如 `setuptools`、`huggingface_hub` 的子模块）。

`torch`、`faiss`、`fitz(pymupdf)`、`numpy`、`transformers`、`tokenizers`、`safetensors`、`jieba`、`rank_bm25`、`fastapi`、`uvicorn`、`pydantic`、`multipart`、`lxml`、`docx`、`huggingface_hub`、`sympy`、`networkx`、`filelock`、`fsspec`、`charset_normalizer`、`requests`、`yaml`、`regex`、`tqdm`、`packaging`

### 2.3 V8 关键发现：隔离运行时需额外携带**原生 DLL**（数量已重新核对）

**过程记录（保留不利证据）**：仅用 `python313.dll + DLLs\*.pyd + 标准库` 启动时，26 个模块中 **16 个失败**，错误为 `No module named '_socket'`、`'_ctypes'`、`'unicodedata'`、`'_bz2'`。分两批补齐后全部恢复：先补 `._pth` 中的 `DLLs` 路径（修复 `_socket`/`unicodedata`），再补 14 个原生 DLL（修复 `_ctypes`/`_bz2`/`_lzma`/`_ssl`/`_sqlite3`）。

**实际保留在 `runtime\` 根目录的文件共 19 个**，其中：

| 类别 | 文件数 | 具体文件 |
|---|---|---|
| Python 运行时本体（非"依赖 DLL"） | **5** | `python.exe`、`pythonw.exe`、`python313.dll`、`python3.dll`、`python313._pth` |
| **原生依赖 DLL（本次补充）** | **14** | 见下表 |

**原生依赖 DLL 分组（6 组，共 14 个文件）**：

| 组 | 文件数 | 具体文件 | 关联模块（观测） |
|---|---:|---|---|
| 1. MSVC 运行库 | 4 | `vcruntime140.dll`、`vcruntime140_1.dll`、`vcruntime140_threads.dll`、`msvcp140.dll` | 解释器与 C++ 扩展（torch 等） |
| 2. OpenSSL | 2 | `libssl-3-x64.dll`、`libcrypto-3-x64.dll` | `_ssl`、`_hashlib` |
| 3. 压缩库 | 3 | `libbz2.dll`、`liblzma.dll`、`zlib.dll` | `_bz2`、`_lzma` |
| 4. XML 解析 | 1 | `libexpat.dll` | `pyexpat` |
| 5. SQLite | 1 | `sqlite3.dll` | `_sqlite3` |
| 6. libffi | 3 | `ffi-8.dll`、`ffi-7.dll`、`ffi.dll` | `_ctypes` |
| **合计** | **14** | —— | —— |

**必须注明的三点**：

1. 原报告写"9 类原生 DLL"是**表格行数**（9 行分组条目）的口径，与实际文件数不同，本次已按"6 组 / 14 个文件"更正。
2. `ffi-8.dll`、`ffi-7.dll`、`ffi.dll` **三个文件都实际复制进运行时并保留**，**不是"候选替代"**；但**未做"只留其中一个"的排除实验**，因此**无法确认实际生效的是哪一个**（推测与 CPython 3.13 的 libffi ABI 版本有关，属**未验证推测**）。
3. 本次仅证明"**补齐这批 DLL 后，测试覆盖的模块与功能均可用**"，**不能声称 DLL 闭包已穷尽**。准确表述为：
   > **"本次测试中已识别并补齐的 DLL 依赖集合"**（6 组 14 个文件），**不是完整且最终的 DLL 清单**。

**对 PHASE 6-B-2 的直接含义**：官方 embeddable 包自带的 DLL 集合是否覆盖 `_ctypes`/`_bz2`/`_lzma`/`_sqlite3` 等依赖，**必须实测**，不得假设。

### 2.4 V8 路径兼容性（中文 + 空格）

把 888.3 MB 运行时整体复制到 `...\phase-6-b-1\路径 兼容 测试\`（同时含中文字符与空格）后复测：

```
EXEC: D:\...\路径 兼容 测试\python.exe
PREFIX: D:\...\路径 兼容 测试
torch 2.15.0+cpu | faiss 1.15.0 | pymupdf 1.28.2
matmul: [[2.0,2.0],[2.0,2.0]] | faiss ntotal: 8 | top1 self-hit: True
RESULT: OK
```

→ **含中文与空格的安装路径在代理运行时下可用**（仍受 §2.1 ③④ 的边界约束：DLL 实际加载来源未追踪）。该副本已在清理阶段删除（§4.2）。

---

## 3. 关键命令与错误证据

### 3.1 网络阻断（导致官方 embeddable 无法获取）

```
=== curl.exe 测试 ===
curl: (35) schannel: AcquireCredentialsHandle failed: SEC_E_NO_CREDENTIALS (0x8009030E) - 安全程序包没有可用的凭证

=== TLS1.2 后的 Invoke-WebRequest ===
仍失败: 基础连接已经关闭: 接收时发生错误。

=== 纯 HTTP 测试 ===
http://mirrors.aliyun.com => 失败: 基础连接已经关闭: 接收时发生错误。

=== 全盘搜索 embeddable 发行版 ===
python3*._pth 命中: 0 处
```

（`pip config` 中虽设有 `index-url = https://mirrors.aliyun.com/pypi/simple/`，同样不可用。）

### 3.2 pip 失败记录，以及 embeddable 与 pip 的关系（本次修订重点）

**A. 本次遇阻的原始记录（保留）**

```
Installing collected packages: ...（43 个）...
ERROR: Could not install packages due to an OSError: [WinError 5] 拒绝访问:
'D:\GraduationProject\LocalRAG\.tmp\phase-6-b-1\tmp\pip-target-u3fkxspm\lib'
```

用隔离解释器创建 venv 时 `ensurepip --upgrade --default-pip` 返回非零，pip 未装入（`No module named pip`）。

**B. 关于"官方 Embeddable 与 pip"的准确表述（更正原报告 §3.2 的措辞）**

| 事实 | 说明 |
|---|---|
| **官方 Embeddable 包不包含 pip** | 该发行版定位是"最小可嵌入运行时"，默认不含包管理器；这是设计取舍，不是缺陷 |
| **Embeddable 不是按"完整 Python 安装环境"设计的** | 它面向"被宿主程序内嵌/随应用分发"，默认路径行为（`._pth`）、无 `site-packages` 自动设置、无 pip 等都与常规安装不同 |
| **因此不应把"能否在该运行时中执行普通 pip install"设为唯一或必需的适配条件** | 便携应用更常见的做法是：**在独立构建环境中准备锁定版本的依赖 → 随应用分发 → 部署到最终运行时目录**（这正是本次采用的方式） |
| **若未来采用 pip 辅助构建依赖目录，应明确这是构建阶段行为** | 构建期用 pip 准备好 `site-packages`（或 wheel 集），**不代表最终运行时需要或支持 pip**；最终运行时不要求联网、不要求 pip 存在 |

> **官方文档引用**：以上关于 Embeddable 包定位与内容的描述，依据 Python 官方文档《Using Python on Windows》中的 "The embeddable package" 章节：
> <https://docs.python.org/3/using/windows.html#the-embeddable-package>
> **说明**：本次全程离线（§3.1），**未能取回该页面原文**，故此处只引用章节名与链接作为出处理依据，**未逐字引用官方文字**；具体包内文件构成需在取得官方包后逐项核对（列入 §11）。

**C. wheel 解包与 pip 安装的等价性（更正原报告的过度表述）**

原报告写"解包产物与 pip 安装结果在运行语义上等价"，**该表述越界，现更正为有证据边界的结论**：

| 本次**可以**证明 | 本次**不能**证明 |
|---|---|
| 指定 wheel 的内容被解包到指定目录 | 所有安装行为（脚本生成、`RECORD` 校验、`direct_url.json`、卸载/升级记录）与 pip 一致 |
| `site-packages` 中存在 44 个包的 `dist-info` 元数据（§4） | 入口点（console_scripts 等）生成与 pip 一致（本次未逐项校验） |
| **本次测试覆盖到的 26 个模块导入、V3–V6 功能调用、V7 服务启动均在该目录下通过** | 未覆盖的模块/子功能、可选依赖、运行时动态加载的插件在该目录下同样可用 |

即：**"本次测试覆盖到的范围"通过 ≠ "所有包的所有运行语义与 pip 安装等价"。**

---

## 4. 依赖数量对账（本次修订新增，逐项核对）

### 4.1 三个口径先分清

| 口径 | 数值 | 依据 |
|---|---:|---|
| 正式 `.venv` 的 `pip list` 条目 | **45**（**含 pip**） | `pip list --format=freeze` 实测 |
| **项目依赖包（不含 pip）** | **44** | 45 − 1（pip） |
| `requirements-lock.txt` 条目 | **43** | 生成时**排除 jieba**（其 wheel 无法读取），仍含 pymupdf |
| V2 的"26/26" | **26 个顶层模块** | 与包数不同口径（§2.2），不可与 44 相加比较 |

### 4.2 逐项对账表

| 来源 | 包数量 | 包名与版本 | 说明 |
|---|---:|---|---|
| **wheel 解包**（`install_wheels.py` + `wheel-extract.json`） | **42** | `annotated-doc 0.0.7`、`annotated-types 0.8.0`、`anyio 4.16.0`、`certifi 2026.11.20`、`charset-normalizer 3.5.3`、`click 8.5.1`、`colorama 0.4.6`、`faiss-cpu 1.15.0`、`fastapi 0.165.2`、`filelock 4.3.2`、`fsspec 2026.9.0`、`h11 0.16.0`、`huggingface-hub 0.36.2`、`idna 3.21`、`jinja2 3.1.6`、`lxml 6.2.1`、`markupsafe 3.0.4`、`mpmath 1.3.0`、`networkx 3.7`、`numpy 2.1.3`、`opentelemetry-api 1.46.1`、`packaging 26.4`、`pydantic 2.14.4`、`pydantic-core 2.50.5`、`python-docx 1.2.0`、`python-multipart 0.0.34`、`pyyaml 6.0.4`、`rank-bm25 0.2.2`、`regex 2026.12.2`、`requests 2.34.2`、`safetensors 0.8.0`、`setuptools 84.2.1`、`starlette 1.10.0`、`sympy 1.14.0`、`tokenizers 0.22.2`、`torch 2.15.0+cpu`、`tqdm 4.70.1`、`transformers 4.57.6`、`typing-extensions 4.16.0`、`typing-inspection 0.4.5`、`urllib3 2.8.0`、`uvicorn 0.55.0` | 逐个来自 `wheel-extract.json` 的 `ok` 数组；来源目录为 `.tmp\phase-1c-2b\wheelhouse`、`.tmp\wheels-2a3a`、`.tmp\wheels-3b` |
| **PyMuPDF 单独处理** | **1** | `pymupdf 1.28.2`（`pymupdf-1.28.2-cp310-abi3-win_amd64.whl`） | 该 wheel 位于 `.tmp\phase-2a-2-audit`，**不在** `install_wheels.py` 的搜索目录内，故 `wheel-extract.json` 记为 `missing`；**未计入上面 42 个**，不存在重复计数 |
| **jieba 从 venv 复制** | **1** | `jieba 0.42.1` + `jieba-0.42.1.dist-info` | wheel 位于工作区外 pip 缓存（沙箱拒绝读取）；**`requirements-lock.txt` 中已排除**，故**不重复计数** |
| **合计** | **44** | —— | 42 + 1 + 1 = **44**，与"项目依赖包（不含 pip）44 个"**一致** |

### 4.3 复核方式与结论

- 复核依据：`runtime\Lib\site-packages` 下实际存在 **44 个 `*.dist-info`** 目录（含 `jieba-0.42.1.dist-info`、`pymupdf-1.28.2.dist-info`）；
- 与 `requirements-lock.txt`（43 项）+ jieba（1 项）**逐项比对，无遗漏、无重复**；
- 名称差异说明：`pip` 口径使用连字符（如 `annotated-doc`），`dist-info` 使用下划线（`annotated_doc`），二者为**同一包**，非重复项；
- 包体总量：42 个 wheel 合计 **181.9 MB**（`wheel-extract.json` 的 `bytes` 求和）；`site-packages` 实际占 **842.3 MB**（解包后包含 `torch\lib` 等未压缩内容）。

> **无法还原的部分（登记为偏差）**：`wheel-extract.json` 未记录 pymupdf 与 jieba；二者的来源已由本报告 §4.2 依据 `unpack_pymupdf.py` 的硬编码路径与本次复制命令还原，**但脚本未落盘"复制 jieba"的动作日志**（该动作由命令行直接执行）。此项属**证据链缺口**，不影响 44 = 42+1+1 的算术与 `dist-info` 实物核对结果。

### 4.4 临时验证文件清单及清理情况

**保留（供复核/复现）**

| 路径 | 大小 | 内容 |
|---|---|---|
| `.tmp\phase-6-b-1\runtime\` | **888.3 MB** | 隔离运行时（根 19 文件 16.0 MB + `Lib` 869.5 MB〔其中 `site-packages` 842.3 MB、标准库 27.1 MB〕+ `DLLs` 2.9 MB/34 个 `.pyd`） |
| `.tmp\phase-6-b-1\logs\` | 5 个文件 ~33 KB | `pip-install.log`、`wheel-extract.json`、`v3_v6_console.log`、`v3_v6_result.json`、`v7-service.log` |
| `.tmp\phase-6-b-1\` 根 | 6 个脚本 ~10.5 KB | `install_wheels.py`、`unpack_pymupdf.py`、`v2_imports.py`、`v2_native.py`、`v3_v6_test.py`、`v8_cnpath.py` |
| `.tmp\phase-6-b-1\requirements-lock.txt` | 805 B | 精确版本锁定（43 项） |

**已删除**

| 路径 | 大小 | 原因 |
|---|---|---|
| `.tmp\phase-6-b-1\路径 兼容 测试\` | 888.3 MB | 中文+空格路径测试的完整副本，验证后删除 |
| `.tmp\phase-6-b-1\venv\` | 0.5 MB | pip 未装成的半成品 venv |
| `tmp\` / `pipcache\` / `wheels\` | ≈0 MB | 临时目录与空缓存 |

清理前 **1,777.2 MB** → 清理后 **888.4 MB**（净释放 888.8 MB）。**未触碰** `.venv`、`models\`、`data\`、`backend\`、`java-backend\`、`frontend\`、`docs\`（除本报告）。

---

## 5. 正式项目文件变更核查（前后 SHA-256 对照）

| 文件 | 执行前前缀 | 执行后前缀 | 结论 |
|---|---|---|---|
| `backend\embedding.py` | `6BE94D65…` | `6BE94D65…` | 未变 |
| `backend\rag_pipeline.py` | `DB9BD355…` | `DB9BD355…` | 未变 |
| `backend\chunking.py` | `8DED499C…` | `8DED499C…` | 未变 |
| `backend\vector_store.py` | `98B93091…` | `98B93091…` | 未变 |
| `backend\bm25_retriever.py` | `F84BE94D…` | `F84BE94D…` | 未变 |
| `backend\hybrid_retriever.py` | `70439740…` | `70439740…` | 未变 |
| `backend\internal_api\app.py` | `F144BD3B…` | `F144BD3B…` | 未变 |
| `java-backend\src\main\resources\application.properties` | `135992A5…` | `135992A5…` | 未变 |
| `frontend\index.html` | `3270DF17…` | `3270DF17…` | 未变 |
| `docs\PHASE-6\PHASE-6-A-…-PRECHECK.md` | `597CFDB0…` | `597CFDB0…` | 未变 |

**10/10 一致**，无非授权修改。

---

## 6. 当前开发环境完整性核查

| 项 | 执行前 | 执行后 | 结论 |
|---|---|---|---|
| `.venv` Python 版本 | 3.13.5 | 3.13.5 | 未变 |
| `.venv` site-packages 目录数 | 97 | 97 | 未变 |
| `.venv` 总体积 | 985.8 MB | 985.8 MB | 未变 |
| Anaconda 可用性 | `python -c print('ok')` | 仍返回 ok | 未变（仅被只读复制） |
| 端口 8001 / 5173 | 空闲 | 空闲 | 未启动任何正式服务 |
| 端口 8080 | 被 `steamwebhelper.exe`(PID 23124) 占用 | 同前 | **第三方程序，非本项目** |
| 端口 18001（V7） | 空闲 | 空闲 | 已核验身份后停止并释放 |
| Ollama | 运行中（未操作） | 运行中（未操作） | 未启停、未改配置；V7 健康检查仅由现有代码做 `/api/version` 只读探测 |

---

## 7. 结论：Embeddable Python 是否适合作为正式运行时

**结论：本阶段仍无法判定"官方 embeddable 是否适合"，但已就"依赖栈本身"获得较强的正面证据。**

| 问题 | 结论 | 边界 |
|---|---|---|
| 现有依赖栈能否跑在**被搬移过目录的 3.13.5 运行时**上 | **可以**（V1–V7 通过） | 仅限本次覆盖的 26 个模块与 V3–V7 功能路径 |
| 依赖是否与 **Anaconda 的安装路径**耦合 | **不耦合**（`sys.path` 隔离 + 整目录复制后可用） | 仅模块搜索路径层面；**DLL 加载来源未追踪** |
| 是否只靠"pip 装过"就够了 | **不够** | 需显式携带 6 组 14 个原生 DLL（§2.3），否则 `_ctypes`/`_bz2`/`_ssl`/`_sqlite3` 不可用 |
| 官方 embeddable 包是否可行 | **未知（BLOCKED）** | 未取得官方包；官方包 DLL 集合与本代理运行时的差异**未实测** |

**因此本阶段不建议、也未执行任何运行时替换。**

---

## 8. 替代方案与待验证风险（仅评估，未实施）

| 方案 | 优点 | 风险 / 待验证点 |
|---|---|---|
| **A. 官方 python.org Embeddable 3.13.x** | 体积小、官方维护、专为分发设计 | ①需先取得 zip；②**是否自带 `_ctypes`/`_bz2`/`_lzma`/`_sqlite3` 所需 DLL 必须实测**；③**包内不含 pip**——依赖应在**构建阶段**准备后随包分发，不要求运行时 pip；④`._pth` 需正确包含 `DLLs` 或扩展模块位置 |
| **B. python-build-standalone** | 自带完整依赖，通常已含运行库 | 需下载（当前网络不可用）；体积较大 |
| **C. 完整 CPython 安装器 + 复制安装目录** | 与本次代理结构最接近（已验证该结构可运行） | 体积大；可能依赖系统 VC++ 运行库；许可与分发条款需确认 |
| **D. conda-pack / Miniforge** | 生态完整、打包成熟 | 体积大（>1 GB）；与轻量便携目标冲突 |
| **E. 继续用当前 `.venv`**（不可行，仅对照） | 无需改动 | `pyvenv.cfg` 绑定 `D:\develop\Anaconda3`，换机即失效（PHASE 6-A 已判为不可搬移） |

**共同待验证项**：干净机器上的 VC++ 运行库需求；原生 DLL 的完整闭包与实际加载来源；包体总量（本次代理 888.3 MB + jar 34.8 MB + BGE 91.9 MB + 裁剪 JRE 约 50–70 MB ≈ **1.07–1.09 GB**，与 D-2 的 1.2 GB 预期相符）。

---

## 9. PHASE 6-B-2 的建议前置条件

1. **必须先取得实际候选运行时**（官方 embeddable zip，或明确改用方案 B/C），并做**逐文件清单核对**（对照 §3.2 的官方文档口径）；
2. 依赖准备应理解为**构建阶段行为**：在独立构建环境（可用 pip）生成锁定版本的依赖目录，再随包分发；**不要求最终运行时具备 pip，也不要求联网**；
3. 把 **DLL 闭包检查**固化为固定步骤（缺任一即判失败），并**记录实际加载来源**（而非仅看 import 是否成功）；
4. `jieba` 需准备可离线获取的 wheel（本次只能从 venv 复制）；
5. 明确 `index.html` 的 `application-name` 补充（PHASE 6-A 的 D-8/R-13）仍属 6-B 范围；
6. 本报告 `.tmp\phase-6-b-1\runtime\` 可作为 6-B-2 的**对照基线**（同一套包、同一版本），用于区分"运行时差异 vs 包差异"；
7. **不因本次修订而降低上述要求**：6-B-2 仍需取得实际候选运行时、验证依赖加载、验证完整服务运行。

---

## 10. 本次修订说明（v1 → v2）

| 修订项 | v1 表述 | v2 更正 | 依据 |
|---|---|---|---|
| Embeddable 与 pip | 未区分"运行时是否需要 pip" | 明确"官方 embeddable 不含 pip、不应作为适配必要条件；pip 属构建阶段行为" | 官方文档章节（§3.2 引用） |
| "完全不依赖 Anaconda" | 多处绝对表述 | 收敛为"`sys.path` 已隔离 + 换目录后可用"；DLL 加载来源列为待确认 | §2.1 四层区分 |
| DLL 数量 | "9 类原生 DLL" | **6 组 / 14 个文件**，并单列 5 个 Python 运行时本体 | `runtime\` 根目录 19 个文件实物核对 |
| ffi 三文件性质 | 表格未说明 | 明示"三个都携带、非候选替代；未做排除实验，生效者未知" | 实物核对 + 无排除实验记录 |
| 依赖数量 | "42 wheel + pymupdf + jieba" 与"43 包"混用 | 新增 §4 对账表：**44 = 42 + 1 + 1**，并区分 45/44/43/26 四种口径 | `requirements-lock.txt`、`wheel-extract.json`、`pip list`、`dist-info` |
| 解包 ≡ pip 安装 | "运行语义上等价" | 收敛为"本次覆盖范围内可用"，列出不能证明的部分 | §3.2-C |
| 阶段判定 | PARTIAL | **保持 PARTIAL**（未变） | —— |

---

## 11. 无法核实的事项与保留的证据缺口

| # | 待确认事项 | 为什么无法在本次确认 | 建议验证方式 |
|---|---|---|---|
| G-1 | 运行时实际加载了哪些 DLL、是否回落系统/Anaconda 目录 | 未使用 Process Monitor / `GetModuleFileName` 等工具追踪 | 干净 Windows 上用 Process Monitor 抓 DLL 加载事件 |
| G-2 | 14 个 DLL 中每一个的必要性（含 `ffi-8/ffi-7/ffi` 三选一问题） | 未做单文件排除实验 | 逐个移除后跑 V2 导入矩阵 |
| G-3 | DLL 闭包是否穷尽（是否存在未触发的隐式依赖） | 只覆盖了 26 个模块与 V3–V7 路径 | 跑全量业务路径 + 依赖分析工具（如 `dumpbin /dependents`、`Dependencies.exe`） |
| G-4 | 干净机器是否需要额外安装 VC++ 运行库 | 本次 `msvcp140.dll` 是从 Anaconda 复制的，未经"无运行库机器"测试 | 干净 Windows 10/11 x64 实测 |
| G-5 | 官方 embeddable 包内文件构成（是否含所需 DLL、是否含 `python313.zip` 等） | 未取得官方包；离线无法取回官方文档原文 | 取得 zip 后解压逐项核对 + 官方文档比对 |
| G-6 | jieba 复制动作缺少命令级日志 | 该步骤由命令行直接执行，未落盘日志 | 6-B-2 用脚本化安装补留痕 |
| G-7 | 未覆盖模块在隔离目录下是否同样可用（如 `torchvision` 等未安装的包、可选依赖路径） | 本次仅验证 26 个顶层模块 | 6-B-2 全量业务路径回归 |

---

## 12. 本次未执行事项（明确声明）

- 未获取官方 embeddable 包，**未验证**官方包能否运行（官方口径 = BLOCKED）；
- 未执行正式打包，未创建启动器，未替换任何运行环境；
- 未调用 Ollama 生成接口（`/api/generate`、`/api/chat` 均未调用），Ollama 仅被现有健康检查代码做只读版本探测；
- 未下载或修改 BGE 模型（全程使用本地 `models\bge-small-zh-v1.5`）；
- 未安装/升级全局 Python、Anaconda、系统环境变量；
- 未修改项目 `.venv`、源码、配置、数据库、用户数据、构建产物、PHASE 1–5 文档；
- 未启动或停止任何现有 LocalRAG 服务（V7 的服务是隔离运行时在 18001 上的临时实例，已核验身份后停止）；
- **本次修订未重跑任何验证**，全部结论基于首次执行留存的数据与实物复核。

---

**报告结束。本报告不构成 PHASE 6-B-2 的实施授权。**
