"""PHASE 6-D-1：服务层 Ollama 状态 / 预检查 / 模型切换测试（全部离线）。

做法：真实构造 `InternalAIService`（不加载 BGE、不连 Ollama），
把 `_ollama_http` 替换为可控替身，因此既不依赖网络也不依赖真实 Ollama。

覆盖：
- 状态接口三态（UNKNOWN / UNREACHABLE / REACHABLE）与"未知"语义；
- `models=None`（读取失败）与 `models=[]`（读取成功但为空）的区分；
- Q&A 预检查四项（可达 / tags / 模型存在 / show）与失败原因；
- `/api/tags` 成功但 `/api/show` 失败（含 404 = 该版本不支持）不标记 Q&A READY；
- 运行时模型切换：成功、模型未安装、show 失败、名称非法、注入客户端、配置非法；
- 并发读写一致性；
- 健康接口字段与既有语义兼容（且健康检查不调用 tags/show）。
"""

from __future__ import annotations

import os
import threading
import unittest
from unittest.mock import patch

from backend.internal_api.service import (
    InternalAIService,
    OLLAMA_STATE_REACHABLE,
    OLLAMA_STATE_UNKNOWN,
    OLLAMA_STATE_UNREACHABLE,
)
from backend.ollama_client import (
    KIND_CONFIG_INVALID,
    KIND_HTTP_ERROR,
    KIND_NOT_SUPPORTED,
    KIND_PROXY_UNREACHABLE,
    KIND_UNREACHABLE,
    OllamaConfigInvalidError,
    OllamaError,
    OllamaHttpStatusError,
    OllamaModelNotFoundError,
    OllamaProxyError,
    OllamaUnreachableError,
)
from backend.ollama_config import ENV_OLLAMA_MODEL, ENV_OLLAMA_USE_PROXY, ENV_OLLAMA_BASE_URL, OllamaConfig


class FakeOllamaHttp:
    """`OllamaHttpClient` 的可控替身：记录调用，按配置返回或抛错。"""

    def __init__(
        self,
        *,
        version: str = "0.40.21",
        version_error: Exception | None = None,
        models: list[str] | None = None,
        tags_error: Exception | None = None,
        show_error: Exception | None = None,
        show_info: dict | None = None,
    ) -> None:
        self._version = version
        self._version_error = version_error
        self._models = models if models is not None else ["qwen2.5:7b", "deepseek-r1:7b"]
        self._tags_error = tags_error
        self._show_error = show_error
        self._show_info = show_info or {
            "name": "qwen2.5:7b",
            "family": "qwen2",
            "parameterSize": "7.6B",
            "quantizationLevel": "Q4_K_M",
            "capabilities": ["completion"],
            "hasModelInfo": True,
        }
        self.calls: list[str] = []

    def version(self) -> str:
        self.calls.append("version")
        if self._version_error is not None:
            raise self._version_error
        return self._version

    def tags(self) -> list[dict]:
        self.calls.append("tags")
        if self._tags_error is not None:
            raise self._tags_error
        return [{"name": name, "size": 1, "modifiedAt": None} for name in self._models]

    def show(self, model: str) -> dict:
        self.calls.append(f"show:{model}")
        if self._show_error is not None:
            raise self._show_error
        info = dict(self._show_info)
        info["name"] = model
        return info


class NeverCalledHttp:
    """配置非法时使用：任何调用都视为缺陷。"""

    def version(self):
        raise AssertionError("配置非法时不得发起 /api/version 请求")

    def tags(self):
        raise AssertionError("配置非法时不得发起 /api/tags 请求")

    def show(self, model):  # noqa: ARG002
        raise AssertionError("配置非法时不得发起 /api/show 请求")


def make_service(*, config: OllamaConfig | None = None, http=None, **kwargs) -> InternalAIService:
    service = InternalAIService(
        ollama_config=config if config is not None else OllamaConfig(),
        **kwargs,
    )
    if http is not None:
        service._ollama_http = http
    return service


DEFAULT_CONFIG = OllamaConfig(base_url="http://127.0.0.1:11434", model="qwen2.5:7b", use_proxy=True)


# ---------------------------------------------------------------------------
# 配置来源
# ---------------------------------------------------------------------------


