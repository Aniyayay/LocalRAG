# PHASE 2 开发日志——RAG 核心模块

- 项目：`D:\GraduationProject\LocalRAG`
- 整理日期：2026-12-06
- 性质：开发过程记录（基于实际源码与测试报告整理，不含虚构经历、性能数据或实验结论）
- 关联基线：完整离线测试 256/256 通过；真实 Ollama 集成验证 PASS

---

## 1. 阶段概述

PHASE 2 的目标是搭建本地知识库 RAG 的核心链路，从文档解析到检索增强生成：

```
文档解析（PDF/DOCX/TXT）→ 统一切片（Chunk）→ 问题/文本向量化（BGE）
→ 双路检索（FAISS 语义 + BM25 关键词）→ RRF 融合 → 上下文构建
→ 本地 Ollama 生成（qwen2.5:7b）→ 答案 + 真实引用来源
```

技术路线与边界：

- 全程本地运行：Embedding 用本地 `models/bge-small-zh-v1.5`（CPU 推理），生成用本机 Ollama `qwen2.5:7b`；不接云端 API。
- 核心模块全部位于 `backend/`：`parsers/`（三格式解析）、`chunking.py`、`embedding.py`、`vector_store.py`、`bm25_retriever.py`、`hybrid_retriever.py`、`rag_pipeline.py`。
- 环境：Windows + Python 3.13.5（项目独立 venv）；核心依赖 faiss-cpu 1.15.0、numpy 2.1.3、torch 2.15.0+cpu、transformers 4.57.6、tokenizers 0.22.2、rank-bm25 0.2.2、jieba 0.42.1、pymupdf 1.28.2、python-docx 1.2.0、lxml 6.2.1。
- PHASE 2 不包含：前端、数据库/持久化索引、问答历史、多知识库、流式输出、OCR、rerank、向量索引增量更新（列为后续计划）。

---

## 2. 文档解析与文本切片

### 2.1 三种格式的解析实现

| 格式 | 实现与关键行为 |
|---|---|
| PDF（`parsers/pdf_parser.py`） | PyMuPDF（pymupdf 1.28.2）；逐页 `get_text("text")`，`page_texts[i]` 对应物理页 `i+1`，`page_count` 为实际物理页数；空白页保留空串并记 warning；全页无文本记"可能为扫描版 PDF（未执行 OCR）"warning；加密（`needs_pass`）/损坏/零页分别转换异常；`try/finally` 关闭句柄 |
| DOCX（`parsers/docx_parser.py`） | python-docx 1.2.0 + lxml；用 `Document.iter_inner_content()` **保持段落与表格原始交错顺序**；表格单元格用 `\t`、行用 `\n`、单元格内多段落用 `\n`；空段落/空表格跳过；DOCX 无可靠分页，按 1 个逻辑单元处理（`page_texts=[text]`、`page_count=1`，空文档也保留一个单元）；提取核心属性（title/author/subject/keywords/comments/created/modified） |
| TXT（`parsers/txt_parser.py`） | 标准库读取字节；**严格解码顺序 utf-8-sig → gb18030**，两者均失败抛 `DecodeError`（不使用 `ignore`/`replace`，不静默丢字节）；BOM 自动剥离；区分三种空态 warning：0 字节文件 / 仅 UTF-8 BOM / 纯空白内容；`page_texts=[text]`、`page_count=1`；metadata 记录实际编码 |

### 2.2 统一数据结构与异常体系

- `ParsedDocument`（`parsers/base.py`，8 字段）：`file_name / file_type / file_size / text / page_texts / page_count / metadata / warnings`。
  - 语义约定：PDF 的 `page_count` 是物理页数；DOCX/TXT 是逻辑文本单元数（成功解析为 1，空文档保留 1 个单元）。
- 异常体系：`ParserError`（基类）→ `UnsupportedFormatError`（扩展名不支持）/ `DecodeError`（编码失败）/ `DocumentReadError`（不存在/目录/不可读/损坏/加密）。
- 三格式统一约定：**扩展名检查先于内容解析**；底层第三方异常统一转换，不向上暴露；扩展名大小写不敏感。

