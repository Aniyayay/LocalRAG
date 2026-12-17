# PHASE 4.3 开发日志——检索链路验证与参数贯通

- 项目：`D:\GraduationProject\LocalRAG`
- 文档整理日期：2026-12-09
- 文档性质：小阶段开发日志（基于 PHASE 4.3 实施报告、实际测试文件与运行结果整理）
- 覆盖范围：PHASE 4.3（检索链路验证与参数贯通），**仅测试补齐，生产代码零修改**
- **PHASE 4.3 阶段结论：CONDITIONAL PASS**（原因见 §7）

---

## 1. 阶段目标与范围

PHASE 4.2 已通过真实联调（Java → Python → BGE → FAISS/BM25 → RRF → Ollama → Java 持久化），但真实联调只用了**默认参数**（`top_k=5`、`candidate_k=20`）且语料仅 4 个 Chunk，无法证明"参数被真正使用而不只是被回显"。本阶段用于补齐这部分证据。

阶段目标（逐项对应本阶段验收）：

1. 验证 `topK` 与 `candidateK` 从 Java 到 Python 的贯通；
2. 验证 FAISS、BM25 两路实际收到的候选数量参数；
3. 验证 RRF 融合与**最终 `topK` 截断**发生在哪一层、是否只发生一次；
4. 验证文档删除、更新后旧 Chunk 不再被检索命中；
5. 补充 Java → Python 真实联调的**参数效果**断言。

**范围控制**：本阶段以测试补齐为主，**不修改任何生产代码**（Python `backend/**`、Java `src/main/**`）、不改 RRF 常数（k=60）、不改接口契约与默认参数、不引入新依赖。上下文拼接、Prompt、Token 预算、Ollama 生成策略、阈值拒答（`min_retrieval_score`）等均属后续阶段，不在本阶段范围内。

---

## 2. 实际实现内容

四个文件变更（脚本附件之外，本轮唯一被修改的项目文件）：

| 文件 | 类型 | 大小 | 修改后 SHA-256 |
|---|---|---|---|
| `tests/internal_api/test_rag_retrieval_params.py` | **新增** | 11,731 B | `41FDBC281900D13DAEA2DDA706BC86A25700444648A47A97A8E682D68A8052E0` |
| `tests/internal_api/test_rag_answer_api.py` | 修改 | 21,995 B | `575C25941813EB905041B696DE484B89EA2E007BC846B88DA2B5B25B68064306` |
| `tests/test_hybrid_retriever.py` | 修改 | 13,032 B | `A26B8BBFB48BD9B7FA34C2B0E5C61B3182AAE2C23D4E4BD948FC89368D0180A4` |
| `java-backend/src/test/java/com/localrag/RealPythonIntegrationTest.java` | 修改 | 12,941 B | `A79D8E1B7B8E77AF5CED8AC1E945AE8BCC0189EB5D4BAC243BFB1FF290150624` |

新增 **9 个 Python 测试方法**：

| 层 | 文件 | 方法 | 数量 |
|---|---|---|---|
| 服务层（真实 FAISS + 真实 BM25） | `test_rag_retrieval_params.py` | S1–S6 | 6 |
| API 层（真实 uvicorn + Fake 依赖） | `test_rag_answer_api.py` | A1、A2 | 2 |
| Hybrid 单元（Fake 检索器） | `test_hybrid_retriever.py` | `test_candidate_k_forwarded_to_both_retrievers_for_legal_pairs`（含 4 组合法参数 subTest） | 1 |

**服务层语料设计**（`test_rag_retrieval_params.py`）：10 个 Chunk，双通道排名可控——

- FAISS（余弦，按向量角度递增）：`A > B > C > X > G > H > I > D > E > F`；
- BM25（仅 `D/E/F/X` 含查询 token「特征」，TF 递减）：`D > E > F > X`；其余 6 块与查询 token 无交集故不命中，且全部 Chunk 等长 12 token 以抵消 BM25 长度归一化差异；
- 因此 **X 在两路均排第 4 名**，成为"候选池大小变化是否改变最终集合"的观测点。