class ConfigWiringTests(unittest.TestCase):
    """配置优先级：显式参数 > 传入配置 > 环境变量 > 默认值。"""

    def test_env_is_used_when_nothing_explicit(self) -> None:
        with patch.dict(
            os.environ,
            {
                ENV_OLLAMA_BASE_URL: "http://10.0.0.9:11434",
                ENV_OLLAMA_MODEL: "deepseek-r1:7b",
                ENV_OLLAMA_USE_PROXY: "false",
            },
            clear=False,
        ):
            service = InternalAIService()
        self.assertEqual(service.ollama_config.base_url, "http://10.0.0.9:11434")
        self.assertEqual(service.ollama_model, "deepseek-r1:7b")
        self.assertFalse(service.ollama_config.use_proxy)

    def test_explicit_arguments_win_over_env(self) -> None:
        with patch.dict(os.environ, {ENV_OLLAMA_BASE_URL: "http://env-host:11434"}, clear=False):
            service = InternalAIService(ollama_base_url="http://127.0.0.1:1")
        self.assertEqual(service.ollama_config.base_url, "http://127.0.0.1:1")

    def test_invalid_env_marks_config_invalid(self) -> None:
        with patch.dict(os.environ, {ENV_OLLAMA_USE_PROXY: "perhaps"}, clear=False):
            service = InternalAIService()
        self.assertFalse(service.ollama_config.valid)
        self.assertTrue(service.ollama_config.errors)

    def test_direct_mode_injects_opener_into_chat_client(self) -> None:
        service = make_service(config=OllamaConfig(use_proxy=False))
        self.assertIsNotNone(getattr(service._llm_client, "_opener", "missing"))
        self.assertIsNotNone(service._llm_client._opener)

    def test_system_proxy_mode_keeps_chat_client_default(self) -> None:
        service = make_service(config=OllamaConfig(use_proxy=True))
        self.assertIsNone(service._llm_client._opener)


# ---------------------------------------------------------------------------
# 状态接口
# ---------------------------------------------------------------------------


