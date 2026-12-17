# PHASE 5-B 前置环境核查报告（只读）

- 项目：`D:\GraduationProject\LocalRAG`
- **原阶段日期：2026-12-11（前置核查窗口 12:47–12:56）**
- **核查时间：2026-12-11 12:47 – 12:56**
- **本次整理日期：2026-12-11**
- **文档性质：历史材料整理补录**（原为 PHASE 5-B 前置核查授权窗口内的只读核查结果，当时只在会话中提交、未落盘；本文件依据该次核查的完整结论与现存源码/配置整理为正式文档）
- **本次整理不是重新执行原阶段前置核查**：未重新做端口探测、未重新访问 Ollama、未启动任何服务、未创建任何目录或数据库。
- 授权性质（原阶段）：**仅只读** —— 不得启动/停止服务，不得修改或创建任何文件。

## 0. 证据标记约定（全文统一）

| 标记 | 含义 |
|---|---|
| **【历史会话记录】** | 2026-12-11 12:47–12:56 核查当时实际执行的只读探测结果；本次整理只做转录，**未重新执行**。 |
| **【现存文件复核】** | 2026-12-11 整理时通过读取现存源码/配置确认的静态事实。 |
| **【未重新验证】** | 属于当时结果，本次没有重新执行，不构成“今日复现”。 |
| **【尚未执行】** | 原计划中存在、但本轮（含 5-B-0）尚未实施的工作。 |

> **两条红线**：① **18080 只是推荐端口，尚未通过真实 bind 验证**；② **临时数据隔离是静态核查结论，未做真实隔离启动验证。**

---

## 1. 结论摘要

| 问题 | 结论 |
|---|---|
| 备用端口 | **推荐 18080**（无监听、TCP 不可连、HTTP 无响应、不在系统排除范围、不在动态端口区间）【历史会话记录】 |
| Java 端口覆盖 | 可用 `--server.port=18080`（Spring Boot 命令行参数）或 `-Dserver.port=18080`（JVM 系统属性，须在 `-jar` 之前）；**无需修改** `application.properties` / 源码 / `pom.xml`【现存文件复核】 |
| JAR 可用性 | 是可执行 fat jar；**但不能仅凭时间戳证明“编译产物与当前源码完全一致”**（见 §12） |
| 临时数据隔离 | **可行，且只靠启动参数/环境变量即可**（Java 3 参数 + Python 1 环境变量）；无必须改代码的项【现存文件复核】 |
| Python 是否碰正式库 | **完全不访问 SQLite**（`backend/**` 中 `sqlite3` 零引用，仅注释提及）【现存文件复核】 |
| Ollama | 当时正在运行（0.40.21，`127.0.0.1:11434`），`qwen2.5:7b` 存在，**当前 0 个模型驻留**（首问冷加载）【历史会话记录】+【未重新验证】 |
| 前端代理 | 现为 `http://127.0.0.1:8080`；5-B 需**仅改 target** 为 `18080`（当时未改）【现存文件复核】 |
| 阻断项 | 无“必须改代码”的阻断；有 3 项必须在启动前确认的风险（R-1 / R-2 / R-3） |
| **5-B-0 真实隔离启动验证** | **【尚未执行】** —— 本报告**不能**视为实施验收 |

---

## 2. 端口占用核查

探测手段三重并行：**(a)** `netstat -ano` 监听表 · **(b)** `System.Net.Sockets.TcpClient` 连接测试（1.5 s 超时）· **(c)** `Invoke-WebRequest` HTTP 探测（2–4 s）。以下结果均为 **【历史会话记录】 + 【未重新验证】**。

| 端口 | netstat LISTEN | TCP 连接 | HTTP 探测 | 结论 |
|---|---|---|---|---|
| **18080** | 无记录 | 超时（未被接受） | 无响应 | **未占用** |
| **18081** | 无记录 | 超时 | 无响应 | 未占用 |
| **18082** | 无记录 | 超时 | 无响应 | 未占用 |
| 8080 | 无记录 | 超时 | `无法连接到远程服务器` | **当时空闲**（PHASE 5-A 时曾被 Steam CEF 调试服务占用，核查时 Steam 进程为 0） |
| 8001 | 无记录 | 超时 | 无响应 | 未占用（Python 未启动） |
| 11434 | `127.0.0.1:11434 LISTENING pid=25088` | **OPEN（连通）** | `HTTP 200` | **Ollama 占用（对照组，证明探测方法有效）** |
| 5173 | 无记录 | 超时 | 无响应 | 未占用（5-A 的 dev server 已停） |

