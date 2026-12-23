"""PHASE 6-D-1：Ollama HTTP 统一入口测试（全部 mock，无真实网络）。

覆盖：
- 代理策略：``use_proxy=True`` 沿用系统代理（走 ``urllib.request.urlopen``）；
  ``use_proxy=False`` 显式直连（走 ``ProxyHandler({})`` 的 opener，且**不**调用 ``urlopen``）；
- `/api/version`、`/api/tags`、`/api/show` 与 `/api/chat` 共用同一代理策略；
- 错误分类：代理不可用 / Ollama 不可达 / 超时 / HTTP 错误 / 响应解析错误；
- `/api/tags` 归一化（含空列表）与 `/api/show` 精简字段；
- 配置非法时**不发起任何请求**。
"""

from __future__ import annotations

import json
import socket
import unittest
import urllib.error
import urllib.request
from unittest.mock import MagicMock, patch

from backend.ollama_client import (
    KIND_CONFIG_INVALID,
    KIND_HTTP_ERROR,
    KIND_INVALID_RESPONSE,
    KIND_PROXY_UNREACHABLE,
    KIND_TIMEOUT,
    KIND_UNREACHABLE,
    OllamaConfigInvalidError,
    OllamaHttpClient,
    OllamaHttpStatusError,
    OllamaProxyError,
    OllamaResponseFormatError,
    OllamaTimeoutError,
    OllamaUnreachableError,
    InvalidOllamaClient,
    apply_opener,
    effective_proxy_for,
    make_opener,
)
from backend.ollama_config import ENV_OLLAMA_USE_PROXY, OllamaConfig
from backend.rag_pipeline import OllamaChatClient


class FakeResponse:
    """最小响应替身：支持 ``with ... as response`` 与 ``read()``。"""

    def __init__(self, body: bytes) -> None:
        self._body = body

    def read(self) -> bytes:
        return self._body

    def __enter__(self) -> "FakeResponse":
        return self

    def __exit__(self, *exc_info) -> bool:
        return False


def http_config(use_proxy: bool = True, base_url: str = "http://127.0.0.1:11434") -> OllamaConfig:
    return OllamaConfig(base_url=base_url, model="qwen2.5:7b", use_proxy=use_proxy)


VERSION_BODY = json.dumps({"version": "0.40.21"}).encode("utf-8")
TAGS_BODY = json.dumps(
    {
        "models": [
            {"name": "qwen2.5:7b", "size": 4683087332, "modified_at": "2026-08-11T18:08:24Z", "digest": "abc"},
            {"name": "deepseek-r1:7b", "size": 4683075440, "modified_at": "2026-05-12T13:44:57Z"},
        ]
    }
).encode("utf-8")
SHOW_BODY = json.dumps(
    {
        "license": "very long license text",
        "modelfile": "FROM ...",
        "details": {"family": "qwen2", "parameter_size": "7.6B", "quantization_level": "Q4_K_M"},
        "model_info": {"a": 1},
        "capabilities": ["completion", "tools"],
        "modified_at": "2026-08-11T18:08:24Z",
    }
).encode("utf-8")


