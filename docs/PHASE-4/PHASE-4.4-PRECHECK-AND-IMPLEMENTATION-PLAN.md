# PHASE 4.4 前置核查与实施方案（v5 最终版）

- 项目：`D:\GraduationProject\LocalRAG`
- 版本：**v5（G1/G2/G3 边界核查后的最终修订版）**，修订日期 2026-12-10
- 历史版本（全部保留原文，未删改）：
  - v1 `...-v1-ORIGINAL.md` → `296603F7FC748736CA30BDA76D4E25B679AB8E8CC44B6C6BD125FCABECFDD45D`
  - v2 `...-v2-ORIGINAL.md` → `A5F515D3F991F69489DACB5FCD0A5829C888C0EE636407981AE113AF83D56AEA`
  - v3 `...-v3-ORIGINAL.md` → `D577EFE0B1110DC71F0DA4BEEA2D11E47D1CD8B9EF168FF8BDC75DA2965F8B70`
  - v4 `...-v4-ORIGINAL.md` → `1F10C6C9DAFA2E6D419578D8C44B80AD28278546C2DD872D387E777C352EDEC2`
- 本轮性质：**只读方案修订**（未改源码/测试/配置/依赖/数据库，未运行测试/构建/联调，未启停服务，未进入实施）

---

## 0. 修订记录

### 0.1 v1 → v2（已生效）
放弃"3000 字符固定预算"→ 动态 Token 预算；明确 `selected` 同源与 `hits` 口径；阈值默认关闭；`num_predict=512`；不去重；生产改动收敛为仅 `rag_pipeline.py`。

### 0.2 v2 → v3（已生效）
估算器升级为四类权重；安全余量 256 → 384；引入 1.25 膨胀系数；以源码确认 `app.py` 无需改动。

### 0.3 v3 → v4（已生效）
ASCII 权重 0.5 → **1.0**（统一保守）；明确膨胀系数只对上下文累计估算乘一次；按 v4 权重重算全部容量表；新增八类边界样例。

### 0.4 v4 → v5（本次，依据 G1/G2/G3 只读边界核查）

| 编号 | v4 内容 | v5 修订 | 核查依据 |
|---|---|---|---|
| **R-20** | 最坏单条成本 **1103**（头部 79 + 正文 1024） | **更正为 1345**：头部 **321**（现实最坏）+ 正文 512 个非 BMP 字符 **1024** | G2：79 只是"17 字符英文文件名 + 1 位页码"的样例测值；实测 `header(20, 'x'×255, 99999, chunk_id38)` = **321 字符** |
| **R-21** | 1000 字符问题下余量"约 455" | **更正为约 213**（1557.6 − 1345 = 212.6） | R-20 直接推论 |
| **R-22** | 未写明 321 的成立前提 | **新增四项前提**：`source_file ≤ 255`、`chunk_id ≤ 38`、`page_number ≤ 5 位`、`text ≤ 512` | G1/G2 源码核查 |
| **R-23** | 称 Chunk 长度"有硬上限"（未区分入口） | **区分两条入口**：①生产者路径（`split_document`）**代码级硬保证 ≤ chunk_size ≤ 512**；②payload 导入/重建路径**没有任何长度校验** | G1：`chunking.py:120-128/156-169/199-203` vs `app.py:106-146`、`schemas.py:36-45` |
| **R-24** | 异常兜底："第 1 条即超容量时**仍保留第 1 条**" | **改为拒答**：`refused=true` + 既有固定文案 + `sources=[]` + `retrieval=[]` + **不调用 LLM**；绝不保留超预算来源 | 用户要求；G3 证明该情形在无界输入下可达 |
| **R-25** | 未验证拒答结构可行性 | **已核实**：`RAGAnswer(answer, sources, retrieval, model, refused)`（`rag_pipeline.py:90-98`）与既有空检索拒答分支（`rag_pipeline.py:230-237`）结构**完全支持**，无需改数据结构 | 源码核实 |
| **R-26** | 测试 14 新 + 1 修改 | **增补 7 个边界测试**（T16–T22）⇒ **21 新 + 1 修改**；Python 全量 382 → **403** | 用户验收清单 |
| **R-27** | 未列 payload 校验缺失 | **列入已知局限**（本轮不实施、不扩大修改范围） | 用户要求 |

---

## 1. 最终估算器（不变）

