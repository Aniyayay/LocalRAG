# PHASE 6 部署路线调整评估提案（修订版 v2）

- 项目：**LocalRAG 本地知识库智能问答系统**（`D:\GraduationProject\LocalRAG`）
- 首次评估：2026-12-13
- **本次修订**：2026-12-13（依据审核意见纠正 Python 候选顺序、Oracle 许可结论、PyMuPDF/BGE/Anaconda 许可判断，并补充 GitHub 策略）
- 文档性质：**只读评估与方案提案**。不修改 PHASE 6-A / 6-B-1，不代表任何实施已开始，不构成 PHASE 6-B-2 授权。
- 状态标记：**【事实】**本地可核实　**【建议】**提案主张　**【待核实】**需查证/实测　**【需决策】**需用户拍板

---

## 0. 本次修订摘要（v1 → v2）

| # | 修订项 | v1 表述 | v2 更正 | 依据 |
|---|---|---|---|---|
| 1 | Python 候选 | 推荐"python.org 完整安装器复制"为首选，且默认其可移植 | **新增官方 CPython NuGet 包为首选候选**；完整安装器降为备选**且必须验证跨目录迁移**；PBS 位第三 | 审核意见 + 官方文档章节（§2.1） |
| 2 | Oracle JDK 21.0.8 | "**禁止再分发**，必须替换" | **更正**：NFTC 条款第 (b) 项**明确允许免费再分发未修改的程序**；21.0.8 不属"禁止再分发" | 本机 `D:\develop\java-jdk21\LICENSE` 原文（§6.1 引文） |
| 3 | PyMuPDF AGPL | "分发即触发 AGPL 义务……可能要求整个组合作品同许可"（绝对化） | 改为**分场景**判断，保留 1.28.2，不替换解析库，把许可决策推迟到"公开分发前" | 审核意见（§6.2） |
| 4 | BGE 许可 | "目录无许可文件 → 待核实" | **补入 MIT**（BAAI/bge-small-zh-v1.5），并登记发布页与署名要求 | 模型发布页（§6.3） |
| 5 | Anaconda 许可 | "Anaconda 条款对其再分发有约束"（笼统） | 区分为**个人非商业使用 / Anaconda Offering 再分发 / 产品嵌入许可**三种情形；仍不把其二进制作正式分发来源 | 审核意见（§6.4） |
| 6 | 源码管理 | 未涉及 | **新增 §11 GitHub 与源码管理策略**（初期 Private、排除清单、暂不发完整包） | 审核意见 |

**阶段判定不变**：PHASE 6-B-1 仍为 **PARTIAL**（代理运行时 V1–V8 PASS；官方 Embeddable BLOCKED）；PHASE 6-A v2.3 结论不变。

---

## 1. 新路线设计原则

| # | 原则 | 含义 |
|---|---|---|
| P-1 | **跨机器可运行是唯一硬标准** | 验收只认"在没有开发环境的 Windows 机器上解压即用"；本机跑通不算 |
| P-2 | **可靠优先于体积** | 不为省几百 MB 引入高风险裁剪；1.2–1.5 GB 可接受（沿用 D-2，并放宽上限） |
| P-3 | **不绑定开发机环境** | 不依赖 Anaconda、开发机 JDK、Node、系统环境变量 |
| P-4 | **许可可交付** | 只随包分发**允许再分发**的组件；"本机能装" ≠ "可以对外打包" |
| P-5 | **结构从简** | 一个 BAT 入口 + 两个运行时目录 + 应用目录 + 数据目录；**不引入容器、自动更新、安装程序、企业级审计** |
| P-6 | **可回退** | 每个环节都能"就地替换某个目录"，不需重装系统或全局环境 |

> 新路线相较原路线**唯一实质变化**：不再把"官方 Embeddable Package"当作必须满足的前置条件，改为"完整/轻量 Python 运行时 + 依赖随包"，并以实际跨机运行为准。

---

## 2. Python 运行时方案比较（本次重排）

### 2.1 方案 1（新增首选候选）：官方 CPython NuGet 包