**Java 真实联调类**：`RealPythonIntegrationTest` 仍只有 **1 个测试方法**，本阶段仅**增强其断言**（新增第二份 TXT 上传使专用语料达到 2 个 Chunk；增加 `topK=1/candidateK=1` 与 `topK=2/candidateK=5` 两组合法参数的 retrieval 回显与 sources 数量断言），`@EnabledIfEnvironmentVariable(named="LOCALRAG_REAL_PYTHON", matches="true")` 默认禁用机制保持不变，未新增方法。

---

## 3. 关键验证结果

### 3.1 测试结果

| 运行 | 命令 | 结果 |
|---|---|---|
| Python 定向（三个目标文件） | `python -m unittest tests.internal_api.test_rag_answer_api tests.test_hybrid_retriever tests.internal_api.test_rag_retrieval_params` | `Ran 68 tests … OK` |
| **Python 全量** | `python -m unittest discover -s tests` | **`Ran 382 tests … OK`**（基线 373 + 9，0 失败 / 0 错误 / 0 跳过） |
| **Java 默认回归** | `mvn -B … test` | **`Tests run: 305, Failures: 0, Errors: 0, Skipped: 1`**，`BUILD SUCCESS`（305 = 既有 304 + 默认禁用的真实联调类被跳过） |

日志留存：`.tmp/phase-4-3-full-py.log`（Python 全量）、`.tmp/phase-4-3-java-default.log`（Java 默认回归）、`.tmp/phase-4-3/logs-python.log`（联调准备期间的 Python 服务日志）。

### 3.2 S2：候选集合实际变化（核心证据）

`top_k=3` 固定，仅改变 `candidate_k`：

```
candidate_k=3  hits=3  sources = A(doc:00000, 0.016393), D(doc:00007, 0.016393), B(doc:00001, 0.016129)
candidate_k=5  hits=3  sources = X(doc:00003, 0.031250), A(doc:00000, 0.016393), D(doc:00007, 0.016393)
```

- 两次 `hits` 均为 3（未违反 `top_k`），但**候选集合不同**：`{A,D,B}` → `{X,A,D}`；
- X 在窄池中不可见、在宽池中进入结果，且首位 X 的分数 `0.031250 = 2/(60+4)` 恰为"两路各第 4 名"的 RRF 累加值 → 同时反证两路排名与 RRF 公式按设计工作；
- 该结论**不依赖** "candidateK 增大导致 sources 减少"，也不使用任何非法参数组合。

### 3.3 其余用例要点

| 用例 | 参数（全部合法） | 结果 |
|---|---|---|
| S1 严格截断 | `top_k=3, candidate_k=5` | 10 Chunk 语料下恰好返回 3 条、无重复、`hits==3` |
| S3 最小合法组合 | `top_k=1, candidate_k=1` | 只返回 1 条（向量第 1 名 A），`score==1/61` |
| S4 超出语料规模 | `candidate_k=10` 与 `100`（`top_k=3`） | 两次 `chunkId` 序列与分数完全一致（`c = min(candidate_k, corpus)` 饱和） |
| S5 删除后检索 | 默认合法参数 | 删除 `doc-alpha` 后结果不再含其 `documentId`/`chunkId`，`doc-beta` 不受影响 |
| S6 更新后检索 | 默认合法参数 | `upsert_document` 后仅命中 1 条且 `snippet` 为新文本，无旧 Chunk 残留 |
| A1 API 最小组合 | `top_k=1, candidate_k=1` | 200；`retrieval` 三字段为 `1/1`、`hits==1`；1 条来源 |
| A2 API 组合 | `top_k=2, candidate_k=5` | 200；`retrieval` 为 `2/5`、`hits==2`；2 条来源且不重复 |
| Hybrid 透传 | `(1,1) (2,2) (2,5) (5,20)` | FAISS 与 BM25 各自收到的候选数量参数均等于 `candidate_k` |

