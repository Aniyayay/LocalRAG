"""BM25 关键词检索模块单元测试。

全部使用确定性内存样本，不依赖网络、外部模型或随机排序。
"""

import unittest

from backend.bm25_retriever import BM25Retriever, _tokenize
from backend.chunking import Chunk
from backend.vector_store import SearchResult


def make_chunk(index, text, chunk_id=None, doc_id="doc"):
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


class TokenizerTests(unittest.TestCase):
    def test_tokenize_chinese(self):
        tokens = _tokenize("本地知识库检索增强生成系统")
        for word in ("本地", "知识库", "检索", "增强", "生成", "系统"):
            self.assertIn(word, tokens)

    def test_tokenize_mixed(self):
        tokens = _tokenize("使用 Python 调用 FAISS")
        self.assertIn("使用", tokens)
        self.assertIn("调用", tokens)
        self.assertIn("python", tokens)
        self.assertIn("faiss", tokens)

    def test_tokenize_case_fold(self):
        self.assertEqual(_tokenize("Python FAISS RAG"), ["python", "faiss", "rag"])

    def test_tokenize_http_404(self):
        self.assertEqual(_tokenize("HTTP 404"), ["http", "404"])

    def test_tokenize_dunder_init(self):
        self.assertEqual(_tokenize("__init__"), ["init"])

    def test_tokenize_class_name(self):
        self.assertEqual(_tokenize("class_name"), ["class", "name"])

    def test_tokenize_hyphen_version(self):
        self.assertEqual(_tokenize("BGE-small-zh-v1.5"), ["bge", "small", "zh", "v1.5"])

    def test_tokenize_url(self):
        tokens = _tokenize("https://example.com/a/b?c=1&d=2")
        for part in ("https", "example", "com", "a", "b", "c", "1", "d", "2"):
            self.assertIn(part, tokens)
        for token in tokens:
            self.assertTrue(token.isalnum() or all("\u4e00" <= ch <= "\u9fff" for ch in token))

    def test_tokenize_numbers(self):
        tokens = _tokenize("45.6% 3.2ms 2026-12-06")
        for part in ("45.6%", "3.2", "ms", "2026", "12", "06"):
            self.assertIn(part, tokens)

    def test_tokenize_punct_only(self):
        self.assertEqual(_tokenize("，。！？；"), [])

    def test_tokenize_empty_and_whitespace(self):
        self.assertEqual(_tokenize(""), [])
        self.assertEqual(_tokenize("   "), [])