### 2.1 系统端口保留 / 排除范围（`netsh interface ipv4|ipv6 show excludedportrange protocol=tcp`）

```
Start Port    End Port
        80          80
      8000        8000
      8200        8200
     50000       50059   *
```

→ `18080 / 18081 / 18082` **均不在排除范围**；另查动态端口区间为 `49152–65535`，18080 落在静态区间，**不会被系统临时端口随机占用**。

### 2.2 检查能力的局限（不得据此过度断言）

1. **`Get-NetTCPConnection` 在本机沙箱下不可信**：PHASE 5-A 期间它曾对真实监听的 8080 / 11434 返回“未监听”，而 HTTP 探测正常。故核查以 `netstat -ano` + TCP + HTTP 三者交叉为准。
2. **关闭端口表现为“超时”而非“连接被拒(RST)”**：说明本机存在过滤策略丢弃 SYN。因此“连接超时”**只能说明没有服务接受连接**，无法区分“无进程监听”和“被安全软件拦截”。
3. **无法在不占用端口的前提下证明“可成功绑定”**：真正的可绑定验证必须由实际进程监听完成 —— 当时未做任何 bind 测试（避免创建监听器），**该验证仍属【尚未执行】**。
4. 磁盘剩余空间未能读取（`Get-Volume` / `Get-CimInstance Win32_LogicalDisk` 均返回空，疑为沙箱限制）——**临时库创建所需磁盘空间未验证**。

---

## 3. 推荐备用端口及证据

**推荐：`18080`**（【历史会话记录】）

| 证据 | 内容 |
|---|---|
| 无监听 | `netstat -ano` 中 `:18080` 无任何记录 |
| 无连接接受 | TcpClient 连接 1.5 s 超时；HTTP 探测无响应 |
| 非系统保留 | 排除范围仅 80 / 8000 / 8200 / 50000–50059 |
| 非动态端口 | 动态区间 49152–65535，18080 不在其中 |
| 项目历史一致 | PHASE 3-C-4-5-D 真实进程演练已使用 18080 作为 Java 端口 |

备选顺序：`18080` > `18081` > `18082`（三者当时状态相同）。

> **注意**：以上为“静态可用”判断；**未做真实 bind 验证**，因此只能表述为“推荐”，不能表述为“已确认可用”。

---

## 4. Java 临时端口覆盖方式

### 4.1 端口来源（【现存文件复核】：纯配置，无代码硬编码）

- `java-backend/src/main/resources/application.properties` → `server.port=8080`、`server.address=127.0.0.1`；
- 全量检索 `java-backend/src/main/java/**` 中 `server.port` / `server.address` / `ServerPort` → **零命中**，端口完全由 Spring Boot 配置体系决定；
- 启动入口 `LocalRagApplication.main(String[] args)` → `SpringApplication.run(LocalRagApplication.class, args)`，**命令行参数会被接收**。

### 4.2 两种覆盖方式与参数位置

| 方式 | 命令 | 参数位置要求 | 生效优先级 |
|---|---|---|---|
| **推荐：Spring Boot 命令行参数** | `java -jar target\localrag-backend-0.1.0.jar --server.port=18080` | 必须放在 **jar 路径之后**，以 `--` 开头 | 命令行参数 > Java 系统属性 > 配置文件 |
| JVM 系统属性 | `java -Dserver.port=18080 -jar target\localrag-backend-0.1.0.jar` | `-D...` 必须在 **`-jar` 之前** | 同上（低于命令行参数） |
| Maven 运行（不建议） | `mvn spring-boot:run -Dspring-boot.run.arguments=--server.port=18080` | — | 需要编译，**会产生构建动作**（本轮禁止） |

