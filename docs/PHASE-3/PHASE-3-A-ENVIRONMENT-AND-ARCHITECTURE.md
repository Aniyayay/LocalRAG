# PHASE 3-A 开发记录——环境核验与混合架构路线确定

- 项目：`D:\GraduationProject\LocalRAG`
- 整理日期：2026-12-06
- 性质：开发过程记录（基于实际环境核验结果整理；本阶段为只读审查与方案设计，未实施任何源码修改）

---

## 1. 阶段目标

PHASE 2 已经完成文档解析、文本切片、BGE 向量化、FAISS 与 BM25 双路检索、RRF 融合以及基于本地 Ollama 的 RAG 问答，并通过了真实运行时集成验证。PHASE 3 的目标是把这些核心能力整合为可供浏览器访问的本地 Web 应用。

动手实施之前，PHASE 3-A 先完成两件事：一是核验本机是否具备前端、Java 后端、Python 服务与数据库所需的开发环境；二是确定系统的技术架构与各层职责边界，避免开发到中途才发现环境不满足或架构需要返工。本阶段只读检查、只出方案，不写任何代码，也不安装依赖。

## 2. 开发环境核验

对项目相关环境逐项做了实际命令检查（而非依据文档推断），核验结果如下：

| 环境 | 实际版本 | 在本项目中的用途 |
|---|---|---|
| Python | 3.13.5（项目 `.venv`） | 承载 PHASE 2 已有 RAG 算法，以及 PHASE 3 的 Python 内部 AI 服务 |
| Oracle JDK | 21.0.8 LTS（`JAVA_HOME=D:\develop\java-jdk21`，javac 21.0.8） | 编译与运行 Spring Boot 主后端 |
| Apache Maven | 3.9.4（`D:\develop\Maven\apache-maven-3.9.4`） | Java 工程的依赖管理与构建 |
| Node.js | 22.15.0 | 前端工程构建（Vite） |
| npm | 10.9.2 | 前端依赖安装 |
| SQLite | 标准库 `sqlite3` 3.45.3（Python 3.13 内置） | 业务数据持久化（Java 侧使用） |
| Ollama | 0.5.11（本机服务） | 本地大语言模型推理（`qwen2.5:7b`） |

兼容性判断：Spring Boot 3.x 要求 Java 17 及以上，Maven 3.9.x 支持 Java 21 编译运行，因此现有"JDK 21 + Maven 3.9.4"组合满足 Java 主后端的构建要求，不需要更换 JDK 或安装新工具链。Python 侧继续沿用既有 `.venv`，不接触 Anaconda base 环境与系统全局 Python。

检查还确认：项目此前没有 `requirements.txt`、README 与任何 API/前端工程，也不在 git 版本控制下；这些都属于后续阶段需要补齐的工程化内容。

## 3. 技术路线确定

PHASE 3 最终确定采用以下技术组合：

- **前端**：Vue 3 + Vite + Element Plus，负责文档管理与问答的浏览器界面；
- **系统主后端**：Java + Spring Boot，负责面向浏览器的业务 REST API；
- **内部 AI 服务**：Python + FastAPI，承载全部检索增强生成算法；
- **持久化**：SQLite（业务数据）；
- **检索**：FAISS 向量检索 + BM25 关键词检索，经 RRF 融合；
- **向量化**：本地 BGE-small-zh-v1.5（512 维，CPU 离线运行）；
- **生成模型**：本地 Ollama（`qwen2.5:7b`）。

采用 **Java + Python 混合架构**的主要考虑：

1. **保留既有成果**：PHASE 2 的解析、切片、Embedding、FAISS、BM25、RRF 与 RAG Pipeline 已经过 256 项离线测试与真实 Ollama 验证，重写成 Java 既耗时间又引入回归风险，直接复用是更稳妥的选择；
2. **让 Java 承担主业务后端**：毕业设计需要体现完整的后端工程能力，文档管理、持久化、异常处理与对外 API 放在 Spring Boot 中实现，也让项目更接近真实的企业分层架构；
3. **职责清晰**：AI 相关计算集中在 Python 服务，业务逻辑集中在 Java 服务，两边通过本机 HTTP 接口交互，便于分别测试与维护；
4. **本地化目标不变**：所有组件（前端、Java、Python、SQLite、Ollama）都在本机运行，不依赖云服务，符合"完全本地 RAG 应用"的项目定位。

## 4. 系统架构与职责边界

确定后的调用链为：

```
浏览器（Vue 3）
    │ HTTP /api/*（公开业务接口）
    ▼
Spring Boot 主后端（对外唯一入口，Java）
    │ HTTP /internal/*（本机内部接口）
    ▼
Python FastAPI 内部 AI 服务
    │ HTTP
    ▼
Ollama（本地 qwen2.5:7b）
```

各层职责边界如下：

- **Spring Boot**：唯一对外业务 API 入口；负责文档上传、列表、删除、问答请求编排、历史记录、统一异常处理；独占 SQLite 业务数据的读写。
- **Python FastAPI**：只提供本机内部 AI 服务，不面向浏览器；负责 PDF/DOCX/TXT 解析、文本切片、BGE Embedding、FAISS/BM25/RRF 混合检索、RAG Pipeline 与 Ollama 调用；持有内存中的检索索引。
- **SQLite**：业务数据唯一事实源，由 Java 写入；Python 不直接读写业务数据库。
- **算法复用原则**：现有 PHASE 2 算法模块尽量原样复用，不做无必要重写或参数调整。

这样的划分让"业务"和"AI"解耦：Java 不关心向量怎么算，Python 不关心文档存到哪；任何一边出问题，都可以按接口边界定位。

## 5. 数据持久化与索引恢复设计

本阶段同时确定了后续（PHASE 3-C 及以后）的数据持久化与索引恢复方向。以下均为**设计方向，尚未实现**。

- **SQLite 表结构方向**：`documents`（文档元数据与处理状态）、`chunks`（Chunk 正文、来源位置与 Embedding）、`chat_messages`（问答历史）。Chunk 的 Embedding 计划以 512 维 float32 小端格式保存为 BLOB，512×4 = 2048 字节/条。
- **索引可重建原则**：FAISS 与 BM25 只是内存索引，属于可重建数据，不单独持久化；唯一事实源是 SQLite 中的文档与 Chunk（含向量）。
- **启动恢复流程**：Java 主后端启动时从 SQLite 读出全部 Chunk 与 Embedding，通过内部批量恢复接口推送给 Python，Python 在内存中重新构建 FAISS 与 BM25，构建成功后 Java 才对外标记就绪。
- **一致性设计**：上传时 Java 先落盘并写 PENDING 记录，Python 处理成功后 Java 在同一事务写库；任何一步失败都要回滚文件、数据库与 Python 内存索引。删除同理：先调用 Python 清理索引，再删除数据库与文件。所有写操作由 Java 单写者串行化，避免两端状态分叉。

## 6. 阶段结论

PHASE 3-A 完成了两项目标：本机各环境（Python / JDK 21 / Maven / Node / SQLite / Ollama）均已核验可用，版本互相兼容；Vue 3 → Spring Boot → Python FastAPI → Ollama 的混合架构、职责边界与数据持久化/索引恢复方向已经确定。该阶段没有修改任何文件、没有安装依赖、没有启动或停止服务。

后续 PHASE 3-B 按此架构先实现 Python 内部 AI 服务骨架，再用 PHASE 3-C 及之后阶段逐步接入 Java 主后端与前端。
