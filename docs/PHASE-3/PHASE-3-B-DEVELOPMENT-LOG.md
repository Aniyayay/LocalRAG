# PHASE 3-B 开发记录——Python 内部 AI 服务骨架

- 项目：`D:\GraduationProject\LocalRAG`
- 整理日期：2026-12-06
- 性质：开发过程记录（基于实际源码、测试与验收运行结果整理）
- 覆盖范围：PHASE 3-B（Python 内部 AI 服务）

---

## 1. 阶段目标

PHASE 3-A 确定了"Vue → Spring Boot → Python FastAPI → Ollama"的混合架构。本阶段的目标是在 PHASE 2 已有 RAG 算法的基础上，建立 Python 内部 AI 服务：能够独立启动、通过 HTTP 暴露健康检查、复用既有的文档解析/切片/Embedding/检索能力，为后续 Spring Boot 主后端提供本机接口。

本阶段只建设服务骨架与基础处理能力，不实现文档入库、删除、问答、索引恢复等完整业务流程，也不涉及 Java 与 Vue。

## 2. 服务架构与模块实现

新增 `backend/internal_api/` 包，共四个模块；测试位于 `tests/internal_api/`：

| 模块 | 职责 |
|---|---|
| `__init__.py` | 包导出（应用对象、应用工厂、运行入口与监听常量） |
| `processing.py` | 文档处理封装：按扩展名分派 PDF/DOCX/TXT 解析器，再复用 `split_document` 切片 |
| `service.py` | `InternalAIService`：Embedding 模型生命周期、内存索引构建、Ollama 探测、健康状态汇总 |
| `app.py` | FastAPI 应用工厂、lifespan 生命周期、`/internal/health` 路由、统一错误响应与运行入口 |

模块协作关系很直接：`app.py` 在启动时创建并持有 `InternalAIService`，健康检查直接读取它的状态；`processing.py` 是无状态的纯函数层，解析与切片都调用 PHASE 2 模块；`service.py` 负责有状态的部分，把模型、索引与 Ollama 探测封装在一起。这样 HTTP 层只做协议转换，不承载业务状态。

`/internal/health` 返回四块信息：服务标识与版本、Embedding 模型状态（是否加载、加载错误）、索引状态（文档数、Chunk 数、FAISS/BM25 是否就绪）、Ollama 可达性与版本。健康检查只读取内存状态并做一次短超时的 Ollama 版本探测，不执行任何完整 RAG 问答，避免把健康检查做成重操作。

## 3. 关键技术设计

**模型生命周期**：BGE 模型只随应用启动加载一次（在 lifespan 启动阶段），由服务实例常驻持有，之后所有请求复用同一模型，避免每次请求重新加载带来的秒级开销。加载失败时记录明确的错误状态，健康检查如实报告"未加载 + 错误原因"，绝不把失败伪装成正常。

**健康检查的分层语义**：服务自身状态与 Ollama 可达性是两件事。Ollama 暂时不可用时，内部服务本身仍能正常启动和响应，健康检查返回 `degraded` 状态并给出错误原因；这样 Spring Boot 侧的启动编排与前端状态展示都有明确依据，而不是整个服务启动失败。

**复用 PHASE 2 模块**：解析、切片、Embedding、FAISS、BM25 与 Hybrid 检索全部直接调用既有模块，不复制实现；`build_index` 接收完整 Chunk 列表后整体重建双索引，与既有模块"先构建成功再原子替换"的语义一致。

**内存索引封装**：`build_index` 与索引状态查询为后续"HTTP 文档入库"和"索引恢复"提供了现成的基础能力；本阶段先不接入 HTTP 流程，避免提前引入尚未批准的接口与事务逻辑。

**服务边界**：服务默认绑定 `127.0.0.1:8001`，不监听 `0.0.0.0`，不面向浏览器开放业务 API，不读写 SQLite，不启动或停止 Ollama；所有对外业务接口留给 Spring Boot。

## 4. 依赖与环境变化

本阶段新增三个直接依赖（安装到项目 `.venv`，未触碰 Anaconda base 环境或系统 Python）：

- FastAPI 0.165.2
- Uvicorn 0.55.0
- python-multipart 0.0.34

安装过程记录了一个环境问题：沙箱内直连 PyPI 的 `pip install` 会长时间无输出并挂起（网络访问本身可用），因此改为用 Python 脚本从 PyPI 下载与本机匹配的 wheel 文件（FastAPI、Uvicorn、python-multipart 及其传递依赖，含 pydantic-core 的 cp313/win_amd64 wheel），再以 `pip install --no-index --find-links` 离线安装，安装成功。传递依赖（starlette、pydantic、anyio、click、h11 等）随 wheel 一并安装。