**易错点**：
- `java -jar app.jar -Dserver.port=18080` ❌ —— `-D` 会被当作应用参数，端口仍是 8080；
- `java -jar app.jar --server.port=18080` ✅；`java -Dserver.port=18080 -jar app.jar` ✅。

### 4.3 是否需要改配置

**不需要**：`application.properties`、`pom.xml`、Java 源码均无需修改 —— 端口、数据库、上传目录全部是 Spring 配置项，可被启动参数覆盖。

---

## 5. Java 数据库、上传目录与临时目录隔离

【现存文件复核】

| 配置项 | 默认值 | 代码行为 | 覆盖参数 |
|---|---|---|---|
| `localrag.database.path` | `data/localrag.db` | `DatabaseConfig`：`Path.of(...).toAbsolutePath().normalize()` → **自动 `Files.createDirectories(parent)`**；Hikari 单连接 + `busy_timeout=5000` + `PRAGMA foreign_keys=ON` | `--localrag.database.path=...` |
| `localrag.documents.storage-path` | `data/uploads` | `DocumentStorage`：构造时 `toAbsolutePath().normalize()` + **自动建目录**；上传建 `baseDir/{documentId}/`（`Files.write CREATE_NEW`）；删除用 `Files.deleteIfExists` | `--localrag.documents.storage-path=...` |
| `localrag.internal-ai.base-url` | `http://127.0.0.1:8001` | `InternalAiProperties` + `InternalAiClientConfig` | `--localrag.internal-ai.base-url=...` |
| `localrag.internal-ai.connect-timeout / read-timeout` | `2s / 60s` | 同上 | 可覆盖 |
| `spring.servlet.multipart.max-file-size / max-request-size` | `50MB / 55MB` | Spring 标准配置 | 可覆盖 |
| `spring.sql.init.mode` | `always` | 每次启动对目标库执行 `schema.sql`（**纯 DDL，无种子数据**） | 一般无需覆盖 |
| **Tomcat 上传临时文件** | `java.io.tmpdir`（Spring 默认，未显式配置） | 落在系统临时目录，**不落项目目录** | 必要时 `--spring.servlet.multipart.location=...` |

**Java 启动期会写的位置只有两处**：`localrag.database.path` 的父目录 + 库文件、`localrag.documents.storage-path` 目录；**无索引文件、无硬编码绝对路径**（所有 `Path.of(...)` 均来自配置）。

**Java 启动期会调用 Python**（`StartupRecoveryService.recover()`，【现存文件复核】）：`markNotReady("启动恢复进行中")` → 续删 DELETING → 收敛 PENDING → **全量索引重建（调 Python `POST /internal/index/rebuild`）** → 成功 `markReady()` / 部分失败 `markDegraded()` / 索引重建失败 `markNotReady()`。**索引重建失败会导致除 3 个状态接口外全部 `/api/**` 返回 503 `SERVICE_NOT_READY`。**

### 5.1 临时隔离的启动参数（建议形式，本轮未执行）

```
--server.port=18080
--localrag.database.path=D:\GraduationProject\LocalRAG\.tmp\phase-5-b\localrag.db
--localrag.documents.storage-path=D:\GraduationProject\LocalRAG\.tmp\phase-5-b\uploads
```

> 一律使用**绝对路径**：相对路径按 **JVM 工作目录**解析（`DatabaseConfig` / `DocumentStorage` 均 `toAbsolutePath()`），cwd 若不是项目根会写错位置。

---

## 6. Python 服务启动条件与数据职责边界

【现存文件复核】