### 2.3 Chunk 设计与检索映射

- `Chunk`（`chunking.py`，10 字段）：`chunk_id / document_id / chunk_index / text / source_file / source_type / page_number / start_offset / end_offset / metadata`。
- `chunk_id = f"{document_id}:{chunk_index:05d}"`，同一文档内唯一稳定；`document_id` 由调用方提供（要求文档级唯一，不使用绝对路径）。
- 两个检索器均采用"向量/文档行号 ↔ Chunk 列表下标"映射，检索命中下标直接取回**原始 Chunk 对象**；`chunk_id` 唯一性在构建阶段校验（重复即 `ValueError`，不静默覆盖）。
- 来源可追溯：`source_file / page_number / start_offset / end_offset` 可定位到原文。

### 2.4 切片策略与参数

- 策略：**段落优先 → 句子单元合并 → 超长单元硬切**（个人项目级最小实现，不引入 NLP 分句依赖）。
- 句子边界：中文 `。！？；`；英文 `!?;`；英文 `.` 仅在后面是空白或文本结尾时视为句末（避免 `3.14`/`Mr.` 误切）；保留句末标点。
- 表格文本：沿用 DOCX 已生成的 `\t`、`\n` 分隔信息，不做独立表格结构化。
- Overlap：优先按完整句子单元回退；无法回退时按字符回退；单单元过短时连续切分（不重叠）；overlap 是目标值，不保证精确相等。
- PDF **按页独立切片，Chunk 不跨页**；`start_offset/end_offset` 基于规范化全文（`\r\n`/`\r`→`\n`；PDF 全局文本 = `"\n".join(page_texts)`，页间连接符计入偏移），满足 `chunk.text == normalized_text[start:end]` 不变量。
- 参数默认：`chunk_size=256` 字符、`overlap=48` 字符（校验 `chunk_size ∈ [64,512]`、`overlap < chunk_size//2`）；空/纯空白文档返回 `[]`。
- 验证：切片器 21 项测试（累计 92 项）。

---

## 3. Embedding 与向量检索

### 3.1 本地 BGE 向量化（`embedding.py`）

- 模型：`models/bge-small-zh-v1.5`（BertModel：`hidden_size=512`、4 层、`max_position_embeddings=512`）。
- 推理：`torch 2.15.0+cpu`，强制 CPU；`model.eval()` + `torch.inference_mode()`；不修改全局线程数；模型在实例初始化时本地离线加载一次（`local_files_only=True` + `HF_HUB_OFFLINE=1`）。
- 池化与归一化：取 CLS 向量 `last_hidden_state[:, 0, :]`，`torch.nn.functional.normalize(p=2, dim=1)` 做 L2 归一化，输出 **NumPy float32 `(n, 512)`**。
- 批量：默认 `batch_size=16`，padding + attention mask 处理变长文本；单条与批量结果一致（差 ≤1e-5 量级）。
- Token 入口校验：用同一 tokenizer（含特殊 token）预先统计，`tokens > 512` 默认抛 `ValueError`（含序号/Token 数/上限），`allow_truncate=True` 时才截断并 `warnings.warn`——不静默截断、不提升为正常结果。
- 接口：`BgeEmbedder.embed(texts)` 返回 `(n,512)` 矩阵（行序=输入序）；`embed_chunks(chunks)` 返回 `(chunk_ids, 矩阵)`，行与 `chunk_id` 按序对齐。
- 实测参考：本地加载约 0.1s 级，单条推理约 17.7 ms、批量 16 条约 12 ms/条（PHASE 2-C-0 单次测量，仅作参考，不作普遍性能结论）。

### 3.2 FAISS 向量检索（`vector_store.py`）

- `faiss.IndexFlatIP(512)` **精确内积**检索（不引入 IVF/HNSW/PQ 近似索引）；内存索引，不持久化。
- 因为 Embedding 已 L2 归一化，内积即余弦相似度：

$$
\cos(a, b) = \frac{a \cdot b}{\|a\|\|b\|}, \qquad \|a\|=\|b\|=1 \;\Rightarrow\; \cos(a,b) = a \cdot b
$$