| 字符类别 | 判定 | 权重 |
|---|---|---:|
| 汉字（U+4E00–U+9FFF） | `0x4E00 ≤ cp ≤ 0x9FFF` | 1.0 |
| 其他非 ASCII BMP | `128 ≤ cp ≤ 0xFFFF` 且非汉字 | 1.0 |
| ASCII | `cp < 128` | 1.0 |
| 非 BMP（Emoji/扩展 B+） | `cp > 0xFFFF` | 2.0 |

`est(text) = ceil(Σ 字符数 × 权重)`；纯 `ord()` 分类，**无 Tokenizer 依赖**；`est(text) ≥ len(text)` 恒成立。

**膨胀系数唯一应用点**（只乘一次）：
```
overhead  = est(system) + est(question) + est(template)     # 不乘
cost_i    = est(header_i) + est(chunk_i.text)               # 不乘
capacity  = (4096 − 512 − 384 − overhead) / 1.25            # 只在此折算
选择条件：used + cost_next ≤ capacity
```

常量为 v4 冻结值：`NUM_CTX=4096`、`NUM_PREDICT=512`、`SAFETY=384`、`INFLATION=1.25`（**v5 未调整**）。

**估算器免责声明**：这是保守启发式，**不保证**与 Qwen2.5/Ollama 实际 Token 数一致；真实一致性留待 PHASE 4.5 探针校验。

---

## 2. 容量表（v5 更正后）

### 2.1 固定开销（不变）

| 组成 | 估算 Token |
|---|---:|
| system prompt（含注入防护） | 240 |
| user 模板骨架 | 13 |

### 2.2 单条资料头部：从 79 更正为 **321**（附前提）

| 情形 | 头部字符数 | v5 估算 | 前提 |
|---|---:|---:|---|
| v4 样例（`phase4e-facts.pdf`、page 2、chunk_id 38） | 79 | 79 | — |
| **现实最坏**（255 字符文件名 + 5 位页码 + 38 字符 chunk_id） | **321** | **321** | 见 §2.3 四项前提 |
| payload 无界情形（2000 字符 `chunk_id`） | 2029 | 2029 | **无前提约束**（见 §2.4 缺口） |

### 2.3 四项前提（**必须与 321 同时引用**）

| 前提 | 依据 | 是否全局硬约束 |
|---|---|---|
| `source_file ≤ 255 字符` | Windows 文件名上限；Java `sanitizeFileName` 只取 basename、无长度校验（`DocumentService.java:326-340`）；超长写入会抛 `FileStorageException` | ⚠️ **现实约束，非代码保证** |
| `chunk_id ≤ 38 字符` | 生产者路径 `f"{document_id}:{chunk_index:05d}"` = 32 + 1 + 5（`chunking.py:105`；`document_id` 为 Java 32 位 UUID；`chunk_index` 受 `max_chunks=2000` 限制） | ✅ 生产者保证；❌ payload 路径无保证 |
| `page_number ≤ 5 位` | PDF 页数；无显式上限 | ⚠️ 现实约束 |
| `text ≤ 512 字符` | 生产者：`split_document` 合并条件 `spans[next][1] − start ≤ size`（`chunking.py:199-203`）且 `size ≤ 512`（`chunking.py:120-128`）⇒ **代码级硬保证** | ✅ 生产者保证；❌ payload 路径无保证 |

### 2.4 重要缺口：payload 路径无长度校验（本轮不修，列为已知局限）

| 事实 | 源码 |
|---|---|
| `Chunk` 有第二个构造入口，`text` / `source_file` / `chunk_id` 原样取自请求体 | `backend/internal_api/app.py:106-146` `_payload_chunks()` |
| `ChunkPayload` 仅有 `chunk_id: Field(min_length=1)`、`text: str`、`source_file: str`、`page_number: Field(ge=1)`，**均无 `max_length`** | `backend/internal_api/schemas.py:36-45` |
| 该入口被 `/internal/index/documents`（单文档 upsert）与 `/internal/index/rebuild`（Java 启动恢复）使用 | `backend/internal_api/app.py` 路由 |

**因此**：
- **生产者路径**（`/internal/documents/process` → `split_document`）：每条 `Chunk.text ≤ chunk_size ≤ 512`，**可证明**；
- **payload 导入/重建路径**：无任何长度校验，**不能声称全局硬上限 512**；
- v5 的 §2.5 数字**仅在生产路径 + 四项前提下成立**；payload 越界情形由 §3 的拒答兜底消化。

### 2.5 更正后的最坏情况

| 项 | 数值 |
|---|---:|
| 最坏单条成本 = 头部 321 + 正文（512 个非 BMP 字符）× 2.0 | **1345** |
| capacity（问题 20 字符） | 2341.6 → **余量 996.6** |
| capacity（问题 200 字符） | 2197.6 → 余量 852.6 |
| **capacity（问题 1000 字符）** | **1557.6 → 余量 212.6** |

