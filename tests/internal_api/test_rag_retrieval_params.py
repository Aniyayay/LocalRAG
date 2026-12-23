"""PHASE 4.3：检索参数贯通与索引生命周期验证（服务层，真实 FAISS + 真实 BM25）。

语料设计（10 个 Chunk，双通道排名可控）：

- **FAISS 排名**（余弦相似度，按向量角度递增）：`A > B > C > X > G > H > I > D > E > F`
- **BM25 排名**（仅 `D/E/F/X` 含查询 token「特征」，TF 递减）：`D > E > F > X`
  （其余 6 个 Chunk 与查询 token 无交集，BM25 不命中；所有 Chunk 等长 12 token，抵消长度归一化影响）
- 因此 **X 在两路均排第 4 名**：`candidate_k=3` 时它落在两路候选之外；`candidate_k=5` 时两路均命中，
  按 RRF 双路累加后进入最终 `top_k=3` 结果。

由此可以在**全部参数合法**（`top_k ≤ candidate_k ≤ 100`）的前提下验证：
候选池扩大 → 最终结果**集合**变化（`hits` 不变），而不是"来源数量减少"。
"""

from __future__ import annotations

import hashlib
import math
import unittest

import numpy as np

from backend.chunking import Chunk
from backend.internal_api.service import InternalAIService

DIM = 512
QUERY_TEXT = "特征"

# 建设顺序（chunk_index 0..9）与预期排名
# FAISS: A > B > C > X > G > H > I > D > E > F
RANKED_SPECS = [
    # (名称, 「特征」出现次数, 填充词, 向量角度°)
    ("A", 0, "qa", 10),
    ("B", 0, "qb", 20),
    ("C", 0, "qc", 30),
    ("X", 1, "qx", 40),
    ("G", 0, "qg", 62),
    ("H", 0, "qh", 70),
    ("I", 0, "qi", 78),
    ("D", 4, "qd", 85),
    ("E", 3, "qe", 88),
    ("F", 2, "qf", 90),
]
TOKENS_PER_CHUNK = 12


def _unit_vector(angle_deg: float) -> np.ndarray:
    theta = math.radians(angle_deg)
    vector = np.zeros(DIM, dtype=np.float32)
    vector[0] = math.cos(theta)
    vector[1] = math.sin(theta)
    return (vector / np.linalg.norm(vector)).astype(np.float32)


def _chunk_text(feature_count: int, filler: str) -> str:
    """等长 token 文本：feature_count 个「特征」+ 其余填充词，全部以空格分隔。"""
    tokens = [QUERY_TEXT] * feature_count + [filler] * (TOKENS_PER_CHUNK - feature_count)
    return " ".join(tokens)


def make_chunk(chunk_id: str, document_id: str, text: str, chunk_index: int) -> Chunk:
    return Chunk(
        chunk_id=chunk_id,
        document_id=document_id,
        chunk_index=chunk_index,
        text=text,
        source_file=f"{document_id}.txt",
        source_type="txt",
        page_number=1,
        start_offset=0,
        end_offset=len(text),
        metadata={},
    )


class RankedEmbedder:
    """问题向量固定；Chunk 向量按预置角度生成，使 FAISS 排序完全可控。"""

    def __init__(self, angles_by_chunk_id: dict[str, float]):
        self.query_vector = _unit_vector(0.0)
        self.angles = dict(angles_by_chunk_id)

    def embed(self, texts):
        return np.vstack([self.query_vector for _ in texts]).astype(np.float32)

    def embed_chunks(self, chunks):
        ids = [chunk.chunk_id for chunk in chunks]
        matrix = np.vstack([_unit_vector(self.angles[chunk_id]) for chunk_id in ids])
        return ids, matrix.astype(np.float32)


class HashEmbedder:
    """确定性伪随机单位向量（按文本指纹），用于索引生命周期用例（只断言集合，不依赖排序）。"""

    def _vector(self, text: str) -> np.ndarray:
        digest = hashlib.sha256(text.encode("utf-8")).digest()
        seed = int.from_bytes(digest[:8], "big")
        generator = np.random.default_rng(seed)
        vector = generator.standard_normal(DIM).astype(np.float32)
        return (vector / np.linalg.norm(vector)).astype(np.float32)

    def embed(self, texts):
        if not texts:
            return np.zeros((0, DIM), dtype=np.float32)
        return np.vstack([self._vector(text) for text in texts]).astype(np.float32)

    def embed_chunks(self, chunks):
        ids = [chunk.chunk_id for chunk in chunks]
        matrix = np.vstack([self._vector(chunk.text) for chunk in chunks])
        return ids, matrix.astype(np.float32)


