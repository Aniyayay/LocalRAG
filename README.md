# LocalRAG — 本地知识库智能问答系统

> 基于检索增强生成（RAG）的**本地、离线、私有**知识库问答系统 · 个人毕业设计项目
> `© 2026 Aniyayay | LocalRAG`

![封面](docs/showcase/cover.png)

**技术栈**：Vue 3 · Spring Boot 3（Java 21）· FastAPI（Python 3.13）· FAISS + BM25（RRF 融合）· BGE-small-zh-v1.5 · Ollama
**运行方式**：全部本地运行，无需联网；数据保存在本机；模型可自选（默认 `qwen2.5:7b`）

---

## 一、项目简介

LocalRAG 是一个**完全本地部署**的知识库问答系统：把 PDF / DOCX / TXT 文档放入本机知识库，系统在本地完成解析、切片、向量化与索引，
提问时做**向量检索 + 关键词检索**双路召回并按 RRF 融合，把检索到的资料片段交给本机 Ollama 大模型生成答案，同时返回**真实来源**
（来自哪个文档、哪一页、哪一段）。

- 不依赖任何云端 API，不把文档内容上传到外部服务；
- 文档管理、问答、设置都在同一个 Web 界面中完成；
- 生成模型由用户自行选择，**系统不会下载、删除或修改 Ollama 的模型与配置**。

> 本项目定位为**个人毕业设计与长期自用的工具**，不追求企业级高可用与全场景覆盖，功能与边界以 `docs/` 下的开发报告为准。

---

## 二、主要功能

