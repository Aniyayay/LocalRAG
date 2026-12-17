# PHASE 6-B-3 实施总报告：最小便携部署（Python + Java + 前端 + 模型）

- 项目：`D:\GraduationProject\LocalRAG`
- 阶段：**PHASE 6-B-3 最小部署实施**
- 执行时间：**2026-12-13 16:44 – 17:10（+08:00）**
- 依据：D-1～D-5 正式决定（见 `PHASE-6-B-3-MINIMAL-DEPLOYMENT-PREPARATION.md` v2）
- 逐步明细见：`PHASE-6-B-3-STEP-RECORDS.md`
- 标记：`[实施]` 本阶段实际执行并测试　`[静态]` 只读检查　`[历史]` 既有阶段结论　`[未实施]` 未执行

---

## 1. 最终判定

| 步骤 | 内容 | 判定 |
|---|---|---|
| **S1** | Python 便携运行环境（运行时 + backend + 模型布局） | **PASS** |
| **S2** | 前端生产构建 + jar 静态托管 + D-8 五项校验 | **PASS** |
| **S3** | jlink 独立 Java 运行时 + 启动验证 | **PASS** |
| **S4** | 便携目录集成验证（上传/落盘/重启恢复/路径检查） | **PASS** |
| **B-3 总体** | 最小便携部署 | **PASS（范围内）** |

> **PASS 的范围**：在本机（Windows 11 x64）用便携运行时完成了 **启动、前端托管、上传、落盘、重启恢复** 全链路。
> **不含**：干净 Windows 验收、MSVC 运行库验证、整包中文空格路径验收、启动器与双击启动 —— 这些分别属 **6-E** 与 **6-C**，**本轮未做、不写 PASS**。

---

## 2. 最终便携目录结构 `[实施]`

```
D:\GraduationProject\LocalRAG\LocalRAG-Portable\     （总计 1,071.0 MB）
├─ runtime\                       933.7 MB / 24,095 文件
│  ├─ python\                     885.5 MB / 23,919 文件  ← 复制自 PHASE 6-B-2 候选（CPython NuGet 3.13.17，保留 pip 26.2.2）
│  └─ java\                        48.3 MB /    176 文件  ← jlink 生成（21.0.8，含 legal 21 项）
├─ app\                           127.4 MB /     43 文件
│  ├─ python\
│  │  ├─ backend\                  17 文件（业务代码原样，未改一行）
│  │  └─ models\bge-small-zh-v1.5\ 7 文件 / 91.9 MB（与 backend 同级 → 满足 `__file__` 推导）
│  └─ java\localrag-backend-0.1.0.jar   36,917,506 B（内含 static\）
├─ data\                                    ← 测试数据（db 40,960 B + 1 个上传文件）
├─ tmp\                                     ← TEMP/HF_HOME/TORCH_HOME/上传临时目录
└─ logs\                           19 文件（各步骤日志与证据 JSON）
```

