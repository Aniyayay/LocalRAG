"""FAISS 向量检索模块单元测试。

全部使用确定性的小型向量数据（不在项目内落盘、不依赖随机结果）。
"""

import unittest

import numpy as np

from backend.chunking import Chunk
from backend.vector_store import FaissVectorStore, SearchResult


def make_chunk(index, chunk_id=None, doc_id="doc"):
    return Chunk(
        chunk_id=chunk_id or f"{doc_id}:{index:05d}",
        document_id=doc_id,
        chunk_index=index,
        text=f"测试文本 {index}",
        source_file="a.txt",
        source_type="txt",
        page_number=1,
        start_offset=index,
        end_offset=index + 1,
        metadata={},
    )


def unit_vec(dim, position):
    vector = np.zeros(dim, dtype=np.float32)
    vector[position] = 1.0
    return vector


def two_hot(dim, first, second):
    vector = np.zeros(dim, dtype=np.float32)
    vector[0] = first
    vector[1] = second
    return vector


class VectorStoreTests(unittest.TestCase):
    # ---------- 基础功能 ----------

    def test_default_dimension(self):
        store = FaissVectorStore()
        self.assertEqual(store.dimension, 512)
        self.assertEqual(len(store), 0)

    def test_initial_state_empty(self):
        store = FaissVectorStore()
        self.assertEqual(len(store), 0)
        self.assertEqual(store._chunks, [])
        self.assertEqual(store._chunk_ids, [])

    def test_custom_dimension(self):
        store = FaissVectorStore(4)
        self.assertEqual(store.dimension, 4)
        chunks = [make_chunk(0), make_chunk(1)]
        embeddings = np.vstack([unit_vec(4, 0), unit_vec(4, 1)]).astype(np.float32)
        store.build(chunks, embeddings)
        self.assertEqual(len(store), 2)
        result = store.search(unit_vec(4, 1), top_k=1)
        self.assertIs(result[0].chunk, chunks[1])

    def test_build_ok(self):
        store = FaissVectorStore()
        chunks = [make_chunk(0), make_chunk(1), make_chunk(2)]
        embeddings = np.vstack([unit_vec(512, i) for i in range(3)]).astype(np.float32)
        store.build(chunks, embeddings)
        self.assertEqual(len(store), 3)

    def test_search_returns_results(self):
        store = FaissVectorStore()
        chunks = [make_chunk(0), make_chunk(1)]
        embeddings = np.vstack([unit_vec(512, 0), unit_vec(512, 1)]).astype(np.float32)
        store.build(chunks, embeddings)
        results = store.search(unit_vec(512, 0), top_k=2)
        self.assertEqual(len(results), 2)
        self.assertIsInstance(results[0], SearchResult)

    def test_result_chunk_is_original_object(self):
        store = FaissVectorStore()
        chunks = [make_chunk(0), make_chunk(1)]
        embeddings = np.vstack([unit_vec(512, 0), unit_vec(512, 1)]).astype(np.float32)
        store.build(chunks, embeddings)
        result = store.search(unit_vec(512, 0), top_k=1)[0]
        self.assertIs(result.chunk, chunks[0])

    def test_score_is_python_float(self):
        store = FaissVectorStore()
        chunks = [make_chunk(0)]
        store.build(chunks, np.vstack([unit_vec(512, 0)]).astype(np.float32))
        result = store.search(unit_vec(512, 0), top_k=1)[0]
        self.assertIsInstance(result.score, float)

    def test_score_matches_manual_dot_and_order(self):
        store = FaissVectorStore(4)
        chunks = [make_chunk(0), make_chunk(1), make_chunk(2)]
        embeddings = np.vstack(
            [unit_vec(4, 0), unit_vec(4, 1), two_hot(4, 0.6, 0.8)]
        ).astype(np.float32)
        store.build(chunks, embeddings)
        query = two_hot(4, 0.8, 0.6)  # 归一化向量
        results = store.search(query, top_k=3)
        self.assertEqual([r.chunk for r in results], [chunks[2], chunks[0], chunks[1]])
        self.assertAlmostEqual(results[0].score, 0.96, places=5)
        self.assertAlmostEqual(results[1].score, 0.80, places=5)
        self.assertAlmostEqual(results[2].score, 0.60, places=5)

    def test_results_sorted_desc(self):
        store = FaissVectorStore(4)
        chunks = [make_chunk(0), make_chunk(1), make_chunk(2)]
        embeddings = np.vstack(
            [unit_vec(4, 0), unit_vec(4, 1), two_hot(4, 0.6, 0.8)]
        ).astype(np.float32)
        store.build(chunks, embeddings)
        scores = [r.score for r in store.search(two_hot(4, 0.8, 0.6), top_k=3)]
        self.assertEqual(scores, sorted(scores, reverse=True))

    def test_negative_cosine_allowed(self):
        store = FaissVectorStore(4)
        chunks = [make_chunk(0)]
        opposite = (-unit_vec(4, 0)).astype(np.float32)  # 归一化，dot = -1
        store.build(chunks, opposite.reshape(1, -1))
        result = store.search(unit_vec(4, 0), top_k=1)[0]
        self.assertAlmostEqual(result.score, -1.0, places=5)

    # ---------- 映射与重建 ----------

    def test_row_mapping_identity(self):
        store = FaissVectorStore(4)
        chunks = [make_chunk(i) for i in range(4)]
        embeddings = np.vstack([unit_vec(4, i) for i in range(4)]).astype(np.float32)
        store.build(chunks, embeddings)
        for i in range(4):
            result = store.search(unit_vec(4, i), top_k=1)[0]
            self.assertIs(result.chunk, chunks[i])

    def test_chunk_id_row_correspondence(self):
        store = FaissVectorStore(4)
        chunks = [make_chunk(0), make_chunk(1), make_chunk(2)]
        embeddings = np.vstack([unit_vec(4, i) for i in range(3)]).astype(np.float32)
        store.build(chunks, embeddings)
        self.assertEqual(store._chunk_ids, [c.chunk_id for c in chunks])
        self.assertEqual(len(store._chunk_ids), len(store))

    def test_duplicate_chunk_id_rejected(self):
        store = FaissVectorStore(4)
        chunks = [make_chunk(0, chunk_id="dup:00000"), make_chunk(1, chunk_id="dup:00000")]
        embeddings = np.vstack([unit_vec(4, 0), unit_vec(4, 1)]).astype(np.float32)
        with self.assertRaises(ValueError) as ctx:
            store.build(chunks, embeddings)
        self.assertIn("dup:00000", str(ctx.exception))
        self.assertEqual(len(store), 0)  # 失败不污染

    def test_rebuild_replaces_mapping(self):
        store = FaissVectorStore(4)
        chunks_a = [make_chunk(0), make_chunk(1)]
        embeddings_a = np.vstack([unit_vec(4, 0), unit_vec(4, 1)]).astype(np.float32)
        store.build(chunks_a, embeddings_a)

        chunks_b = [make_chunk(2, doc_id="doc2"), make_chunk(3, doc_id="doc2"), make_chunk(4, doc_id="doc2")]
        embeddings_b = np.vstack([unit_vec(4, 2), unit_vec(4, 3), unit_vec(4, 2)]).astype(np.float32)
        store.build(chunks_b, embeddings_b)
        self.assertEqual(len(store), 3)
        self.assertEqual(store._chunk_ids, [c.chunk_id for c in chunks_b])
        result = store.search(unit_vec(4, 2), top_k=3)
        self.assertIn(result[0].chunk, chunks_b)
        self.assertNotIn(chunks_a[0], [r.chunk for r in result])

    def test_failed_build_keeps_old_index(self):
        store = FaissVectorStore(4)
        chunks = [make_chunk(0), make_chunk(1)]
        embeddings = np.vstack([unit_vec(4, 0), unit_vec(4, 1)]).astype(np.float32)
        store.build(chunks, embeddings)
        with self.assertRaises(ValueError):
            store.build([make_chunk(9)], np.vstack([unit_vec(4, 0) * 2.0]).astype(np.float32))
        # 旧索引完好
        self.assertEqual(len(store), 2)
        self.assertEqual(store._chunk_ids, [c.chunk_id for c in chunks])
        result = store.search(unit_vec(4, 0), top_k=1)[0]
        self.assertIs(result.chunk, chunks[0])

    def test_clear_fully_clears(self):
        store = FaissVectorStore(4)
        chunks = [make_chunk(0)]
        store.build(chunks, np.vstack([unit_vec(4, 0)]).astype(np.float32))
        store.clear()
        self.assertEqual(len(store), 0)
        self.assertEqual(store._chunks, [])
        self.assertEqual(store._chunk_ids, [])
        self.assertEqual(store.search(unit_vec(4, 0), top_k=1), [])

    def test_clear_then_rebuild(self):
        store = FaissVectorStore(4)
        store.build([make_chunk(0)], np.vstack([unit_vec(4, 0)]).astype(np.float32))
        store.clear()
        chunks = [make_chunk(1), make_chunk(2)]
        store.build(chunks, np.vstack([unit_vec(4, 1), unit_vec(4, 2)]).astype(np.float32))
        self.assertEqual(len(store), 2)
        self.assertEqual(store.search(unit_vec(4, 2), top_k=1)[0].chunk, chunks[1])

    # ---------- 边界行为 ----------

    def test_build_empty_ok(self):
        store = FaissVectorStore()
        store.build([], np.zeros((0, 512), dtype=np.float32))
        self.assertEqual(len(store), 0)
        self.assertEqual(store._chunks, [])
        self.assertEqual(store._chunk_ids, [])

    def test_build_invalid_empty_matrix_rejected(self):
        store = FaissVectorStore()
        with self.assertRaises(ValueError):
            store.build([], np.zeros((0, 511), dtype=np.float32))
        with self.assertRaises(ValueError):
            store.build([], np.zeros((0,), dtype=np.float32))
        with self.assertRaises(ValueError):
            store.build([], np.zeros((0, 512), dtype=np.float64))

    def test_search_empty_index(self):
        store = FaissVectorStore()
        store.build([], np.zeros((0, 512), dtype=np.float32))
        self.assertEqual(store.search(unit_vec(512, 0), top_k=5), [])

    def test_top_k_greater_than_size_clamped(self):
        store = FaissVectorStore(4)
        chunks = [make_chunk(0), make_chunk(1)]
        store.build(chunks, np.vstack([unit_vec(4, 0), unit_vec(4, 1)]).astype(np.float32))
        results = store.search(unit_vec(4, 0), top_k=10)
        self.assertEqual(len(results), 2)
        self.assertTrue(all(r.chunk in chunks for r in results))

    def test_invalid_top_k(self):
        store = FaissVectorStore(4)
        store.build([make_chunk(0)], np.vstack([unit_vec(4, 0)]).astype(np.float32))
        for bad in (0, -1, 1.5, "5", True):
            with self.assertRaises(ValueError):
                store.search(unit_vec(4, 0), top_k=bad)

    def test_chunks_not_list(self):
        store = FaissVectorStore(4)
        with self.assertRaises(TypeError):
            store.build("not a list", np.zeros((1, 4), dtype=np.float32))

    def test_element_not_chunk(self):
        store = FaissVectorStore(4)
        with self.assertRaises(TypeError):
            store.build([make_chunk(0), "not a chunk"], np.zeros((2, 4), dtype=np.float32))

    def test_embeddings_not_ndarray(self):
        store = FaissVectorStore(4)
        with self.assertRaises(TypeError):
            store.build([make_chunk(0)], [[1.0, 0.0, 0.0, 0.0]])

    def test_embeddings_not_2d(self):
        store = FaissVectorStore(4)
        with self.assertRaises(ValueError):
            store.build([make_chunk(0)], np.zeros(4, dtype=np.float32))
        with self.assertRaises(ValueError):
            store.build([make_chunk(0)], np.zeros((1, 4, 1), dtype=np.float32))

    def test_row_count_mismatch(self):
        store = FaissVectorStore(4)
        chunks = [make_chunk(0), make_chunk(1)]
        with self.assertRaises(ValueError):
            store.build(chunks, np.zeros((3, 4), dtype=np.float32))

    def test_dimension_mismatch(self):
        store = FaissVectorStore(4)
        with self.assertRaises(ValueError):
            store.build([make_chunk(0)], np.zeros((1, 511), dtype=np.float32))

    def test_dtype_not_float32(self):
        store = FaissVectorStore(4)
        with self.assertRaises(ValueError):
            store.build([make_chunk(0)], np.zeros((1, 4), dtype=np.float64))
        with self.assertRaises(ValueError):
            store.build([make_chunk(0)], np.zeros((1, 4), dtype=np.int32))

    def test_nan_inf_embeddings(self):
        store = FaissVectorStore(4)
        with self.assertRaises(ValueError):
            store.build([make_chunk(0)], np.array([[np.nan, 0, 0, 0]], dtype=np.float32))
        with self.assertRaises(ValueError):
            store.build([make_chunk(0)], np.array([[np.inf, 0, 0, 0]], dtype=np.float32))

    def test_unnormalized_embeddings_rejected(self):
        store = FaissVectorStore(4)
        with self.assertRaises(ValueError):
            store.build([make_chunk(0)], (unit_vec(4, 0) * 2.0).reshape(1, -1))
        with self.assertRaises(ValueError):
            store.build([make_chunk(0)], (unit_vec(4, 0) * 0.999).reshape(1, -1))

    def test_tiny_normalization_error_within_tolerance_accepted(self):
        store = FaissVectorStore(4)
        vector = (unit_vec(4, 0) * 1.000002).astype(np.float32).reshape(1, -1)
        store.build([make_chunk(0)], vector)  # |norm-1| ≈ 2e-6 <= 1e-5
        self.assertEqual(len(store), 1)

    def test_query_shape_invalid(self):
        store = FaissVectorStore(4)
        store.build([make_chunk(0)], np.vstack([unit_vec(4, 0)]).astype(np.float32))
        for bad in (unit_vec(4, 0)[:3], np.zeros((2, 4), dtype=np.float32), np.zeros((1, 1, 4), dtype=np.float32)):
            with self.assertRaises(ValueError):
                store.search(bad, top_k=1)

    def test_query_dtype_invalid(self):
        store = FaissVectorStore(4)
        store.build([make_chunk(0)], np.vstack([unit_vec(4, 0)]).astype(np.float32))
        with self.assertRaises(ValueError):
            store.search(unit_vec(4, 0).astype(np.float64), top_k=1)

    def test_query_nan_inf(self):
        store = FaissVectorStore(4)
        store.build([make_chunk(0)], np.vstack([unit_vec(4, 0)]).astype(np.float32))
        with self.assertRaises(ValueError):
            store.search(np.array([np.nan, 0, 0, 0], dtype=np.float32), top_k=1)
        with self.assertRaises(ValueError):
            store.search(np.array([np.inf, 0, 0, 0], dtype=np.float32), top_k=1)

    def test_query_unnormalized(self):
        store = FaissVectorStore(4)
        store.build([make_chunk(0)], np.vstack([unit_vec(4, 0)]).astype(np.float32))
        with self.assertRaises(ValueError):
            store.search((unit_vec(4, 0) * 2.0).astype(np.float32), top_k=1)

    def test_query_not_ndarray(self):
        store = FaissVectorStore(4)
        store.build([make_chunk(0)], np.vstack([unit_vec(4, 0)]).astype(np.float32))
        with self.assertRaises(TypeError):
            store.search([1.0, 0.0, 0.0, 0.0], top_k=1)

    def test_invalid_dimension(self):
        for bad in (0, -1, 1.5, True, "512"):
            with self.assertRaises(ValueError):
                FaissVectorStore(dimension=bad)

    def test_identical_vectors_tie(self):
        store = FaissVectorStore(4)
        chunks = [make_chunk(0), make_chunk(1)]
        store.build(chunks, np.vstack([unit_vec(4, 0), unit_vec(4, 0)]).astype(np.float32))
        results = store.search(unit_vec(4, 0), top_k=2)
        self.assertEqual(len(results), 2)
        self.assertEqual({id(r.chunk) for r in results}, {id(chunks[0]), id(chunks[1])})
        self.assertAlmostEqual(results[0].score, results[1].score, places=6)

    def test_delete_free_after_clear(self):
        store = FaissVectorStore(4)
        store.build([make_chunk(0)], np.vstack([unit_vec(4, 0)]).astype(np.float32))
        store.clear()
        self.assertEqual(len(store), 0)
        store.build([], np.zeros((0, 4), dtype=np.float32))
        self.assertEqual(store.search(unit_vec(4, 0), top_k=1), [])


if __name__ == "__main__":
    unittest.main()
