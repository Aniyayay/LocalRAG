"""内部 AI 服务：应用导入、健康检查与 Ollama 不可达行为测试。"""

from __future__ import annotations

import unittest

import requests

from backend.internal_api.app import app as default_app
from backend.internal_api.app import create_app
from backend.internal_api.service import InternalAIService
from tests.internal_api.support import UvicornTestServer

HEALTH_PATH = "/internal/health"


class HealthRouteTest(unittest.TestCase):
    """真实启动本阶段 uvicorn（随机空闲端口），验证健康检查结构。"""

    @classmethod
    def setUpClass(cls) -> None:
        cls.service = InternalAIService(
            ollama_base_url="http://127.0.0.1:1",  # 指向不可达端口，保证 Ollama 探测确定性失败
            ollama_version_timeout=0.5,
        )
        cls.server = UvicornTestServer(create_app(cls.service)).start()

    @classmethod
    def tearDownClass(cls) -> None:
        cls.server.stop()

    def _get_health(self) -> requests.Response:
        return requests.get(self.server.base_url + HEALTH_PATH, timeout=10)

    def test_health_returns_expected_structure(self) -> None:
        response = self._get_health()
        self.assertEqual(response.status_code, 200)
        data = response.json()
        self.assertEqual(data["service"]["name"], "localrag-internal-ai")
        self.assertTrue(data["embedding"]["loaded"])
        self.assertIsNone(data["embedding"]["error"])
        self.assertEqual(data["index"]["document_count"], 0)
        self.assertEqual(data["index"]["chunk_count"], 0)
        self.assertFalse(data["index"]["faiss_ready"])
        self.assertFalse(data["index"]["bm25_ready"])

    def test_health_marks_ollama_unreachable_without_failing(self) -> None:
        data = self._get_health().json()
        self.assertFalse(data["ollama"]["reachable"])
        self.assertIsNone(data["ollama"]["version"])
        self.assertIn("error", data["ollama"])
        self.assertEqual(data["status"], "degraded")

    def test_health_is_repeatable(self) -> None:
        first = self._get_health()
        second = self._get_health()
        self.assertEqual(first.status_code, 200)
        self.assertEqual(second.status_code, 200)
        self.assertEqual(first.json()["index"], second.json()["index"])


class ModelInitFailureTest(unittest.TestCase):
    """模型初始化失败必须如实报告状态，不能伪装为正常。"""

    @classmethod
    def setUpClass(cls) -> None:
        def failing_factory() -> object:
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

    def test_model_failure_is_reported_not_hidden(self) -> None:
        response = requests.get(self.server.base_url + HEALTH_PATH, timeout=10)
        self.assertEqual(response.status_code, 200)
        data = response.json()
        self.assertFalse(data["embedding"]["loaded"])
        self.assertIn("模拟模型加载失败", data["embedding"]["error"])
        self.assertEqual(data["status"], "degraded")

    def test_embedder_property_raises_when_model_missing(self) -> None:
        with self.assertRaises(RuntimeError):
            _ = self.service.embedder

    def test_build_index_fails_when_model_missing(self) -> None:
        from backend.chunking import Chunk

        chunk = Chunk(
            chunk_id="doc:00000",
            document_id="doc",
            chunk_index=0,
            text="测试文本",
            source_file="t.txt",
            source_type="txt",
            page_number=1,
            start_offset=0,
            end_offset=4,
        )
        with self.assertRaises(RuntimeError):
            self.service.build_index([chunk])


class AppImportTest(unittest.TestCase):
    """默认应用可导入且是 FastAPI 实例。"""

    def test_default_app_is_fastapi_app(self) -> None:
        from fastapi import FastAPI

        self.assertIsInstance(default_app, FastAPI)
        self.assertEqual(default_app.title, "localrag-internal-ai")
        self.assertIsNotNone(default_app.state.service)


if __name__ == "__main__":
    unittest.main()