class ProxyPolicyTests(unittest.TestCase):
    """代理策略：两档取值的行为必须可区分且可验证。"""

    def test_make_opener_returns_none_when_using_system_proxy(self) -> None:
        with patch("urllib.request.getproxies", return_value={"http": "http://127.0.0.1:7897"}):
            self.assertIsNone(make_opener(True))

    def test_system_proxy_mode_restores_proxy_when_env_polluted(self) -> None:
        """系统代理模式下若代理探测被 `*_proxy` 环境变量污染，必须显式恢复系统代理。

        否则会出现"选了系统代理却静默直连"的不明确状态。
        """
        with patch("urllib.request.getproxies", return_value={"localrag_ollama_use": "false"}), patch(
            "urllib.request.getproxies_registry",
            return_value={"http": "http://127.0.0.1:7897"},
            create=True,
        ), patch("urllib.request.build_opener") as build:
            sentinel = MagicMock()
            build.return_value = sentinel
            opener = make_opener(True)
        self.assertIs(opener, sentinel)
        handler = build.call_args[0][0]
        self.assertIsInstance(handler, urllib.request.ProxyHandler)
        self.assertEqual(handler.proxies.get("http"), "http://127.0.0.1:7897")

    def test_make_opener_builds_proxy_handler_when_direct(self) -> None:
        with patch("urllib.request.build_opener") as build:
            sentinel = MagicMock()
            build.return_value = sentinel
            opener = make_opener(False)
            self.assertIs(opener, sentinel)
            self.assertEqual(build.call_count, 1)
            handlers = build.call_args[0][0]
            self.assertIsInstance(handlers, urllib.request.ProxyHandler)

    def test_system_proxy_client_uses_urlopen(self) -> None:
        client = OllamaHttpClient(http_config(use_proxy=True))
        self.assertTrue(client.uses_system_proxy)
        with patch("urllib.request.urlopen", return_value=FakeResponse(VERSION_BODY)) as urlopen_mock:
            self.assertEqual(client.version(), "0.40.21")
        self.assertEqual(urlopen_mock.call_count, 1)

    def test_direct_client_bypasses_urlopen(self) -> None:
        opener = MagicMock()
        opener.open.return_value = FakeResponse(VERSION_BODY)
        with patch("urllib.request.build_opener", return_value=opener):
            client = OllamaHttpClient(http_config(use_proxy=False))
        self.assertFalse(client.uses_system_proxy)
        with patch("urllib.request.urlopen") as urlopen_mock:
            self.assertEqual(client.version(), "0.40.21")
            urlopen_mock.assert_not_called()
        self.assertEqual(opener.open.call_count, 1)

    def test_all_readonly_endpoints_share_one_proxy_policy(self) -> None:
        """version / tags / show 必须走同一个 opener（同一代理策略）。"""
        opener = MagicMock()
        opener.open.side_effect = [FakeResponse(VERSION_BODY), FakeResponse(TAGS_BODY), FakeResponse(SHOW_BODY)]
        client = OllamaHttpClient(http_config(use_proxy=False), opener=opener)
        self.assertEqual(client.version(), "0.40.21")
        self.assertEqual(len(client.tags()), 2)
        self.assertEqual(client.show("qwen2.5:7b")["family"], "qwen2")
        self.assertEqual(opener.open.call_count, 3)

    def test_chat_client_honours_injected_opener(self) -> None:
        """`/api/chat` 复用同一代理策略（由 apply_opener 注入，不改构造签名）。"""
        client = OllamaChatClient(base_url="http://127.0.0.1:11434", model="qwen2.5:7b", timeout=5.0)
        opener = MagicMock()
        opener.open.return_value = FakeResponse(json.dumps({"message": {"content": "回答"}}).encode("utf-8"))
        apply_opener(client, opener)
        with patch("urllib.request.urlopen") as urlopen_mock:
            self.assertEqual(client.chat([{"role": "user", "content": "问题"}]), "回答")
            urlopen_mock.assert_not_called()
        self.assertEqual(opener.open.call_count, 1)

    def test_chat_client_without_opener_still_uses_urlopen(self) -> None:
        """默认（系统代理）路径保持不变：既有测试与既有行为都不受影响。"""
        client = OllamaChatClient(base_url="http://127.0.0.1:11434", model="qwen2.5:7b", timeout=5.0)
        self.assertIsNone(client._opener)
        with patch(
            "urllib.request.urlopen",
            return_value=FakeResponse(json.dumps({"message": {"content": "ok"}}).encode("utf-8")),
        ) as urlopen_mock:
            self.assertEqual(client.chat([{"role": "user", "content": "q"}]), "ok")
        self.assertEqual(urlopen_mock.call_count, 1)