核心 RAG 依赖未发生变化：torch 2.15.0+cpu、transformers 4.57.6、faiss-cpu 1.15.0、jieba、pymupdf、python-docx、rank-bm25 均保持原版本；`pip freeze` 由 31 条增至 44 条（净增 13 个包），`pip check` 输出 `No broken requirements found.`。

## 5. 测试与验收

测试沿用既有 unittest 风格，新增 22 项（健康检查与 Ollama 行为 7 项、文档处理与索引构建 9 项、监听配置与路由边界 6 项），与既有测试合并后全量回归：

- 原有测试：256 项
- 新增测试：22 项
- 总计：**278 项**
- 结果：**278/278 全部通过**（`Ran 278 tests in 5.889s — OK`）
- `pip check`：No broken requirements found

真实验收部分：

- 以真实 Uvicorn 在 `127.0.0.1:8001` 启动本阶段服务成功，`/internal/health` 返回 HTTP 200；
- 健康检查返回 `status="ok"`，Embedding 已加载，索引为空（文档数 0、Chunk 数 0），Ollama 可达且版本为 `0.5.11`（Ollama 由用户此前启动，本服务只做只读探测）；
- 在不可达地址下，健康检查仍返回 200，`status="degraded"`、`ollama.reachable=false` 并附带错误信息，服务正常启动运行；
- 文档处理封装（TXT 解析、切片字段与偏移不变量、不支持格式报错）、索引构建（FAISS/BM25/Hybrid 构建成功、可实际检索、空索引重置）均通过测试；
- 测试中启动的 Uvicorn 进程在测试结束后均已关闭，没有遗留监听端口，未影响 Ollama。

## 6. 当前能力与功能边界

**已经实现（并通过测试）**

- FastAPI 内部服务骨架（应用工厂 + lifespan 生命周期）；
- `GET /internal/health` 健康检查；
- Embedding 模型生命周期管理（单次加载、失败状态上报）；
- PDF/DOCX/TXT 解析与文本切片封装；
- 内存混合索引构建（FAISS + BM25 + Hybrid）；
- 统一内部错误响应（HTTP 异常与未捕获异常均返回 JSON）；
- 仅回环监听（`127.0.0.1:8001`）。

**尚未实现（后续阶段）**

- 文档索引 HTTP 入库接口（`POST /internal/documents/index`）；
- 文档删除接口（`DELETE /internal/documents/{id}`）；
- 问答 HTTP 接口（`POST /internal/chat`）；
- SQLite 持久化；
- 启动时的批量索引恢复；
- 与 Spring Boot 主后端的完整联调；
- Vue 前端页面。

## 7. 问题与后续改进

- **Ollama 探测未缓存**：健康检查每次请求都会发起一次 `/api/version` 探测（2 秒短超时），后续可加 TTL 缓存减少重复请求；
- **内部服务无鉴权**：目前依赖回环地址 `127.0.0.1` 限制访问，后续仍需保持"仅本机"约束，不向浏览器暴露；
- **索引为全量重建**：`build_index` 接收完整 Chunk 列表整体重建，文档量增大后恢复成本需评估，必要时再考虑增量索引；
- **Java-Python 接口契约未落地**：内部 API 契约已在 PHASE 3-A 设计中给出，但尚未在代码中实现，需在 PHASE 3-C 与 Java 侧共同验证；
- **网络安装受限**：直连 PyPI 的 pip 安装在本沙箱中会挂起，依赖变更仍需采用"下载 wheel + 离线安装"的方式，并保持版本记录。

## 8. 阶段结论

PHASE 3-B 阶段性验收结果为 **PASS**：278/278 测试全部通过（256 项既有 + 22 项新增），真实 Uvicorn 服务可启动并正确响应健康检查，Ollama 不可用时服务降级行为符合设计，文档处理与内存索引能力可用。

本阶段建立的 Python 内部 AI 服务已经具备"启动、健康检查、模型管理、解析切片、索引构建"的基础能力，为 PHASE 3-C 开发 Spring Boot 主后端（文档上传、SQLite 持久化、内部服务调用与索引恢复）提供了直接可用的基础。后续工作需按阶段逐项审批后推进，不进入未经批准的阶段。
