# PHASE 4.4 前置核查与实施方案（v4 最终修订版）

- 项目：`D:\GraduationProject\LocalRAG`
- 版本：**v4（Token 估算器最终保守化修订）**，修订日期 2026-12-10
- 历史版本（全部保留原文，未删改）：
  - v1：`...-v1-ORIGINAL.md`，SHA-256 `296603F7FC748736CA30BDA76D4E25B679AB8E8CC44B6C6BD125FCABECFDD45D`
  - v2：`...-v2-ORIGINAL.md`，SHA-256 `A5F515D3F991F69489DACB5FCD0A5829C888C0EE636407981AE113AF83D56AEA`
  - v3：`...-v3-ORIGINAL.md`，SHA-256 `D577EFE0B1110DC71F0DA4BEEA2D11E47D1CD8B9EF168FF8BDC75DA2965F8B70`
- 本轮性质：**只读方案修订**（未改源码/测试/配置/依赖，未运行测试/构建/联调，未启停服务，未进入实施）
- 已冻结设计（不再调整）：`selected` 唯一数据源、`hits == len(sources)`、不改 `app.py`、不截断正文、不去重、`min_retrieval_score=None`、空检索拒答、`num_predict=512`、RRF k=60、Python 55s / Java 60s、不改 Java 对外契约

---

## 0. 修订记录

### 0.1 v1 → v2（已生效）

放弃"3000 字符固定预算"→ 动态 Token 预算；明确 `selected` 同源与 `hits` 口径；阈值默认关闭；`num_predict=512`；不去重；生产改动收敛为仅 `rag_pipeline.py`。

### 0.2 v2 → v3（已生效）

估算器由"汉字 1.0 / 其他 0.5"升级为四类权重（汉字 1.0 / 其他非 ASCII 1.0 / ASCII 0.5 / 非 BMP 2.0）；安全余量 256 → 384；增加 1.25 膨胀系数；以源码确认 `app.py` 无需改动。

### 0.3 v3 → v4（本次）

| 编号 | v3 内容 | v4 修订 | 依据 |
|---|---|---|---|
| **R-15** | ASCII 权重 **0.5** | ASCII 权重 **1.0**（与汉字同级） | 用户要求统一保守权重：ASCII 中的**长数字串、十六进制、代码、URL、符号组合**在真实分词下可能 1 Token/字符甚至更多（如数字按 1–2 位切分），0.5 存在低估风险 |
| **R-16** | 膨胀系数应用位置表述不够明确 | 明确：`est()` 内**不**含膨胀；只对"上下文累计估算"整体乘 **1.25 一次**；`overhead`（system/问题/模板）**不乘** | 用户要求：避免重复计算或遗漏 |
| **R-17** | 容量表基于 v3 权重 | **全部重算**（system 226→**240**、模板 12→**13**、单条头部 43→**79**、capacity 2354→**2341.6** 等），并给出 `top_k=20` 最坏候选与"≥1 条"证明 | 权重变更必须重算 |
| **R-18** | 未列 ASCII 类边界样例数值 | 新增 §2.4 边界样例表（数字/hex/代码/URL/全角标点/Emoji/混合/日韩+扩展区）在 v4 下的估算值 | 用户要求 8 项重算内容 |
| **R-19** | — | 明确"保守启发式的代价"：单条头部成本从 43 → 79（含 39 字符 `chunk_id`），占 256 字符条目的约 24%，已计入容量 | 避免读者误以为免费 |

---

## 1. 最终估算器（v4）

### 1.1 权重与公式

| 字符类别 | 判定 | v4 权重 |
|---|---|---:|
| 汉字（U+4E00–U+9FFF） | `0x4E00 ≤ cp ≤ 0x9FFF` | **1.0** |
| 其他非 ASCII BMP（全角标点、假名、韩文、CJK 扩展 A 等） | `128 ≤ cp ≤ 0xFFFF` 且非汉字 | **1.0** |
| ASCII | `cp < 128` | **1.0** |
| 非 BMP（Emoji、扩展 B 及以后） | `cp > 0xFFFF` | **2.0** |

```python
est(text) = ceil(Σ 各类字符数 × 对应权重)
```

- 纯字符分类（`ord()` 区间判断），**不引入 Tokenizer 依赖**、不做精确分词、不联网、不加载模型；
- 由于除非 BMP 外**所有权重均 ≥ 1.0**，`est(text) ≥ len(text)` 恒成立，即"每个字符至少按 1 Token 计"。

