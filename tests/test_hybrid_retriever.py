"""RRF 混合检索模块单元测试。

使用内存伪造检索器与伪造 Chunk/检索结果，不加载 BGE 模型、不创建真实索引。
"""

import unittest

from backend.chunking import Chunk
from backend.hybrid_retriever import HybridRetriever, HybridSearchResult
from backend.vector_store import SearchResult


def make_chunk(index, text="文本", chunk_id=None, doc_id="doc"):
    return Chunk(
        chunk_id=chunk_id or f"{doc_id}:{index:05d}",
        document_id=doc_id,
        chunk_index=index,
        text=text,
        source_file="a.txt",
        source_type="txt",
        page_number=1,
        start_offset=0,
        end_offset=len(text),
        metadata={},
    )


def sr(chunk, score=0.5):
    return SearchResult(chunk=chunk, score=score)


class FakeRetriever:
    def __init__(self, results=None, error=None):
        self.results = list(results or [])
        self.error = error
        self.last_top_k = None

    def search(self, query, top_k=5):
        self.last_top_k = top_k
        if self.error is not None:
            raise self.error
        return self.results[:top_k]


class HybridBuilder:
    @staticmethod
    def build(vector_results, bm25_results, rrf_k=60):
        vector = FakeRetriever(vector_results)
        bm25 = FakeRetriever(bm25_results)
        return HybridRetriever(vector, bm25, rrf_k=rrf_k), vector, bm25


class FullOverlapTests(unittest.TestCase):
    def test_full_overlap_order_and_scores(self):
        a, b, c = make_chunk(0), make_chunk(1), make_chunk(2)
        hybrid, _, _ = HybridBuilder.build([sr(a), sr(b), sr(c)], [sr(a), sr(b), sr(c)])
        results = hybrid.search("q", object(), top_k=5, candidate_k=20)
        self.assertEqual([r.chunk for r in results], [a, b, c])
        self.assertAlmostEqual(results[0].score, 2 / 61, places=8)
        self.assertAlmostEqual(results[1].score, 2 / 62, places=8)
        self.assertAlmostEqual(results[2].score, 2 / 63, places=8)
        for rank, result in enumerate(results, start=1):
            self.assertEqual(result.ranks, {"vector": rank, "bm25": rank})


class PartialOverlapTests(unittest.TestCase):
    def setUp(self):
        self.a, self.b, self.c, self.d = (make_chunk(i) for i in range(4))
        self.hybrid, _, _ = HybridBuilder.build(
            [sr(self.a), sr(self.b), sr(self.c)],
            [sr(self.b), sr(self.d), sr(self.a)],
        )
        self.results = self.hybrid.search("q", object(), top_k=5, candidate_k=20)

    def test_partial_overlap_order(self):
        self.assertEqual([r.chunk for r in self.results], [self.b, self.a, self.d, self.c])

    def test_two_hit_accumulation(self):
        self.assertAlmostEqual(self.results[0].score, 1 / 62 + 1 / 61, places=9)  # B
        self.assertAlmostEqual(self.results[1].score, 1 / 61 + 1 / 63, places=9)  # A

    def test_single_hit_contribution(self):
        self.assertAlmostEqual(self.results[2].score, 1 / 62, places=9)  # D
        self.assertAlmostEqual(self.results[3].score, 1 / 63, places=9)  # C

    def test_ranks_hit_channels_only(self):
        self.assertEqual(self.results[0].ranks, {"vector": 2, "bm25": 1})
        self.assertEqual(self.results[1].ranks, {"vector": 1, "bm25": 3})
        self.assertEqual(self.results[2].ranks, {"bm25": 2})
        self.assertEqual(self.results[3].ranks, {"vector": 3})


class DisjointTests(unittest.TestCase):
    def test_disjoint_same_score_first_seen_order(self):
        a, b, c, d = (make_chunk(i) for i in range(4))
        hybrid, _, _ = HybridBuilder.build([sr(a), sr(b)], [sr(c), sr(d)])
        results = hybrid.search("q", object(), top_k=5, candidate_k=20)
        # 分数：a/c=1/61、b/d=1/62；同分按首次出现顺序（vector 先于 bm25）
        self.assertEqual([r.chunk for r in results], [a, c, b, d])
        self.assertAlmostEqual(results[0].score, 1 / 61, places=9)
        self.assertAlmostEqual(results[1].score, 1 / 61, places=9)
        self.assertAlmostEqual(results[2].score, 1 / 62, places=9)
        self.assertAlmostEqual(results[3].score, 1 / 62, places=9)


