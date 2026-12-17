# PHASE 6-B-3 最小部署实施准备报告（修订版 v2 · 已批准进入实施）

- 项目：`D:\GraduationProject\LocalRAG`
- 阶段：**PHASE 6-B-3 最小部署（实施准备 → 实施授权）**
- 初版：2026-12-13（只读准备）
- **本版修订**：2026-12-13（记录 D-1～D-5 正式决定；启动器移出 B-3，归入 PHASE 6-C；补充手动隔离验证方式）
- 结论类型标记：`[历史证据]` 已有阶段结论　`[静态核查]` 只读查看源码配置　`[实施]` 本阶段动手并实测　`[未实施]` 仍未执行

---

## 0. 修订摘要（v1 → v2）

| # | 修订项 | v1 | v2 |
|---|---|---|---|
| 1 | D-1～D-5 状态 | "需要你决定的问题"（5 项待定） | **§1 已批准决定记录**（正式结论） |
| 2 | 启动器位置 | 属 B-3（`start.bat`/`stop.bat`/`app\launcher\localrag.ps1`） | **移出 B-3，归入 PHASE 6-C**；B-3 不新增任何启动器文件 |
| 3 | 验证方式 | 未明确 | **B-3 用手动命令做隔离测试**（独立端口 + 独立数据目录），不依赖启动器 |
| 4 | 首页校验 | 提到 D-8 | **显式列出五项全满足 + 实际请求首页与 JS 资源** |
| 5 | 6-B-2 结论 | 引用 | **保留 PARTIAL 与 `msvcp140` MSVC 运行库风险**，并注明延期至 6-E |

---

## 1. 已批准决定记录（D-1～D-5，正式结论）