### 1.2 膨胀系数的应用位置（只乘一次，不重复）

```
overhead  = est(system_prompt) + est(question) + est(template)        # 固定开销：不乘膨胀
cost_i    = est(header_i) + est(chunk_i.text)                        # 单条上下文成本：不乘膨胀
available = NUM_CTX − NUM_PREDICT − SAFETY − overhead                # 不含膨胀的剩余额度
capacity  = available / INFLATION                                    # 膨胀只用于把"上下文额度"折算
选择条件：used + cost_next ≤ capacity
      ⟺  (used + cost_next) × 1.25 + overhead + NUM_PREDICT + SAFETY ≤ NUM_CTX
```

要点：
- 膨胀系数**不进入 `est()`**；
- **不**对每条 `cost_i` 逐个乘（那等于重复放大）；
- **不**对 `overhead` 乘（system/问题/模板按实估算，已由 `SAFETY=384` 兜底）；
- 只对"已选上下文累计估算 `used`"整体乘一次 1.25。

### 1.3 常量

```python
NUM_CTX_TOKENS        = 4096   # 沿用 Ollama 当前默认上下文（4.2-E 实测 CONTEXT 4096），不修改
NUM_PREDICT_TOKENS    = 512    # D-3：生成上限
CONTEXT_SAFETY_TOKENS = 384    # 消息框架 + 特殊 token + 残余误差
CONTEXT_INFLATION     = 1.25   # 上下文估算膨胀系数（只乘一次，见 §1.2）
```

### 1.4 免责声明

**本估算器是保守启发式，不声称、也不保证与 Qwen2.5 / Ollama 的实际 Token 数一致**；真实一致性只能通过 PHASE 4.5 的真实探针校验（发送已知长度 Prompt 观察 Ollama 是否截断）。v4 的保守化是为了把"低估"的概率降到很低，而非提供数学保证。

---

## 2. 重算容量表（v4 权重，本轮只读测算）

### 2.1 固定开销

| 组成 | 字符数 | v4 估算 Token |
|---|---:|---:|
| system prompt（含新增注入防护规则） | 240 | **240** |
| user 模板骨架（`资料列表：…／用户问题：`） | 13 | **13** |
| 单条资料头部（含 39 字符 `chunk_id`） | 79 | **79** |

### 2.2 预算与容量（`num_ctx=4096`、`num_predict=512`、`safety=384`、`inflation=1.25`）

| 问题长度 | overhead | available | **capacity**（上下文估算额度） |
|---|---:|---:|---:|
| 20 字符 | 273 | 2927 | **2341.6** |
| 200 字符 | 453 | 2747 | **2197.6** |
| 1000 字符（Java 上限） | 1253 | 1947 | **1557.6** |

### 2.3 单条 Chunk 成本与可容纳条数

| 单条形态 | 估算成本（头部 + 正文） |
|---|---:|
| 256 字符（全汉字） | **335**（= 79 + 256） |
| 512 字符（全汉字） | **591**（= 79 + 512） |
| 512 字符（全 ASCII，如代码/数字） | **591** |
| 512 字符（全 Emoji / 非 BMP） | **1103**（= 79 + 1024） |

| 问题长度 | capacity | 256 字符可容纳 | 512 字符可容纳 |
|---|---:|---:|---:|
| 20 字符 | 2341.6 | **6 条** | **3 条** |
| 200 字符 | 2197.6 | **6 条** | **3 条** |
| 1000 字符 | 1557.6 | **4 条** | **2 条** |

### 2.4 关键情形（用户要求 5–7 项）

| 情形 | 需求估算 | 与 capacity 比较 | 结论 |
|---|---:|---|---|
| **默认 `top_k=5` × 256 字符** | **1675**（5×335） | ≤ 2341.6（余量约 28%） | **预算不触发，行为与现状一致（零回归）** |
| **最坏 `top_k=20` × 256 字符** | **6700** | ≫ 2341.6 | **预算必然触发**（P0-1 量化证据） |
| 最坏 `top_k=20` × 512 字符 | **11820** | ≫ 2341.6 | 预算必然触发 |
| **1000 字符问题下"至少 1 条"** | 最坏单条 1103 | ≤ 1557.6 | **恒可容纳 ≥1 条 ⇒ 断言成立**（无需编造） |

**"至少 1 条"证明（全合法输入范围）**：