class SingleChannelTests(unittest.TestCase):
    def test_only_vector(self):
        a, b = make_chunk(0), make_chunk(1)
        hybrid, _, _ = HybridBuilder.build([sr(a), sr(b)], [])
        results = hybrid.search("q", object(), top_k=5, candidate_k=20)
        self.assertEqual([r.chunk for r in results], [a, b])
        self.assertAlmostEqual(results[0].score, 1 / 61, places=9)
        self.assertEqual(results[0].ranks, {"vector": 1})

    def test_only_bm25(self):
        a, b = make_chunk(0), make_chunk(1)
        hybrid, _, _ = HybridBuilder.build([], [sr(a), sr(b)])
        results = hybrid.search("q", object(), top_k=5, candidate_k=20)
        self.assertEqual([r.chunk for r in results], [a, b])
        self.assertAlmostEqual(results[1].score, 1 / 62, places=9)
        self.assertEqual(results[1].ranks, {"bm25": 2})


class EmptyTests(unittest.TestCase):
    def test_both_empty(self):
        hybrid, _, _ = HybridBuilder.build([], [])
        self.assertEqual(hybrid.search("q", object(), top_k=5, candidate_k=20), [])


class RrfParamTests(unittest.TestCase):
    def test_default_k60_values(self):
        a = make_chunk(0)
        hybrid, _, _ = HybridBuilder.build([sr(a)], [sr(a)])
        results = hybrid.search("q", object(), top_k=5, candidate_k=20)
        self.assertAlmostEqual(results[0].score, 2 / 61, places=9)

    def test_custom_rrf_k(self):
        a, b = make_chunk(0), make_chunk(1)
        hybrid, _, _ = HybridBuilder.build([sr(a), sr(b)], [], rrf_k=1)
        results = hybrid.search("q", object(), top_k=5, candidate_k=20)
        self.assertAlmostEqual(results[0].score, 1 / 2, places=9)
        self.assertAlmostEqual(results[1].score, 1 / 3, places=9)


class TieTests(unittest.TestCase):
    def test_tie_stable_order(self):
        a, b = make_chunk(0), make_chunk(1)
        hybrid, _, _ = HybridBuilder.build([sr(a)], [sr(b)])
        results = hybrid.search("q", object(), top_k=5, candidate_k=20)
        self.assertEqual([r.chunk for r in results], [a, b])  # 同分 → 先出现者在前

    def test_tie_repeat_consistent(self):
        a, b = make_chunk(0), make_chunk(1)
        hybrid, _, _ = HybridBuilder.build([sr(a)], [sr(b)])
        first = hybrid.search("q", object(), top_k=5, candidate_k=20)
        second = hybrid.search("q", object(), top_k=5, candidate_k=20)
        self.assertEqual([r.chunk for r in first], [r.chunk for r in second])
        self.assertEqual([r.score for r in first], [r.score for r in second])


class TopKTests(unittest.TestCase):
    def test_top_k_truncation(self):
        a, b, c = make_chunk(0), make_chunk(1), make_chunk(2)
        hybrid, _, _ = HybridBuilder.build([sr(a), sr(b), sr(c)], [])
        results = hybrid.search("q", object(), top_k=2, candidate_k=20)
        self.assertEqual(len(results), 2)

    def test_top_k_greater_than_candidates(self):
        a, b = make_chunk(0), make_chunk(1)
        hybrid, _, _ = HybridBuilder.build([sr(a), sr(b)], [])
        results = hybrid.search("q", object(), top_k=10, candidate_k=20)
        self.assertEqual(len(results), 2)

    def test_top_k_invalid(self):
        hybrid, _, _ = HybridBuilder.build([], [])
        for bad in (0, -1, 1.5, "5", True):
            with self.assertRaises(ValueError):
                hybrid.search("q", object(), top_k=bad)


class CandidateKTests(unittest.TestCase):
    def test_candidate_k_invalid(self):
        hybrid, _, _ = HybridBuilder.build([], [])
        for bad in (0, -1, 1.5, "5", True):
            with self.assertRaises(ValueError):
                hybrid.search("q", object(), top_k=1, candidate_k=bad)

    def test_candidate_k_smaller_than_top_k_rejected(self):
        hybrid, _, _ = HybridBuilder.build([], [])
        with self.assertRaises(ValueError):
            hybrid.search("q", object(), top_k=5, candidate_k=4)

    def test_candidate_k_passed_to_both_retrievers(self):
        a = make_chunk(0)
        hybrid, vector, bm25 = HybridBuilder.build([sr(a)], [sr(a)])
        hybrid.search("q", object(), top_k=1, candidate_k=3)
        self.assertEqual(vector.last_top_k, 3)
        self.assertEqual(bm25.last_top_k, 3)


class QueryTypeTests(unittest.TestCase):
    def test_query_not_str(self):
        hybrid, _, _ = HybridBuilder.build([], [])
        for bad in (123, None, ["q"]):
            with self.assertRaises(TypeError):
                hybrid.search(bad, object(), top_k=5, candidate_k=20)