| 关键情形 | 需求估算 | 判定 |
|---|---:|---|
| 默认 `top_k=5 × 256 字符`（头部按 79） | 1675 | ≤ 2341.6 → **预算不触发，零回归** |
| 默认 `top_k=5 × 256 字符`（头部按 321 最坏） | **2885** | **> 2341.6 → 极端情况下预算会触发**（见下） |
| 最坏 `top_k=20 × 256 字符` | 6700 | ≫ → 必然触发 |

> 说明：v4 曾称"默认参数零触发"。更正后更准确的表述是：**在正常文件名长度下（头部 ≈79–120）默认参数不触发**；若文件名接近 255 字符，即使默认 5 条也可能触发预算（2885 > 2341.6）。这属于**预期内的保守行为**（丢尾部来源，回答仍基于前若干条），不是缺陷。

### 2.6 最坏情况"至少 1 条"证明（v5 更正）

- 最坏单条成本 **1345**（§2.5）；
- 最小合法问题（1 字符）与 20 字符问题的 capacity 分别为 2341.6 / 2341.6，**1345 ≤ 2341.6** ✓；
- 1000 字符问题 capacity **1557.6**，**1345 ≤ 1557.6** ✓（余量 212.6）；
- ⇒ **在 §2.3 四项前提 + 生产路径下，"至少 1 条可容纳"成立**，但余量远小于 v4 声称的 455；
- **若前提被突破**（例如 payload 传入 2000 字符 `chunk_id`：头部 2029 + 正文 1024 = **3053 > 1557.6**）⇒ 不等式**不成立**，此时按下述 §3 走**拒答**，不再保留超预算来源。

---

## 3. 上下文选择与异常兜底（v5 修订重点）

### 3.1 算法

```python
overhead = est(sys) + est(question) + est(template)
capacity = (NUM_CTX − NUM_PREDICT − SAFETY − overhead) / INFLATION
if capacity <= 0:
    return self._refusal()                     # 防御：连空上下文都放不下

selected, used = [], 0
for index, result in enumerate(results, start=1):
    cost = est(header(index, chunk)) + est(chunk.text)
    if used + cost > capacity:                 # 注意：不再以"已选≥1 条"为豁免条件
        break
    selected.append(result); used += cost

if not selected:                               # 第一条就超预算
    return self._refusal()                     # ← v5 改为拒答（v4 为"仍保留第 1 条"）
```

### 3.2 行为表（v5）

| 情形 | 行为 |
|---|---|
| 全部结果都能放进预算 | `selected = results`（正常回答） |
| 只有前 k 条（k≥1）能放进预算 | `selected = results[:k]`；**正文不截断**、**不为凑数突破预算** |
| **第 1 条本身就超预算** | **拒答**：`refused=true`、固定拒答文案、`sources=[]`、`retrieval=[]`、**不调用 LLM** |
| 余量 `capacity ≤ 0` | 同上拒答（防御分支） |
| 检索结果为空 | 走既有空检索拒答（行为不变） |
| 是否保留超预算来源 | **一律不保留** |
| 是否截断单条正文 | **不截断** |
| 相邻 Chunk 去重 | 不做（D-4） |

### 3.3 拒答结构可行性（已核实）

既有空检索拒答分支（`backend/rag_pipeline.py:230-237`）：

```python
return RAGAnswer(answer=REFUSAL_ANSWER, sources=[], retrieval=[],
                 model=self._llm_client.model, refused=True)
```

- `RAGAnswer` 字段（`rag_pipeline.py:90-98`）：`answer / sources / retrieval / model / refused` ⇒ **结构已支持**所需拒答语义，**无需修改数据结构**；
- `refused=true` 时不组建 `messages`、不调用 `llm_client.chat`（现有实现即如此，`refused` 分支在 `_build_messages` 之前返回）；
- `sources=[]`、`retrieval=[]` ⇒ `hits == len(sources) == 0`，D-1 口径保持；
- 实现上建议抽一个私有方法 `_refusal()` 供"空检索"与"超预算"两处复用（**+3 行**），避免复制。

---

## 4. 其余设计（v4 冻结项，v5 不变）

