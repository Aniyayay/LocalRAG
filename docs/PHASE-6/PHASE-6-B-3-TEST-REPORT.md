# PHASE 6-B-3 测试报告（最小值便携部署验证）

- 阶段：**PHASE 6-B-3（最小便携部署）**
- 原始执行时间：**2026-12-13 16:44 – 17:10（+08:00）**
- 本报告编写时间：**2026-12-17**（文档工程补齐）
- **本报告性质（重要）**：**补写报告**。6-B-3 的验证在 2026-12-13 当天已随实施完成，但当时只产出了实施报告与步骤记录，**没有单独成文的测试报告**。本文件**不重新执行任何测试、不新增任何结论**，全部测试项、数字与判定均**原样取自**以下两份既有报告：
  - `PHASE-6-B-3-IMPLEMENTATION-REPORT.md` §5「关键验证结果摘要」
  - `PHASE-6-B-3-STEP-RECORDS.md` §S1–§S4 的验证段与证据文件清单
- 结论（沿用 6-B-3 原判定）：**PASS（范围内）**；未覆盖的部分（干净 Windows 验收、MSVC 运行库、整包中文/空格路径、启动器与双击启动）**当时未做，仍然不是 PASS**。

---

## 1. 阶段目的与测试范围

6-B-3 的任务是把"候选运行时"变成一套**可搬移的最小便携部署**（`LocalRAG-Portable\`），并验证这套目录真的能启动、能托管前端、能上传落盘、能重启恢复。

本阶段测试只覆盖**范围内**四步（S1–S4）：

| 步骤 | 内容 | 判定 |
| --- | --- | --- |
| **S1** | Python 便携运行环境（运行时 + `backend` + 模型布局） | **PASS** |
| **S2** | 前端生产构建 + jar 静态托管 + D-8 五项校验 | **PASS** |
| **S3** | jlink 独立 Java 运行时 + 启动验证 | **PASS** |
| **S4** | 便携目录集成验证（上传 / 落盘 / 重启恢复 / 路径检查） | **PASS** |
| **B-3 总体** | 最小便携部署 | **PASS（范围内）** |

**明确不在本阶段测试范围**（当时未做、不得据此写成通过）：干净 Windows 验收、MSVC（VC++）运行库验证、整包中文与空格路径验收、启动器与双击启动、Ollama 管理与模型切换。这些分别属 6-C / 6-D / 6-E。

---

## 2. 测试方式

| 项 | 做法 |
| --- | --- |
| 被测对象 | `LocalRAG-Portable\`（1,071.0 MB）——便携 Python（CPython NuGet 3.13.17）+ 便携 `backend` + BGE 模型 + jlink JRE（21.0.8）+ 含前端的 jar |
| 环境 | 开发机 Windows 11 x64，**只使用便携目录内的运行时**；`PYTHONPATH=<便携>\app\python`，**绝不设置 `PYTHONHOME`**（6-B-2 T2 实测会被 Anaconda 路径污染） |
| 端口 | 测试端口 **18003 / 18005 / 18080 / 18082 / 18084**，全部避开并**未使用** 8001 / 8080 / 5173 / 11434；测试后全部释放 |
| 数据 | 使用便携根内 `data\`，**不碰**正式 `data\localrag.db` 与正式 `data\uploads\` |
| 服务启停 | 每次启动后按身份核验（PID / 命令行 / 端口 / 健康检查）确认归属，停止不经强制终止 |
| 路径验证方式 | 用**目录联接（junction）**把便携目录映射到含中文与空格的路径后，跑 Python 启动、模块导入、模型加载与 embedding |
| 证据留存 | 各步骤日志与证据 JSON 存于 `LocalRAG-Portable\logs\`（19 个文件）；源文件备份存于 `.tmp\phase-6-b-3-backup\` |

---

## 3. 测试结果

### 3.1 S1 Python 便携运行环境

| 检查项 | 实测结果 | 判定 |
| --- | --- | --- |
| 解释器指向 | `sys.executable` / `sys.prefix` 均指向 `LocalRAG-Portable\runtime\python`；**Anaconda / `.venv` 路径 0 条** | PASS |
| 依赖导入 | **14/14**（torch / faiss / pymupdf / transformers / tokenizers / safetensors / numpy / jieba / rank_bm25 / fastapi / uvicorn / pydantic / lxml / docx），全部来自便携 `site-packages` | PASS |
| BGE 模型 | `DEFAULT_MODEL_DIR` 自动推导为 `<便携>\app\python\models\bge-small-zh-v1.5`；输出 `(3,512) float32`、L2=1.0；相关句 0.4079 > 无关句 0.1613 | PASS |
| 模型文件一致性 | `model.safetensors` SHA-256 与源一致（`354763B9B1357BC9…`） | PASS |
| 内部服务 | 便携 Python 起 uvicorn（18003），`/internal/health` 200 且 `embedding.loaded=true` | PASS |

### 3.2 S2 前端生产构建 + jar 静态托管 + D-8 五项

D-8 五项（6-A 决策：首页身份必须五项全满足才允许打开浏览器）：

| 序 | 校验项 | 实测 | 判定 |
| --- | --- | --- | --- |
| ① | HTTP 状态 | 200 | PASS |
| ② | `Content-Type` | `text/html` | PASS |
| ③ | 产品身份标记 | `application-name=LocalRAG`（6-B-3 在 `frontend\index.html` 补 +1 行） | PASS |
| ④ | Vue 挂载节点 | `id="app"` | PASS |
| ⑤ | 本站 `/assets/` JS 引用 | `/assets/index-l5U3xEo_.js` | PASS |

补充实测：`GET /assets/index-l5U3xEo_.js` → **200 / 1,077,028 B / `text/javascript`**（不只检查 jar 清单，而是真实请求静态资源）；`/api/health` 200；`/api/index/status` = `READY / ready=true`；Java→Python 连通 `/api/internal/health` → `available=true`。Java 停止时经身份核验，18080 释放。

### 3.3 S3 jlink 独立 Java 运行时

| 检查项 | 实测 | 判定 |
| --- | --- | --- |
| 模块集 | 17 个（13 个来自 `jdeps --print-module-deps`，另补 `java.logging` / `java.naming` / `java.sql` / `jdk.crypto.ec`） | PASS |
| 体积 | 48.3 MB / 176 文件（含 legal 21 项） | PASS |
| 版本 | `java -version` = **21.0.8** | PASS |
| 启动验证 | 用**便携 java**（`runtime\java\bin\java.exe`）成功启动 jar（PID 22700），无缺模块报错 | PASS |

### 3.4 S4 便携目录集成验证

| 检查项 | 实测 | 判定 |
| --- | --- | --- |
| 全链路 | Python 18003 + Java 18082（均便携运行时）→ `POST /api/documents` 返回 `READY / chunkCount=1 / indexSynced=true` | PASS |
| 数据落盘 | 便携 `data\localrag.db` 40,960 B + `uploads\` 1 文件；`/api/index/status` → doc=1 / chunk=1 | PASS |
| 重启恢复 | 停服后重启（18005 / 18084）→ `/api/documents` 仍返回该文档；索引重建 doc=1 / chunk=1 | PASS |
| 中文+空格路径 | 经 junction 映射到含中文与空格路径：Python 启动、模块导入、模型加载、embedding 全部 `RESULT: OK`（**有限检查**，整包验收留 6-E） | PASS（有限） |
| 无开发环境依赖 | jar 内 `application.properties` 无盘符路径；便携 `backend` 代码绝对路径引用 **0**；运行时来源全部位于便携目录 | PASS |
| 端口与进程收尾 | 18003 / 18005 / 18080 / 18082 / 18084 全部释放；无残留 Java / Python 进程 | PASS |

---

## 4. 未覆盖项（原报告已声明，此处保留）

| # | 未覆盖项 | 当时状态 | 后续去向 |
| --- | --- | --- | --- |
| 1 | 干净 Windows 10/11 x64 验收 | 未做 | 6-E（最终验收阶段仍 **NOT TESTED**，无干净环境） |
| 2 | MSVC 运行库（`msvcp140.dll` 等）是否必需 | 未做（6-B-2 T10 的 PARTIAL 根因，**不改判**） | 6-E-1 诊断 + 收尾阶段实测确认 |
| 3 | 整包中文 + 空格路径验收 | 仅 junction 有限检查 | 6-E-1 修复 + 6-E-3 实测（中文空格根全链路通过） |
| 4 | 启动器 / 双击启动 / 单实例 / 端口协商 / 首页五项启动期校验 | 未做 | 6-C（61 项 PASS） |
| 5 | Ollama 管理与模型选择 | 未做 | 6-D-1…6-D-4（范围内 PASS，真实启停未授权） |
| 6 | 上传中文文件名 | 未做 | 6-E 系列 |

---

## 5. 阶段结论

- **判定：PASS（范围内）**——在本机（Windows 11 x64）用便携运行时完成了**启动、前端托管、上传、落盘、重启恢复**全链路；
- **不含**：干净 Windows 验收、MSVC 运行库验证、整包中文与空格路径验收、启动器与双击启动；
- 本阶段**未修改** Java / Python 业务代码（便携 `backend` 为原样复制，17 文件）；正式数据库与正式 `uploads` 未变；未操作 Ollama；
- 与后续阶段的衔接：启动器交 6-C，Ollama 交 6-D，发布前审计与数据保护交 6-E。

`© 2026 Aniyayay | LocalRAG`
