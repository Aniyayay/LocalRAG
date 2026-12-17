# PHASE 6-B-3 步骤实施与验证记录（S1–S4）

- 项目：`D:\GraduationProject\LocalRAG`
- 执行时间：**2026-12-13 16:44 – 17:10（+08:00）**
- 配套总报告：`PHASE-6-B-3-IMPLEMENTATION-REPORT.md`
- 标记：`[实施]` 实际执行　`[实测]` 实际请求/运行验证　`[静态]` 只读检查　`[未实施]` 未执行

---

## 0. 实施前准备

### 0.1 文档修订（B-3 准备报告 v1 → v2）`[静态]`

| 项 | v1 | v2 |
|---|---|---|
| 字节 / 行 / SHA-256 | 20,824 B / 291 行 / `900D457CD0C0604B…` | **11,759 B / 212 行 / `3C733A912F35082E774D8F7B4A8E0479F3CCCF1F7CB8A782857A91160D83BA31`** |
| 内容变化 | 5 项待决定 | §1 记录 D-1～D-5 正式决定；启动器**移出 B-3 → 6-C**；明确手动命令验证；显式列出 D-8 五项；保留 6-B-2 PARTIAL 与 `msvcp140` 风险 |

### 0.2 源文件备份 `[实施]`

| 备份文件 | 字节数 | SHA-256（前 16） |
|---|---:|---|
| `.tmp\phase-6-b-3-backup\index.html.orig` | 780 | `3270DF176CF3FC55` |
| `.tmp\phase-6-b-3-backup\pom.xml.orig` | 2,131 | `4EAB906387985062` |
| `.tmp\phase-6-b-3-backup\localrag-backend-0.1.0.jar.orig` | 36,496,172 | `A028A308A6ED59E9` |

---

## S1：建立 Python 便携运行环境 —— **PASS**

### S1.1 实施内容 `[实施]`

1. 创建 `LocalRAG-Portable\` 及 `runtime\python`、`app\python\{backend,models}`、`app\java`、`data`、`tmp`、`logs`；
2. `robocopy` 复制 PHASE 6-B-2 候选 → `runtime\python`：**23,919 文件 / 885.5 MB / 34.4s**，`python.exe` 与 `Lib\site-packages\pip`（26.2.2）保留；
3. `robocopy` 复制 `backend`（排除 `__pycache__`）→ `app\python\backend`：**17 文件 / 0.11 MB**；
4. `robocopy` 复制模型 → `app\python\models\bge-small-zh-v1.5`：**7 文件 / 91.9 MB**；
5. 校验 `model.safetensors` SHA-256 与源一致 → **True**（`354763B9B1357BC9…`）。

### S1.2 验证（工作目录 `LocalRAG-Portable\app\python`，`PYTHONPATH=<便携>\app\python`，**不设 PYTHONHOME**）`[实测]`

| # | 验收项 | 结果 | 证据 |
|---|---|---|---|
| 1 | 解释器启动 | **PASS** | `EXEC=<便携>\runtime\python\python.exe`、`PREFIX` 同路径、3.13.17 / 64-bit |
| 2 | 关键模块导入 | **PASS** | **14/14**：torch 2.15.0+cpu、faiss 1.15.0、pymupdf 1.28.2、transformers 4.57.6、tokenizers、safetensors、numpy 2.1.3、jieba、rank_bm25、fastapi、uvicorn、pydantic、lxml、docx；`__file__` **全部**在便携 `site-packages` |
| 3 | 模型从便携路径加载 | **PASS** | `DEFAULT_MODEL_DIR = <便携>\app\python\models\bge-small-zh-v1.5`（由 `__file__` 自动推导，**未改代码**） |
| 4 | embedding 512 维 float32 | **PASS** | `(3,512) float32`、L2 范数 `[1.0,1.0,1.0]`、相关 0.4079 > 无关 0.1613 |
| 5 | Python 内部 API 启动 | **PASS** | 18003 端口 LISTENING（PID 24268，路径为便携 `runtime\python\python.exe`） |
| 6 | `/internal/health` | **PASS** | HTTP 200、`status=ok`、`embedding.loaded=true`、`index.embedding_loaded=true` |

### S1.3 判定与备注

- **判定：PASS**；
- Anaconda / `.venv` 路径：**0 条**；
- 服务停止时按四项（PID / 名称 / 启动时间 ticks / 路径）核验后执行，18003 已释放。

---

## S2：前端生产构建与 jar 静态托管 —— **PASS**

### S2.1 实施内容 `[实施]`

| 步 | 动作 | 结果 |
|---|---|---|
| 1 | `frontend\index.html` 增加 1 行 `application-name` meta | 780 B → **836 B / 18 行 / `8A4B62323A53BFF2…`** |
| 2 | `pom.xml` 增加 `maven-resources-plugin`（`prepare-package` 阶段复制 `../frontend/dist` → `classes/static`） | 2,131 B → **3,275 B / 83 行 / `12AF32ED4BDC2DF1…`** |
| 3 | `npm run build` | **exit 0**，1626 模块转换，8.71s；`dist` 7 文件（`index.html` 935 B 含 application-name） |
| 4 | `mvn -q -DskipTests package` | **exit 0**；新 jar **36,917,506 B / `C18CDC69B298E679…`** |

> **沙箱说明（如实记录）**：首次 `npm run build` 报 `spawn EPERM`（esbuild 需建子进程管道，PHASE 5-A 已记录同类限制）；按规则对**同一命令**申请一次最小必要放宽（`danger-full-access`）后成功。未安装任何依赖、未改源码。

### S2.2 jar 内静态资源 `[实测]`

`BOOT-INF/classes/static/` 共 **9 条目**：

```
static/index.html                          935 B   （含 application-name = True, id="app" = True, /assets/ JS = True）
static/assets/index-l5U3xEo_.js      1,077,028 B
static/assets/index-CuJrYIXA.css       367,043 B
static/assets/ChatView-CLthZINk.js      15,738 B
static/assets/ChatView-gONCrVZQ.css      4,023 B
static/assets/DocumentsView-YcxQI-V_.js 12,332 B
static/assets/DocumentsView-BaRCQege.css 1,601 B
```

### S2.3 运行时验证（Java 18080，便携数据目录，`--localrag.internal-ai.base-url=http://127.0.0.1:18003`）`[实测]`