- 构建校验（全部前置，失败不破坏旧索引）：chunks 为 `list[Chunk]`、embeddings 二维 `float32`、行数一致、列数=512、`isfinite`、每行 `|‖v‖−1| ≤ 1e-5`、`chunk_id` 唯一；整体重建采用"临时构建 + 最后原子替换"。
- 查询校验：形状 `(512,)` 或 `(1,512)`、`float32`、有限值、`|‖q‖−1| ≤ 1e-5`；不偷偷归一化。
- 检索行为：按余弦降序返回 `SearchResult(chunk, score)`（原始 Chunk 对象）；`top_k > size` 截断；空索引返回 `[]`；过滤 FAISS `-1` 空位；同分由 FAISS 顺序决定。
- 验证：Embedding 26 项（累计 118）、向量库 40 项（累计 158）。

---

## 4. BM25 与 RRF 混合检索

### 4.1 BM25 关键词检索（`bm25_retriever.py`）

- 分词：jieba 0.42.1 精确模式 + 规则化清理——丢弃纯空白/纯标点 token，英文与数字统一小写；下划线/连字符作为分隔（`__init__`→`init`、`BGE-small-zh-v1.5`→`bge/small/zh/v1.5`）；不做停用词/词干/同义词扩展。
- 模型：rank-bm25 0.2.2 的 `BM25Okapi`，使用默认参数 `k1=1.5`、`b=0.75`（未调参）。BM25 分数含义：

$$
\text{score}(D,Q) = \sum_{t\in Q} \text{IDF}(t)\cdot
\frac{\text{tf}(t,D)\cdot(k_1+1)}
{\text{tf}(t,D) + k_1\left(1-b+b\cdot\frac{|D|}{\text{avgdl}}\right)}
$$

- 检索行为：文档下标 ↔ Chunk 列表下标映射；全空语料不构造 `BM25Okapi`（rank-bm25 在全空语料会 `ZeroDivisionError`，需显式防护）；空索引/空查询/无交集返回 `[]`；负分保留（常见词负 IDF 场景）；同分按原序号稳定排序；`top_k` 截断。
- 验证：47 项测试（累计 205）。

### 4.2 BM25 零分命中问题的发现与修正（PHASE 2-D-A-R1）

- 问题：rank-bm25 的 IDF 为 `IDF(t) = ln((N − df(t) + 0.5)/(df(t) + 0.5))`；当文档频率 `df = N/2` 时 `IDF = 0`，命中该词的文档原始 BM25 分数恰为 **0**。早期实现用 `score != 0` 过滤候选，导致**真实命中被错误排除**（例如 2 文档语料中 1 篇含 `python`）。
- 修正：候选判定改为「query token 与文档 token 的集合交集非空」；命中文档无论分数为正、零、负均保留，**0 分保留原值、不提升**；无交集文档排除。排序仍为 `(-score, 原序号)`。
- 验证：新增 5 项针对性测试（零分命中真实返回、未知词返回 `[]`、正分排序、零分同分稳定、多关键词部分匹配），BM25 测试 42 → 47 项，累计 205。

### 4.3 RRF 混合检索（`hybrid_retriever.py`）

- 两路：FAISS（语义/余弦）+ BM25（关键词），各自返回按分降序的 `SearchResult` 列表。
- 融合公式（Reciprocal Rank Fusion）：

$$
\text{RRF}(d) = \sum_{r \in R} \frac{1}{k + \text{rank}_r(d)},\qquad k=60,\ \text{rank 从 } 1 \text{ 起}
$$

- 要点：仅使用**排名**，不读取/不累加两路原始分数（余弦与 BM25 分数尺度不同、不可比）；两路各取 `candidate_k` 个候选，融合后按 `top_k` 截断。
- 去重与一致性：以 `chunk_id` 为融合键；同路重复只保留首次排名（同一对象）、同 `chunk_id` 但不同 Chunk 对象抛 `ValueError`（不静默覆盖）；跨路同对象累加两路贡献并记录 `ranks`。
- 排序：`(-rrf_score, first_seen_order)`，首次出现顺序按"先 vector 列表、后 bm25 列表"扫描确定，结果确定且可重复。
- 输出：`HybridSearchResult(chunk, score, ranks)`，`score` 为 RRF 融合分（非概率、非余弦，不可与其他通道分数直接比较）。
- 验证：29 项测试（累计 234）。