| 决策 | 正式结论 | 对实施的影响 |
|---|---|---|
| **D-1 模型目录** | `app\python\models\`，**复用** `embedding.py` 的 `__file__` 路径推导，**不修改 Python 业务代码** | 布局解决，`backend\` 与 `models\` 必须同级 |
| **D-2 Java 运行时** | 用本机 **Oracle JDK 21.0.8 的 `jlink`** 生成独立运行时，**先做技术验证** | 不下载、不升级 Java；失败即停止报告，**不得擅自回退整包 JDK** |
| **D-3 前端部署** | 构建产物**打入 Spring Boot jar**，由 Java 提供静态页面 | 允许改 `pom.xml` 增加资源复制 |
| **D-4 源文件修改** | **允许**修改 `frontend\index.html` 与 `java-backend\pom.xml` | 除此之外不改任何业务文件 |
| **D-5 Python pip** | **保留** NuGet Python 自带的 `pip 26.2.2` | 便携 `runtime\python` 内不删除 pip |

**补充边界**：
- 启动器（`start.bat` / `stop.bat` / `app\launcher\localrag.ps1`）**不属于 B-3**，改由 **PHASE 6-C** 实施；
- B-3 的全部验证使用**手动命令行**，独立端口 + 独立数据目录；
- 21.0.8 仅为当前验证候选，**不代表永久锁定最终发布版本**；最终发布前须重新核对 Java 安全更新与再分发许可。

---

## 2. 当前部署条件和关键事实 `[静态核查]`

| # | 事实 | 依据 |
|---|---|---|
| F-1 | Java 侧**无静态资源托管配置**，jar 内 `BOOT-INF/classes/static/` = 0 条目 | grep `application.properties` + jar 条目检查 |
| F-2 | Java 只有 4 处路径解析，全部来自配置项，**可用命令行参数覆盖** | `DatabaseConfig.java` L31、`DocumentStorage.java` L31 |
| F-3 | Java **无** `user.home` / `java.io.tmpdir` / `getenv` 依赖 | 全量 grep |
| F-4 | **BGE 模型路径由 `__file__` 推导**：`_PROJECT_ROOT = Path(__file__).parent.parent`，模型必须与 `backend/` 同级；`service.py` 不传 `model_dir` | `embedding.py` L26-27、L110-115 |
| F-5 | Python 仅 2 处外部路径依赖：模型目录、上传临时目录（`LOCALRAG_INTERNAL_TMP_DIR` 或 `TEMP`） | `app.py` L82 |
| F-6 | 前端已是**同源相对 `/api`** + **hash 路由**，无跨域、无需 history 回退 | `vite.config.js`、`router/index.js`、`dist\index.html` |
| F-7 | `frontend\index.html` **缺 `application-name`**（6-A D-8 要求） | 源码与 dist 均无 |
| F-8 | 本机 JDK 为 Oracle 21.0.8，含 `jlink.exe` + **70 个 jmod**；无 OpenJDK 发行版 | 目录检查 |
| F-9 | Python 候选运行时来自 **CPython NuGet 3.13.17**，T1–T11 中 9 项 PASS、**T10 PARTIAL**（`msvcp140.dll` 来自系统 System32） | PHASE 6-B-2 |

### 2.1 关键文件度量（实施前基线）`[静态核查]`

| 文件 | 字节数 | 行数 | SHA-256（前 16） |
|---|---:|---:|---|
| `java-backend\pom.xml` | 2,131 | 60 | `4EAB906387985062` |
| `java-backend\src\main\resources\application.properties` | 500 | 13 | `135992A53BD54148` |
| `frontend\index.html` | 780 | 17 | `3270DF176CF3FC55` |
| `frontend\dist\index.html` | 879 | 18 | `2A88567AB3BDDC6A` |
| `backend\embedding.py` | 7,165 | 165 | `6BE94D6542915BEE` |
| `backend\internal_api\app.py` | 18,051 | 418 | `F144BD3BF9DEACE8` |
| `java-backend\target\localrag-backend-0.1.0.jar` | 36,496,172 | — | `A028A308A6ED59E9` |

---

## 3. Java 运行时方案（D-2：jlink）

### 3.1 做法

1. 用 `jdeps` 分析 jar 的实际模块依赖；
2. 以初步模块集为起点：`java.base, java.logging, java.sql, java.naming, java.management, jdk.unsupported, jdk.crypto.ec`；
3. `jlink --add-modules <集合> --output <便携目录>\runtime\java --strip-debug --no-header-files --no-man-pages`；
4. **保留 legal 目录**（许可与声明）；
5. 用生成的运行时**实际启动 jar** 验证，缺模块则按报错追加，**不擅自回退整包 JDK**。

### 3.2 不做什么

不下载/升级 Java；不改 `pom.xml` 依赖版本；不改 Java 业务代码；不打包成安装器。

---

## 4. 前端生产部署方案（D-3）

| 步 | 动作 | 改动 |
|---|---|---|
| 1 | `frontend\index.html` 增加 `<meta name="application-name" content="LocalRAG" />` | 修改现有文件（1 行） |
| 2 | `npm run build` → `frontend\dist` | 构建产物 |
| 3 | `pom.xml` 增加 `maven-resources-plugin`：`../frontend/dist` → `${project.build.outputDirectory}/static` | 修改构建配置 |
| 4 | `mvn package` → jar 内含 `static/` | 构建产物 |

### 4.1 首页必须通过的五项校验（6-A D-8，缺一不可）

| 序 | 校验项 | 判据 |
|---|---|---|
| 1 | HTTP 状态 | `200` |
| 2 | 响应类型 | `Content-Type` 含 `text/html` |
| 3 | 产品身份 | 页面含 `application-name` 且值为 `LocalRAG` |
| 4 | 挂载节点 | 页面含 `id="app"` |
| 5 | 本站静态资源 | 至少一个 `/assets/` 下的 JS 引用 |

**并且必须实际请求**：`GET /`、以及至少一个 `/assets/*.js` → 均 200。**不能只检查 jar 文件列表。**

---

## 5. 路径适配清单（全部靠"启动参数 + 目录布局"，零代码改动）

| # | 路径 | 适配方式 | 改代码 |
|---|---|---|---|
| P-1 | Java 运行时 | `<便携>\runtime\java\bin\java.exe` 绝对路径 | 否 |
| P-2 | jar | `<便携>\app\java\localrag-backend-0.1.0.jar` | 否 |
| P-3 | Python 解释器 | `<便携>\runtime\python\python.exe` | 否 |
| P-4 | Python 业务包 | cwd=`<便携>\app\python`（内含 `backend\`）；**不设 `PYTHONHOME`** | 否 |
| P-5 | BGE 模型 | `<便携>\app\python\models\bge-small-zh-v1.5`（与 `backend\` 同级） | 否 |
| P-6 | SQLite | `--localrag.database.path=<绝对路径>` | 否 |
| P-7 | 上传目录 | `--localrag.documents.storage-path=<绝对路径>` | 否 |
| P-8 | Python 临时目录 | `TEMP`/`TMP`/`LOCALRAG_INTERNAL_TMP_DIR` → `<便携>\tmp` | 否 |
| P-9 | 索引 | 纯内存，随库重建 | 否 |
| P-10 | 前端静态 | 打进 jar `static\` | 否（仅 pom） |
| P-11 | 日志 | 手动重定向 stdout 到 `<便携>\logs\*.log` | 否 |
| P-12 | 端口 | Java `--server.port=N`；Python `-m uvicorn --port N` | 否 |
| P-13 | Ollama 地址 | 保持默认；管理属 6-D | 否（范围外） |

---

## 6. B-3 文件清单（启动器已移出）

### 6.1 允许修改的现有文件（仅 2 个）

| 文件 | 改动 | 理由 |
|---|---|---|
| `frontend\index.html` | 加 1 行 `application-name` meta | 6-A D-8 强制 |
| `java-backend\pom.xml` | 加 `maven-resources-plugin` 资源复制 | 让 jar 内含前端 |

### 6.2 新增（仅便携目录内，不污染开发目录）

- `LocalRAG-Portable\runtime\python\`（复制自 6-B-2 候选）
- `LocalRAG-Portable\runtime\java\`（jlink 产物）
- `LocalRAG-Portable\app\python\{backend,models}\`
- `LocalRAG-Portable\app\java\localrag-backend-0.1.0.jar`
- `LocalRAG-Portable\{data,tmp,logs}\`（测试用）
- **不新增 `start.bat` / `stop.bat` / `app\launcher\`**（属 PHASE 6-C）

### 6.3 不修改（明确列出）

Java/Python 全部业务代码、`application.properties`、`schema.sql`、`vite.config.js`、`frontend\src\**`、`scripts\localrag.ps1`、数据库、模型文件、`.venv`、Anaconda、6-B-1 运行时、6-B-2 原始候选。

---

## 7. 实施顺序与验收（手动命令，不使用启动器）

| 步 | 内容 | 验收条件 |
|---|---|---|
| **S1** | 便携目录 + Python 运行时 + backend/models 布局 | ①解释器可启动 ②torch/faiss/pymupdf 可导入 ③模型从便携路径加载 ④embedding 输出 512 维 float32 ⑤`/internal/health` 正常 ⑥`embedding.loaded=true` |
| **S2** | 前端 meta + build + pom 资源复制 + mvn package | jar 含 `static/index.html` 与 `static/assets/*`；`GET /` 与 `/assets/*.js` 均 200；**D-8 五项全满足** |
| **S3** | jdeps 分析 + jlink 生成运行时 | ①`java -version` 输出 21.0.8 ②用该运行时启动 jar ③`/api/health` 200 ④`/api/index/status ready=true` |
| **S4** | 便携目录集成验证 | 见 §7.1 |

### 7.1 S4 集成验收项

1. Python 服务可启动；2. Java 可启动；3. Java 能访问 Python 内部 API；4. 首页可打开；5. 静态资源可加载；6. 文档上传链路可执行；7. 数据写入便携目录指定位置；8. 停进程后数据仍在；9. 不依赖 `.venv`/Anaconda/Node/系统 JDK；10. 中文+空格路径做静态检查（整包验收留 6-E）。

**测试约束**：独立端口（避开 8080/8001/5173/11434）、独立数据目录（不碰 `data\localrag.db` 与 `data\uploads`）、不操作 Ollama。

---

## 8. 已知风险与延期事项

| # | 项 | 状态 |
|---|---|---|
| R-1 | `jlink` 裁剪后缺模块 | 按 `jdeps` 与报错追加；失败即停止报告 |
| R-2 | pom 资源复制路径写法 | Windows 用 `${project.basedir}/../frontend/dist`；失败则停止报告 |
| R-3 | 模型放错层级 → `FileNotFoundError` | S1 专门验收该项 |
| R-4 | **`PYTHONHOME` 导致解释器崩溃**（6-B-2 T2 实测） | 启动命令**禁止设置** |
| R-5 | **`msvcp140.dll` 来自系统 System32** | **保留 6-B-2 的 PARTIAL 结论**；干净机器验证**延期至 6-E**；不复制开发机 DLL |
| R-6 | 中文文件名上传 | S4 观察；必要时才考虑编码参数 |
| R-7 | 端口冲突（8080 被 Steam 占用） | 属 6-C 端口协商；B-3 用独立端口 |

**PHASE 6-B-2 结论保留**：总体 **PARTIAL**（T10 DLL 隔离 PARTIAL，`msvcp140` 系统依赖未消除）。

---

## 9. 回滚方式

| 层 | 动作 |
|---|---|
| `frontend\index.html` | 还原为 780 B / `3270DF17…`（备份后修改） |
| `java-backend\pom.xml` | 还原为 2,131 B / `4EAB9063…` |
| jar | 用备份的 36,496,172 B / `A028A308…` 替换 |
| 便携目录 | 整目录删除；开发环境未受影响 |
| 运行时 | 删除 `runtime\java` / `runtime\python` |

---

## 10. 证据边界

| 类别 | 内容 |
|---|---|
| `[历史证据]` | PHASE 6-A（架构/许可）、6-B-1（代理运行时 V1–V8）、6-B-2（NuGet T1–T11，PARTIAL）、PHASE 5（端口参数覆盖） |
| `[静态核查]` | §2 全部事实 F-1～F-9、§5 路径清单、§2.1 文件度量 |
| `[实施]` / `[未实施]` | 由 S1–S4 执行记录分别标注；未执行项一律不写 PASS |

---

## 11. 边界声明

本报告为**实施前文档修订**；S1–S4 的实际结果见《PHASE 6-B-3 实施总报告》。本轮修订**未修改任何源码/配置/数据库/模型**，仅更新本文档。

---

**报告结束（v2）。B-3 实施按 §7 顺序执行；启动器不在本阶段范围。**