| 项 | 事实（源码核实） |
|---|---|
| 启动入口 | `backend/internal_api/app.py`：`app = create_app()` + `if __name__ == "__main__": run()`；运行方式：项目根目录下 `.venv\Scripts\python.exe -m backend.internal_api.app` |
| 监听地址 / 端口 | `DEFAULT_HOST = "127.0.0.1"`、`DEFAULT_PORT = 8001`（**代码常量，无环境变量覆盖**）；`uvicorn.run(app, host, port)` |
| **数据库访问** | **完全不访问 SQLite**：`backend/**` 与 `backend/internal_api/**` 中 `sqlite3` / `localrag.db` **零引用**（仅 2 处 docstring 声明“不读写 SQLite 业务数据库”） |
| 索引 | **纯内存**（FAISS `IndexFlatIP` + `BM25Okapi`），**不落盘、不写索引文件**；进程重启即空，由 Java 重建 |
| 模型目录 | `_PROJECT_ROOT / "models" / "bge-small-zh-v1.5"`（基于 `__file__`，与 cwd 无关）；`from_pretrained(local_files_only=True)` + `HF_HUB_OFFLINE=1` / `TRANSFORMERS_OFFLINE=1` → **只读加载，不下载、不写缓存** |
| 启动行为 | `_lifespan → startup() → ensure_embedder()`：**只加载 BGE 模型**（失败只记状态，不阻断服务）；`shutdown()` 为空 |
| 启动时是否重建索引 | **否**。索引重建由 **Java 启动时通过 HTTP 触发** |
| 唯一写文件位置 | `_save_upload_to_temp()`：`base_dir = LOCALRAG_INTERNAL_TMP_DIR \|\| %TEMP% \|\| /tmp` → `base_dir/localrag-doc-{uuid}/原文件名`，完成后 `rmtree` **自动清理** |
| 可用的隔离开关 | **`LOCALRAG_INTERNAL_TMP_DIR`**（临时上传根目录）、`LOCALRAG_INTERNAL_MAX_UPLOAD_BYTES`（默认 50 MB）；Ollama 地址 `DEFAULT_OLLAMA_BASE_URL = http://127.0.0.1:11434` 为常量（本地固定，无需覆盖） |

**数据职责边界（一句话）**：**Java 是唯一业务库（SQLite）读写方；Python 不碰数据库、索引只在内存；两侧唯一交互是 HTTP（`/internal/**`）。**

---

## 7. 临时数据隔离可行性（四分类）