class FakeLLM:
    """不参与本文件的断言（这些用例都命中或都走拒答），提供最小可用的 chat 接口。"""

    def __init__(self, answer: str = "检索参数验证用回答。"):
        self.model = "fake-llm"
        self.answer = answer
        self.calls = []

    def chat(self, messages):
        self.calls.append(messages)
        return self.answer


def build_ranked_service():
    """构造 10 Chunk 语料 + 真实 FAISS/BM25 索引的服务实例。"""
    chunks = []
    angles = {}
    for index, (name, feature_count, filler, angle) in enumerate(RANKED_SPECS):
        chunk_id = f"doc:{index:05d}"
        chunks.append(make_chunk(chunk_id, "doc", _chunk_text(feature_count, filler), index))
        angles[chunk_id] = angle
    embedder = RankedEmbedder(angles)
    service = InternalAIService(
        embedder_factory=lambda: embedder,
        llm_client_factory=FakeLLM,
    )
    service.build_index(chunks)
    return service, chunks


def chunk_ids_by_name(chunks) -> dict[str, str]:
    return {RANKED_SPECS[index][0]: chunk.chunk_id for index, chunk in enumerate(chunks)}


class RetrievalParameterTests(unittest.TestCase):
    """PHASE 4.3 S1–S4：top_k / candidate_k 的实际检索效果（参数全部合法）。"""

    @classmethod
    def setUpClass(cls):
        cls.service, cls.chunks = build_ranked_service()
        cls.ids = chunk_ids_by_name(cls.chunks)

    def answer(self, top_k: int, candidate_k: int, question: str = QUERY_TEXT):
        return self.service.answer_question(question, top_k=top_k, candidate_k=candidate_k)

    # ---------- S1 ----------
    def test_s1_top_k_strict_truncation_on_ten_chunks(self):
        """S1：10 Chunk，top_k=3 / candidate_k=5 → 恰好 3 条、无重复。"""
        result = self.answer(top_k=3, candidate_k=5)
        ids = [source.chunk_id for source in result.sources]

        self.assertEqual(len(ids), 3, f"top_k=3 时应恰好 3 条来源，实际 {ids}")
        self.assertEqual(len(set(ids)), 3, "来源不得重复")
        self.assertEqual(len(result.retrieval), 3, "hits 应等于返回来源数")
        for source in result.sources:
            self.assertIsInstance(source.score, float)
            self.assertGreater(source.score, 0.0)

    # ---------- S2 ----------
    def test_s2_candidate_k_changes_candidate_set(self):
        """S2：top_k=3 固定，candidate_k=3 → 5 改变候选集合（X 因双路命中进入结果）。"""
        narrow = self.answer(top_k=3, candidate_k=3)
        wide = self.answer(top_k=3, candidate_k=5)
        narrow_ids = [s.chunk_id for s in narrow.sources]
        wide_ids = [s.chunk_id for s in wide.sources]
        x_id = self.ids["X"]

        # 1) hits 不变（都是 top_k 条）
        self.assertEqual(len(narrow_ids), 3)
        self.assertEqual(len(wide_ids), 3)
        # 2) 候选集合不同
        self.assertNotEqual(set(narrow_ids), set(wide_ids),
                            f"candidate_k 3→5 后候选集合应变化：{narrow_ids} vs {wide_ids}")
        # 3) X 在窄池中不可见、在宽池中可见（两路均第 4 名）
        self.assertNotIn(x_id, narrow_ids, "candidate_k=3 时 X 落在两路第 4 名之外，不应出现")
        self.assertIn(x_id, wide_ids, "candidate_k=5 时 X 双路均命中，应进入最终结果")
        # 4) X 双路累加 → RRF 分数 = 2/(60+4)，且排第一
        self.assertEqual(wide.sources[0].chunk_id, x_id)
        self.assertAlmostEqual(wide.sources[0].score, 2.0 / 64.0, places=9)
        # 5) 窄池：仅单路命中，顺序为向量第 1/2 名与 BM25 第 1 名的 RRF 排序
        self.assertEqual(narrow_ids, [self.ids["A"], self.ids["D"], self.ids["B"]])
        self.assertAlmostEqual(narrow.sources[0].score, 1.0 / 61.0, places=9)  # A
        self.assertAlmostEqual(narrow.sources[1].score, 1.0 / 61.0, places=9)  # D
        self.assertAlmostEqual(narrow.sources[2].score, 1.0 / 62.0, places=9)  # B

    # ---------- S3 ----------
    def test_s3_minimal_legal_parameters(self):
        """S3：top_k=1 / candidate_k=1（最小合法组合）→ 只返回 1 条。"""
        result = self.answer(top_k=1, candidate_k=1)

        self.assertEqual(len(result.sources), 1, "最小合法参数应只返回 1 条")
        self.assertEqual(result.sources[0].chunk_id, self.ids["A"], "向量第 1 名应胜出（并列时先出现者优先）")
        self.assertAlmostEqual(result.sources[0].score, 1.0 / 61.0, places=9)

    # ---------- S4 ----------
    def test_s4_candidate_k_beyond_corpus_is_clamped(self):
        """S4：candidate_k=10 与 100（均超过 10 Chunk 语料）→ 结果完全一致。"""
        ten = self.answer(top_k=3, candidate_k=10)
        hundred = self.answer(top_k=3, candidate_k=100)

        self.assertEqual([s.chunk_id for s in ten.sources], [s.chunk_id for s in hundred.sources])
        self.assertEqual([round(s.score, 9) for s in ten.sources],
                         [round(s.score, 9) for s in hundred.sources])
        self.assertEqual(len(ten.sources), 3)