| 项 | 状态 |
|---|---|
| 字符权重、384 安全余量、1.25 膨胀系数 | 不变 |
| `num_ctx=4096`、`num_predict=512` | 不变 |
| RRF k=60、FAISS/BM25 算法 | 不变 |
| Python 55s / Java 60s 超时 | 不变 |
| `min_retrieval_score=None`（低分阈值关闭） | 不变 |
| `sources`/`messages`/`retrieval` 同源；`hits == len(sources)` | 不变 |
| 不做事后去重 | 不变 |
| `app.py` / `service.py` / `schemas.py` / Java 主代码 / API 契约 | 不修改 |
| payload 长度校验 | **不新增**（列为已知局限） |

---

## 5. 最终生产代码修改清单（仅 1 个文件）

| 文件 | 修改内容 | 预计行数 |
|---|---|---|
| `backend/rag_pipeline.py` | ①4 个常量 + 四类字符权重；②`_estimate_tokens()`；③`_context_budget_tokens()`；④`_select_within_budget()`（**第 1 条超预算 → 返回空选择**）；⑤`_refusal()` 私有方法（供空检索与超预算共用）；⑥`answer()` 接入选择与拒答分支；⑦`_SYSTEM_PROMPT` +1 条注入防护；⑧`options` +`num_predict=512`；⑨（可选 C-1）预算触发/拒答时 1 条 `logger.info` | **+85～100 行** |

**确认不修改**：`app.py`、`service.py`、`schemas.py`、`embedding.py`、`vector_store.py`、`bm25_retriever.py`、`hybrid_retriever.py`、`chunking.py`、Java `src/main/**`、配置/依赖/超时/契约。

---

## 6. 最终测试清单（21 新 + 1 修改；Python 382 → 403）

### 6.1 `tests/test_rag_pipeline.py`（19 新 + 1 修改）

**上下文预算与一致性**

| # | 用例 | 关键断言 |
|---|---|---|
| T1 | `test_context_budget_limits_selected_chunks` | 10 条 × 400 字符 → `len(sources) < 10` |
| T2 | `test_sources_messages_retrieval_same_selected` | 三者长度相等；`[1..n]` 连续；`sources[i-1]` 与 user 消息第 i 条 `chunk_id` 一致 |
| T4 | `test_context_budget_does_not_truncate_chunk_text` | 被选中 `chunk.text` 在 user 消息中完整出现 |
| T5 | `test_context_budget_shrinks_with_longer_question` | 长问题 `len(sources)` ≤ 短问题 |
| T6 | `test_default_params_select_all_results` | 正常文件名（头部 ≈79）下默认 5 条全选中 |
| T7 | `test_estimate_tokens_weights_cover_all_char_classes` | 八类样例 ≥ §1 权重推导值；`est(text) ≥ len(text)` |
| T8 | `test_context_budget_respects_inflation_once` | `(used+next)×1.25 + overhead ≤ NUM_CTX − NUM_PREDICT − SAFETY` |
| **T16** | `test_budget_puts_first_chunk_normally` | 单条小 Chunk → 被选中，`len(sources)==1`，无拒答 |
| **T17** | `test_budget_truncates_multiple_chunks_at_exact_boundary` | 边界精确：正好放下的条数被选中；再多 1 条即停止（不超预算） |
| **T18** | `test_budget_refuses_when_first_chunk_exceeds_capacity` | 构造超长头部/超长正文使首条成本 > capacity → `refused=true` 且固定文案 |
| **T19** | `test_budget_refusal_does_not_call_llm` | 上例中 `llm.calls == []` |
| **T20** | `test_budget_refusal_returns_empty_sources_and_retrieval` | `sources == []` 且 `retrieval == []`（`hits == 0`） |
| **T21** | `test_budget_truncation_keeps_hits_equal_to_sources` | 正常预算截断场景下 `len(retrieval) == len(sources)` 且都等于选中条数 |
| **T22** | `test_oversized_payload_chunk_never_enters_prompt` | 通过 payload 路径注入超长 `chunk_id`/`text`（构造 `Chunk` 直接 `build_index`）→ 断言**进入 Prompt 的估算总 Token ≤ 预算**，且若首条超预算则 `refused=true`、LLM 零调用（证明"不会发送超长 Prompt"） |
| T3 | `test_context_budget_keeps_at_least_one_chunk` | 正常前提（头部 ≈79）下最坏输入仍 ≥1 条（回归保护） |

**Prompt / 生成参数 / 阈值**

| # | 用例 |
|---|---|
| T9 | `test_prompt_contains_injection_guard` |
| T10 | `test_prompt_citation_rule_scope` |
| T11 | `test_ollama_options_include_num_predict_512` |
| T12 | `test_min_retrieval_score_default_none_keeps_low_score_results` |
| **T13（修改）** | `OllamaChatClientTests.test_success_and_request_json` 的 `options` 断言同步含 `num_predict` |