class OllamaStatusTests(unittest.TestCase):
    """三态与失败原因的准确性。"""

    def test_reachable_with_installed_model(self) -> None:
        http = FakeOllamaHttp()
        service = make_service(config=DEFAULT_CONFIG, http=http)
        status = service.ollama_status()
        self.assertEqual(status["state"], OLLAMA_STATE_REACHABLE)
        self.assertTrue(status["reachable"])
        self.assertEqual(status["version"], "0.40.21")
        self.assertEqual(status["modelCount"], 2)
        self.assertTrue(status["selectedModelInstalled"])
        self.assertIsNone(status["reason"])
        self.assertIsNone(status["errorKind"])
        self.assertEqual(status["selectedModel"], "qwen2.5:7b")
        self.assertEqual(status["config"]["baseUrl"], "http://127.0.0.1:11434")
        self.assertEqual(status["config"]["proxyMode"], "system")
        self.assertIsNotNone(status["checkedAt"])
        # 只读查询：不调用 show
        self.assertEqual(http.calls, ["version", "tags"])

    def test_unreachable_is_reported_with_kind(self) -> None:
        http = FakeOllamaHttp(version_error=OllamaUnreachableError("无法连接 Ollama（/api/version）：拒绝"))
        service = make_service(config=DEFAULT_CONFIG, http=http)
        status = service.ollama_status()
        self.assertEqual(status["state"], OLLAMA_STATE_UNREACHABLE)
        self.assertFalse(status["reachable"])
        self.assertIsNone(status["version"])
        self.assertIsNone(status["models"])  # 未尝试 /api/tags
        self.assertEqual(status["errorKind"], KIND_UNREACHABLE)
        self.assertIn("无法连接", status["reason"])
        self.assertEqual(http.calls, ["version"])

    def test_proxy_failure_kind_is_preserved(self) -> None:
        http = FakeOllamaHttp(version_error=OllamaProxyError("经系统代理 127.0.0.1:7897 无法连接"))
        service = make_service(config=DEFAULT_CONFIG, http=http)
        status = service.ollama_status()
        self.assertEqual(status["errorKind"], KIND_PROXY_UNREACHABLE)
        self.assertEqual(status["state"], OLLAMA_STATE_UNREACHABLE)

    def test_invalid_config_reports_unknown_without_any_request(self) -> None:
        invalid = OllamaConfig.from_env(env={ENV_OLLAMA_USE_PROXY: "maybe"})
        service = make_service(config=invalid, http=NeverCalledHttp())
        status = service.ollama_status()
        self.assertEqual(status["state"], OLLAMA_STATE_UNKNOWN)
        self.assertFalse(status["reachable"])
        self.assertIsNone(status["version"])
        self.assertIsNone(status["models"])
        self.assertEqual(status["errorKind"], KIND_CONFIG_INVALID)
        self.assertFalse(status["config"]["valid"])
        self.assertIn("配置无效", status["reason"])

    def test_tags_failure_keeps_reachable_but_unknown_models(self) -> None:
        http = FakeOllamaHttp(tags_error=OllamaHttpStatusError("Ollama 返回 HTTP 500（/api/tags）", status_code=500))
        service = make_service(config=DEFAULT_CONFIG, http=http)
        status = service.ollama_status()
        self.assertEqual(status["state"], OLLAMA_STATE_REACHABLE)
        self.assertTrue(status["reachable"])
        self.assertIsNone(status["models"])
        self.assertIsNone(status["modelCount"])
        self.assertIsNone(status["selectedModelInstalled"])
        self.assertEqual(status["errorKind"], KIND_HTTP_ERROR)
        self.assertIn("模型列表读取失败", status["reason"])

    def test_empty_model_list_is_not_a_failure(self) -> None:
        http = FakeOllamaHttp(models=[])
        service = make_service(config=DEFAULT_CONFIG, http=http)
        status = service.ollama_status()
        self.assertEqual(status["state"], OLLAMA_STATE_REACHABLE)
        self.assertEqual(status["models"], [])
        self.assertEqual(status["modelCount"], 0)
        self.assertFalse(status["selectedModelInstalled"])
        self.assertIsNone(status["errorKind"])
        self.assertIn("没有任何可用模型", status["reason"])

    def test_selected_model_missing_lists_reason(self) -> None:
        http = FakeOllamaHttp(models=["other:latest"])
        service = make_service(config=DEFAULT_CONFIG, http=http)
        status = service.ollama_status()
        self.assertFalse(status["selectedModelInstalled"])
        self.assertIn("没有模型 qwen2.5:7b", status["reason"])
        self.assertIn("不会自动下载", status["reason"])


# ---------------------------------------------------------------------------
# Q&A 预检查
# ---------------------------------------------------------------------------