class BuildTests(unittest.TestCase):
    def test_initial_state(self):
        retriever = BM25Retriever()
        self.assertEqual(len(retriever), 0)
        self.assertEqual(retriever._chunks, [])
        self.assertEqual(retriever._chunk_ids, [])
        self.assertEqual(retriever._tokenized_corpus, [])
        self.assertIsNone(retriever._bm25)
        self.assertEqual(retriever.search("查询"), [])

    def test_build_ok(self):
        retriever = BM25Retriever()
        chunks = [
            make_chunk(0, "Python 是编程语言。"),
            make_chunk(1, "FAISS 是向量检索库。"),
            make_chunk(2, "jieba 是中文分词库。"),
        ]
        retriever.build(chunks)
        self.assertEqual(len(retriever), 3)
        self.assertEqual(retriever._chunk_ids, [c.chunk_id for c in chunks])
        self.assertTrue(all(retriever._tokenized_corpus))

    def test_chunk_order_preserved(self):
        retriever = BM25Retriever()
        chunks = [make_chunk(0, "甲"), make_chunk(1, "乙"), make_chunk(2, "丙")]
        retriever.build(chunks)
        self.assertEqual(len(retriever._chunks), 3)
        for expected, actual in zip(chunks, retriever._chunks):
            self.assertIs(expected, actual)

    def test_original_chunk_returned(self):
        retriever = BM25Retriever()
        chunks = [
            make_chunk(0, "Python 是一门语言。"),
            make_chunk(1, "FAISS 是向量库。"),
            make_chunk(2, "jieba 是分词库。"),
        ]
        retriever.build(chunks)
        results = retriever.search("python", top_k=5)
        self.assertTrue(results)
        self.assertIsInstance(results[0], SearchResult)
        self.assertIs(results[0].chunk, chunks[0])

    def test_blank_chunk_mapping(self):
        retriever = BM25Retriever()
        blank, content = make_chunk(0, ""), make_chunk(1, "python 语言")
        retriever.build([blank, content, make_chunk(2, "jieba 分词")])
        self.assertEqual(len(retriever), 3)
        self.assertEqual(retriever._tokenized_corpus[0], [])
        results = retriever.search("python", top_k=5)
        self.assertEqual(len(results), 1)
        self.assertIs(results[0].chunk, content)

    def test_all_blank_corpus(self):
        retriever = BM25Retriever()
        retriever.build([make_chunk(0, ""), make_chunk(1, "   ")])
        self.assertEqual(len(retriever), 2)
        self.assertIsNone(retriever._bm25)
        self.assertEqual(retriever.search("python"), [])

    def test_empty_chunks_list(self):
        retriever = BM25Retriever()
        retriever.build([])
        self.assertEqual(len(retriever), 0)
        self.assertIsNone(retriever._bm25)
        self.assertEqual(retriever.search("python"), [])

    def test_duplicate_chunk_id_rejected(self):
        retriever = BM25Retriever()
        chunks = [make_chunk(0, "内容甲", chunk_id="dup:00000"), make_chunk(1, "内容乙", chunk_id="dup:00000")]
        with self.assertRaises(ValueError) as ctx:
            retriever.build(chunks)
        self.assertIn("dup:00000", str(ctx.exception))
        self.assertEqual(len(retriever), 0)

    def test_build_type_errors(self):
        retriever = BM25Retriever()
        with self.assertRaises(TypeError):
            retriever.build("not a list")
        with self.assertRaises(TypeError) as ctx:
            retriever.build([make_chunk(0, "内容"), "not a chunk"])
        self.assertIn("chunks[1]", str(ctx.exception))


class SearchTests(unittest.TestCase):
    def setUp(self):
        self.retriever = BM25Retriever()
        self.chunks = [
            make_chunk(0, "Python 是一门编程语言，常用于数据处理。"),
            make_chunk(1, "FAISS 是向量检索库，支持精确内积检索。"),
            make_chunk(2, "jieba 是中文分词库，支持自定义词典。"),
            make_chunk(3, "BGE 是中文向量模型，输出 512 维向量。"),
        ]
        self.retriever.build(self.chunks)

    def test_chinese_keyword_hit(self):
        results = self.retriever.search("向量检索", top_k=5)
        self.assertTrue(results)
        self.assertIs(results[0].chunk, self.chunks[1])

    def test_english_keyword_hit(self):
        results = self.retriever.search("FAISS", top_k=5)
        self.assertTrue(results)
        self.assertIs(results[0].chunk, self.chunks[1])

    def test_mixed_query_hit(self):
        results = self.retriever.search("python faiss", top_k=5)
        self.assertGreaterEqual(len(results), 2)
        self.assertIn(self.chunks[0], [r.chunk for r in results])

    def test_sorted_desc(self):
        scores = [r.score for r in self.retriever.search("向量 检索 python", top_k=5)]
        self.assertEqual(scores, sorted(scores, reverse=True))

    def test_score_is_float(self):
        result = self.retriever.search("FAISS", top_k=1)[0]
        self.assertIsInstance(result.score, float)

    def test_top_k_truncate(self):
        self.assertEqual(len(self.retriever.search("向量 检索 python", top_k=1)), 1)

    def test_top_k_greater_than_size(self):
        results = self.retriever.search("向量 检索 python", top_k=100)
        self.assertLessEqual(len(results), len(self.chunks))

    def test_invalid_top_k(self):
        for bad in (0, -1, 1.5, "5", True):
            with self.assertRaises(ValueError):
                self.retriever.search("python", top_k=bad)

    def test_query_not_str(self):
        for bad in (123, None, ["python"]):
            with self.assertRaises(TypeError):
                self.retriever.search(bad)

    def test_empty_query(self):
        self.assertEqual(self.retriever.search(""), [])

    def test_punct_query(self):
        self.assertEqual(self.retriever.search("，。！？"), [])

    def test_no_match_query(self):
        self.assertEqual(self.retriever.search("完全不存在的词汇xyz"), [])