| 模块 | 能力 |
| --- | --- |
| **文档管理** | 上传 PDF / DOCX / TXT（单文件 ≤ 50 MB、单文档 ≤ 2000 切片）；自动解析、切片、向量化并建立 FAISS + BM25 双索引；文档列表、详情、删除；重启后自动恢复文档与索引 |
| **智能问答** | 提问 → 双路检索 → RRF 融合 → 拼装 Prompt → 本机 Ollama 生成 → 返回答案与真实来源；历史消息持久化（SQLite）；无检索结果时**明确拒答**而不编造 |
| **系统设置** | 展示 Ollama 连接状态、版本、已装模型列表、当前配置模型、Q&A 就绪状态与逐项预检查原因；可切换本机已装模型；30 秒轮询 + 手动刷新 |
| **离线降级** | Ollama 未安装 / 未运行 / 模型缺失时，**应用照常启动、文档管理照常可用**，只有问答不可用，并给出明确原因 |
| **数据保护** | 可一键备份 `data\`（逐文件 SHA-256 校验 + manifest）；启动前检查数据库版本门槛；数据库不兼容或损坏时**停止启动并提示，不覆盖不迁移** |
| **便携发布** | 提供 `start.bat` / `stop.bat` / `backup-data.bat` 与 `VERSION.txt`，内置 Java 与 Python 运行时（便携包不入库，见第七节） |

---

## 三、系统架构

![系统架构](docs/showcase/architecture.png)

三个进程、一条主链路：

```
浏览器（Vue 3 单页应用）
        ↓ 同源 /api/*
Spring Boot 后端（Java 21，默认 8080）──SQLite(data/localrag.db)、uploads(data/uploads)
        ↓ 本机 HTTP（默认 8001，仅 127.0.0.1）
FastAPI 内部 AI 服务（Python 3.13）
        ├─ 本地检索：BGE-small-zh-v1.5（512 维）+ FAISS 精确内积 ∥ BM25Okapi（jieba）→ RRF 融合
        └─ 生成：本机 Ollama（11434）POST /api/chat
```

- 前端只访问同源 `/api`，不直接访问 Python 与 Ollama；
- Python 内部服务只监听 `127.0.0.1`，由 Java 调用，不对外暴露；
- Ollama 是**可选依赖**：不可达时应用仍 READY，只有问答能力不可用。

---

## 四、技术栈

| 层 | 选型 | 说明 |
| --- | --- | --- |
| 前端 | Vue 3 + Vite 5 + vue-router 4 + Element Plus | 单页应用（hash 路由：`/#/documents`、`/#/chat`、`/#/settings`） |
| Java 后端 | Spring Boot 3.5 / Java 21 / Spring JDBC + HikariCP | REST API、SQLite 持久化、配置读写、数据库版本门槛、静态资源托管 |
| Python AI 服务 | FastAPI + Uvicorn（Python 3.13） | 文档解析、切片、向量化、双路检索、RRF、Prompt 组装、调用 Ollama |
| 解析 | PyMuPDF（PDF）、python-docx + lxml（DOCX）、编码探测（TXT：UTF-8→GB18030） | 见 `backend/parsers/` |
| Embedding | BGE-small-zh-v1.5（`transformers`，本地权重、离线、512 维、CLS pooling + L2） | 权重需自行放置到 `models/bge-small-zh-v1.5/` |
| 检索 | FAISS `IndexFlatIP`（精确内积）+ `rank_bm25`（BM25Okapi，jieba 分词）+ RRF（k=60） | 见 `backend/vector_store.py`、`bm25_retriever.py`、`hybrid_retriever.py` |
| 生成 | Ollama（`/api/chat`，`stream=false`，`temperature=0.2`） | 模型可配置：`qwen2.5:7b`、`deepseek-r1:7b` 等 |
| 数据 | SQLite（`data/localrag.db`）+ 上传文件（`data/uploads/`）+ 备份（`data/backup/`） | 表：`documents` / `chunks` / `chat_messages` |

Python 直接依赖（与本项目实测环境一致）见根目录 [`requirements.txt`](requirements.txt)。

---

## 五、核心 RAG 流程

1. **上传**：`POST /api/documents`（multipart，`file` 字段）→ Java 校验扩展名/大小/空文件 → 保存到 `data/uploads/<documentId>/` → 调用 Python `/internal/documents/process`。
2. **解析**：PDF 按页抽取（携带页码）；DOCX 按段落/表格原始顺序抽取；TXT 严格编码尝试（UTF-8 with BOM → UTF-8 → GB18030，失败即报错不猜）。
3. **切片**：按句子边界（中文 `。！？`、英文 `.!?;`）切分，默认 `chunk_size=256` 字符、`overlap=48` 字符；PDF 按页独立切片，不跨页。
4. **向量化**：BGE-small-zh-v1.5 生成 512 维向量（CLS pooling + L2 归一化），批量写入 FAISS `IndexFlatIP`；同时把切片加入 BM25 语料。
5. **检索（回答时）**：问题只向量化一次 → 向量检索 Top-K 与 BM25 Top-K 各自召回 → **RRF 融合**（`1/(k+rank)`，`k=60`，仅用排名，两类分数不可比）→ 取最终 Top-K。
6. **组装 Prompt**：内置 system 规则（只依据资料回答、不得冒充检索证据、资料不足就说明、不得编造引用）。
7. **生成**：调用本机 Ollama `/api/chat` 生成答案；失败会被如实上报（不会伪装成"拒答"）。
8. **返回**：`answer`（答案文本）+ `sources`（真实来源：文件名/页码/片段）+ `refused`（是否拒答）+ `model` + `retrieval` 统计；历史消息写入 SQLite。

> 检索为空时直接**拒答**（`refused=true`、`sources=[]`），不调用大模型。

---

## 六、项目目录说明

```
LocalRAG/
├─ backend/                     Python AI 内部服务（FastAPI）
│  ├─ parsers/                  PDF / DOCX / TXT 解析器
│  ├─ internal_api/             HTTP 路由、schema、服务层（app.py / service.py / schemas.py）
│  ├─ embedding.py              BGE 向量化（本地模型，离线）
│  ├─ vector_store.py           FAISS 向量检索
│  ├─ bm25_retriever.py         BM25 关键词检索（jieba 分词）
│  ├─ hybrid_retriever.py       双路检索 + RRF 融合
│  ├─ rag_pipeline.py           Prompt 组装 + 答案生成 + 拒答逻辑
│  ├─ ollama_client.py          Ollama HTTP 客户端（只读预检查 + chat）
│  └─ ollama_config.py          Ollama 配置解析（环境变量优先）
├─ java-backend/                Spring Boot 后端（Java 21）
│  ├─ src/main/java/com/localrag/   controller / service / client / repository / config ...
│  ├─ src/main/resources/           application.properties、schema.sql
│  └─ pom.xml
├─ frontend/                    前端（Vue 3 + Vite）
│  ├─ src/views/                DocumentsView / ChatView / SettingsView
│  ├─ src/components/settings/  Ollama 状态卡、Q&A 就绪卡
│  ├─ src/composables/          Ollama 状态轮询（30s）
│  ├─ src/api/                  axios 封装
│  └─ tests/                    前端单元测试（node 直接运行）
├─ tests/                       Python 单元测试（unittest）
├─ scripts/start-localrag.bat 等  开发模式启停脚本（源码运行用）
├─ docs/                        设计与开发报告（见第十节）+ docs/showcase/ 展示图
├─ requirements.txt             Python 直接依赖
└─ .gitignore                   排除本地数据、便携包、模型、虚拟环境、构建产物、日志
```

**仓库刻意不包含**（请见第七节自行准备）：`data/`、`LocalRAG-Portable/`（约 1 GB 便携运行包）、`models/`（BGE 权重）、`.venv/`、`node_modules/`、构建产物与日志。

---

## 七、开发环境与运行方式

### 7.1 环境要求

| 依赖 | 版本 | 备注 |
| --- | --- | --- |
| Windows | 10 / 11 x64 | 本项目主要在 Windows 上开发与验证 |
| Python | 3.13 | 依赖见 `requirements.txt` |
| Java | 21 | Spring Boot 3.5 需要 Java 17+ |
| Node.js | 18+ | 仅前端构建/开发需要 |
| Ollama | 0.40.x | 需自行安装；用于问答生成（可选依赖） |
| **Visual C++ 运行库** | 2015-2022 x64 | **Windows 运行前置**：`torch`、`pymupdf` 在 `import` 时会加载 `msvcp140.dll`、`vcruntime140_threads.dll`、`msvcp140_atomic_wait.dll`。缺少时 Python 服务无法加载模型、启动失败 |

VC++ 运行库微软官方下载：<https://aka.ms/vs/17/release/vc_redist.x64.exe>

### 7.2 准备模型

1. **BGE Embedding 模型**（必须）：从 Hugging Face 下载 `BAAI/bge-small-zh-v1.5`，放置为：

   ```
   models/bge-small-zh-v1.5/
   ├─ config.json
   ├─ model.safetensors
   ├─ tokenizer.json
   ├─ tokenizer_config.json
   ├─ vocab.txt
   ├─ special_tokens_map.json
   └─ modules.json
   ```

   后端按 `backend/embedding.py` 相对路径定位（`<项目根>/models/bge-small-zh-v1.5`），**完全离线加载**。

2. **Ollama 生成模型**（问答需要）：自行安装 Ollama 并拉取模型，例如：

   ```bat
   ollama pull qwen2.5:7b
   ollama pull deepseek-r1:7b
   ```

   系统**不会**自动 pull/delete 模型，也不会修改 Ollama 自身配置。

### 7.3 从源码运行（开发模式）

```powershell
# 1) Python 依赖
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt

# 2) Python 内部 AI 服务（仅本机 8001）
.\.venv\Scripts\python.exe -m uvicorn backend.internal_api.app:app --host 127.0.0.1 --port 8001

# 3) Java 后端（默认 8080，需先构建前端静态资源）
cd frontend; npm install; npm run build; cd ..
cd java-backend; mvn -DskipTests package
$env:JAVA_HOME="<你的 JDK 21>"   # 若未配置
java -jar target\localrag-backend-0.1.0.jar

# 4) 打开浏览器
#    http://127.0.0.1:8080/          （/#/documents、/#/chat、/#/settings）
```

也可以直接使用根目录的 `start-localrag.bat` / `status-localrag.bat` / `stop-localrag.bat`（开发模式启停脚本，调用 `scripts/localrag.ps1`）。

### 7.4 便携发布包（不随仓库提供）

项目提供**便携版**部署形态：把 Java 运行时（jlink）与 Python 运行时打进 `LocalRAG-Portable/`，双击 `start.bat` 即可启动，
`stop.bat` 停止，`backup-data.bat` 做升级前数据备份，`VERSION.txt` 记录版本与升级须知。

由于体积约 1 GB 且包含运行时与模型文件，**便携包不纳入本仓库**；如需自行构建，请参考 `docs/PHASE-6/` 下的部署设计报告
（PHASE 6-A 架构、6-B 运行时选型、6-C 启动器、6-D Ollama 管理、6-E-2/6-E-3 整理与回归）。

---

## 八、Ollama 配置说明

配置来源优先级：**命令行/Spring 属性 > 环境变量 > 配置文件 > 内置默认值**

| 项 | 配置文件键（`config/localrag.properties`） | 环境变量 | 默认值 |
| --- | --- | --- | --- |
| 服务地址 | `localrag.ollama.base-url` | `LOCALRAG_OLLAMA_BASE_URL` | `http://127.0.0.1:11434` |
| 生成模型 | `localrag.ollama.model` | `LOCALRAG_OLLAMA_MODEL` | `qwen2.5:7b` |
| 代理模式 | `localrag.ollama.proxy-mode`（`system` / `direct`） | `LOCALRAG_OLLAMA_PROXY_MODE` | `system` |
| 代理开关（别名） | `localrag.ollama.proxy-enabled`（`true`/`false`） | `LOCALRAG_OLLAMA_PROXY_ENABLED` | — |

- 配置文件为扁平 `key=value`，**UTF-8 无 BOM**（带 BOM 也能读，已做兼容）；
- `proxy-mode=direct` 表示访问 Ollama 时**不走**系统代理（本机访问推荐 `direct`）；
- **不要**使用旧环境变量 `LOCALRAG_OLLAMA_USE_PROXY`（以 `_proxy` 结尾会被 Python `urllib` 误当作代理设置）；
- 相关接口（均由 Java 后端提供，只读/受控）：
  - `GET /api/ollama/status` — 配置视图（值 + 来源）、连接状态、已装模型、Q&A 就绪与逐项原因、一致性；
  - `PUT /api/ollama/model` — 切换当前运行时模型（仅允许本机已装模型；不下载、不删除；失败会回滚）；
  - 预检查只使用 `/api/version`、`/api/tags`、`/api/show`（**不会**在启动/预检查阶段触发 `/api/chat` 或 `/api/generate`）。

---

## 九、界面截图

| 文档管理 | 智能问答 |
| --- | --- |
| ![文档管理](docs/showcase/screenshot-documents.png) | ![智能问答](docs/showcase/screenshot-chat.png) |

**系统设置**（下图为 Ollama 不可达时的降级状态：应用与文档管理照常，仅问答不可用）

![系统设置](docs/showcase/screenshot-settings.png)

---

## 十、文档

| 路径 | 内容 |
| --- | --- |
| `docs/PHASE-2/` | 解析 / 切片 / Embedding / FAISS / BM25 / RRF / RAG Pipeline 的设计与约定 |
| `docs/PHASE-6/` | 部署架构设计、便携运行时选型、启动器、Ollama 管理、收尾核查、缺陷修复、核心回归、最终验收与发布报告 |
| `docs/showcase/` | 封面、架构图、界面截图（均含水印） |

> 历史阶段报告一律**按原样保留**：其中的 PASS / PARTIAL / NOT TESTED 结论与未完成项均如实记录，不因最终结论而改写。

---

## 十一、已知限制（如实说明）

1. **多轮对话的模型上下文尚未实现**：聊天记录会持久化到 SQLite，并可在界面中查看历史；但**每次提问都是独立检索**，
   系统**不会**把历史消息作为大模型上下文（界面上也明确写着这一点）。真正的多轮上下文连续性不在当前范围内。
2. **回答中的引用标记不稳定**：来源列表（文件名 / 页码 / 片段）来自真实检索结果、可靠；但答案正文里的引用标注由模型生成，不保证逐条对应。
3. **无自动数据库迁移**：数据库结构版本高于程序支持上限时，启动器会**停止启动并提示**，不会修改、覆盖或迁移数据库，也不做自动回滚。
4. **删除文档后可能残留空目录**：删除会移除数据库记录与上传文件，但 `data/uploads/<documentId>/` 的空目录可能保留（不影响功能）。
5. **Windows 运行前置**：目标机器需要 Microsoft Visual C++ 2015-2022 x64 运行库（见 7.1）；便携包不自带这些系统 DLL。
6. **Ollama 为可选依赖**：没有 Ollama 时问答不可用；模型需用户自行拉取；`OWNED`（由启动器拉起 Ollama）与真实模型切换的完整链路未经真实环境验证。
7. **干净机器验收不完整**：未在一台没有开发环境的 Windows 机器上做过完整验收（开发机实测通过不等于干净机通过）；相关项目在报告中标记为 `NOT TESTED`。
8. **单机单实例**：单实例复用依赖状态文件与进程身份核验，没有操作系统级互斥；同时双击存在很窄的竞态窗口。
9. **仅支持中文/英文混合文本检索**，向量模型为中文优化的 `bge-small-zh-v1.5`；不支持扫描版 PDF 的 OCR。
10. **不做多知识库隔离、权限控制、多人协作**：定位是个人本机工具，无登录与多用户。

---

## 十二、许可证

本项目**暂未指定开源许可证**（未提供 LICENSE 文件）。
在作者明确选择之前，默认保留全部权利；如你希望复用其中的代码，请先通过作者主页联系确认。
（若后续希望开放复用，可考虑 MIT 或 Apache-2.0，届时再补充 `LICENSE` 与相应声明。）

---

## 十三、作者

- GitHub：[Aniyayay](https://github.com/Aniyayay)
- 项目：个人毕业设计《基于检索增强生成（RAG）的本地知识库智能问答系统》

---

## 十四、水印与署名规范

本项目所有展示材料统一使用水印：

```
© 2026 Aniyayay | LocalRAG
```

适用范围：`docs/showcase/` 下的封面图、架构图、界面截图与后续演示材料。
水印为**低透明度、置于画面右下角**，不遮挡主要内容；源代码文件内不添加水印；应用界面本身（UI）不做水印改动。

`© 2026 Aniyayay | LocalRAG`