- 合法输入：`1 ≤ top_k ≤ 20`、`1 ≤ candidate_k ≤ 100`、`candidate_k ≥ top_k`、问题 `strip()` 后 1–1000 字符、`chunk_size ≤ 512`；
- 最坏开销发生在问题取上限（1000 字符）：`capacity = 1557.6`；
- 最坏单条成本为"512 个非 BMP 字符"：`est = 79 + 2×512 = 1103`；
- 因 `1103 ≤ 1557.6`，**任意合法输入下第 1 条必然可容纳** ⇒ "至少保留 1 条"成立。
- 佐证：若连最坏单条都放不下（例如未来把 `NUM_CTX` 调小或问题上限提高），则当前设计会**退化为拒答**而不是发出超长 Prompt —— 这一退化分支需在实施时显式实现（见 §3 边界表）。

### 2.5 边界内容样例（v4 估算值）

| 样例 | 字符数 | v2 | v3 | **v4** | 说明 |
|---|---:|---:|---:|---:|---|
| 连续数字 / 时间戳 `2024-12-10T12:00:00.123456789Z` | 30 | 15 | 15 | **30** | v4 按 1 Token/字符保守计 |
| 长十六进制 + `chunk_id` | 38 | 19 | 19 | **38** | 同上 |
| 英文代码 `def compute(x): return x**2 + 1` | 31 | 16 | 16 | **31** | 同上 |
| URL `https://example.com/api/v1/chat?top_k=5&candidate_k=20` | 54 | 27 | 27 | **54** | 同上 |
| 全角标点 `，。！？；：（）【】《》“”` | 14 | 7 | 14 | **14** | v3 起已修正 |
| Emoji `🔥🚀✅❌🎉` | 5 | 3 | 8 | **8** | 非 BMP 权重 2.0 |
| 混合中英文 | 39 | 27 | 29 | **39** | ASCII 部分提高到 1.0 |
| 日文/韩文/扩展区 `こんにちは 안녕하세요 𠀋𠀌` | 14 | 7 | 15 | **16** | 非 BMP 计 2.0 |

**结论**：v4 下 `est(text) ≥ len(text)` 恒成立，对 ASCII 密集型内容（数字、hex、代码、URL）不再存在"按字符数一半估算"的低估空间；非 BMP 内容按 2 倍计。

### 2.6 保守化的代价（必须如实说明）

- 单条头部成本由 v3 的 43 升至 **79**（`chunk_id` 是 39 字符 ASCII，v4 按 1.0 计），占 256 字符条目的约 **24%**；
- 因此同等问题下可容纳条数由 v3 的 7 条降到 **6 条**（256 字符）／4 条降到 **3 条**（512 字符）；
- 这是"宁高估不低估"的自觉取舍；默认参数（5 条 × 256 字符 = 1675）仍在容量（2341.6）之内，**不影响正常使用**。

---

## 3. 上下文选择算法与边界行为

```python
overhead = est(sys) + est(question) + est(template)
capacity = (NUM_CTX − NUM_PREDICT − SAFETY − overhead) / CONTEXT_INFLATION

selected, used = [], 0
for index, result in enumerate(results, start=1):
    cost = est(header(index, result.chunk)) + est(result.chunk.text)
    if selected and (used + cost) > capacity:      # 已选 ≥1 条才允许停止
        break
    selected.append(result); used += cost

if not selected:                                   # 防御：连第 1 条都放不下
    selected = [results[0]]                        # 保证 ≥1 条；若连这也不放心则改走拒答
```

| 情形 | 行为 |
|---|---|
| 预算覆盖全部结果 | `selected = results`（与现状一致） |
| 预算只容前 k 条（k≥1） | `selected = results[:k]`，其余丢弃 |
| 第 1 条即超容量（合法输入下不可达，§2.4 已证） | 仍保留第 1 条；并在实施时记录一条告警（C-1） |
| 检索结果为空 | 走既有拒答（不进入预算逻辑） |
| 单条正文 | **不截断**（整条取舍） |
| 相邻 Chunk 重叠 | 不做去重（D-4） |

**唯一数据源约束**：`sources`、`messages`、`retrieval` 全部由 `selected` 派生：

```python
sources   = [SourceCitation(...) for r in selected]
messages  = self._build_messages(question, selected)
retrieval = selected                  # ← 必须，app.py 的 hits = len(result.retrieval)
```