**没有** `start.bat` / `stop.bat` / `app\launcher\` —— 按授权，**启动器归入 PHASE 6-C**。

---

## 3. 运行时与依赖清单 `[实施]`

| 组件 | 来源 / 版本 | 体积 | 验证 |
|---|---|---|---|
| Python 运行时 | PHASE 6-B-2 候选（CPython NuGet **3.13.17** x64，PSF 作者） | 885.5 MB | `sys.prefix` 指向便携目录；14/14 关键模块导入来自便携 `site-packages` |
| Python 依赖 | 44 个包（与 6-B-1/6-B-2 同一套锁定版本） | 含在 885.5 MB 内 | torch 2.15.0+cpu / faiss 1.15.0 / pymupdf 1.28.2 / transformers 4.57.6 … 全部可导入 |
| pip | **26.2.2**（官方包自带，按 D-5 保留） | — | 未使用（仅保留） |
| BGE 模型 | `bge-small-zh-v1.5`（7 文件 / 91.9 MB） | 91.9 MB | 模型 `model.safetensors` SHA-256 与源码一致；输出 `(3,512) float32`、L2=1.0 |
| Java 运行时 | **jlink** 从本机 Oracle JDK **21.0.8** 裁剪 | 48.3 MB | `java -version` = 21.0.8；成功启动 jar |
| Java 应用 | `localrag-backend-0.1.0.jar`（新构建，内含前端） | 36,917,506 B | `/api/health` 200、`/api/index/status` READY |
| 前端 | Vite 5.4.21 生产构建（`dist` 7 文件 / 1.5 MB） | 内含 jar | `GET /` 与 `/assets/*.js` 均 200 |
| Ollama | **未启动、未停止、未管理**（外部可选） | — | 仅由既有代码做 `/api/version` 只读探测 |

**jlink 模块集**（17 个）：`java.base, java.compiler, java.desktop, java.instrument, java.logging, java.management, java.naming, java.net.http, java.prefs, java.rmi, java.scripting, java.security.jgss, java.sql, java.sql.rowset, jdk.crypto.ec, jdk.jfr, jdk.unsupported`
（其中 13 个来自 `jdeps --print-module-deps`，另补 `java.logging`、`java.naming`、`java.sql`、`jdk.crypto.ec` 覆盖 Spring/JDBC/HTTPS 场景；实测无缺模块报错）

---

## 4. 与最初源文件的差异清单

### 4.1 修改的现有文件（仅 2 个，均在授权内）

| 文件 | 前 | 后 | 改动 |
|---|---|---|---|
| `frontend\index.html` | 780 B / 17 行 / `3270DF17…` | **836 B / 18 行 / `8A4B62323A53BFF2…`** | **+1 行**：`<meta name="application-name" content="LocalRAG" />` |
| `java-backend\pom.xml` | 2,131 B / 60 行 / `4EAB9063…` | **3,275 B / 83 行 / `12AF32ED4BDC2DF1…`** | **+23 行**：`maven-resources-plugin` 复制 `../frontend/dist` → `${project.build.outputDirectory}/static` |

### 4.2 构建产物变化

| 产物 | 前 | 后 |
|---|---|---|
| `java-backend\target\localrag-backend-0.1.0.jar` | 36,496,172 B / `A028A308…` | **36,917,506 B / `C18CDC69B298E679…`**（+421,334 B，含 9 个 static 条目） |
| `frontend\dist` | 7 文件 / 1.4 MB（无 application-name） | 7 文件 / **1.5 MB**（index.html 935 B，含 application-name） |

### 4.3 未修改（逐项确认）

Java 业务代码全部、**Python 业务代码全部（`backend/**` 一行未动，含 `embedding.py`）**、`application.properties`、`schema.sql`、`vite.config.js`、`frontend/src/**`、`scripts\localrag.ps1`、正式数据库、正式 uploads、`models\` 源目录、`.venv`、Anaconda、PHASE 6-B-1 运行时、PHASE 6-B-2 原始候选、PHASE 1–5 文档、PHASE 6-A/6-B-1/6-B-2 报告。

---

## 5. 关键验证结果摘要 `[实施]`

| 项 | 结果 |
|---|---|
| Python 便携解释器 | `sys.executable`/`sys.prefix` 均指向 `LocalRAG-Portable\runtime\python`；**Anaconda/.venv 路径 0 条** |
| 依赖导入 | 14/14（torch/faiss/pymupdf/transformers/tokenizers/safetensors/numpy/jieba/rank_bm25/fastapi/uvicorn/pydantic/lxml/docx），全部位于便携 `site-packages` |
| BGE | `DEFAULT_MODEL_DIR` 自动推导为 `<便携>\app\python\models\bge-small-zh-v1.5`；`(3,512) float32`、L2=1.0、相关 0.4079 > 无关 0.1613 |
| 内部服务 | 便携 Python 起 uvicorn（18003），`/internal/health` 200、`embedding.loaded=true` |
| **D-8 五项** | ①HTTP 200 ②`text/html` ③`application-name=LocalRAG` ④`id="app"` ⑤`/assets/index-l5U3xEo_.js` —— **5/5 PASS** |
| 静态资源实测 | `GET /assets/index-l5U3xEo_.js` → **200 / 1,077,028 B / text/javascript**（不止查 jar 清单） |
| jlink 运行时 | `java -version` = 21.0.8；用**便携 java** 启动 jar 成功（PID 22700，路径为 `runtime\java\bin\java.exe`） |
| Java 业务接口 | `/api/health` 200；`/api/index/status` `READY / ready=true` |
| Java→Python 连通 | `/api/internal/health` → `available=true` |
| 上传链路 | `POST /api/documents` → `READY / chunkCount=1 / indexSynced=true` |
| 数据落盘 | db 40,960 B（便携 `data\`）+ uploads 1 文件；`/api/index/status` doc=1 chunk=1 |
| 重启恢复 | 停服后重启（18005/18084）→ `/api/documents` 仍返回该文档；index 重建 doc=1 chunk=1 |
| 中文+空格路径 | 经 junction 映射到含中文与空格路径，Python 启动、模块导入、模型加载、embedding 全部 `RESULT: OK`（**有限检查**，整包验收留 6-E） |
| 无开发环境依赖 | jar 内 `application.properties` 无盘符路径；便携 `backend` 代码绝对路径引用 **0**；运行时来源全部在便携目录 |

---

## 6. 已知风险与延期事项

| # | 项 | 状态 |
|---|---|---|
| R-1 | **`msvcp140.dll` 来自开发机 `C:\WINDOWS\SYSTEM32`**（6-B-2 T10 PARTIAL 的根因） | **本轮未处理**；干净机器验证**延期至 6-E**；**未复制开发机 System32 任何文件** |
| R-2 | 完整整包中文+空格路径验收 | 延期 6-E（本轮仅做 junction 有限检查） |
| R-3 | 启动器 / 双击启动 / 单实例 / 端口协商 / 首页五项启动期校验 | **6-C** |
| R-4 | Ollama 管理与模型选择 | **6-D** |
| R-5 | Java 21.0.8 为当前验证候选，非永久锁定；最终发布前须复核安全更新与再分发许可 | 记录 |
| R-6 | NuGet 侧尚无 3.13.18；出现后需重跑验证 | 记录 |
| R-7 | 便携包体积 1,071 MB（未含 Ollama/模型） | 已在 D-2 接受 |
| R-8 | 上传中文文件名未专门测试 | 6-E |

---

## 7. 回滚说明

| 层 | 动作 | 已备好的回滚物 |
|---|---|---|
| `frontend\index.html` | 还原为 780 B / `3270DF17…` | `.tmp\phase-6-b-3-backup\index.html.orig` |
| `java-backend\pom.xml` | 还原为 2,131 B / `4EAB9063…` | `.tmp\phase-6-b-3-backup\pom.xml.orig` |
| jar | 还原为 36,496,172 B / `A028A308…` 并重新部署 | `.tmp\phase-6-b-3-backup\localrag-backend-0.1.0.jar.orig` |
| 便携目录 | 整目录删除（`LocalRAG-Portable\`，1,071 MB） | 可随时重建（S1–S3 步骤可重放） |
| 开发环境 | 无需回滚（未触碰 `.venv`/Anaconda/源码/正式数据） | — |

---

## 8. 本轮边界确认

| 项 | 结果 |
|---|---|
| 修改的现有文件 | **仅** `frontend\index.html`、`java-backend\pom.xml`（授权内） |
| 新增目录 | `LocalRAG-Portable\`（1,071 MB）、`.tmp\phase-6-b-3-backup\`、`.tmp\phase-6-b-3-jdeps\`（临时解包） |
| Java/Python 业务代码 | **未修改**（便携 `backend` 为原样复制，17 文件） |
| 正式数据库 | **未变**：1,060,864 B / mtime `2026-12-11 23:55:34` / SHA `5F68915E…`，与 6-B-2 记录完全一致 |
| 正式 uploads | **未变**（2 个文件，均为既有） |
| `.venv` / Anaconda / 6-B-1 运行时 / 6-B-2 候选 | **未修改**（6-B-2 候选作为复制源被只读使用） |
| 全局安装 / PATH / 注册表 | **未修改** |
| Ollama | **未启停、未改配置**（仅既有代码 `/api/version` 只读探测） |
| 测试端口 | 18003 / 18005 / 18080 / 18082 / 18084，**全部已释放**；未使用 8080/8001/5173/11434 |
| 启动器 / Git / 上传 | **未创建 / 未初始化 / 未上传** |
| 历史证据 | **未删除**（`.tmp` 各阶段目录保留） |

> **关于基线数字的说明**：核查时一度用 `07CFC2B2…`（PHASE 5 时期 40,960 B 的空库）比对正式库，显示"变更"。经核实为**我用了过期基线**，并非本轮改动；以 6-B-2 记录的 1,060,864 B / `2026-12-11 23:55:34` 为准，**正式库本轮未变**。

---

## 9. 下一阶段建议

1. **PHASE 6-C（启动器）**：以本便携目录为基准，实现 `start.bat` + `app\launcher\localrag.ps1`（单实例、端口协商、D-8 五项启动期校验、身份核验停止）；
2. **PHASE 6-E（干净机器验收）**：重点验证 `msvcp140.dll` 与整包中文/空格路径、端口冲突；
3. 可选：将 `LocalRAG-Portable` 压缩为 7z 以降低分发体积；补充 `LICENSES\` 与 `VERSION.txt`（属 6-E 交付项）。

---

**报告结束。B-3 范围内判定 PASS；启动器与干净机器验收未执行，等待批准后进入 PHASE 6-C。**