### 6.2 `tests/internal_api/test_rag_answer_api.py`（2 新）

| # | 用例 | 断言 |
|---|---|---|
| T14 | `test_hits_equals_sources_at_defaults` | 默认参数 `retrieval.hits == len(sources)`；`retrieval` 3 字段 |
| T15 | `test_long_question_still_returns_sources` | 900 字符问题 → 200、`refused=false`、`len(sources) ≥ 1` |

### 6.3 数量与分层

| 指标 | 现状 | 4.4 后 |
|---|---|---|
| Python 全量 | 382 | **403**（+21；另 1 个既有用例修改） |
| Java 默认回归 | 305 run / 304 pass / 1 skipped | **不变** |

分层声明：Python 单元/API 与 Java 桩测试**不等于**真实模型验证；真实质量只能由默认禁用的 `RealPythonIntegrationTest`（需预热 Ollama）证明，未运行即标注"未运行"。

---

## 7. 已知局限

1. **payload 路径无长度校验**（本轮不修）：`_payload_chunks()`（`app.py:106-146`）与 `ChunkPayload`（`schemas.py:36-45`）对 `text`/`source_file`/`chunk_id` 均无 `max_length` ⇒ 经 upsert/rebuild 进入索引的 Chunk 可能突破 512 字符与 38 字符 `chunk_id`；v5 由**超预算拒答**兜底（不发送超长 Prompt），但不会拒绝入库。若需根本治理，应单独立项增加 payload 校验（会扩大修改范围，需单独授权）。
2. **估算器仍为启发式**：只保证 `est ≥ len`，不保证与真实 Token 数一致；极端内容可能低估，靠 384 余量 + 1.25 膨胀吸收。
3. **保守化代价**：头部成本在长文件名场景从 79 升至最多 321，默认 5 条在极端文件名下也可能触发预算（丢尾部来源但正常回答）。
4. **`hits` 口径与 4.1-A 契约 §4.4 文字差异**（仅预算触发时体现），需后续授权补注记。
5. 相邻 Chunk 重叠未去重（D-4 接受）；回答内 `[n]` 由模型生成，仅 Prompt 级约束。
6. 真实联调与阈值校准依赖 Ollama 可用性。

---

## 8. 待确认次要事项

| 编号 | 事项 | 建议 |
|---|---|---|
| C-1 | 预算触发/超预算拒答时是否输出 `logger.info` | 建议加（便于排障） |
| C-2 | 契约 §4.4 `hits` 措辞注记 | 后续获授权时补 |
| C-3 | 是否在 4.4 内运行真实联调 | 依赖 Ollama 与授权；未运行则如实标注 |
| C-4 | payload 长度校验是否立项 | 建议列入后续阶段（本阶段不扩大范围） |

---

## 9. 完成标准（4.4 验收口径）

1. 估算器按四类权重实现，`est ≥ len`；T7 覆盖八类样例。
2. 膨胀系数只对上下文累计估算乘一次；T8 断言上限约束。
3. `sources`/`messages`/`retrieval` 同源；`hits == len(sources)`（T2/T14/T21）。
4. **第 1 条超预算 → 拒答**（`refused=true`、固定文案、空 `sources`/`retrieval`、LLM 零调用），T3/T18/T19/T20/T22 覆盖。
5. 正常预算截断：正文不截断、不突破预算（T4/T17）。
6. Prompt 含注入防护（T9/T10）；`options` 含 `num_predict=512`（T11/T13）。
7. 阈值默认 `None`（T12）。
8. Python 全量 **403** 全通过；Java 默认回归 305/304/1 不变。
9. 生产代码改动**仅** `backend/rag_pipeline.py`；`app.py`/`service.py`/`schemas.py`/Java 主代码/契约/超时零改动。

---

## 10. 本轮只读性声明

- 未修改任何源码/测试/配置/依赖/数据库/索引；未运行测试、构建、联调；未启停任何服务；未进入 PHASE 4.4 实施，未进入 PHASE 4.5。
- 文档操作：①留存 v4 副本 `...-v4-ORIGINAL.md`（与 v4 原文逐字节一致）；②以 v5 内容替换主文件，§0 保留 v1→v2→v3→v4→v5 完整修订记录（R-1～R-27）；v1–v4 副本全部保留，未覆盖、未删除。
- 未改动 PHASE 2～4.3 任何既有文档。