class PrecheckTests(unittest.TestCase):
    """四项全过才是 Q&A READY；不得用 generate 探测。"""

    def test_full_precheck_passes(self) -> None:
        http = FakeOllamaHttp()
        service = make_service(config=DEFAULT_CONFIG, http=http)
        result = service.ollama_precheck()
        self.assertTrue(result["qaReady"])
        self.assertIsNone(result["reason"])
        self.assertTrue(result["showSupported"])
        names = [check["name"] for check in result["checks"]]
        self.assertEqual(names, ["reachable", "tags", "modelInstalled", "show"])
        self.assertTrue(all(check["ok"] for check in result["checks"]))
        self.assertEqual(result["model"], "qwen2.5:7b")
        self.assertEqual(http.calls, ["version", "tags", "show:qwen2.5:7b"])
        self.assertIn("首次真实提问", result["note"])

    def test_no_generate_endpoint_is_ever_used(self) -> None:
        """预检查只走 version / tags / show，绝不请求 /api/generate 或 /api/chat。"""
        http = FakeOllamaHttp()
        service = make_service(config=DEFAULT_CONFIG, http=http)
        service.ollama_precheck()
        service.ollama_status()
        for call in http.calls:
            self.assertNotIn("generate", call)
            self.assertNotIn("chat", call)

    def test_unreachable_fails_all_checks(self) -> None:
        http = FakeOllamaHttp(version_error=OllamaUnreachableError("无法连接 Ollama"))
        service = make_service(config=DEFAULT_CONFIG, http=http)
        result = service.ollama_precheck()
        self.assertFalse(result["qaReady"])
        self.assertIsNone(result["showSupported"])
        self.assertTrue(all(not check["ok"] for check in result["checks"]))
        self.assertIn("无法连接", result["reason"])
        self.assertEqual(http.calls, ["version"])

    def test_tags_failure_is_not_qa_ready(self) -> None:
        http = FakeOllamaHttp(tags_error=OllamaHttpStatusError("HTTP 500", status_code=500))
        service = make_service(config=DEFAULT_CONFIG, http=http)
        result = service.ollama_precheck()
        self.assertFalse(result["qaReady"])
        checks = {check["name"]: check for check in result["checks"]}
        self.assertTrue(checks["reachable"]["ok"])
        self.assertFalse(checks["tags"]["ok"])
        self.assertFalse(checks["modelInstalled"]["ok"])
        self.assertFalse(checks["show"]["ok"])
        self.assertIn("模型列表读取失败", result["reason"])
        self.assertNotIn("show:qwen2.5:7b", http.calls)

    def test_model_not_installed_is_not_qa_ready(self) -> None:
        http = FakeOllamaHttp(models=["other:latest"])
        service = make_service(config=DEFAULT_CONFIG, http=http)
        result = service.ollama_precheck()
        self.assertFalse(result["qaReady"])
        checks = {check["name"]: check for check in result["checks"]}
        self.assertTrue(checks["tags"]["ok"])
        self.assertFalse(checks["modelInstalled"]["ok"])
        self.assertIn("other:latest", checks["modelInstalled"]["installedModels"])
        self.assertFalse(checks["show"]["ok"])
        self.assertIn("不会自动下载", result["reason"])
        self.assertNotIn("show:qwen2.5:7b", http.calls)

    def test_empty_model_list_is_not_qa_ready(self) -> None:
        http = FakeOllamaHttp(models=[])
        service = make_service(config=DEFAULT_CONFIG, http=http)
        result = service.ollama_precheck()
        self.assertFalse(result["qaReady"])
        self.assertIn("没有任何可用模型", result["reason"])

    def test_show_404_marks_endpoint_unsupported(self) -> None:
        """模型在 tags 中却 404：判定"该版本不支持 /api/show"，仍不得 Q&A READY。"""
        http = FakeOllamaHttp(
            show_error=OllamaHttpStatusError("Ollama 返回 HTTP 404（/api/show）", status_code=404)
        )
        service = make_service(config=DEFAULT_CONFIG, http=http)
        result = service.ollama_precheck()
        self.assertFalse(result["qaReady"])
        self.assertIs(result["showSupported"], False)
        checks = {check["name"]: check for check in result["checks"]}
        self.assertFalse(checks["show"]["ok"])
        self.assertIs(checks["show"]["supported"], False)
        self.assertIn("可能不支持 /api/show", result["reason"])

    def test_show_other_error_is_not_qa_ready(self) -> None:
        http = FakeOllamaHttp(
            show_error=OllamaHttpStatusError("Ollama 返回 HTTP 500（/api/show）", status_code=500)
        )
        service = make_service(config=DEFAULT_CONFIG, http=http)
        result = service.ollama_precheck()
        self.assertFalse(result["qaReady"])
        self.assertIsNone(result["showSupported"])
        self.assertIn("/api/show 失败", result["reason"])

    def test_invalid_config_is_not_qa_ready(self) -> None:
        invalid = OllamaConfig.from_env(env={ENV_OLLAMA_USE_PROXY: "maybe"})
        service = make_service(config=invalid, http=NeverCalledHttp())
        result = service.ollama_precheck()
        self.assertFalse(result["qaReady"])
        self.assertEqual(len(result["checks"]), 4)
        self.assertTrue(all(not check["ok"] for check in result["checks"]))
        self.assertIn("配置无效", result["reason"])


# ---------------------------------------------------------------------------
# 运行时模型切换
# ---------------------------------------------------------------------------