| 项 | 内容 |
|---|---|
| 官方依据 | Python 官方文档《Using Python on Windows》中的 **"NuGet packages"** 章节：<https://docs.python.org/3/using/windows.html#nuget-packages>【事实：章节存在】 |
| 形态 | 官方发布的 `.nupkg`（本质是 zip）解包后得到含 `python.exe`、标准库、`DLLs` 的目录；**可通过指定目录下的 `python.exe` 直接运行**，不注册系统级 Python【建议：按审核意见表述】 |
| 定位 | **不依赖系统级 Python 的轻量运行环境**；面向自动化/构建场景，非"面向终端用户的常规安装方式"【待核实：官方原文措辞，本次离线未取得】 |
| 与 6-B-1 的关系 | 结构上与 6-B-1 已验证的"独立目录 + 独立 site-packages"高度一致，验证脚本可直接复用 |
| 需验证 | ①第三方包（44 个 cp313 wheel）能否装入并导入；②原生 DLL 依赖闭包（`_ctypes`/`_bz2`/`_ssl`/`_sqlite3`，见 6-B-1 §2.3）；③BGE 加载与 Embedding；④AI 服务启动与健康检查 |
| 风险 | 官方对该包的适用场景有限制性说明（如上）；是否适合作为**最终分发形态**需在验证后判断 |
| 获取 | 需从 nuget.org 下载（**当前网络被沙箱阻断 → 需一次可联网窗口 + 授权**）【待授权】 |

> **诚实标注**：本机未安装 `.nupkg`，`dotnet.exe` 存在但缓存中无 python 包；本文对 NuGet 包的形态描述来自官方文档章节与审核意见，**具体包内文件构成需在取得包后逐项核对**（列入 §9 待验证 A-13）。

### 2.2 五个方案横向对比

| 维度 | **① CPython NuGet 包**（新首选） | **② python.org 完整安装器 → 复制安装目录**（备选） | **③ python-build-standalone** | **④ 官方 Embeddable**（历史方案） | **⑤ 6-B-1 代理运行时**（基线） |
|---|---|---|---|---|---|
| 来源 | python.org 官方 NuGet【事实】 | python.org 官方 installer【事实】 | Astral 维护【待核实】 | python.org embed zip【事实】 | Anaconda 二进制重建【事实】 |
| 运行兼容性证据 | **无**（未取得包）【待核实】 | **无**（未取得安装器）【待核实】 | **无**【待核实】 | **无**（BLOCKED）【事实】 | **V1–V8 全通过**（代理口径）【事实】 |
| 结构 | 解包即用；含 python.exe/标准库/DLLs | 标准安装目录；含 Lib\site-packages、DLLs | 自带独立 site-packages | `._pth` + 根目录放扩展模块 | `._pth` + 独立 site-packages |
| 可移植性 | 设计上即"解包即用"【建议】 | **默认不保证**：安装器登记信息/路径可能残留，**必须实测跨目录迁移**【待验证】 | 设计即为便携【待核实】 | 便携 | 已验证可整目录搬移（含中文+空格）【事实】 |
| 运行时体积（不含依赖） | 待测（与完整安装相近，约 100–140 MB 量级）【待核实】 | ≈140 MB（参照本机 python.org Python 3.12.6 安装 139.2 MB）【事实】 | 约 60–120 MB【待核实】 | 约 10–15 MB | ≈46 MB（根 16 + 标准库 27 + DLLs 2.9）【事实】 |
| + 本项目依赖 | 842.3 MB（同一套包）【事实】 | 同 | 同 | 同 | 842.3 MB【事实】 |
| **小计估算** | **≈ 0.95–1.0 GB** | **≈ 0.98 GB** | ≈ 0.9–0.96 GB | ≈ 0.86 GB | **888.3 MB**【事实】 |
| DLL/VC++ 风险 | 需实测（预期与完整安装同源） | 自带 `vcruntime140*`；`msvcp140` 需另备【待核实】 | 通常已捆绑运行库【待核实】 | 需自补 `vcruntime`/`msvcp140`/`ffi` 等；`._pth` 须含 `DLLs`【事实】 | 已识别 6 组 14 个原生 DLL；**加载来源未追踪**【事实+待核实】 |
| 许可 | PSF（可再分发，附许可文本） | PSF（可再分发，附许可文本） | 需核实发布物许可【待核实】 | PSF | **Anaconda 条款约束**（见 §6.4）【需决策】 |
| 依赖维护 | 低（同一套 wheel） | 低 | 低 | 中（`._pth`/缺 pip/手工补 DLL） | 低 |
| 适配本项目 | **高**（结构最简、官方来源） | 高（结构常规，但需证明可迁移） | 中 | 中 | 中（仅作基线/回退） |

### 2.3 Python 版本策略

| 项 | 结论 |
|---|---|
| **3.13.5** | 继续作为 **PHASE 6-B-1 的历史对照基线**（所有验证数据以它为准）【事实】 |
| **新候选版本** | 应评估**当前维护的 3.13.x 安全补丁版本**（如 3.13.x 最新补丁），理由是安全更新与官方支持【建议】 |
| **依赖兼容** | 现有 44 个依赖的 wheel 均为 `cp313`/`abi3` 标签，3.13.x 补丁版本间 ABI 兼容；**但必须实测**（不允许凭标签推断）【待验证】 |
| **不混用** | 不同时保留两套版本给用户；最终包内只放一个运行时版本 |