class EdgeCaseTests(unittest.TestCase):
    def test_negative_scores_kept(self):
        retriever = BM25Retriever()
        chunks = [make_chunk(0, "python 语言"), make_chunk(1, "python 库")]
        retriever.build(chunks)
        results = retriever.search("python", top_k=5)
        self.assertEqual(len(results), 2)
        self.assertTrue(all(r.score < 0 for r in results))

    def test_zero_idf_hit_is_returned(self):
        # 2 文档中 1 篇含 python：df = N/2 → rank-bm25 的 IDF 恰为 0 → 原始分数 0
        retriever = BM25Retriever()
        chunk_a = make_chunk(0, "python 入门", doc_id="a")
        chunk_b = make_chunk(1, "其他内容", doc_id="b")
        retriever.build([chunk_a, chunk_b])
        raw_scores = [float(score) for score in retriever._bm25.get_scores(_tokenize("python"))]
        self.assertEqual(raw_scores, [0.0, 0.0])
        results = retriever.search("python", top_k=5)
        self.assertEqual(len(results), 1)
        self.assertIs(results[0].chunk, chunk_a)
        self.assertEqual(results[0].score, 0.0)  # 保留原始 0 分，不提升

    def test_unknown_query_returns_empty(self):
        retriever = BM25Retriever()
        retriever.build([make_chunk(0, "python 入门", doc_id="a"), make_chunk(1, "其他内容", doc_id="b")])
        self.assertEqual(retriever.search("xyznonexistent"), [])

    def test_positive_scores_kept_and_ordered(self):
        # 5 文档、python 出现在 2 篇（df < N/2）→ 正分；tf 更高的文档排前
        retriever = BM25Retriever()
        chunks = [
            make_chunk(0, "python python 教程"),
            make_chunk(1, "python 入门"),
            make_chunk(2, "苹果 香蕉"),
            make_chunk(3, "橙子 葡萄"),
            make_chunk(4, "西瓜 芒果"),
        ]
        retriever.build(chunks)
        results = retriever.search("python", top_k=5)
        self.assertEqual([r.chunk for r in results], [chunks[0], chunks[1]])
        self.assertGreater(results[0].score, 0)
        self.assertGreater(results[1].score, 0)
        self.assertEqual([r.score for r in results], sorted([r.score for r in results], reverse=True))

    def test_zero_score_tie_stable_order(self):
        # 4 文档、alpha 出现在 2 篇（df == N/2）→ 两篇原始分数均为 0，按原序号稳定排序
        retriever = BM25Retriever()
        chunks = [
            make_chunk(0, "alpha 一"),
            make_chunk(1, "alpha 二"),
            make_chunk(2, "beta 无关"),
            make_chunk(3, "gamma 无关"),
        ]
        retriever.build(chunks)
        results = retriever.search("alpha", top_k=5)
        self.assertEqual([r.chunk for r in results], [chunks[0], chunks[1]])
        self.assertEqual([r.score for r in results], [0.0, 0.0])

    def test_multi_token_partial_match(self):
        # 多关键词查询：只命中其中一个查询 token 的文档也应返回，完全无交集的排除
        retriever = BM25Retriever()
        chunks = [
            make_chunk(0, "python 语言"),
            make_chunk(1, "apple 苹果"),
            make_chunk(2, "无关内容"),
        ]
        retriever.build(chunks)
        results = retriever.search("python apple", top_k=5)
        self.assertEqual(len(results), 2)
        self.assertEqual({id(r.chunk) for r in results}, {id(chunks[0]), id(chunks[1])})
        self.assertNotIn(chunks[2], [r.chunk for r in results])

    def test_same_score_stable_order(self):
        retriever = BM25Retriever()
        first, second = make_chunk(0, "苹果 香蕉"), make_chunk(1, "苹果 香蕉")
        retriever.build([first, second])
        results = retriever.search("苹果", top_k=5)
        self.assertEqual([r.chunk for r in results], [first, second])

    def test_empty_index_search(self):
        retriever = BM25Retriever()
        retriever.build([])
        self.assertEqual(retriever.search("python"), [])

    def test_mixed_empty_and_nonempty_docs(self):
        retriever = BM25Retriever()
        content = make_chunk(1, "python 入门教程")
        retriever.build([make_chunk(0, ""), content, make_chunk(2, "jieba 分词")])
        results = retriever.search("python", top_k=5)
        self.assertEqual(len(results), 1)
        self.assertIs(results[0].chunk, content)

    def test_whitespace_chunk_not_returned(self):
        retriever = BM25Retriever()
        content = make_chunk(1, "alpha beta")
        retriever.build([make_chunk(0, "  \n\t "), content, make_chunk(2, "gamma delta")])
        results = retriever.search("alpha", top_k=5)
        self.assertEqual(len(results), 1)
        self.assertIs(results[0].chunk, content)