class ModelSwitchTests(unittest.TestCase):
    """切换的成功路径与全部失败路径（失败必须保留旧模型）。"""

    def test_switch_success_updates_client_and_model(self) -> None:
        http = FakeOllamaHttp()
        service = make_service(config=DEFAULT_CONFIG, http=http)
        result = service.set_ollama_model("deepseek-r1:7b")
        self.assertEqual(result["model"], "deepseek-r1:7b")
        self.assertEqual(result["previousModel"], "qwen2.5:7b")
        self.assertFalse(result["persisted"])
        self.assertEqual(result["verified"], {"tags": True, "show": True})
        self.assertEqual(service.ollama_model, "deepseek-r1:7b")
        self.assertEqual(service._llm_client.model, "deepseek-r1:7b")
        self.assertEqual(http.calls, ["tags", "show:deepseek-r1:7b"])

    def test_switch_rejects_uninstalled_model(self) -> None:
        http = FakeOllamaHttp(models=["qwen2.5:7b"])
        service = make_service(config=DEFAULT_CONFIG, http=http)
        with self.assertRaises(OllamaModelNotFoundError) as ctx:
            service.set_ollama_model("not-installed:latest")
        self.assertIn("不会自动下载", str(ctx.exception))
        self.assertEqual(service.ollama_model, "qwen2.5:7b")
        self.assertEqual(service._llm_client.model, "qwen2.5:7b")
        self.assertNotIn("show:not-installed:latest", http.calls)

    def test_switch_keeps_old_model_when_show_fails(self) -> None:
        http = FakeOllamaHttp(show_error=OllamaHttpStatusError("HTTP 500", status_code=500))
        service = make_service(config=DEFAULT_CONFIG, http=http)
        with self.assertRaises(OllamaHttpStatusError):
            service.set_ollama_model("deepseek-r1:7b")
        self.assertEqual(service.ollama_model, "qwen2.5:7b")
        self.assertEqual(service._llm_client.model, "qwen2.5:7b")

    def test_switch_keeps_old_model_when_unreachable(self) -> None:
        http = FakeOllamaHttp(tags_error=OllamaUnreachableError("无法连接 Ollama"))
        service = make_service(config=DEFAULT_CONFIG, http=http)
        with self.assertRaises(OllamaUnreachableError):
            service.set_ollama_model("deepseek-r1:7b")
        self.assertEqual(service.ollama_model, "qwen2.5:7b")

    def test_switch_rejects_invalid_name(self) -> None:
        http = FakeOllamaHttp()
        service = make_service(config=DEFAULT_CONFIG, http=http)
        for bad in ("", "   ", "has space"):
            with self.subTest(bad=bad):
                with self.assertRaises(ValueError):
                    service.set_ollama_model(bad)
        self.assertEqual(service.ollama_model, "qwen2.5:7b")
        self.assertEqual(http.calls, [])  # 名称非法时连请求都不发

    def test_switch_rejected_for_injected_client(self) -> None:
        class StubClient:
            model = "injected:latest"

            def chat(self, messages):  # pragma: no cover
                return "x"

        service = InternalAIService(ollama_config=DEFAULT_CONFIG, llm_client_factory=StubClient)
        service._ollama_http = FakeOllamaHttp()
        with self.assertRaises(OllamaError) as ctx:
            service.set_ollama_model("qwen2.5:7b")
        self.assertEqual(ctx.exception.kind, KIND_NOT_SUPPORTED)

    def test_switch_rejected_when_config_invalid(self) -> None:
        invalid = OllamaConfig.from_env(env={ENV_OLLAMA_USE_PROXY: "maybe"})
        service = make_service(config=invalid, http=NeverCalledHttp())
        with self.assertRaises(OllamaConfigInvalidError):
            service.set_ollama_model("qwen2.5:7b")
        self.assertEqual(service.ollama_model, "qwen2.5:7b")

    def test_switch_twice_returns_previous_model(self) -> None:
        http = FakeOllamaHttp(models=["qwen2.5:7b", "deepseek-r1:7b"])
        service = make_service(config=DEFAULT_CONFIG, http=http)
        service.set_ollama_model("deepseek-r1:7b")
        result = service.set_ollama_model("qwen2.5:7b")
        self.assertEqual(result["previousModel"], "deepseek-r1:7b")
        self.assertEqual(service.ollama_model, "qwen2.5:7b")