---

## 3. 最终推荐方案

### 3.1 推荐路线（按序验证，不做无限选型）

```
① 官方 CPython NuGet 包（优先隔离验证）
     ├─ 通过 → 采用
     └─ 不通过 → ② python.org 完整安装器安装目录复制（必须验证跨目录迁移）
                    ├─ 通过 → 采用
                    └─ 不通过 → ③ python-build-standalone
```

**Java 运行时**：**Eclipse Temurin 21 JRE**（首选），理由（按审核意见调整）：
- 许可路线清晰（GPLv2 + Classpath Exception，开源发行，长期可预期）；
- 开源项目、可自由再分发与再打包；
- 后续安全更新与维护便利；
- **不再以"Oracle JDK 21.0.8 不允许再分发"为理由**（该判断已在 §6.1 更正）。

**当前 Java 开发环境保持不变**：本机 `D:\develop\java-jdk21`（Oracle JDK 21.0.8）继续用于开发与验收，**不做任何修改**。

### 3.2 备选

- Python：② 完整安装器复制（若 NuGet 包在 DLL/依赖上受限）；③ PBS（前两项都不满足时）。
- Java：若 Temurin 获取受阻，可临时使用 Oracle JDK 21.0.8（NFTC 允许免费再分发，见 §6.1），但**需在 NOTICES 中说明来源与版本边界**（21.0.13+ 转 OTN，不得升级到那些版本后再分发）。

### 3.3 明确不采用

- ④ Embeddable 作主方案：新路线已不要求，适配成本高于其体积收益；
- ⑤ 6-B-1 代理运行时作**正式分发来源**：Anaconda 条款约束 + DLL 来源未追踪（仅作基线/回退）；
- 继续沿用 `.venv`：`pyvenv.cfg` 绑定 `D:\develop\Anaconda3`，换机即失效【事实】。

---

## 4. 完整便携软件目录结构（草案）

```
LocalRAG-Portable\
├─ start.bat                       ← 双击启动（调用 app\launcher\localrag.ps1）
├─ stop.bat                        ← 双击停止（仅关闭本应用启动的进程）
├─ VERSION.txt                     ← 版本号（升级判定）
├─ README.md                       ← 使用说明 + 首次运行引导 + 故障排查 + 许可摘要
├─ LICENSES\                       ← 【建议保留】第三方许可与署名
│   ├─ Python-LICENSE.txt          ← PSF
│   ├─ JAVA-LICENSE.txt            ← Temurin: GPLv2+CE（或 NFTC，视最终选择）
│   ├─ PyMuPDF-AGPL-3.0.txt        ← 见 §6.2（分发前需决策）
│   ├─ BGE-MODEL-LICENSE-MIT.txt   ← 见 §6.3
│   ├─ PYTORCH-BSD.txt / FAISS-MIT.txt / TRANSFORMERS-Apache-2.0.txt
│   └─ THIRD-PARTY-NOTICES.md      ← 汇总：组件 / 版本 / 许可 / 来源 / SHA-256
├─ runtime\
│   ├─ python\                     ← 方案 ①/②/③ 选定的运行时（解包即用）
│   └─ java\                       ← Temurin 21 JRE
├─ app\                            ← 应用本体（升级时整体替换）
│   ├─ launcher\localrag.ps1
│   ├─ java\localrag-backend-0.1.0.jar   ← 内含 static\（前端构建产物）
│   ├─ frontend\                   ← dist 解包副本（核对/回滚用）
│   ├─ python\                     ← backend\*.py（保持现有包结构）
│   └─ scripts\
├─ models\
│   └─ bge-small-zh-v1.5\          ← 91.9 MB，随包
├─ data\                           ← 【必须保留，升级不覆盖】
│   ├─ localrag.db / uploads\ / backup\
├─ config\
│   └─ localrag.properties
└─ logs\
```