class ErrorClassificationTests(unittest.TestCase):
    """四类失败必须可区分（代理 / 不可达 / 超时 / HTTP / 解析）。"""

    def test_proxy_failure_is_identified_when_system_proxy_in_effect(self) -> None:
        client = OllamaHttpClient(http_config(use_proxy=True))
        url_error = urllib.error.URLError(ConnectionRefusedError(10061, "拒绝"))
        with patch("urllib.request.urlopen", side_effect=url_error), patch(
            "urllib.request.proxy_bypass", return_value=False
        ), patch("urllib.request.getproxies", return_value={"http": "http://127.0.0.1:7897"}):
            with self.assertRaises(OllamaProxyError) as ctx:
                client.version()
        self.assertEqual(ctx.exception.kind, KIND_PROXY_UNREACHABLE)
        self.assertIn("127.0.0.1:7897", str(ctx.exception))

    def test_unreachable_when_host_is_proxy_bypassed(self) -> None:
        client = OllamaHttpClient(http_config(use_proxy=True))
        url_error = urllib.error.URLError(ConnectionRefusedError(10061, "拒绝"))
        with patch("urllib.request.urlopen", side_effect=url_error), patch(
            "urllib.request.proxy_bypass", return_value=True
        ):
            with self.assertRaises(OllamaUnreachableError) as ctx:
                client.version()
        self.assertEqual(ctx.exception.kind, KIND_UNREACHABLE)

    def test_unreachable_in_direct_mode_is_never_reported_as_proxy_issue(self) -> None:
        opener = MagicMock()
        opener.open.side_effect = urllib.error.URLError(ConnectionRefusedError(10061, "拒绝"))
        client = OllamaHttpClient(http_config(use_proxy=False), opener=opener)
        with patch("urllib.request.getproxies", return_value={"http": "http://127.0.0.1:7897"}):
            with self.assertRaises(OllamaUnreachableError):
                client.version()

    def test_timeout_is_identified(self) -> None:
        client = OllamaHttpClient(http_config(use_proxy=True))
        with patch("urllib.request.urlopen", side_effect=socket.timeout("timed out")):
            with self.assertRaises(OllamaTimeoutError) as ctx:
                client.version()
        self.assertEqual(ctx.exception.kind, KIND_TIMEOUT)

    def test_url_error_with_timeout_reason_becomes_timeout(self) -> None:
        client = OllamaHttpClient(http_config(use_proxy=True))
        with patch("urllib.request.urlopen", side_effect=urllib.error.URLError(socket.timeout("slow"))):
            with self.assertRaises(OllamaTimeoutError):
                client.version()

    def test_http_error_carries_status_code(self) -> None:
        client = OllamaHttpClient(http_config(use_proxy=True))
        http_error = urllib.error.HTTPError("http://127.0.0.1:11434/api/show", 404, "Not Found", None, None)
        with patch("urllib.request.urlopen", side_effect=http_error):
            with self.assertRaises(OllamaHttpStatusError) as ctx:
                client.show("missing:latest")
        self.assertEqual(ctx.exception.status_code, 404)
        self.assertEqual(ctx.exception.kind, KIND_HTTP_ERROR)

    def test_invalid_json_is_response_error(self) -> None:
        client = OllamaHttpClient(http_config(use_proxy=True))
        with patch("urllib.request.urlopen", return_value=FakeResponse(b"not-json")):
            with self.assertRaises(OllamaResponseFormatError) as ctx:
                client.version()
        self.assertEqual(ctx.exception.kind, KIND_INVALID_RESPONSE)

    def test_missing_version_field_is_response_error(self) -> None:
        client = OllamaHttpClient(http_config(use_proxy=True))
        with patch("urllib.request.urlopen", return_value=FakeResponse(b"{}")):
            with self.assertRaises(OllamaResponseFormatError):
                client.version()

    def test_generic_oserror_is_unreachable(self) -> None:
        client = OllamaHttpClient(http_config(use_proxy=True))
        with patch("urllib.request.urlopen", side_effect=OSError("网络不可用")):
            with self.assertRaises(OllamaUnreachableError):
                client.version()