class IndexLifecycleRetrievalTests(unittest.TestCase):
    """PHASE 4.3 S5–S6：删除/更新文档后，旧 Chunk 不再被检索命中（检索级断言）。"""

    def setUp(self):
        self.embedder = HashEmbedder()
        self.service = InternalAIService(
            embedder_factory=lambda: self.embedder,
            llm_client_factory=FakeLLM,
        )
        self.alpha_chunk = make_chunk(
            "doc-alpha:00000", "doc-alpha", "特征 qa qb qc", 0)
        self.beta_chunk = make_chunk(
            "doc-beta:00000", "doc-beta", "特征 qd qe qf", 0)
        self.service.build_index([self.alpha_chunk, self.beta_chunk])

    def retrieved_ids(self, top_k: int = 3, candidate_k: int = 5) -> list[str]:
        result = self.service.answer_question(QUERY_TEXT, top_k=top_k, candidate_k=candidate_k)
        return [source.chunk_id for source in result.sources]

    # ---------- S5 ----------
    def test_s5_deleted_document_chunks_not_retrieved(self):
        self.assertIn("doc-alpha:00000", self.retrieved_ids(), "删除前应能检索到 doc-alpha")

        status = self.service.remove_document("doc-alpha")

        self.assertTrue(status["deleted"], f"应报告已删除：{status}")
        ids = self.retrieved_ids()
        self.assertNotIn("doc-alpha:00000", ids, "删除后旧 Chunk 不得再被检索")
        self.assertIn("doc-beta:00000", ids, "其他文档应不受影响")
        for source in self.service.answer_question(QUERY_TEXT, top_k=3, candidate_k=5).sources:
            self.assertNotEqual(source.document_id, "doc-alpha")

    # ---------- S6 ----------
    def test_s6_updated_document_chunks_replaced(self):
        new_chunk = make_chunk("doc-alpha:00000", "doc-alpha", "特征 qn qo qp", 0)
        embedding = self.embedder.embed([new_chunk.text])[0].astype("<f4").tobytes()

        self.service.upsert_document("doc-alpha", [new_chunk],
                                     {new_chunk.chunk_id: embedding})

        result = self.service.answer_question(QUERY_TEXT, top_k=3, candidate_k=5)
        ids = [source.chunk_id for source in result.sources]
        self.assertIn("doc-alpha:00000", ids, "更新后的 Chunk 应可被检索")
        alpha_sources = [s for s in result.sources if s.document_id == "doc-alpha"]
        self.assertEqual(len(alpha_sources), 1, "同一文档不应残留旧 Chunk（重复命中）")
        self.assertIn("qn", alpha_sources[0].snippet, "来源片段应为更新后的文本")
        # 旧文本已不存在于索引中
        self.assertNotIn("qa", alpha_sources[0].snippet)


if __name__ == "__main__":
    unittest.main()