拟议工作目录：`D:\GraduationProject\LocalRAG\.tmp\phase-5-b\`（**核查时未创建**，`Test-Path` = False）

| 隔离项 | 分类 | 依据 |
|---|---|---|
| ① Java 临时 SQLite 库放入该目录 | **需要启动参数即可隔离** | `--localrag.database.path=...`；`DatabaseConfig` 自动建父目录；`spring.sql.init.mode=always` 在空库上自动建表（纯 DDL） |
| ② Python 使用对应临时目录 | **需要环境变量即可隔离** | `LOCALRAG_INTERNAL_TMP_DIR=...`；Python 无需数据库/索引目录 |
| ③ 上传文件写入临时上传目录 | **需要启动参数即可隔离** | `--localrag.documents.storage-path=...`（`DocumentStorage` 自动建目录） |
| ④ Java 与 Python 是否共享数据库/索引文件 | **天然不共享** | Python 不读 SQLite、索引在内存 |
| ⑤ 是否存在导致隔离不可行的硬编码路径 | **否** | Java 路径全来自配置；Python 模型目录基于 `__file__` 只读、临时目录可 env 覆盖 |
| ⑥ 启动时是否会自动连接/修改 `data/localrag.db` | **否（覆盖三个参数后）** | 默认值为 `data/localrag.db`；`data/` 当时仅 `localrag.db`（40,960 B，SHA256 `07CFC2B2…7BAF4`），`data/uploads` 不存在 |
| ⑦ 是否会覆盖正式上传文件/索引/模型文件 | **不会** | 上传只写 `storage-path`；索引无文件；模型只读加载 |

**结论**：**“需要启动参数或环境变量即可隔离”成立；不存在“必须修改代码或配置”的项。** 仅“端口可绑定”与“Java 启动恢复对 Python 的实际行为”属**尚无法确认**（当时未启动服务）。

> **重要限定：以上全部是静态核查结论。真实隔离启动（5-B-0）尚未执行，因此不构成“隔离已验证”。**

---

## 8. Ollama 状态

【历史会话记录】+【未重新验证】（本次整理**未重新探测** 11434、未访问 `/api/tags`）

| 项 | 结果 |
|---|---|
| HTTP 响应 | `GET /api/version` → `200 {"version":"0.40.21"}` |
| 监听地址 | `127.0.0.1:11434 LISTENING pid=25088`（**仅回环**） |
| 进程 | `ollama` pid 25088 + `ollama app` pid 7328，启动时间 **2026-12-11 12:47:03**（早于核查开始，**非核查过程启动**） |
| 模型列表（`/api/tags`） | `nomic-embed-text:latest`(0.26 GB)、**`qwen2.5:7b`(4.36 GB, digest `845dbda0ea48`)**、`deepseek-r1:7b`(4.36 GB) |
| 目标模型是否存在 | **存在** |
| `/api/ps` 已加载模型 | **0 个** → 模型未驻留内存 |
| 动作边界 | 仅 3 次只读 GET，未下载/删除/加载/卸载模型，未发送生成请求，未启停 Ollama |

**冷启动风险（必须保留）**：`qwen2.5:7b` 冷加载 **实测约 64 秒**（PHASE 4.2-E 观测，见 `PHASE-4.5-PRECHECK-AND-IMPLEMENTATION-PLAN.md` §1.3 引用），而 **Java 对内部服务的 read timeout 为 60 秒**（`application.properties` → `localrag.internal-ai.read-timeout=60s`），因此**首个真实问答可能返回 504 `INTERNAL_AI_READ_TIMEOUT`**。缓解：联调前预热一次极简 chat（PHASE 4 已验证该做法，不停止/重启 Ollama）。该风险对 5-B（上传/列表/删除）基本无影响，对 5-C（问答）影响明显。

---

## 9. 前端代理调整方案（仅方案，当时未修改，**本次整理也未修改**）

现状（【现存文件复核】`frontend/vite.config.js`）：

```js
server: {
  host: '127.0.0.1', port: 5173, strictPort: true,
  proxy: { '/api': { target: 'http://127.0.0.1:8080', changeOrigin: false, ws: false } }
}
```

5-B 授权后**仅需 1 行改动**：

```diff
-        target: 'http://127.0.0.1:8080',
+        target: 'http://127.0.0.1:18080',
```

其余 `host / port / strictPort / changeOrigin: false / ws: false` **保持不变**，不做任何重构。

> 备选（当时未采纳）：把 target 改为 `process.env.VITE_API_TARGET || 'http://127.0.0.1:18080'`，用环境变量切换端口；属额外变更，需单独决定。

---

## 10. 推荐启动顺序与预期验证

以下为**建议方案（【尚未执行】）**，本次整理未启动任何服务。

| 步骤 | 操作 | 前置校验 | 成功判据 |
|---|---|---|---|
| 0 | 前置探测：`netstat -ano \| findstr :18080`、`:8001` 均无记录；`GET :11434/api/version` = 200；`GET :8080/api/health` 应失败 | 三端口状态 | 18080/8001 空闲、Ollama 可达 |
| 1 | **Ollama**：无需启动（已在运行）；**建议预热**（极简 chat，约 64 s） | `/api/ps` 出现模型 | 首问不再超时 |
| 2 | **Python 先启动**（Java 启动恢复依赖它）：`set LOCALRAG_INTERNAL_TMP_DIR=D:\GraduationProject\LocalRAG\.tmp\phase-5-b\python-tmp` 后 `.venv\Scripts\python.exe -m backend.internal_api.app`（cwd = 项目根） | 8001 空闲 | `GET :8001/internal/health` → `status:"ok"\|"degraded"`、`embedding.loaded=true` |
| 3 | **Java 后启动**（隔离三参数 + 端口覆盖）：`java -jar java-backend\target\localrag-backend-0.1.0.jar --server.port=18080 --localrag.database.path=…\.tmp\phase-5-b\localrag.db --localrag.documents.storage-path=…\.tmp\phase-5-b\uploads` | 18080 空闲 | 日志 `Tomcat started on port 18080`；`GET :18080/api/health` → `{"service":"localrag-backend","status":"ok","version":"0.1.0"}`；`GET :18080/api/index/status` → `ready:true`、`document_count:0`、`chunk_count:0` |
| 4 | **前端**：target 改 18080 后 `npm run dev` | 5173 空闲 | 页面状态灯变绿「服务已就绪」，红色横幅消失 |
| 5 | 5-B 功能联调（上传/列表/详情/删除） | ready=true | 见 PHASE 5-B 验收标准 |

### 10.1 预期健康检查结果

| 端点 | 预期响应 | 说明 |
|---|---|---|
| `GET :18080/api/health` | `{"service":"localrag-backend","status":"ok","version":"0.1.0"}` | **本项目 Java 的唯一标识**（`HealthController` 固定字段） |
| `GET :18080/api/index/status` | `ready:true, degraded:false, status:"READY", document_count:0, chunk_count:0, index_available:true`（首次启动空库） | 字段为 **snake_case** |
| `GET :18080/api/documents` | `[]` | 空库 |
| `GET :8001/internal/health` | `status:"ok"`（Embedding 已加载 + Ollama 可达） | 若 Ollama 不可达则为 `degraded` |

### 10.2 如何确认响应来自本项目 Java（而非其它进程）

1. **启动前基线**：`:18080` 无监听 + TCP 不可连 + HTTP 无响应；
2. **启动后**：`netstat -ano | findstr :18080` 出现 `LISTENING`，其 **PID 与 `java` 进程 PID 一致**（`Get-Process -Id <pid>` 确认进程名为 `java`）；
3. **响应真伪**：`/api/health` 必须是 **JSON** 且含 `"service":"localrag-backend"`、`"version":"0.1.0"`；其它服务（如 Steam CEF）返回的是 HTML `CEF remote debugging` 页面，字段完全不同；
4. **业务真伪**：`/api/index/status` 返回 **snake_case** 字段（`index_available`、`document_count`…），是本项目 Java 特有契约；
5. **数据真伪**：`document_count` / `chunk_count` 应为 **0**（临时空库）；若出现 5/40 等数值，说明连到了**正式库**，应立即停止排查。

---

## 11. 风险清单与未验证项目

### 11.1 风险

| 编号 | 风险 | 证据 | 影响 | 处置建议 |
|---|---|---|---|---|
| **R-1（高）** | 8080 空闲状态不稳定（5-A 时被 Steam CEF 占用） | PHASE 5-A 期间 `GET :8080/` 返回 `CEF remote debugging`；核查时 Steam 进程为 0 | 若继续用 8080，可能随时被抢占，导致“代理打到别的服务” | **采用 18080**，不使用 8080 |
| **R-2（高）** | Java 启动恢复依赖 Python 先就绪；Python 未起或重建失败 → `NOT_READY` → 除 3 个状态接口外全部 503，且需**重启 Java** 才能恢复（PHASE 4 已知局限 L-8） | `StartupRecoveryService` 流程；PHASE 4.5 I-16 实测 Python 单独重启后 Java 侧 `502 + upstreamStatus=503` | 5-B 第一步联调即全部 503 | 严格按 §10 顺序（Ollama → Python → Java）；Java 启动后先看 `ready` 再动页面 |
| **R-3（中）** | Ollama 模型未驻留 → 首问冷加载约 64 s > 60 s 读超时 | `/api/ps` = 0；PHASE 4 实测 64 s | 5-C 首问可能 504（5-B 上传/管理不受影响） | 5-C 前预热；在文档中记录该现象 |
| **R-4（中）** | 端口“可绑定”未被证明（只证明无监听/不可连） | §2.2 局限 3 | 极小概率：安全软件/保留策略导致绑定失败 | 启动后立即核对日志 `Tomcat started on port 18080`；失败改用 18081/18082 |
| **R-5（中）** | Python 端口 8001 **不可配置**（代码常量） | `app.py` `DEFAULT_PORT = 8001`，无 env 覆盖 | 若 8001 被占用需另想办法 | 启动前确认 8001 空闲；改端口必须改代码（需单独授权） |
| **R-6（低）** | 临时库首次启动执行 `schema.sql`（`spring.sql.init.mode=always`） | `application.properties` | 无副作用（纯 DDL）；但若把 `database.path` 写到项目内非 `.tmp` 位置会产生新库 | 强制使用 `.tmp\phase-5-b\` 绝对路径 |
| **R-7（低）** | 相对路径按 JVM 工作目录解析 | `DatabaseConfig` / `DocumentStorage` 均 `toAbsolutePath()` | cwd 不是项目根时 `data/…` 会落到别处（潜在污染） | 隔离参数一律写**绝对路径**；cwd 固定为项目根 |
| **R-8（低）** | 磁盘剩余空间未验证（沙箱限制） | `Get-Volume` / WMI 均返回空 | 临时库极小（<100 KB 起），风险低 | 启动后若报 `FILE_STORAGE_ERROR` / `SQLITE_FULL` 再排查 |
| R-9（低） | 正式数据当时为空库（40,960 B），`data/uploads` 不存在 | §7 ⑥ | 即使误连正式库也不会立刻破坏既有数据，但会**污染正式库路径** | 仍按绝对路径隔离，启动后用 `document_count` 复核 |

### 11.2 未验证 / 未执行项目

| 编号 | 事项 | 状态 |
|---|---|---|
| U-1 | 18080 **真实 bind 验证**（实际监听成功） | **【尚未执行】** |
| U-2 | 临时隔离的**真实启动验证**（用 `.tmp/phase-5-b/` 起 Java + Python 并确认未触碰正式库） | **【尚未执行】**（即 5-B-0） |
| U-3 | Java 启动恢复在 Python 就绪/未就绪两种情形下的真实行为 | 【尚未执行】（仅有源码与历史证据） |
| U-4 | 磁盘剩余空间 | 【未验证】（沙箱限制） |
| U-5 | Ollama 当前是否仍为 0.40.21、模型是否仍在 | 【未重新验证】（本次整理未探测） |
| U-6 | 前端 `/api/health` 经代理取得 200 JSON | **NOT RUN**（继承 PHASE 5-A 的结论） |

**结论：临时数据隔离方案已通过静态核查（可只靠启动参数/环境变量实现），因此“在获得启动授权的前提下可以建议启动服务”；但本报告不构成任何启动或隔离已完成的证明。**

---

## 12. JAR 与源码的时间信息及一致性限制

【现存文件复核】

| 检查 | 结果 |
|---|---|
| jar 路径 / 大小 / 构建时间 | `java-backend/target/localrag-backend-0.1.0.jar`，36,496,172 字节，**2026-12-09 21:50:07** |
| MANIFEST | `Main-Class: org.springframework.boot.loader.launch.JarLauncher`、`Start-Class: com.localrag.LocalRagApplication`、`Spring-Boot-Version: 3.5.16` → **可执行 fat jar** |
| jar 内 `BOOT-INF/classes/application.properties` | 与源码 `src/main/resources/application.properties` **逐字节一致** |
| jar 内 `BOOT-INF/classes/schema.sql` | 与源码 `schema.sql` **逐字节一致** |
| jar 内 main class 数量 | 83 个 `.class` |
| `src/main` 最新修改时间 | **2026-12-09 13:14:24**（`ChatController.java`）→ 早于 jar 构建时间 |
| `src/test` 最新修改时间 | 2026-12-09 22:18:38（`RealPythonIntegrationTest.java`，测试类，不进 jar） |
| `target/classes` 中 `LocalRagApplication.class` 时间 | 2026-12-09 13:16:06（早于 jar，说明 `mvn test` 曾重新编译 classes，jar 之后另行打包） |

**可以得出的结论**：jar 是**可执行的**；其内置资源（`application.properties`、`schema.sql`）与当前源码一致；`src/main` 全部源文件时间早于 jar 构建时间。

**不能得出的结论（重要限制）**：

1. **仅凭时间戳不能证明编译一致性**：时间戳只说明“源文件被修改的时间早于 jar 生成时间”，**不保证** jar 内 83 个 class 与当前 `src/main` 逐一对应（无法排除“源码改动后未重新打包但 mtime 未变”“增量编译残留”等情况）。
2. 本次**未**逐 class 反编译比对，也**未**执行 `mvn package` 重新构建（构建在本轮禁止），因此**没有可复现的“重建 → 逐字节/逐类比对”证据**。
3. 因此正式表述应为：**“jar 高度可能包含当前主代码，但未通过可复现构建证明”**；若后续需要严格保证，应在获得构建授权后执行一次 `mvn -B package`（或改用 `mvn spring-boot:run` 走源码），并在报告记录构建产物哈希与 `classes` 清单比对结果。

---

## 13. 本轮前置核查的操作边界（原阶段 + 本次整理）

### 13.1 原核查（2026-12-11 12:47–12:56）【历史会话记录】

未启动/停止/重启 Java、Python、Ollama；未修改任何文件；未创建 `docs/PHASE-5/` 报告、未创建 `.tmp/phase-5-b/`、未创建任何临时数据库/上传目录/测试文件；未触碰 `data/localrag.db`（仍为 40,960 B、`07CFC2B2…7BAF4`）；未执行 Maven 构建、npm 构建或自动化测试；未清理 `.tmp`、未结束任何进程、未初始化 Git。

只读命令类别：`Get-Date`、`netstat -ano`、`TcpClient.ConnectAsync`、`Invoke-WebRequest`、`netsh … excludedportrange`、`netsh … dynamicport`、`Get-Process`、`Get-Content` / `Select-String`（配置与源码）、`Invoke-RestMethod`（11434 三个只读端点）、`Test-Path` / `Get-ChildItem` / `Get-FileHash`。

### 13.2 本次整理（2026-12-11）【现存文件复核】

- 仅读取了 `application.properties`、`DatabaseConfig`、`DocumentStorage`、`InternalAiProperties`、`StartupRecoveryService`、`schema.sql`、`app.py`、`service.py`、`embedding.py`、`vite.config.js` 等文件，并**只读复核**了 jar 的 MANIFEST 与两个内置资源；
- **未重新执行**端口探测、**未重新访问** Ollama、未启动任何服务、未运行构建或测试、未修改 Vite 代理、未创建 `.tmp/phase-5-b/`。

---

## 14. 结论与后续

1. PHASE 5-B 所需的三项环境前提（备用端口、端口覆盖方式、临时数据隔离）**均已有静态核查结论**，且**不需要修改任何代码或配置文件**；
2. **18080 为推荐端口但未经真实 bind 验证**；**临时隔离方案未经真实启动验证**；
3. 在获得启动授权后，应按 §10 顺序执行 **5-B-0（真实隔离启动验证）**，并以 §10.1/§10.2 的判据确认“监听端口正确、响应来自本项目 Java、数据为临时空库”；
4. **5-B-0 尚未执行**；本报告为前置核查材料，**不能作为 PHASE 5-B 的实施验收依据**。

---

## 附：相关文档与证据索引

| 类型 | 路径 |
|---|---|
| 本报告 | `docs/PHASE-5/PHASE-5-B-PRECHECK.md` |
| 上一子阶段实施报告 | `docs/PHASE-5/PHASE-5-A-IMPLEMENTATION-REPORT.md` |
| 历史文档盘点记录 | `docs/PHASE-4-5-HISTORICAL-DOCUMENT-INVENTORY-2026-12-11.md` |
| 前端代理配置 | `frontend/vite.config.js` |
| Java 配置 | `java-backend/src/main/resources/application.properties`、`java-backend/src/main/resources/schema.sql` |
| Java 隔离相关源码 | `java-backend/src/main/java/com/localrag/config/DatabaseConfig.java`、`…/storage/DocumentStorage.java`、`…/config/DocumentStorageProperties.java`、`…/config/InternalAiProperties.java`、`…/service/StartupRecoveryService.java` |
| Python 内部服务 | `backend/internal_api/app.py`、`backend/internal_api/service.py`、`backend/embedding.py` |
| Java 可执行产物 | `java-backend/target/localrag-backend-0.1.0.jar`（36,496,172 B，2026-12-09 21:50:07） |
| 既有端口约定 | `docs/PHASE-3/PHASE-3-C-4-5-D-REAL-PROCESS-RECOVERY.md`（Java 18080 / Python 8001 演练） |