class ModelSwitchConcurrencyTests(unittest.TestCase):
    """并发读写：客户端对象与模型标识必须始终成对一致。"""

    def test_concurrent_reads_and_switches_stay_consistent(self) -> None:
        http = FakeOllamaHttp(models=["a:1", "b:2"])
        service = make_service(config=DEFAULT_CONFIG, http=http)
        errors: list[str] = []
        observed_models: set[str] = set()
        stop = threading.Event()

        def reader() -> None:
            try:
                while not stop.is_set():
                    model = service.ollama_model
                    client = service._llm_client
                    observed_models.add(model)
                    # 关键不变量：模型标识始终是合法值，且使用的客户端永远不是 None
                    if model not in {"qwen2.5:7b", "a:1", "b:2"}:
                        errors.append(f"出现非法模型标识: {model!r}")
                    if client is None or not getattr(client, "model", None):
                        errors.append("客户端为 None 或缺少 model")
            except Exception as exc:  # pragma: no cover - 出现即视为缺陷
                errors.append(f"读取异常: {exc}")

        def switcher() -> None:
            try:
                for index in range(10):
                    service.set_ollama_model("a:1" if index % 2 == 0 else "b:2")
            except Exception as exc:  # pragma: no cover
                errors.append(f"切换异常: {exc}")

        readers = [threading.Thread(target=reader) for _ in range(4)]
        for thread in readers:
            thread.start()
        switcher_thread = threading.Thread(target=switcher)
        switcher_thread.start()
        switcher_thread.join(30)
        stop.set()
        for thread in readers:
            thread.join(30)

        self.assertEqual(errors, [])
        self.assertTrue(observed_models)
        # 收敛后必须一致（不存在"配置说切了、客户端没切"的残留状态）
        self.assertEqual(service._llm_client.model, service.ollama_model)
        self.assertIn(service.ollama_model, {"a:1", "b:2"})


# ---------------------------------------------------------------------------
# 健康接口兼容性
# ---------------------------------------------------------------------------


class HealthCompatibilityTests(unittest.TestCase):
    """既有字段与语义不变；且健康检查不引入 tags/show 的额外请求。"""

    def test_health_keeps_legacy_fields_and_adds_state(self) -> None:
        http = FakeOllamaHttp()
        service = make_service(config=DEFAULT_CONFIG, http=http)
        service._embedder_loaded = True  # 跳过真实模型加载
        health = service.health()
        self.assertEqual(health["service"]["name"], "localrag-internal-ai")
        ollama = health["ollama"]
        # 既有契约字段
        self.assertIn("reachable", ollama)
        self.assertIn("version", ollama)
        self.assertIn("error", ollama)
        # 6-D-1 扩展字段
        self.assertEqual(ollama["state"], OLLAMA_STATE_REACHABLE)
        self.assertEqual(ollama["model"], "qwen2.5:7b")
        self.assertEqual(ollama["proxyMode"], "system")
        self.assertTrue(ollama["configValid"])
        self.assertEqual(health["status"], "ok")

    def test_health_is_degraded_when_ollama_unreachable(self) -> None:
        http = FakeOllamaHttp(version_error=OllamaUnreachableError("无法连接 Ollama"))
        service = make_service(config=DEFAULT_CONFIG, http=http)
        service._embedder_loaded = True
        health = service.health()
        self.assertEqual(health["status"], "degraded")
        self.assertFalse(health["ollama"]["reachable"])
        self.assertIsNone(health["ollama"]["version"])

    def test_health_does_not_call_tags_or_show(self) -> None:
        http = FakeOllamaHttp()
        service = make_service(config=DEFAULT_CONFIG, http=http)
        service._embedder_loaded = True
        service.health()
        self.assertEqual(http.calls, ["version"])

    def test_health_reports_config_invalid_without_request(self) -> None:
        invalid = OllamaConfig.from_env(env={ENV_OLLAMA_USE_PROXY: "maybe"})
        service = make_service(config=invalid, http=NeverCalledHttp())
        service._embedder_loaded = True
        health = service.health()
        self.assertFalse(health["ollama"]["configValid"])
        self.assertEqual(health["ollama"]["state"], OLLAMA_STATE_UNKNOWN)
        self.assertEqual(health["status"], "degraded")


if __name__ == "__main__":
    unittest.main()