---

## 5. RAG Pipeline（`rag_pipeline.py`）

- 数据流：
  1. 校验问题为非空字符串；
  2. 用 `BgeEmbedder.embed([question])` **只做一次**问题向量化；
  3. `HybridRetriever.search(question, embedding, top_k=5, candidate_k=20)` 完成双路检索 + RRF；
  4. 可选 `min_retrieval_score` 按 RRF 分过滤（默认 `None`，不设置无实验依据的阈值）；
  5. 检索为空（或过滤后为空）→ **直接拒答，不调用生成模型**；
  6. 上下文按检索顺序编号 `[1]..[n]`，携带真实 `source_file / page_number / chunk_id / text`；
  7. 构造 system/user messages（system 规则：只依据资料、不得把模型知识冒充检索证据、资料不足须说明"无法从当前知识库确认该问题"、不得编造文件名/页码/引用编号）；
  8. 通过 `OllamaChatClient` 调用本地 `POST /api/chat`（标准库 urllib，`stream=false`、`temperature=0.2`、默认超时 120s）；
  9. 返回 `RAGAnswer(answer, sources, retrieval, model, refused)`。
- 引用来源：`sources` 只由真实 `HybridSearchResult.chunk` 元数据构造，顺序与上下文一致；不依赖模型输出构造引用。
- 拒答：空检索/过滤后为空 → `refused=True`、`answer="未检索到相关资料，无法根据当前知识库回答该问题。"`、`sources=[]`、`retrieval=[]`，且 LLM 调用次数为 0。
- 错误处理：Ollama 的 HTTP 错误/连接失败/超时/非法 JSON/响应结构异常/空内容均转 `RuntimeError`（保留原因），**不伪装成拒答**。
- 真实运行验证（PHASE 2-E-B-A，本机 RTX 4070 Laptop 8GB，qwen2.5:7b）：
  - Level 1：客户端真实生成成功（冷启动 8.6 s 含模型加载、暖机 0.15 s）；
  - Level 2：真实 BGE + FAISS + BM25 + RRF + Ollama 全链路成功；事实题回答与真实引用一致（成立年份 2007、所在地云溪市、食堂红豆汤），无答案问题回答"无法从当前知识库确认"，阈值拒答路径 `refused=True` 且 LLM 零调用；
  - Level 3：错误端口/错误模型名/极小超时三类失败路径均正确转 `RuntimeError`，未破坏服务；
  - GPU：qwen2.5:7b 约 6.0 GB、100% GPU，全程稳定（~6.4 GB 已用），无 OOM。
- 验证：22 项离线测试（累计 256）；真实运行结果见 §6。

---

## 6. 测试与问题修正

### 6.1 累计测试数量（注意：以下为**累计数量**，不是各阶段独立测试之和）

| 阶段 | 累计测试 | 本阶段新增 | 内容 |
|---|---|---|---|
| PHASE 2-A 文档解析 | **71** | 13 + 18 + 22 + 18 | 基础模型 13、PDF 18、DOCX 22、TXT 18 |
| PHASE 2-B 文本切片 | **92** | +21 | 切片器 21 |
| PHASE 2-C-A Embedding | **118** | +26 | BGE 嵌入 26 |
| PHASE 2-C-B-A FAISS 向量检索 | **158** | +40 | 向量库 40 |
| PHASE 2-D-A BM25（含 2-D-A-R1 修正） | **205** | +42 → +5 | BM25 42 → 47（零分命中修正后） |
| PHASE 2-D-B-A RRF 混合检索 | **234** | +29 | 混合检索 29 |
| PHASE 2-E-A RAG Pipeline | **256** | +22 | Pipeline 22 |
| PHASE 2-E-B-A 真实 Ollama 验证 | **256** | （无新增测试） | 真实运行时验证 + 离线回归 256/256 |