### 3.4 生产代码零修改（双重证据）

- **哈希比对**：`backend/rag_pipeline.py`、`hybrid_retriever.py`、`vector_store.py`、`bm25_retriever.py`、`internal_api/{service,app,schemas}.py`、`embedding.py`、`chunking.py` 的 SHA-256 与 PHASE 4.2 交付时逐字节一致；Java `ChatService`/`ChatRequestValidator`/`RagAnswerRequest` 同。
- **文件变更扫描**：本轮窗口内（22:00 之后，排除 `target/`、`__pycache__`）仅上述 **4 个测试文件**发生变化，`backend/**` 与 `java-backend/src/main/**` 无任何变动。
- 正式数据库 `data/localrag.db` 未变（40,960 B，SHA-256 `07CFC2B2…4C3B0B7BAF4`，`documents=0 chunks=0 messages=0`）；`.tmp/phase-4-2-e/` 联调数据完整保留。

---

## 4. 设计理由与技术说明

**candidateK 的作用位置**：`HybridRetriever.search()` 把 `candidate_k` 原样传给 FAISS 与 BM25 两路（`hybrid_retriever.py:59-60`）。FAISS 侧实际返回 `min(candidate_k, |corpus|)` 条（`vector_store.py:107`）；BM25 侧返回不超过该上限，且**实际候选数还受 token 交集过滤影响**——查询 token 与文档 token 无交集的文档不会成为候选（`bm25_retriever.py:98-102`，这是 PHASE 2-D-A-R1 修复后的判定方式：按交集而非"分数非零"）。

**RRF 与截断层次**：两路各自按 `1/(60+rank)` 累加贡献，双路命中同一个 `chunk_id` 时分数相加、同路重复只计首次排名；**最终截断只发生在 RRF 内部一次**（`fused[:top_k]`），FAISS/BM25 只做候选截断，`RAGPipeline` 与 API 层不再截断，因此不存在"提前截断"或"重复截断"。

**为什么"candidateK 扩大"不等于"sources 变少"**：最终来源数 = `min(top_k, |两路候选并集|)`。candidateK 扩大只会让并集变大，从而可能让新的双路命中项以更高的 RRF 分数**挤入**前 `top_k`——结果是**集合变化**（S2 的 `{A,D,B}` → `{X,A,D}`），而数量仍被 `top_k` 钉住。因此本阶段刻意不把"sources 减少"当作 candidateK 生效的证据。

**合成向量与真实检索质量的边界**：服务层用例使用角度化单位向量 + 等长 token 语料，目的是让两路排名与分数完全可控，从而能对"参数透传、候选池、截断、融合分数"做精确断言。它**不**代表真实 BGE 语义检索质量——真实语义链路由 PHASE 4.2-E 的三次真实问答与后续真实联调覆盖。这一点在日志与实施报告中均如实标注。

**不改生产算法的理由**：核查阶段（PHASE 4.3 前置核查）已逐层确认 FAISS 归一化校验、BM25 零分命中判定、RRF 公式与 k=60、单点截断、来源与 Chunk 的一致性均正确，不存在需要修改的缺陷；因此本阶段只补测试，不为了"体现工作量"而改动检索实现。

---

## 5. 真实联调未完成的准确原因

**直接原因：Ollama 服务被用户手动关闭**，导致预热请求连接中断、`11434` 端口不可用，真实联调的前提条件不满足。

事实记录（按时间顺序）：

