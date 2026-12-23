"""PHASE 6-D-1：新增 Ollama 内部接口的路由级测试（真实 uvicorn，随机端口）。

覆盖：
- ``GET /internal/ollama/status``、``GET /internal/ollama/precheck`` 的响应结构；
- ``PUT /internal/ollama/model`` 的状态码约定：200 / 422 / 409 / 503 / 502；
- 既有 ``GET /internal/health`` 字段与语义兼容（新增字段不破坏既有键）；
- 既有 ``POST /internal/rag/answer`` 的未就绪契约未被改动。

网络访问全部由 `_ollama_http` 替身承担，不接触真实 Ollama。
"""

from __future__ import annotations

import unittest

import requests

from backend.internal_api.app import create_app
from backend.internal_api.service import InternalAIService
from backend.ollama_client import (
    OllamaHttpStatusError,
    OllamaUnreachableError,
)
from backend.ollama_config import ENV_OLLAMA_USE_PROXY, OllamaConfig
from tests.internal_api.support import UvicornTestServer
from tests.internal_api.test_ollama_state import FakeOllamaHttp

DEFAULT_CONFIG = OllamaConfig(base_url="http://127.0.0.1:11434", model="qwen2.5:7b", use_proxy=True)


def build_service(http=None, *, config: OllamaConfig | None = None, **kwargs) -> InternalAIService:
    service = InternalAIService(
        ollama_config=config if config is not None else DEFAULT_CONFIG,
        embedder_factory=lambda: object(),  # 不加载 BGE：只用于契约路径验证
        **kwargs,
    )
    if http is not None:
        service._ollama_http = http
        service._ollama_http_fake = http
    return service


class _ServerCase(unittest.TestCase):
    """共享：按需构造服务并在随机端口启动 uvicorn。"""

    service: InternalAIService
    server: UvicornTestServer

    @classmethod
    def start_with(cls, service: InternalAIService) -> None:
        cls.service = service
        cls.server = UvicornTestServer(create_app(service)).start()

    @classmethod
    def tearDownClass(cls) -> None:
        server = getattr(cls, "server", None)
        if server is not None:
            server.stop()

    def get(self, path: str) -> requests.Response:
        return requests.get(self.server.base_url + path, timeout=20)

    def put(self, path: str, payload: dict) -> requests.Response:
        return requests.put(self.server.base_url + path, json=payload, timeout=20)