| 序 | D-8 校验项 | 实测 | 判定 |
|---|---|---|---|
| 1 | HTTP 状态 | **200** | PASS |
| 2 | Content-Type | **text/html** | PASS |
| 3 | `application-name=LocalRAG` | 命中 | PASS |
| 4 | `id="app"` | 命中 | PASS |
| 5 | 本站 `/assets/` JS 引用 | `/assets/index-l5U3xEo_.js` | PASS |

**实际资源请求**：`GET /assets/index-l5U3xEo_.js` → **HTTP 200 / 1,077,028 B / text/javascript**（不是只查 jar 清单）
**业务接口**：`/api/health` 200；`/api/index/status` → `READY / ready=true`；`/api/internal/health` → `available=true`

### S2.4 判定：**PASS**（Java 停止时经身份核验，18080 释放）

---

## S3：生成 jlink Java 运行时 —— **PASS**

### S3.1 模块分析 `[实施]`

`jdeps --multi-release 21 --ignore-missing-deps --print-module-deps --class-path "BOOT-INF/lib/*" BOOT-INF/classes` 输出：

```
java.base,java.compiler,java.desktop,java.instrument,java.management,java.net.http,
java.prefs,java.rmi,java.scripting,java.security.jgss,java.sql.rowset,jdk.jfr,jdk.unsupported
```

补充 `java.logging`、`java.naming`、`java.sql`、`jdk.crypto.ec`（覆盖 Spring/JDBC/HTTPS，jdeps 对未命名模块 classpath 不报），最终 **17 个模块**。

### S3.2 生成 `[实施]`

```
jlink --add-modules <17 个> --output runtime\java --strip-debug --no-header-files --no-man-pages --compress=zip-6
```

| 项 | 结果 |
|---|---|
| 退出码 / 用时 | **0** / 6.0 s |
| 体积 / 文件数 | **48.3 MB / 176 文件**（对比完整 JDK 315.9 MB，压缩约 85%） |
| legal 目录 | 存在，**21 项** |
| `release` 文件 | 存在 |
| 顶层结构 | `bin / conf / legal / lib / release` |

### S3.3 运行时验证 `[实测]`

| 项 | 结果 |
|---|---|
| `runtime\java\bin\java.exe -version` | **21.0.8**（2025-07-15 LTS，Oracle） |
| 用便携 java 启动 jar（18082） | 成功，**无缺模块报错** |
| 进程路径 | `...\LocalRAG-Portable\runtime\java\bin\java.exe`（PID 22700） |
| `/api/health` | 200 |
| `/api/index/status` | `READY / ready=true / recovery_phase=COMPLETED` |
| `GET /` | 200 / 935 B / text/html |

### S3.4 判定：**PASS**（失败时按约定应停止报告、不得擅自回退整包 JDK —— 本次未触发）

---

## S4：便携目录集成验证 —— **PASS**

### S4.1 全链路（Python 18003 + Java 18082，均便携运行时）`[实测]`