class TagsAndShowTests(unittest.TestCase):
    """模型列表与模型信息的归一化。"""

    def test_tags_are_normalized(self) -> None:
        client = OllamaHttpClient(http_config(use_proxy=True))
        with patch("urllib.request.urlopen", return_value=FakeResponse(TAGS_BODY)):
            models = client.tags()
        self.assertEqual([m["name"] for m in models], ["qwen2.5:7b", "deepseek-r1:7b"])
        self.assertEqual(models[0]["size"], 4683087332)
        self.assertEqual(models[0]["modifiedAt"], "2026-08-11T18:08:24Z")
        self.assertNotIn("digest", models[0])  # 不把无关字段透传出去

    def test_empty_tags_list_is_distinct_from_failure(self) -> None:
        client = OllamaHttpClient(http_config(use_proxy=True))
        with patch("urllib.request.urlopen", return_value=FakeResponse(b'{"models": []}')):
            self.assertEqual(client.tags(), [])

    def test_tags_structure_error(self) -> None:
        client = OllamaHttpClient(http_config(use_proxy=True))
        for body in (b"{}", b'{"models": "oops"}', b"[]"):
            with self.subTest(body=body):
                with patch("urllib.request.urlopen", return_value=FakeResponse(body)):
                    with self.assertRaises(OllamaResponseFormatError):
                        client.tags()

    def test_show_returns_compact_fields_only(self) -> None:
        client = OllamaHttpClient(http_config(use_proxy=True))
        with patch("urllib.request.urlopen", return_value=FakeResponse(SHOW_BODY)):
            info = client.show("qwen2.5:7b")
        self.assertEqual(info["name"], "qwen2.5:7b")
        self.assertEqual(info["family"], "qwen2")
        self.assertEqual(info["parameterSize"], "7.6B")
        self.assertEqual(info["quantizationLevel"], "Q4_K_M")
        self.assertEqual(info["capabilities"], ["completion", "tools"])
        self.assertTrue(info["hasModelInfo"])
        # 大字段不得进入响应
        self.assertNotIn("license", info)
        self.assertNotIn("modelfile", info)
        self.assertNotIn("model_info", info)

    def test_show_uses_post_with_name_payload(self) -> None:
        client = OllamaHttpClient(http_config(use_proxy=True))
        with patch("urllib.request.urlopen", return_value=FakeResponse(SHOW_BODY)) as urlopen_mock:
            client.show("qwen2.5:7b")
        request = urlopen_mock.call_args[0][0]
        self.assertEqual(request.get_method(), "POST")
        self.assertEqual(json.loads(request.data.decode("utf-8")), {"name": "qwen2.5:7b"})


class ConfigInvalidTests(unittest.TestCase):
    """配置非法 → 不发起任何请求。"""

    def test_invalid_config_raises_without_any_request(self) -> None:
        config = OllamaConfig.from_env(env={ENV_OLLAMA_USE_PROXY: "maybe"})
        self.assertFalse(config.valid)
        client = OllamaHttpClient(config)
        with patch("urllib.request.urlopen") as urlopen_mock:
            with self.assertRaises(OllamaConfigInvalidError) as ctx:
                client.version()
            urlopen_mock.assert_not_called()
        self.assertEqual(ctx.exception.kind, KIND_CONFIG_INVALID)

    def test_invalid_client_reports_on_chat(self) -> None:
        client = InvalidOllamaClient(model="qwen2.5:7b", reason="LOCALRAG_OLLAMA_USE_PROXY 非法")
        self.assertEqual(client.model, "qwen2.5:7b")
        with self.assertRaises(OllamaConfigInvalidError) as ctx:
            client.chat([{"role": "user", "content": "q"}])
        self.assertIn("配置无效", str(ctx.exception))


class EffectiveProxyTests(unittest.TestCase):
    """`effective_proxy_for` 仅用于错误归类，必须尊重系统 bypass 规则。"""

    def test_bypassed_host_returns_none(self) -> None:
        with patch("urllib.request.proxy_bypass", return_value=True):
            self.assertIsNone(effective_proxy_for("http://127.0.0.1:11434"))

    def test_remote_host_returns_system_proxy(self) -> None:
        with patch("urllib.request.proxy_bypass", return_value=False), patch(
            "urllib.request.getproxies", return_value={"http": "http://127.0.0.1:7897"}
        ):
            self.assertEqual(effective_proxy_for("http://ollama.example.com"), "http://127.0.0.1:7897")

    def test_env_pollution_does_not_hide_system_proxy(self) -> None:
        """回归防护：``getproxies()`` 被 `_proxy` 结尾的环境变量污染时仍能取到系统代理。

        CPython 的实现是 ``getproxies_environment() or getproxies_registry()``，
        因此环境里只要出现任意 `*_proxy` 变量，注册表里的代理就不会被读取。
        """
        with patch("urllib.request.proxy_bypass", return_value=False), patch(
            "urllib.request.getproxies", return_value={"localrag_ollama_use": "false"}
        ), patch(
            "urllib.request.getproxies_registry",
            return_value={"http": "http://127.0.0.1:7897"},
            create=True,
        ):
            self.assertEqual(effective_proxy_for("http://ollama.example.com"), "http://127.0.0.1:7897")

    def test_no_proxy_at_all_returns_none(self) -> None:
        with patch("urllib.request.proxy_bypass", return_value=False), patch(
            "urllib.request.getproxies", return_value={}
        ), patch("urllib.request.getproxies_registry", return_value={}, create=True):
            self.assertIsNone(effective_proxy_for("http://ollama.example.com"))


if __name__ == "__main__":
    unittest.main()