**与参考结构的差异（仅两处）**：新增 `LICENSES\`（许可合规必需）与 `VERSION.txt`（升级判定）。不新增 `bin\`、不注册服务、不加自动更新器。

---

## 5. Python / Java / BGE 分发策略

### 5.1 Python

| 环节 | 做法 |
|---|---|
| 获取（方案 ①） | 从 nuget.org 取官方 `python` 包（**需联网 + 授权**）→ 解包到 `runtime\python\`，用其中的 `python.exe` 运行 |
| 获取（方案 ②） | 官方 installer 安装到临时目录 → **只复制安装目录内容** → 实测跨目录迁移（清 PATH、换目录、换机器）【待验证】 |
| 依赖 | 构建阶段用 pip 装进 `runtime\python\Lib\site-packages`（或 `Lib\site-packages` 对应位置），**运行时不需要 pip** |
| 校验 | V1–V8 口径复跑：导入矩阵 → torch/faiss/pymupdf 功能 → BGE Embedding → AI 服务健康检查 |
| 记录 | 运行时来源/版本/依赖清单/每 wheel SHA-256 写入 `THIRD-PARTY-NOTICES.md` |

> `requirements-lock.txt` 当前 43 项（缺 jieba），6-B-2 须补齐为 44 项完整锁定。

### 5.2 Java

| 环节 | 做法 |
|---|---|
| 获取 | Eclipse Temurin 21 JRE（Windows x64）→ 解包到 `runtime\java\` |
| 启动 | `runtime\java\bin\java.exe -jar app\java\localrag-backend-0.1.0.jar` |
| 裁剪（可选） | 有 JDK 时可用 `jlink` 缩模块集；**未验证**，不通过则用完整 JRE，不作为阻塞项 |
| 校验 | `java -version` 记录；`/api/health` 200；`/api/index/status` ready=true |

### 5.3 BGE 模型

| 环节 | 做法 |
|---|---|
| 分发 | 直接复制 `models\bge-small-zh-v1.5\`（7 个文件 / 91.9 MB）【事实】 |
| 加载 | 现有代码按 `__file__` 解析；只要 `app\python\` 与 `models\` 保持同级相对位置即可，**无需改代码** |
| 许可 | **MIT**（BAAI/bge-small-zh-v1.5 模型页）；随包放 `LICENSES\BGE-MODEL-LICENSE-MIT.txt`，并在 `THIRD-PARTY-NOTICES.md` 写明模型名、作者（BAAI）、来源链接 |
| 离线 | 保持 `HF_HUB_OFFLINE=1` / `TRANSFORMERS_OFFLINE=1`，禁止运行时联网取模型 |

---

## 6. 第三方组件许可风险（本次重写）

### 6.1 Oracle JDK 21.0.8 —— **更正原报告的错误结论**

**原报告 v1 表述**："Oracle JDK 21.0.8 的 LICENSE 为 No-Fee Terms and Conditions，**不允许随软件再分发**，必须替换"。

**该结论错误**。本机 `D:\develop\java-jdk21\LICENSE` 中 NFTC 的 "License Rights and Restrictions" 一节明确授权两件事：

> Oracle grants to You … a nonexclusive, nontransferable, limited license to:
> **(a)** internally use the unmodified Programs for the purposes of developing, testing, prototyping and demonstrating your applications, and running the Program for Your own personal use or internal business operations; and
> **(b) redistribute the unmodified Program and Program Documentation, under the terms of this License, provided that You do not charge Your licensеes any fees associated with such distribution or use of the Program, including, without limitation, fees for products that include or are bundled with a copy of the Program or for services that involve the use of the distributed Program.**
>
> 条件：不得移除 Oracle/许可方的权利标记与声明；遵守出口管制；不得反向工程/反汇编/反编译。

【事实：条文引自本机 LICENSE 文件原文】

**修正后的结论**：

| 事项 | 结论 |
|---|---|
| JDK 21.0.8 能否用于开发/测试/演示 | ✅ 可以（NFTC (a)） |
| **能否随便携包免费分发** | ✅ **可以**（NFTC (b)：允许再分发未修改的程序，前提是**不收费**、保留声明） |
| 分发时的限制 | ①不得对分发的 JDK 或含 JDK 的产品收费；②保留 Oracle 版权与许可声明；③不得反向工程 |
| 版本边界 | 据你的说明：**JDK 21.0.12 及之前属 NFTC；21.0.13 及之后转 OTN**。该版本边界**本次离线未核对 Oracle 官方公告原文**【待核实】 |
| 本项目是否必须换 JDK | **不是"必须"**；但**仍建议换 Temurin**（理由见 §3.1：许可路线清晰、开源发行、维护便利，且避免"升到 21.0.13+ 就变 OTN"的隐性约束） |

### 6.2 PyMuPDF 1.28.2 —— 许可改为**分场景**判断

**本地证据**（dist-info METADATA）：`Dual Licensed - GNU AFFERO GPL 3.0 or Artifex Commercial License`【事实】

**决策：保留 PyMuPDF 1.28.2，不替换 PDF 解析库，不改变现有解析行为。**

AGPL-3.0 的触发条件是"**向他人提供**（distribution / network interaction）"，而不是"使用"。按场景区分：

| 场景 | 是否触发 AGPL 义务 | 说明 |
|---|---|---|
| **A. 私人本地使用**（只在自己电脑跑） | ❌ 不触发 | 没有向第三方分发，不产生 AGPL 义务 |
| **B. 公开源码仓库**（只放你自己写的代码，不含 PyMuPDF 二进制） | ❌ 不触发 | 仓库里没有 PyMuPDF 本体；你自己的代码不受其许可传染 |
| **C. 携带 PyMuPDF 二进制的完整便携包，私下给少数人（如导师、答辩现场）** | ⚠ **需要评估** | 属"分发二进制"，原则上应满足 AGPL 的信息提供义务（提供许可、相应源码获取方式）；实践中非公开、少量、非商业的学术演示通常风险很低，但**不等于零** |
| **D. 商业分发 / 公开发布完整包（含 GitHub Releases）** | ⚠ **必须处理** | 需：①随包提供 AGPL 许可全文；②提供 PyMuPDF 对应源码或获取方式；③评估"组合作品"边界；或改为购买 Artifex 商业许可 |

**关于"是否必然要求整个应用采用 AGPL"**：这取决于你如何界定"组合作品"（是否视为一个整体 Program）。AGPL 的传染范围在实践中存在解释空间，**不能作为无条件的绝对结论**；稳妥做法是把它当作"公开分发前必须专门处理的事项"，而不是"现在就必须改写整个项目"。

**结论**：**当前不替换、不修改解析代码**；把该事项列为**"完整软件公开分发前的决策项"**（§13 决策 D-2）。

### 6.3 BAAI/bge-small-zh-v1.5 —— 许可 **MIT**

| 项 | 内容 |
|---|---|
| 模型 | `BAAI/bge-small-zh-v1.5`（本地目录 `models\bge-small-zh-v1.5\`，7 个文件 / 91.9 MB）【事实】 |
| **许可** | **MIT**【事实：模型发布页标注；本次离线未取回原文，需在联网窗口复核并归档】 |
| 发布页 | <https://huggingface.co/BAAI/bge-small-zh-v1.5>【事实：模型页地址】 |
| 随包要求 | ①放 `LICENSES\BGE-MODEL-LICENSE-MIT.txt`（MIT 全文 + 版权行）；②在 `THIRD-PARTY-NOTICES.md` 写明模型名/作者（BAAI）/来源链接/本地文件 SHA-256；③MIT 要求保留版权与许可声明，**不要求开源你的代码** |
| 本地缺失 | 模型目录内无 LICENSE 文件【事实】→ 需从发布页取回后放入包内 |

### 6.4 Anaconda 来源运行时 —— 区分三种情形（不再笼统概括）

`D:\develop\Anaconda3\EULA.txt` 全文为："**By continuing installation, you hereby consent to the Anaconda Terms of Service available at https://anaconda.com/legal**"【事实】

| 情形 | 说明 | 与本项目的关系 |
|---|---|---|
| **① 个人非商业使用** | 个人用自己的 Anaconda 环境开发、测试 | ✅ 本项目的开发与验证就属此类（PHASE 1–6 的开发环境） |
| **② Anaconda Offering 再分发** | 把 Anaconda 渠道（defaults）的包/发行版再分发出去 | ⚠ 受 Anaconda ToS 与服务条款约束，**需逐项核对** |
| **③ 产品嵌入许可** | 把 Anaconda 运行时嵌入商业/对外产品 | ⚠ 通常需单独商业条款，**需逐项核对** |

**保留的决策（按审核意见，措辞收敛）**：
> **不把 PHASE 6-B-1 代理运行时（Anaconda 来源二进制）作为正式便携包的分发来源。**

理由不是说"所有 Anaconda 来源二进制在任何条件下都不可再分发"，而是：①本项目无法承担逐项核对 Anaconda Offering/嵌入许可的成本；②换成 python.org 或 Temurin 后许可更简单、可预期；③6-B-1 代理运行时本身还有 DLL 加载来源未追踪（G-1）的技术遗留。它仍可作**内部基线/应急回退**。

### 6.5 其他组件（本地 METADATA 证据）

| 组件 | 许可 | 需做的事 |
|---|---|---|
| Python 运行时（python.org / NuGet） | PSF | 附 `Python-LICENSE.txt` |
| PyTorch 2.15.0+cpu | Apache-2.0（+ LLVM-exception / BSD / MIT / Zlib 等组合）【事实】 | 附 LICENSE 与 NOTICE |
| FAISS (faiss-cpu 1.15.0) | MIT【事实】 | 附 LICENSE |
| Transformers 4.57.6 / Tokenizers 0.22.2 | Apache-2.0【事实】 | 附 LICENSE |
| NumPy 2.1.3 | BSD-3【事实（METADATA 为版权行）】 | 附 LICENSE |
| lxml 6.2.1 | BSD-3-Clause【事实】 | 汇总进 NOTICES |
| FastAPI / Pydantic / Uvicorn / Starlette | MIT / MIT / BSD-3 / BSD-3【事实】 | 汇总 |
| certifi / tqdm / packaging | MPL-2.0 / MPL-2.0+MIT / Apache-2.0 OR BSD-2【事实】 | MPL 需附许可文本 |
| VC++ Runtime（`vcruntime140*`、`msvcp140`） | 微软可再分发运行库条款 | **待核实**条款细节；优先用运行时自带或随 torch 分发的副本 |
| Ollama / Qwen2.5:7b | 外部依赖，**不随包** | README 说明由用户自行安装 |

---

## 7. 调整后的 PHASE 6-B 至 6-E 阶段安排

| 阶段 | 目标 | 主要交付 | 明确不做 |
|---|---|---|---|
| **6-B-2** | **Python 运行时落地（首选 NuGet 方案）** | 方案 ① 隔离验证记录（通过/不通过 + 失败原因）→ 若通过则产出 `runtime\python\`；44 项依赖装入；**V1–V8 口径复跑**；运行时来源与 wheel SHA 清单 | 不碰 Java、不做启动器、不做 Ollama |
| **6-B-3** | Java 运行时 + 前端打包 + 路径锚定 | Temurin 21 JRE → `runtime\java\`；`dist` 打进 jar `static\`；`--localrag.*` 绝对路径；`application-name=LocalRAG`（D-8）；jlink 可选 | 不做启动器 UI、不做 Ollama 管理 |
| **6-C** | 桌面启动器（BAT + PowerShell WinForms） | 单实例 + 三态 + 端口协商 + 应用就绪校验 + 首页五项校验 + 状态文件原子写入 + 遗留 READY 逐服务恢复 | 不做 Ollama 完整逻辑（留接口） |
| **6-D** | Ollama 管理与模型选择 | tags/show 预检查（禁 generate）、地址五分类、OWNED/USER_EXISTING/UNKNOWN | 不下载模型、不改配置、不管理远程进程 |
| **6-E** | 退出管理 + 便携部署验收 | 四种退出、孤儿识别、数据库迁移、升级保护、**干净机器硬验收**、`LICENSES\` 完整性核对 | 不做联网自动更新 |

**横向要求（自 6-B-2 起每阶段更新）**：`THIRD-PARTY-NOTICES.md`（组件/版本/许可/来源/SHA）；6-E 做总核对。

---

## 8. 原 PHASE 6-A 设计中需要调整的条目

> 仅提案调整，**本次未修改 6-A 文档**。

| 6-A 条目 | 原内容 | 建议调整 | 理由 |
|---|---|---|---|
| **D-2 包体积** | 约 1.2 GB | **1.2–1.5 GB 可接受** | 完整运行时比 embeddable 多约 100–130 MB |
| **§4 依赖矩阵·Python Runtime** | embeddable【候选】优先 | 改为**候选顺序：① NuGet 包 → ② 完整安装器复制 → ③ PBS**；embeddable 降为兼容路径 | 新路线 |
| **§4 依赖矩阵·Java Runtime** | "jlink 裁剪" | 改为 **Temurin 21 JRE 首选**；Oracle JDK 21.0.8 亦可免费再分发（NFTC），但非首选；jlink 可选 | §6.1 更正 |
| **§11 方案 A** | "裁剪 JRE + 独立 Python" | 明确 Python = NuGet/完整安装器运行时；**新增 `LICENSES\` 与许可合规项** | §3、§6 |
| **§13 阶段边界** | 6-B 单阶段 | **拆为 6-B-2 / 6-B-3** | 分开验收 |
| **§14.1 6-B 验收** | 单一清单 | 拆为 6-B-2 / 6-B-3 两套 | 同上 |
| **§15.2 假设 A-1** | "embeddable 能跑依赖栈" | 改为 **"NuGet 包（或完整安装器运行时）能跑通 V1–V8"** | 目标物变了 |
| **§15.2 假设 A-2** | "jlink 裁剪可用" | 降级为可选优化 | 不为优化阻塞交付 |
| **新增条目** | —— | 许可合规项：PyMuPDF（分发前决策）、BGE MIT 归档、Oracle NFTC 版本边界、Anaconda 三情形 | §6 |
| **D-1/D-3/D-4/D-5/D-6** | —— | **不变** | 与新路线不冲突 |

---

## 9. 已知风险与待验证项

### 9.1 风险

| # | 风险 | 影响 | 缓解 |
|---|---|---|---|
| R-1 | NuGet 包的官方适用性说明可能限制"作为终端用户分发形态" | 若限制明确，需转方案 ② | 取得包后核对官方文档原句；必要时改用完整安装器 |
| R-2 | NuGet 包缺 `msvcp140`/`ffi` 等原生 DLL | torch/ctypes 加载失败 | 复用 6-B-1 的 DLL 排查法；缺则补（注意许可） |
| R-3 | 完整安装器复制后残留注册表/路径依赖 | 换机器失败 | 6-B-2 实测跨目录迁移（清 PATH 复制到新目录） |
| R-4 | PyMuPDF AGPL（公开分发时） | 合规义务 | 决策推迟到公开分发前；必要时换库（需重测） |
| R-5 | Oracle JDK 版本边界（21.0.13+ 转 OTN） | 误升级导致分发不合规 | 固定 21.0.8；或直接用 Temurin |
| R-6 | 体积 ~1–1.25 GB | 分发/解压慢 | 用 7z 压缩；已在 D-2 接受 |
| R-7 | 干净机器缺 VC++ | 启动失败 | 6-E 记录 VC++ 状态并实测 |

### 9.2 待验证项

| # | 待验证 | 阶段 |
|---|---|---|
| A-1 | NuGet 包能安装 44 依赖并跑通 V1–V8 | 6-B-2（首选） |
| A-2 | 完整安装器复制后可跨目录/跨机器迁移 | 6-B-2（备选） |
| A-3 | Temurin 21 JRE 能运行本 jar | 6-B-3 |
| A-4 | jlink 裁剪可用性（可选） | 6-B-3（可跳过） |
| A-5 | `dist` 打进 jar `static\` 可正常访问 | 6-B-3 |
| A-6 | 干净 Windows 无 VC++ 时是否可用 | 6-E |
| A-7 | 含中文与空格路径整包可用 | 6-E |
| A-8 | **NuGet 包官方文档对其适用场景的原文表述**（离线未取得） | 6-B-2 前（需联网） |
| A-9 | **Oracle NFTC 版本边界（21.0.12 / 21.0.13）官方公告原文** | 许可归档时（需联网） |
| A-10 | **BGE 模型 MIT 许可原文**（需从发布页取回） | 6-B-2 前（需联网） |
| A-11 | 当前维护的 3.13.x 补丁版本与 44 依赖的兼容性 | 6-B-2 |

---

## 10. 推荐的下一阶段实施计划（需授权）

| 步骤 | 内容 | 前置 | 产出 |
|---|---|---|---|
| 1 | 获取官方 CPython **NuGet 包**（`.nupkg`）与官方文档该章节原文 | 一次可联网窗口 + 授权 | 包文件 + SHA + 文档摘录 |
| 2 | 解包到隔离目录 → 复制为 `runtime\python\`（不动系统 Python/PATH） | 步骤 1 | 运行时目录 |
| 3 | 补齐 `requirements-lock.txt` 为 44 项；构建阶段用 pip 装进 runtime 的 site-packages | 步骤 2 | site-packages |
| 4 | 复跑 V1–V8（脚本沿用 6-B-1）+ 记录 DLL 加载来源 | 步骤 3 | 6-B-2 验证报告 |
| 5 | 生成 `THIRD-PARTY-NOTICES.md` + `LICENSES\` 初版 | 步骤 3 | 许可清单 |
| 6 | 决策：PyMuPDF 分发策略（§13 D-2）、是否换 Temurin | —— | 决策记录 |

**不依赖网络的并行工作**：许可文本收集与整理、`LICENSES\` 内容准备、启动器脚本骨架设计（不落地）。

**明确不做**：本阶段不创建 `LocalRAG-Portable\`、不复制运行时、不改 6-A/6-B-1、不进入 6-B-2 实施。

---

## 11. GitHub 与源码管理策略（本次新增）

> 目标：让代码可追溯、可备份，同时不把不该公开的东西推上去。**本次未创建仓库、未初始化 Git、未上传任何内容。**

### 11.1 阶段化策略

| 阶段 | 做法 | 前置条件 |
|---|---|---|
| **阶段 0（现在～6-B 期间）** | **Private 私有仓库**，仅本地/自用 | 无 |
| **阶段 1（6-E 验收通过后）** | 仍为 Private；可邀请导师查看 | 干净机器验收通过 |
| **阶段 2（论文定稿后，可选）** | 转为 Public，**只公开源码与文档**，不公开完整便携包 | 许可清单齐全 + 无隐私数据 |
| **阶段 3（可选）** | 通过 **GitHub Releases** 发布完整便携包（7z/zip） | 许可与干净 Windows 验收均通过；PyMuPDF 决策已落地 |

### 11.2 纳入版本控制的内容（白名单）

- 源码：`backend\`、`java-backend\src\`、`frontend\src\`、`frontend\index.html`、`frontend\package.json`、`frontend\vite.config.js`、`java-backend\pom.xml`
- 文档：`docs\`（含各阶段报告）
- 配置**模板**：`application.properties`（不含密钥）、`config\localrag.properties.template`
- 脚本：`scripts\localrag.ps1`、`*.bat`、`.tmp\phase-6-b-1\*.py` 中的验证脚本（可移入 `tools\`）
- 锁文件：`requirements-lock.txt`、`package-lock.json`
- 说明文件：`README.md`、`LICENSE`（若有）、`.gitignore`、`VERSION.txt`

### 11.3 必须排除（`.gitignore` 核心条目）

| 类别 | 条目 |
|---|---|
| Python 环境 | `.venv\`、`__pycache__\`、`*.pyc` |
| 临时与证据 | `.tmp\`（含所有阶段证据、6-B-1 的 888.3 MB 运行时） |
| 运行时目录 | `runtime\`、`LocalRAG-Portable\` |
| 用户数据 | `data\localrag.db`、`data\uploads\`、`data\backup\`、`*.db`、`*.db-wal`、`*.db-shm` |
| 索引与缓存 | `*.faiss`、`*.index`、`cache\`、`.pytest_cache\`、`node_modules\` |
| 构建产物 | `frontend\dist\`（可保留，但建议由构建生成）、`java-backend\target\`、`*.jar` |
| 日志 | `logs\`、`*.log` |
| 密钥与私人配置 | `*.key`、`*.pem`、`.env`、`config\localrag.properties`（真身）、任何含个人路径的配置 |
| 模型 | `models\`（91.9 MB，不建议进 Git；用 Release 附件或网盘分发） |

### 11.4 约束

- **Git 不纳入模型、运行时、数据库、上传文件、便携包**——这些都走包/Release，不进仓库；
- 首次提交前先跑一次"敏感信息扫描"（路径、用户名、密钥、API key）；
- 仓库地址与提交信息中不出现真实个人绝对路径（现源码中无硬编码盘符路径【事实：6-A 核查】）。

---

## 12. 本次评估的执行边界与未触碰声明

| 项 | 状态 |
|---|---|
| 本次操作 | **只读**：读取源码/配置/依赖元数据/许可文件/目录体积；**未**下载、安装、构建、测试、打包 |
| 目标文档 | **仅修改** `docs\PHASE-6\PHASE-6-DEPLOYMENT-ROUTE-REVISION-PROPOSAL.md` |
| PHASE 6-A / 6-B-1 文档 | **未修改**（SHA 与内容保持原样） |
| 源码 / 配置 / 依赖 / 数据库 / 模型 | **未修改** |
| 当前 Java 开发环境（Oracle JDK 21.0.8） | **未修改、未替换** |
| `.tmp\phase-6-b-1\runtime\`（888.3 MB） | **未删除、未修改、未移动** |
| 服务（8001/8080/5173/11434） | **未启停** |
| Git / GitHub | **未初始化、未创建、未上传** |
| `LocalRAG-Portable\` | **未创建** |

---

## 13. 需你决策的事项

| # | 决策点 | 选项 | 影响 |
|---|---|---|---|
| **D-1** | Python 运行时最终形态 | ① NuGet 包（推荐先验证）/ ② 完整安装器复制 / ③ PBS | 决定 6-B-2 的实施路径 |
| **D-2** | PyMuPDF 分发策略 | ① 私人/内部使用（默认，无需动作）/ ② 公开源码仓库（只放自己代码）/ ③ 公开发布含 PyMuPDF 的完整包（需处理 AGPL）/ ④ 商业分发（需 Artifex 许可或换库） | **现在不用改代码**；只影响"什么时候、以什么方式对外发" |
| **D-3** | Java 运行时 | Temurin 21 JRE（推荐）/ 继续用 Oracle JDK 21.0.8（NFTC 允许免费再分发，需固定版本） | 影响下载源与 NOTICES 内容 |
| **D-4** | 是否需要对外分发（含导师、答辩、公开仓库、Releases） | 是 / 否 | 决定 PyMuPDF、Anaconda、Oracle 的许可工作是否必须落地 |

---

**提案（修订版 v2）结束。等待审核与授权，不自行进入下一阶段。**