- 最终离线回归：`python -m unittest discover -s tests` → **256/256 通过**（约 2s 量级，多阶段实测 1.9–2.5 s）。
- 测试文件：`tests/parsers/test_{base,pdf,docx,txt}_parser.py`、`tests/test_chunking.py`、`tests/test_embedding.py`、`tests/test_vector_store.py`、`tests/test_bm25_retriever.py`、`tests/test_hybrid_retriever.py`、`tests/test_rag_pipeline.py`。

### 6.2 关键问题与修正记录

| 问题 | 发现与处理 |
|---|---|
| 测试环境系统临时目录不可写 | 测试样本改写入项目 `.tmp/test-*` 专用目录（`os.makedirs` 创建，非 `mkdtemp`），遵守"不清理 .tmp"约束 |
| FAISS 对非法输入宽松 | faiss 会接受 `float64`/NaN/非连续数组；在 `FaissVectorStore.build/search` 前置校验 `float32`、二维、有限值、L2 归一化，避免不可预期行为 |
| BM25 零分命中被过滤 | 见 §4.2：`df=N/2` 时 IDF=0 导致真实命中被 `score != 0` 排除；修正为 token 交集判定（PHASE 2-D-A-R1，42→47 项测试） |
| LLM 异常被误当拒答 | Pipeline 明确区分：检索为空才拒答；Ollama 连接/超时/响应异常抛 `RuntimeError`，不伪装拒答 |
| Q3 引用标记不稳定 | 真实运行中模型对部分问题不输出 `[n]` 引用标记；`sources` 仍由真实 Chunk 生成，属**已知限制**，可在后续阶段通过增强 Prompt 或引用编号校验改进 |
| 无答案问题依赖模型行为 | 无答案问题（检索非空、资料不足）依赖模型遵循 Prompt 拒绝编造；实测回答"无法从当前知识库确认"、无编造，但该行为可能随模型/采样波动，属已知限制；拒答阈值未做实验校准 |
| 真实 Ollama 集成验证 | PHASE 2-E-B-A 通过：L1 真实生成、L2 全链路事实题/引用/无答案/阈值拒答、L3 失败路径、GPU 稳定、256/256 回归一致 |

---

## 7. 阶段总结

### 已完成的核心功能

- PDF / DOCX / TXT 三格式解析，统一 `ParsedDocument` 与异常体系，来源可追溯；
- 面向中文的段落优先 + 句子单元切分策略，Chunk 来源与偏移可追溯；
- 本地 BGE-small-zh-v1.5 CPU 向量化（512 维、CLS 池化、L2 归一化）；
- FAISS `IndexFlatIP` 精确余弦检索（内存、可原子重建）；
- jieba + BM25Okapi 关键词检索，含零分命中问题的定位与修正；
- RRF 双路融合（k=60、仅用排名、稳定去重排序）；
- 本地 Ollama（qwen2.5:7b）RAG Pipeline：单次向量化、空检索拒答、真实引用来源、异常透明；
- 256 项离线单元测试全绿，并通过真实 Ollama 运行时验证。

### 当前技术局限

- 无前端、无持久化/数据库、无问答历史、无多知识库、无流式输出；
- 无 rerank 阶段；拒答阈值未基于测试集校准；
- 引用标记依赖模型输出，可能不稳定（sources 本身真实可靠）；
- 切片按字符粒度控制，未做领域词典/自定义分词；
- 性能为单机小样本测量，未做并发与长文档压测。

### 对毕业论文有价值的实现与测试材料

- 可直接引用的模块路径与真实实现：`backend/parsers/`、`backend/chunking.py`、`backend/embedding.py`、`backend/vector_store.py`、`backend/bm25_retriever.py`、`backend/hybrid_retriever.py`、`backend/rag_pipeline.py`。
- 可复现的测试证据：`tests/` 下 256 项单元测试（含离线 mock 与真实链路分层验证）；真实运行数据（模型加载/生成耗时、GPU 显存、检索与引用结果）见上文与 PHASE 2-E-B-A 报告。
- 工程决策依据：格式差异处理、Chunk 参数（256/48）、RRF k=60、拒答策略、异常边界、FAISS 输入校验等，均可作为论文"实现与测试"章节的支撑材料。