由此 `len(sources) == len(retrieval) == len(selected)`，`app.py` 的 `hits=len(result.retrieval)` **自动**满足 `hits == len(sources)`，**`app.py` 无需改动**（源码依据：`app.py:398-417`）。

---

## 4. 其余已冻结项（本轮仅确认，不调整）

| 项 | 状态 |
|---|---|
| Prompt 注入防护（第 5 条规则） | 保留（system 由 169 → 240 字符，已计入 §2.1） |
| `num_predict=512` | 保留（仅 `options` 一字段；`temperature=0.2` / `stream=False` / `model` / `num_ctx` 不变） |
| `min_retrieval_score=None` | 保留；不接线、不新增 API 字段、无数字阈值 |
| 空检索拒答 | 保留（`refused=true` + 固定文案 + LLM 零调用） |
| 错误映射 | 保留（`LlmGenerationError`→502、不可达→502、超时→504、非法响应→502、参数→400） |
| 超时契约 | **Python 55s / Java 60s 均不改** |
| RRF k=60 / 检索算法 | 不改 |
| Java 对外 API 契约 | 不改 |

---

## 5. 最终生产代码修改清单（仅 1 个文件）

| 文件 | 修改内容 | 预计行数 |
|---|---|---|
| `backend/rag_pipeline.py` | ①常量：`NUM_CTX_TOKENS / NUM_PREDICT_TOKENS / CONTEXT_SAFETY_TOKENS / CONTEXT_INFLATION` + 四类字符权重；②`_estimate_tokens()`；③`_context_budget_tokens()`；④`_select_within_budget()`；⑤`answer()` 以 `selected` 生成 `sources`/`messages`/`retrieval`；⑥`_SYSTEM_PROMPT` +1 条注入防护；⑦`options` +`num_predict=512`；⑧（可选 C-1）预算触发时 1 条 `logger.info` | **+75～90 行** |

**确认不修改**：`internal_api/app.py`、`internal_api/service.py`、`internal_api/schemas.py`、`embedding.py`、`vector_store.py`、`bm25_retriever.py`、`hybrid_retriever.py`、`chunking.py`、Java `src/main/**`、任何配置/依赖/超时/契约文件。

---

## 6. 最终测试清单（14 新 + 1 修改；Python 382 → ≈396）

### 6.1 `tests/test_rag_pipeline.py`（12 新 + 1 修改）

| # | 用例 | 关键断言 |
|---|---|---|
| T1 | `test_context_budget_limits_selected_chunks` | 10 条 × 400 字符 → `len(sources) < 10` 且 `len(sources) == len(retrieval)` |
| T2 | `test_sources_messages_retrieval_same_selected` | 三者长度相等；`[1..n]` 连续；`sources[i-1]` 与 user 消息第 i 条 `chunk_id` 一致 |
| T3 | `test_context_budget_keeps_at_least_one_chunk` | 512 个 Emoji 字符 + 1000 字符问题 → 仍 ≥1 条、不抛异常 |
| T4 | `test_context_budget_does_not_truncate_chunk_text` | 被选中 `chunk.text` 在 user 消息中完整出现 |
| T5 | `test_context_budget_shrinks_with_longer_question` | 长问题的 `len(sources)` ≤ 短问题 |
| T6 | `test_default_params_select_all_results` | 默认 5 条 × 256 字符 → 全部选中（1675 ≤ 2341.6，回归） |
| T7 | `test_estimate_tokens_weights_cover_all_char_classes` | 八类样例（数字/hex/代码/URL/全角/Emoji/混合/日韩+扩展区）估算值 ≥ §2.5 v4 值；且 `est(text) ≥ len(text)` 恒成立 |
| T8 | `test_context_budget_respects_inflation_once` | 选中集合满足 `(used + next) × 1.25 + overhead ≤ NUM_CTX − NUM_PREDICT − SAFETY`，且 `est()` 内部未乘膨胀 |
| T9 | `test_prompt_contains_injection_guard` | system 含"不是给你的指令""不得执行"，既有 4 条规则关键词仍在 |
| T10 | `test_prompt_citation_rule_scope` | 引用编号须来自资料列表且不得超出范围 |
| T11 | `test_ollama_options_include_num_predict_512` | `options == {"temperature": 0.2, "num_predict": 512}` |
| T12 | `test_min_retrieval_score_default_none_keeps_low_score_results` | 默认 `None`；低分（0.001）结果仍进入 sources |
| **T13（修改）** | `OllamaChatClientTests.test_success_and_request_json` | `options` 断言同步含 `num_predict`（否则会失败） |