class StateTests(unittest.TestCase):
    def _sample_chunks(self):
        return [
            make_chunk(0, "Python 语言"),
            make_chunk(1, "FAISS 向量库"),
            make_chunk(2, "jieba 分词"),
        ]

    def test_clear(self):
        retriever = BM25Retriever()
        retriever.build(self._sample_chunks())
        retriever.clear()
        self.assertEqual(len(retriever), 0)
        self.assertEqual(retriever._chunks, [])
        self.assertEqual(retriever._chunk_ids, [])
        self.assertEqual(retriever._tokenized_corpus, [])
        self.assertIsNone(retriever._bm25)
        self.assertEqual(retriever.search("python"), [])

    def test_clear_then_rebuild(self):
        retriever = BM25Retriever()
        retriever.build(self._sample_chunks())
        retriever.clear()
        chunks = [
            make_chunk(2, "jieba 分词"),
            make_chunk(3, "BGE 向量模型"),
            make_chunk(4, "无关内容"),
        ]
        retriever.build(chunks)
        self.assertEqual(len(retriever), 3)
        self.assertIs(retriever.search("jieba", top_k=1)[0].chunk, chunks[0])

    def test_rebuild_replaces_state(self):
        retriever = BM25Retriever()
        first = self._sample_chunks()
        retriever.build(first)
        second = [
            make_chunk(10, "jieba 分词", doc_id="doc2"),
            make_chunk(11, "BGE 模型", doc_id="doc2"),
            make_chunk(12, "无关内容", doc_id="doc2"),
        ]
        retriever.build(second)
        self.assertEqual(len(retriever), 3)
        self.assertEqual(retriever._chunk_ids, [c.chunk_id for c in second])
        results = retriever.search("jieba", top_k=5)
        self.assertIn(second[0], [r.chunk for r in results])
        self.assertNotIn(first[0], [r.chunk for r in results])

    def test_failed_rebuild_duplicate_keeps_old(self):
        retriever = BM25Retriever()
        chunks = self._sample_chunks()
        retriever.build(chunks)
        with self.assertRaises(ValueError):
            retriever.build([make_chunk(0, "x", chunk_id="dup:00000"), make_chunk(1, "y", chunk_id="dup:00000")])
        self.assertEqual(len(retriever), 3)
        self.assertEqual(retriever._chunk_ids, [c.chunk_id for c in chunks])
        self.assertIs(retriever.search("FAISS", top_k=1)[0].chunk, chunks[1])

    def test_failed_rebuild_type_keeps_old(self):
        retriever = BM25Retriever()
        chunks = self._sample_chunks()
        retriever.build(chunks)
        with self.assertRaises(TypeError):
            retriever.build("bad input")
        self.assertEqual(len(retriever), 3)
        self.assertEqual(retriever._chunk_ids, [c.chunk_id for c in chunks])
        self.assertIs(retriever.search("python", top_k=1)[0].chunk, chunks[0])


if __name__ == "__main__":
    unittest.main()
