"""内部 AI 服务：索引 upsert / 删除 / 全量重建 / 状态接口测试。"""

from __future__ import annotations

import base64
import unittest
from unittest import mock

import numpy as np
import requests

from backend.internal_api import service as service_module
from backend.internal_api.app import create_app
from backend.internal_api.service import EMBEDDING_DIM, InternalAIService
from tests.internal_api.support import UvicornTestServer


def _vector(seed: int) -> np.ndarray:
    rng = np.random.default_rng(seed)
    vector = rng.normal(size=EMBEDDING_DIM).astype(np.float32)
    vector /= np.linalg.norm(vector)
    return vector


def _b64(vector: np.ndarray) -> str:
    return base64.b64encode(vector.astype("<f4").tobytes()).decode("ascii")


def _chunk(document_id: str, index: int, seed: int = 0, text: str = "测试内容") -> dict:
    return {
        "chunk_id": f"{document_id}:{index:05d}",
        "chunk_index": index,
        "text": text,
        "source_file": "t.txt",
        "source_type": "txt",
        "page_number": 1,
        "start_offset": 0,
        "end_offset": len(text),
        "metadata": {},
        "embedding_base64": _b64(_vector(seed + index)),
    }


def _document(document_id: str, count: int, seed: int = 0) -> dict:
    return {
        "document_id": document_id,
        "chunks": [_chunk(document_id, index, seed) for index in range(count)],
    }


class FailingFaiss:
    def __init__(self, *args, **kwargs) -> None:
        pass

    def build(self, *args, **kwargs) -> None:
        raise RuntimeError("模拟 FAISS 构建失败")


class FailingBm25:
    def __init__(self, *args, **kwargs) -> None:
        pass

    def build(self, *args, **kwargs) -> None:
        raise RuntimeError("模拟 BM25 构建失败")


class IndexRouteTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.service = InternalAIService(
            ollama_base_url="http://127.0.0.1:1", ollama_version_timeout=0.5
        )
        cls.server = UvicornTestServer(create_app(cls.service)).start()

    @classmethod
    def tearDownClass(cls) -> None:
        cls.server.stop()

    def setUp(self) -> None:
        # 每个测试前重建为空索引，保证测试之间互不影响
        response = requests.post(
            self.server.base_url + "/internal/index/rebuild",
            json={"documents": []},
            timeout=60,
        )
        self.assertEqual(response.status_code, 200, response.text)

    def _post(self, path: str, payload: dict) -> requests.Response:
        return requests.post(self.server.base_url + path, json=payload, timeout=60)

    def _status(self) -> dict:
        response = requests.get(self.server.base_url + "/internal/index/status", timeout=30)
        self.assertEqual(response.status_code, 200)
        return response.json()

    def test_upsert_first_document(self) -> None:
        response = self._post("/internal/index/documents", _document("doc-a", 2))
        self.assertEqual(response.status_code, 200, response.text)
        body = response.json()
        self.assertEqual(body["chunk_count"], 2)
        status = body["index"]
        self.assertEqual(status["document_count"], 1)
        self.assertEqual(status["chunk_count"], 2)
        self.assertTrue(status["faiss_ready"])
        self.assertTrue(status["bm25_ready"])
        self.assertTrue(status["index_built"])

    def test_upsert_same_document_is_idempotent(self) -> None:
        self.assertEqual(
            self._post("/internal/index/documents", _document("doc-a", 2)).status_code, 200
        )
        self.assertEqual(
            self._post("/internal/index/documents", _document("doc-a", 2)).status_code, 200
        )
        status = self._status()
        self.assertEqual(status["document_count"], 1)
        self.assertEqual(status["chunk_count"], 2)

    def test_upsert_replaces_only_target_document(self) -> None:
        self._post("/internal/index/documents", _document("doc-a", 2))
        self._post("/internal/index/documents", _document("doc-b", 3))
        response = self._post("/internal/index/documents", _document("doc-a", 1))
        self.assertEqual(response.status_code, 200, response.text)
        status = self._status()
        self.assertEqual(status["document_count"], 2)
        self.assertEqual(status["chunk_count"], 4)  # 1 (doc-a) + 3 (doc-b)

        deleted = requests.delete(
            self.server.base_url + "/internal/index/documents/doc-b", timeout=30
        )
        self.assertEqual(deleted.status_code, 200)
        self.assertTrue(deleted.json()["deleted"])
        self.assertEqual(self._status()["chunk_count"], 1)  # doc-b 数据未被错误影响/残留

    def test_invalid_embedding_length_rejected(self) -> None:
        payload = _document("doc-a", 1)
        payload["chunks"][0]["embedding_base64"] = base64.b64encode(b"\x00" * 1024).decode()
        response = self._post("/internal/index/documents", payload)
        self.assertEqual(response.status_code, 422, response.text)
        self.assertEqual(self._status()["document_count"], 0)

    def test_non_normalized_embedding_rejected(self) -> None:
        payload = _document("doc-a", 1)
        payload["chunks"][0]["embedding_base64"] = _b64(_vector(0) * 2.0)
        response = self._post("/internal/index/documents", payload)
        self.assertEqual(response.status_code, 422, response.text)
        self.assertEqual(self._status()["chunk_count"], 0)

    def test_duplicate_chunk_id_rejected(self) -> None:
        payload = _document("doc-a", 1)
        payload["chunks"].append(dict(payload["chunks"][0]))
        response = self._post("/internal/index/documents", payload)
        self.assertEqual(response.status_code, 422, response.text)

    def test_faiss_failure_preserves_old_index(self) -> None:
        self._post("/internal/index/documents", _document("doc-a", 2))
        with mock.patch.object(service_module, "FaissVectorStore", FailingFaiss):
            response = self._post("/internal/index/documents", _document("doc-a", 3))
        self.assertEqual(response.status_code, 500, response.text)
        status = self._status()
        self.assertEqual(status["document_count"], 1)
        self.assertEqual(status["chunk_count"], 2)

    def test_bm25_failure_preserves_old_index(self) -> None:
        self._post("/internal/index/documents", _document("doc-a", 2))
        with mock.patch.object(service_module, "BM25Retriever", FailingBm25):
            response = self._post("/internal/index/documents", _document("doc-a", 3))
        self.assertEqual(response.status_code, 500, response.text)
        self.assertEqual(self._status()["chunk_count"], 2)

    def test_delete_document_and_idempotent(self) -> None:
        self._post("/internal/index/documents", _document("doc-a", 2))
        self._post("/internal/index/documents", _document("doc-b", 2))
        first = requests.delete(self.server.base_url + "/internal/index/documents/doc-a", timeout=30)
        self.assertEqual(first.status_code, 200)
        self.assertTrue(first.json()["deleted"])
        self.assertEqual(self._status()["document_count"], 1)
        second = requests.delete(self.server.base_url + "/internal/index/documents/doc-a", timeout=30)
        self.assertEqual(second.status_code, 200)
        self.assertFalse(second.json()["deleted"])
        self.assertEqual(self._status()["document_count"], 1)
        self.assertEqual(self._status()["chunk_count"], 2)

    def test_delete_failure_preserves_index(self) -> None:
        self._post("/internal/index/documents", _document("doc-a", 2))
        with mock.patch.object(service_module, "BM25Retriever", FailingBm25):
            response = requests.delete(
                self.server.base_url + "/internal/index/documents/doc-a", timeout=30
            )
        self.assertEqual(response.status_code, 500, response.text)
        self.assertEqual(self._status()["document_count"], 1)

    def test_rebuild_multiple_documents(self) -> None:
        self._post("/internal/index/documents", _document("doc-a", 1))
        response = self._post(
            "/internal/index/rebuild",
            {"documents": [_document("doc-a", 2), _document("doc-b", 3)]},
        )
        self.assertEqual(response.status_code, 200, response.text)
        body = response.json()
        self.assertEqual(body["document_count"], 2)
        self.assertEqual(body["chunk_count"], 5)
        status = self._status()
        self.assertEqual(status["document_count"], 2)
        self.assertEqual(status["chunk_count"], 5)

    def test_rebuild_empty_collection(self) -> None:
        self._post("/internal/index/documents", _document("doc-a", 2))
        response = self._post("/internal/index/rebuild", {"documents": []})
        self.assertEqual(response.status_code, 200, response.text)
        status = self._status()
        self.assertEqual(status["document_count"], 0)
        self.assertEqual(status["chunk_count"], 0)
        self.assertFalse(status["faiss_ready"])
        self.assertFalse(status["bm25_ready"])
        self.assertTrue(status["index_built"])

    def test_rebuild_invalid_input_rejected(self) -> None:
        payload = {"documents": [{"document_id": "doc-x", "chunks": [{"chunk_id": "doc-x:00000"}]}]}
        response = self._post("/internal/index/rebuild", payload)
        self.assertEqual(response.status_code, 422, response.text)

    def test_rebuild_failure_preserves_old_index(self) -> None:
        self._post("/internal/index/documents", _document("doc-a", 2))
        with mock.patch.object(service_module, "BM25Retriever", FailingBm25):
            response = self._post(
                "/internal/index/rebuild", {"documents": [_document("doc-b", 3)]}
            )
        self.assertEqual(response.status_code, 500, response.text)
        status = self._status()
        self.assertEqual(status["document_count"], 1)
        self.assertEqual(status["chunk_count"], 2)


class StatusModelNotReadyTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        def failing_factory():
            raise RuntimeError("模拟模型加载失败")

        cls.service = InternalAIService(
            embedder_factory=failing_factory,
            ollama_base_url="http://127.0.0.1:1",
            ollama_version_timeout=0.5,
        )
        cls.server = UvicornTestServer(create_app(cls.service)).start()

    @classmethod
    def tearDownClass(cls) -> None:
        cls.server.stop()

    def test_status_reports_model_not_loaded(self) -> None:
        response = requests.get(self.server.base_url + "/internal/index/status", timeout=30)
        self.assertEqual(response.status_code, 200)
        status = response.json()
        self.assertFalse(status["embedding_loaded"])
        self.assertEqual(status["document_count"], 0)
        self.assertEqual(status["chunk_count"], 0)
        self.assertFalse(status["faiss_ready"])
        self.assertFalse(status["index_built"])


if __name__ == "__main__":
    unittest.main()