| # | 验收项 | 结果 |
|---|---|---|
| 1 | Python 服务启动 | PASS（便携 python） |
| 2 | Java 服务启动 | PASS（便携 java） |
| 3 | Java 访问 Python | PASS：`/api/internal/health` → `available=true` |
| 4 | 首页可打开 | PASS：`GET /` 200 / 935 B |
| 5 | 静态资源可加载 | PASS：`/assets/index-l5U3xEo_.js` 200 / 1,077,028 B |
| 6 | 文档上传链路 | PASS：`POST /api/documents` → `READY / chunkCount=1 / indexSynced=true` |
| 7 | 数据写入便携目录 | PASS：`data\localrag.db` 40,960 B + `data\uploads\<id>\s4-upload-test.txt`（273 B） |
| 8 | 停服后数据仍在 | PASS：停服后 db 仍 40,960 B（SHA `5BB0AD10…`）、uploads 1 文件 |
| 9 | 不依赖开发环境 | PASS：运行时均在便携目录；`application.properties` 无盘符路径；便携 `backend` 代码绝对路径引用 **0** |
| 10 | 中文+空格路径 | PASS（**有限检查**，见 §S4.3） |

### S4.2 重启恢复 `[实测]`

停服后用便携运行时重启（Python 18005 / Java 18084）：

- `/api/documents` → **文档数 1**，`s4-upload-test.txt / 1 chunk / READY`（数据来自便携 db）
- `/api/index/status` → `status=READY / ready=true / doc=1 / chunk=1`（索引由 db 中的向量重建）

→ **持久化 + 启动恢复链路在便携环境下成立**。

### S4.3 中文与空格路径检查 `[实测]`（有限）

用 **junction** 把便携目录映射到 `...\.tmp\phase-6-b-3-path-check\路径 与 空格 测试\portable`（避免复制 1 GB）：

| 项 | 结果 |
|---|---|
| 从该路径运行便携 Python | `EXEC`/`PREFIX` 均指向该路径 → OK |
| 模块导入（torch/faiss/pymupdf） | OK |
| 模型加载 + embedding | `(1,512) float32` → `RESULT: OK` |

> 说明：junction 会被解析为真实路径，因此 `MODEL_DIR` 显示为真实便携路径。**整包在中文+空格目录下的完整验收留 6-E**。检查后已移除 junction（测试目录保留）。

### S4.4 判定：**PASS**（测试期间使用端口 18003/18005/18080/18082/18084，**全部已释放**；未使用 8080/8001/5173/11434）

---

## 5. 证据文件清单

| 文件 | 内容 |
|---|---|
| `LocalRAG-Portable\logs\s1-console.log` / `s1-verify.json` / `s1-health.json` / `s1-service.log` / `s1-service-identity.txt` | S1 日志与身份 |
| `LocalRAG-Portable\logs\s2-npm-build.log` / `s2-java.log` / `s2-java-cmdline.txt` / `s2-index.html` / `s2-java-identity.txt` | S2 构建与五项校验 |
| `LocalRAG-Portable\logs\s3-jlink-modules.txt` / `s3-java.log` / `s3-java-cmdline.txt` / `s3-java-identity.txt` | S3 jlink 与运行 |
| `LocalRAG-Portable\logs\s4-*.log` / `s4-documents.json` / `s4-db-sha-after-stop.txt` | S4 集成与持久化 |
| `.tmp\phase-6-b-3-backup\` | 3 个回滚备份 |
| `.tmp\phase-6-b-3-jdeps\` | jdeps 解包（临时，可删） |
| `.tmp\phase-6-b-3-path-check\` | 中文空格路径检查目录 |

---

## 6. 失败与回滚情况

| 步骤 | 失败 | 处理 |
|---|---|---|
| S1 | 无 | —— |
| S2 | `npm run build` 首次 `spawn EPERM`（沙箱） | 对同一命令一次性放宽后成功；**未改源码、未装依赖** |
| S3 | 无 | —— |
| S4 | 无 | —— |

**回滚物齐备且未使用**：`index.html.orig` / `pom.xml.orig` / `jar.orig` 三个备份均保留在 `.tmp\phase-6-b-3-backup\`。

---

## 7. 与正式环境的隔离声明

| 项 | 结果 |
|---|---|
| 正式数据库 | **未变**：1,060,864 B / mtime `2026-12-11 23:55:34` / SHA `5F68915E…`（与 6-B-2 记录一致） |
| 正式 uploads | **未变**：2 个既有文件（`<示例文档A>.docx`、`<示例文档B>.docx`） |
| 测试数据位置 | 全部在 `LocalRAG-Portable\data\` |
| 残留进程 | 便携 python/java **0 个**（已核对） |

> **基线误用说明**：核查中曾用 PHASE 5 的 `07CFC2B2…`（40,960 B 空库）比对正式库并显示"变更"，经核实为**我用了过期基线**，不是本轮改动。正确基线为 6-B-2 记录的 1,060,864 B / `2026-12-11 23:55:34`。

---

**记录结束。**