1. 本轮启动 Python 内部服务（`127.0.0.1:8001`）成功，`health` 显示 Embedding 已加载；
2. 随后向 Ollama 发一次极简 `/api/chat` 预热请求（**不改模型参数、不启停服务**），请求在约 10.2 秒时以连接关闭失败；
3. 复查确认：`11434` 无监听、无 `ollama` 进程、`/api/version` 不可达；短暂等待后仍未恢复；
4. 按授权要求，DSH **没有擅自重启 Ollama**，也**没有修改任何 Ollama 服务配置**；
5. 因此**未执行** `RealPythonIntegrationTest`，并停止了本轮启动的 Python 服务。

需要如实说明的边界：

- `RealPythonIntegrationTest` 已完成**代码增强与编译**（`mvn test` 的 `test-compile` 阶段覆盖该类），且默认禁用机制有效（默认回归中计为 `Skipped 1`）；但其**运行断言尚未验证**，不得视为通过。
- 该事项**不影响**本阶段已完成的 Python 全量测试（382/382）与 Java 默认回归（305 run / 304 pass / 1 skipped，BUILD SUCCESS）。
- 环境备注：联调准备期间发现 `127.0.0.1:8080` 被第三方进程（`steamwebhelper`，Steam）占用，非本项目进程；本轮未触碰，但后续若需真实启动 Java 服务（`server.port=8080`）需人工先释放该端口。

---

## 6. 遗留事项

### 6.1 移交给 PHASE 4.5 的待办

1. 在 Ollama 正常运行并**完成预热**的前提下，执行 `RealPythonIntegrationTest`（`LOCALRAG_REAL_PYTHON=true`），验证以下两组合法参数的真实效果：
   - `top_k=1, candidate_k=1`；
   - `top_k=2, candidate_k=5`；
2. 记录真实联调结果（含 retrieval 回显与 sources 数量）；**若仍失败，如实说明原因，不得写成通过**。

### 6.2 其他未覆盖事项（按原阶段归属安排）

| 事项 | 归属 |
|---|---|
| 并发多请求下的检索行为与资源占用 | 后续阶段（非本阶段范围） |
| 大语料规模下的检索性能 / 压测 | 后续阶段（本阶段明确不做压测） |
| `min_retrieval_score` 阈值拒答（含"非空索引也能拒答"） | PHASE 4.4 |
| 上下文拼接、Token 预算、Prompt 与生成策略 | PHASE 4.4 |
| 契约文档未注明"Java 对外来源字段为 camelCase" | 待单独授权的文档修订事项 |

---

## 7. 阶段结论

**CONDITIONAL PASS**

依据：

- 本阶段授权的 **Python 自动化测试全部通过**（新增 9 个方法；全量 382/382，无失败/错误/跳过）；
- **Java 默认回归与构建通过**（305 run / 304 pass / 0 failures / 0 errors / 1 skipped；BUILD SUCCESS）；
- **生产代码零修改**（哈希比对 + 文件变更扫描双重证据）；
- **唯一未完成项**：真实联调运行验证——因 **Ollama 服务被用户手动关闭**、`11434` 不可用，且本轮禁止重启 Ollama，故 `RealPythonIntegrationTest` 的运行断言未验证。

结论保持 **CONDITIONAL PASS**，不改为完整 PASS 或 FAIL。

---

## 相关文档

- `PHASE-4.1-A-DEVELOPMENT-LOG.md`（Java 问答业务骨架总体记录）
- `PHASE-4.1-A-S1-API-CONTRACT-FREEZE.md`（冻结契约：`topK` 5/1–20、`candidateK` 20/1–100 且 ≥ `topK`、`retrieval` 三字段）
- `docs/PHASE-2/PHASE-2-B-HYBRID-RETRIEVAL-AND-RAG.md`（BM25 / FAISS / RRF / Pipeline 的原始实现说明）
- `docs/PHASE-3/PHASE-3-DEVELOPMENT-LOG.md`（Java ↔ Python 协作与索引版本管理）
- 阶段实施报告（会话提交，未落盘）：PHASE-4.3-IMPLEMENTATION-REPORT