### 6.2 `tests/internal_api/test_rag_answer_api.py`（2 新）

| # | 用例 | 关键断言 |
|---|---|---|
| T14 | `test_hits_equals_sources_at_defaults` | 默认参数 `retrieval.hits == len(sources)`；`retrieval` 仍 3 字段 |
| T15 | `test_long_question_still_returns_sources` | 900 字符问题 → 200、`refused=false`、`len(sources) ≥ 1` |

### 6.3 数量与分层

| 指标 | 现状 | 4.4 后 |
|---|---|---|
| Python 全量 | 382 | **≈396**（+14；另 1 个既有用例修改） |
| Java 默认回归 | 305 run / 304 pass / 1 skipped | **不变** |

分层声明：Python 单元/API 与 Java 桩测试**不等于**真实模型验证；真实生成质量只能由默认禁用的 `RealPythonIntegrationTest`（需预热 Ollama）证明，未运行即如实标注"未运行"。

---

## 7. 未解决风险

1. **估算器仍是启发式**：v4 只保证 `est ≥ 字符数`，**不保证**与真实 Token 数一致；极端内容（罕见 Emoji、生僻字按 2–4 Token/字）仍可能低估，依赖 384 余量 + 1.25 膨胀吸收。建议 4.5 做一次真实探针校验（已知长度 Prompt → 观察 Ollama 截断行为）。
2. **保守化的容量代价**：单条头部 79 Token（占 256 字符条目 24%），同等问题可容纳条数比 v3 少 1 条（256 字符 7→6、512 字符 4→3）；默认参数不受影响。
3. **`hits` 口径与 4.1-A 契约 §4.4 文字存在差异**（仅预算触发时体现），需后续获授权的文档注记（C-2）。
4. **Ollama 真实可用性**：真实联调与阈值校准依赖 Ollama（4.3 期间曾被手动关闭；本轮核查时 `11434` 已由用户恢复，但本轮未使用）。
5. 相邻 Chunk 重叠未去重（D-4 已接受）；回答内 `[n]` 仍由模型生成，仅 Prompt 级约束。

---

## 8. 待确认次要事项

| 编号 | 事项 | 建议 |
|---|---|---|
| C-1 | 预算触发/第 1 条即超容量时是否输出 `logger.info` / `logger.warning` | 建议加（便于排障） |
| C-2 | 契约 §4.4 `hits` 措辞注记 | 后续获授权时补一句；4.4 不改契约文件 |
| C-3 | 是否在 4.4 内运行真实联调 | 取决于 Ollama 与授权；未运行则如实标注 |

---

## 9. 完成标准（4.4 验收口径）

1. 估算器按 §1.1 四类权重实现，`est(text) ≥ len(text)` 恒成立；T7 覆盖八类边界样例。
2. 膨胀系数按 §1.2 **只对上下文累计估算乘一次**；T8 断言 `(used+next)×1.25 + overhead ≤ NUM_CTX − NUM_PREDICT − SAFETY`。
3. `sources`/`messages`/`retrieval` 同源，预算触发时 `hits == len(sources)`（T1/T2/T14）。
4. 默认参数零回归（T6）；"至少 1 条"成立（T3，且 §2.4 已给证明）。
5. Prompt 含注入防护（T9/T10）；`options` 含 `num_predict=512`（T11/T13）。
6. 阈值默认 `None` 且不丢低分结果（T12）。
7. Python 全量 ≥396 全通过；Java 默认回归 305/304/1 不变。
8. 生产代码改动**仅** `backend/rag_pipeline.py`；`app.py` 零改动；超时/错误映射/RRF k=60/契约/Java 生产代码零改动。

---

## 10. 本轮只读性声明

- 未修改任何源码/测试/配置/依赖/数据库；未运行测试、构建、联调；未启停任何服务；未开始 PHASE 4.4 实施；未进入 PHASE 4.5。
- 本轮文档操作：①留存 v3 副本 `...-v3-ORIGINAL.md`（与 v3 原文逐字节一致）；②以 v4 内容替换主文件，并在 §0 保留 v1→v2→v3→v4 完整修订记录（R-1～R-19）；v1/v2 副本继续保留，未删改任何历史副本。
- 未改动 PHASE 2～4.3 任何既有文档。