class DuplicateTests(unittest.TestCase):
    def test_same_list_duplicate_same_object(self):
        a, b = make_chunk(0), make_chunk(1)
        hybrid, _, _ = HybridBuilder.build([sr(a), sr(a), sr(b)], [])
        results = hybrid.search("q", object(), top_k=5, candidate_k=20)
        self.assertEqual([r.chunk for r in results], [a, b])
        self.assertAlmostEqual(results[0].score, 1 / 61, places=9)  # 只按首次排名计一次
        self.assertAlmostEqual(results[1].score, 1 / 63, places=9)
        self.assertEqual(results[0].ranks, {"vector": 1})

    def test_same_list_duplicate_different_object(self):
        first = make_chunk(0, chunk_id="dup:00000")
        second = make_chunk(1, chunk_id="dup:00000")  # 同 chunk_id、不同对象
        hybrid, _, _ = HybridBuilder.build([sr(first), sr(second)], [])
        with self.assertRaises(ValueError):
            hybrid.search("q", object(), top_k=5, candidate_k=20)

    def test_cross_list_duplicate_different_object(self):
        first = make_chunk(0, chunk_id="dup:00000")
        second = make_chunk(1, chunk_id="dup:00000")
        hybrid, _, _ = HybridBuilder.build([sr(first)], [sr(second)])
        with self.assertRaises(ValueError):
            hybrid.search("q", object(), top_k=5, candidate_k=20)


class IdentityAndMiscTests(unittest.TestCase):
    def test_original_chunk_reference(self):
        a, b = make_chunk(0), make_chunk(1)
        hybrid, _, _ = HybridBuilder.build([sr(a), sr(b)], [sr(a)])
        results = hybrid.search("q", object(), top_k=5, candidate_k=20)
        self.assertIs(results[0].chunk, a)
        self.assertIs(results[1].chunk, b)
        self.assertIsInstance(results[0], HybridSearchResult)
        self.assertIsInstance(results[0].score, float)
        self.assertIsInstance(results[0].ranks, dict)

    def test_different_candidate_lengths(self):
        a, b, c, d, e = (make_chunk(i) for i in range(5))
        hybrid, _, _ = HybridBuilder.build([sr(a), sr(b)], [sr(c), sr(d), sr(e)])
        results = hybrid.search("q", object(), top_k=5, candidate_k=20)
        self.assertEqual([r.chunk for r in results], [a, c, b, d, e])

    def test_retriever_error_propagates(self):
        hybrid = HybridRetriever(FakeRetriever(error=ValueError("boom")), FakeRetriever())
        with self.assertRaises(ValueError):
            hybrid.search("q", object(), top_k=5, candidate_k=20)

    def test_repeat_calls_no_state(self):
        a, b = make_chunk(0), make_chunk(1)
        hybrid, _, _ = HybridBuilder.build([sr(a), sr(b)], [sr(a)])
        first = hybrid.search("q", object(), top_k=5, candidate_k=20)
        second = hybrid.search("q", object(), top_k=5, candidate_k=20)
        self.assertEqual([r.chunk for r in first], [r.chunk for r in second])
        self.assertEqual([r.score for r in first], [r.score for r in second])
        self.assertEqual([r.ranks for r in first], [r.ranks for r in second])

    def test_invalid_retriever_objects(self):
        with self.assertRaises(TypeError):
            HybridRetriever(object(), object())

    def test_rrf_k_invalid(self):
        for bad in (0, -1, 1.5, "60", True):
            with self.assertRaises(ValueError):
                HybridRetriever(FakeRetriever(), FakeRetriever(), rrf_k=bad)


class CandidateKPropagationTests(unittest.TestCase):
    """PHASE 4.3：candidate_k 必须原样传给 FAISS 与 BM25 两路（只用合法参数组合）。

    合法约束：``1 <= top_k <= candidate_k <= 100``；本用例覆盖计划中约定的四组取值。
    """

    def test_candidate_k_forwarded_to_both_retrievers_for_legal_pairs(self):
        a, b, c = make_chunk(0), make_chunk(1), make_chunk(2)
        legal_pairs = ((1, 1), (2, 2), (2, 5), (5, 20))

        for top_k, candidate_k in legal_pairs:
            with self.subTest(top_k=top_k, candidate_k=candidate_k):
                hybrid, vector, bm25 = HybridBuilder.build(
                    [sr(a), sr(b), sr(c)],
                    [sr(c), sr(b), sr(a)],
                )

                results = hybrid.search("q", object(), top_k=top_k, candidate_k=candidate_k)

                self.assertEqual(vector.last_top_k, candidate_k,
                                 "FAISS 路应收到 candidate_k")
                self.assertEqual(bm25.last_top_k, candidate_k,
                                 "BM25 路应收到 candidate_k")
                self.assertLessEqual(len(results), top_k, "最终结果数不得超过 top_k")


if __name__ == "__main__":
    unittest.main()