class StatusRouteTests(_ServerCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.start_with(build_service(FakeOllamaHttp()))

    def test_status_ok(self) -> None:
        response = self.get("/internal/ollama/status")
        self.assertEqual(response.status_code, 200)
        data = response.json()
        self.assertEqual(data["state"], "REACHABLE")
        self.assertTrue(data["reachable"])
        self.assertEqual(data["version"], "0.40.21")
        self.assertEqual(data["selectedModel"], "qwen2.5:7b")
        self.assertTrue(data["selectedModelInstalled"])
        self.assertEqual(data["modelCount"], 2)
        self.assertEqual([m["name"] for m in data["models"]], ["qwen2.5:7b", "deepseek-r1:7b"])
        self.assertIsNone(data["reason"])
        self.assertEqual(data["config"]["baseUrl"], "http://127.0.0.1:11434")
        self.assertEqual(data["config"]["proxyMode"], "system")
        self.assertIn("checkedAt", data)

    def test_status_does_not_claim_installed_or_ownership(self) -> None:
        """本阶段不判断"是否安装 / 进程归属 / 是否由 LocalRAG 启动"。"""
        data = self.get("/internal/ollama/status").json()
        for forbidden in ("installed", "owned", "ownedStatus", "managedByLauncher", "pid"):
            self.assertNotIn(forbidden, data)

    def test_precheck_route(self) -> None:
        response = self.get("/internal/ollama/precheck")
        self.assertEqual(response.status_code, 200)
        data = response.json()
        self.assertTrue(data["qaReady"])
        self.assertIsNone(data["reason"])
        self.assertEqual([c["name"] for c in data["checks"]], ["reachable", "tags", "modelInstalled", "show"])
        self.assertTrue(all(c["ok"] for c in data["checks"]))


class UnreachableRouteTests(_ServerCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.start_with(
            build_service(
                FakeOllamaHttp(
                    version_error=OllamaUnreachableError("无法连接 Ollama"),
                    tags_error=OllamaUnreachableError("无法连接 Ollama"),
                )
            )
        )

    def test_status_unreachable(self) -> None:
        data = self.get("/internal/ollama/status").json()
        self.assertEqual(data["state"], "UNREACHABLE")
        self.assertFalse(data["reachable"])
        self.assertIsNone(data["version"])
        self.assertEqual(data["errorKind"], "unreachable")

    def test_precheck_not_ready(self) -> None:
        data = self.get("/internal/ollama/precheck").json()
        self.assertFalse(data["qaReady"])
        self.assertTrue(all(not c["ok"] for c in data["checks"]))

    def test_switch_returns_503_when_unreachable(self) -> None:
        response = self.put("/internal/ollama/model", {"model": "qwen2.5:7b"})
        self.assertEqual(response.status_code, 503)
        body = response.json()
        self.assertEqual(body["error"], "HTTP_ERROR")
        self.assertIn("无法连接 Ollama", body["detail"])


class ModelSwitchRouteTests(_ServerCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.start_with(build_service(FakeOllamaHttp()))

    def test_switch_success(self) -> None:
        response = self.put("/internal/ollama/model", {"model": "deepseek-r1:7b"})
        self.assertEqual(response.status_code, 200)
        data = response.json()
        self.assertEqual(data["model"], "deepseek-r1:7b")
        self.assertEqual(data["previousModel"], "qwen2.5:7b")
        self.assertFalse(data["persisted"])
        self.assertEqual(data["verified"], {"tags": True, "show": True})
        # 结果反映到状态接口
        status = self.get("/internal/ollama/status").json()
        self.assertEqual(status["selectedModel"], "deepseek-r1:7b")
        self.assertTrue(status["selectedModelInstalled"])

    def test_switch_to_uninstalled_returns_422(self) -> None:
        response = self.put("/internal/ollama/model", {"model": "nope:latest"})
        self.assertEqual(response.status_code, 422)
        self.assertIn("不会自动下载", response.json()["detail"])

    def test_switch_blank_model_returns_422(self) -> None:
        response = self.put("/internal/ollama/model", {"model": "   "})
        self.assertEqual(response.status_code, 422)

    def test_switch_rejects_extra_field(self) -> None:
        """地址等字段不在本接口范围内（地址变更需重启，由后续 Java 配置管理负责）。"""
        response = self.put("/internal/ollama/model", {"model": "qwen2.5:7b", "baseUrl": "http://x"})
        self.assertEqual(response.status_code, 422)

    def test_switch_missing_body_returns_422(self) -> None:
        response = self.put("/internal/ollama/model", {})
        self.assertEqual(response.status_code, 422)


class ShowFailureRouteTests(_ServerCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.start_with(
            build_service(FakeOllamaHttp(show_error=OllamaHttpStatusError("Ollama 返回 HTTP 500（/api/show）", status_code=500)))
        )

    def test_switch_returns_502_when_show_fails(self) -> None:
        response = self.put("/internal/ollama/model", {"model": "deepseek-r1:7b"})
        self.assertEqual(response.status_code, 502)
        self.assertIn("模型未切换", response.json()["detail"])
        # 旧模型必须保留
        self.assertEqual(self.service.ollama_model, "qwen2.5:7b")

    def test_precheck_not_ready_when_show_fails(self) -> None:
        data = self.get("/internal/ollama/precheck").json()
        self.assertFalse(data["qaReady"])
        checks = {c["name"]: c for c in data["checks"]}
        self.assertTrue(checks["modelInstalled"]["ok"])
        self.assertFalse(checks["show"]["ok"])


class InjectedClientRouteTests(_ServerCase):
    """注入自定义 LLM 客户端时，运行时切换明确拒绝（409），不静默无效。"""

    @classmethod
    def setUpClass(cls) -> None:
        class StubClient:
            model = "injected:latest"

            def chat(self, messages):  # pragma: no cover
                return "x"

        service = InternalAIService(ollama_config=DEFAULT_CONFIG, llm_client_factory=StubClient)
        service._ollama_http = FakeOllamaHttp()
        cls.start_with(service)

    def test_switch_returns_409(self) -> None:
        response = self.put("/internal/ollama/model", {"model": "qwen2.5:7b"})
        self.assertEqual(response.status_code, 409)
        self.assertIn("不支持运行时模型切换", response.json()["detail"])


class InvalidConfigRouteTests(_ServerCase):
    @classmethod
    def setUpClass(cls) -> None:
        invalid = OllamaConfig.from_env(env={ENV_OLLAMA_USE_PROXY: "maybe"})
        cls.start_with(build_service(None, config=invalid))

    def test_status_reports_unknown_and_config_error(self) -> None:
        data = self.get("/internal/ollama/status").json()
        self.assertEqual(data["state"], "UNKNOWN")
        self.assertEqual(data["errorKind"], "config_invalid")
        self.assertFalse(data["config"]["valid"])
        self.assertTrue(data["config"]["errors"])

    def test_switch_returns_503(self) -> None:
        response = self.put("/internal/ollama/model", {"model": "qwen2.5:7b"})
        self.assertEqual(response.status_code, 503)
        self.assertIn("配置无效", response.json()["detail"])


class ExistingContractCompatibilityTests(_ServerCase):
    """既有接口契约不得因本阶段改动而改变。"""

    @classmethod
    def setUpClass(cls) -> None:
        cls.start_with(build_service(FakeOllamaHttp()))

    def test_health_keeps_legacy_fields(self) -> None:
        response = self.get("/internal/health")
        self.assertEqual(response.status_code, 200)
        data = response.json()
        self.assertEqual(data["service"]["name"], "localrag-internal-ai")
        self.assertEqual(data["service"]["version"], "0.1.0")
        self.assertIn("status", data)
        self.assertIn("embedding", data)
        self.assertIn("index", data)
        # ollama 段既有三键仍在
        self.assertIn("reachable", data["ollama"])
        self.assertIn("version", data["ollama"])
        self.assertIn("error", data["ollama"])
        # 6-D-1 新增字段
        self.assertEqual(data["ollama"]["state"], "REACHABLE")
        self.assertTrue(data["ollama"]["configValid"])

    def test_index_status_untouched(self) -> None:
        data = self.get("/internal/index/status").json()
        for key in ("document_count", "chunk_count", "faiss_ready", "bm25_ready"):
            self.assertIn(key, data)

    def test_rag_answer_readiness_contract_unchanged(self) -> None:
        """索引未构建时仍是 503 + 固定文案（本阶段未触碰问答契约）。"""
        response = requests.post(
            self.server.base_url + "/internal/rag/answer",
            json={"question": "测试问题"},
            timeout=20,
        )
        self.assertEqual(response.status_code, 503)
        self.assertEqual(response.json()["detail"], "检索服务未就绪，请稍后重试")
        self.assertEqual(response.json()["error"], "HTTP_ERROR")


if __name__ == "__main__":
    unittest.main()
