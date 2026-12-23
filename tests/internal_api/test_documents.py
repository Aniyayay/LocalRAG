"""内部 AI 服务：文档处理封装与索引构建测试。"""

from __future__ import annotations

import unittest
import uuid
from pathlib import Path

from backend.chunking import Chunk
from backend.hybrid_retriever import HybridSearchResult
from backend.internal_api.processing import (
    DEFAULT_CHUNK_SIZE,
    DEFAULT_OVERLAP,
    SUPPORTED_EXTENSIONS,
    parse_document,
    process_document,
)
from backend.internal_api.service import InternalAIService
from backend.parsers.base import UnsupportedFormatError

TMP_ROOT = Path(".tmp") / "test-internal-api"


class ProcessingTest(unittest.TestCase):
    """parse_document / process_document 复用现有 Parser 与 Chunking。"""

    @classmethod
    def setUpClass(cls) -> None:
        cls.run_dir = TMP_ROOT / uuid.uuid4().hex
        cls.run_dir.mkdir(parents=True, exist_ok=True)
        cls.txt_path = cls.run_dir / "sample.txt"
        cls.txt_path.write_text(
            "青岚测试研究所成立于2007年，位于虚构城市云溪市。\n"
            "研究所的食堂每周三供应红豆汤。\n"
            "图书馆周末开放时间为9点到17点。\n",
            encoding="utf-8",
        )

    def test_default_params_match_phase2(self) -> None:
        self.assertEqual(DEFAULT_CHUNK_SIZE, 256)
        self.assertEqual(DEFAULT_OVERLAP, 48)

    def test_supported_extensions(self) -> None:
        self.assertEqual(SUPPORTED_EXTENSIONS, frozenset({".pdf", ".docx", ".txt"}))

    def test_parse_document_dispatch(self) -> None:
        document = parse_document(self.txt_path)
        self.assertEqual(document.file_type, "txt")
        self.assertEqual(document.page_count, 1)

    def test_process_document_preserves_chunk_fields(self) -> None:
        document, chunks = process_document(self.txt_path, "doc-test-1")
        self.assertEqual(document.file_type, "txt")
        self.assertEqual(document.page_count, 1)
        self.assertGreater(len(chunks), 0)
        for index, chunk in enumerate(chunks):
            self.assertIsInstance(chunk, Chunk)
            self.assertEqual(chunk.chunk_id, f"doc-test-1:{index:05d}")
            self.assertEqual(chunk.document_id, "doc-test-1")
            self.assertEqual(chunk.chunk_index, index)
            self.assertEqual(chunk.source_file, "sample.txt")
            self.assertEqual(chunk.source_type, "txt")
            self.assertEqual(chunk.page_number, 1)
        first = chunks[0]
        # chunking 会对换行做规范化（\r\n → \n），偏移基于规范化后的文本
        normalized = document.text.replace("\r\n", "\n").replace("\r", "\n")
        self.assertEqual(first.text, normalized[first.start_offset:first.end_offset])
        self.assertTrue(any("2007" in chunk.text for chunk in chunks))

    def test_unsupported_extension_raises(self) -> None:
        bad = self.run_dir / "sample.md"
        bad.write_text("x", encoding="utf-8")
        with self.assertRaises(UnsupportedFormatError):
            process_document(bad, "doc-bad")


class BuildIndexTest(unittest.TestCase):
    """InternalAIService.build_index 用现有模块构建 FAISS + BM25 + Hybrid。"""

    @classmethod
    def setUpClass(cls) -> None:
        cls.run_dir = TMP_ROOT / uuid.uuid4().hex
        cls.run_dir.mkdir(parents=True, exist_ok=True)
        cls.txt_path = cls.run_dir / "sample.txt"
        cls.txt_path.write_text(
            "青岚测试研究所成立于2007年。\n研究所的食堂每周三供应红豆汤。\n",
            encoding="utf-8",
        )
        cls.service = InternalAIService(
            ollama_base_url="http://127.0.0.1:1",
            ollama_version_timeout=0.5,
        )
        cls.service.startup()
        _, cls.chunks = process_document(cls.txt_path, "doc-build")

    def test_build_index_updates_status(self) -> None:
        status = self.service.build_index(self.chunks)
        self.assertEqual(status["document_count"], 1)
        self.assertEqual(status["chunk_count"], len(self.chunks))
        self.assertTrue(status["faiss_ready"])
        self.assertTrue(status["bm25_ready"])
        self.assertIsNotNone(self.service.hybrid_retriever)

    def test_health_reports_index_counts(self) -> None:
        self.service.build_index(self.chunks)
        health = self.service.health()
        self.assertEqual(health["index"]["document_count"], 1)
        self.assertEqual(health["index"]["chunk_count"], len(self.chunks))

    def test_index_is_queryable(self) -> None:
        self.service.build_index(self.chunks)
        query = "研究所是哪一年成立的？"
        embedding = self.service.embedder.embed([query])[0]
        results = self.service.hybrid_retriever.search(query, embedding, top_k=2)
        self.assertGreater(len(results), 0)
        for result in results:
            self.assertIsInstance(result, HybridSearchResult)
            self.assertIsInstance(result.chunk, Chunk)

    def test_build_empty_index_resets_status(self) -> None:
        self.service.build_index([])
        status = self.service.index_status()
        self.assertEqual(status["document_count"], 0)
        self.assertEqual(status["chunk_count"], 0)
        self.assertFalse(status["faiss_ready"])
        self.assertFalse(status["bm25_ready"])


if __name__ == "__main__":
    unittest.main()
