"""PHASE 6-D-1：Ollama 统一配置入口测试（纯单元，无网络、无文件）。

覆盖：
- 环境变量缺失 → 既有默认值（不改变历史行为）；
- 自定义 URL / 模型 / 代理策略；
- `USE_PROXY` 取值解析（true/false/1/0/yes/no/on/off，大小写不敏感）；
- 非法 URL / 空模型名 / 非法代理值 → ``valid=False`` 且 ``errors`` 说明原因，
  **不静默形成不明确的运行状态**；
- 显式参数覆盖环境变量（保持既有调用语义）；
- URL 脱敏（不得把凭据带进日志/响应）。
"""

from __future__ import annotations

import unittest

from backend.ollama_config import (
    DEFAULT_OLLAMA_BASE_URL,
    DEFAULT_OLLAMA_MODEL,
    DEFAULT_OLLAMA_USE_PROXY,
    ENV_OLLAMA_BASE_URL,
    ENV_OLLAMA_MODEL,
    ENV_OLLAMA_PROXY_ENABLED,
    ENV_OLLAMA_PROXY_MODE,
    ENV_OLLAMA_USE_PROXY,
    PROXY_MODE_DIRECT,
    PROXY_MODE_SYSTEM,
    OllamaConfig,
    normalize_base_url,
    normalize_model,
    normalize_proxy_mode,
    normalize_use_proxy,
    redact_url,
)


class DefaultsTests(unittest.TestCase):
    """未设置任何环境变量时，必须与 PHASE 6-D 之前的默认行为完全一致。"""

    def test_defaults_are_the_historical_values(self) -> None:
        config = OllamaConfig.from_env(env={})
        self.assertEqual(config.base_url, "http://127.0.0.1:11434")
        self.assertEqual(config.model, "qwen2.5:7b")
        self.assertIs(config.use_proxy, True)
        self.assertEqual(config.proxy_mode, PROXY_MODE_SYSTEM)
        self.assertTrue(config.valid)
        self.assertEqual(config.errors, ())
        # 常量本身也必须保持（其他模块/测试直接引用）
        self.assertEqual(DEFAULT_OLLAMA_BASE_URL, "http://127.0.0.1:11434")
        self.assertEqual(DEFAULT_OLLAMA_MODEL, "qwen2.5:7b")
        self.assertIs(DEFAULT_OLLAMA_USE_PROXY, True)

    def test_raw_values_are_none_when_unset(self) -> None:
        config = OllamaConfig.from_env(env={})
        self.assertIsNone(config.raw_base_url)
        self.assertIsNone(config.raw_model)
        self.assertIsNone(config.raw_use_proxy)


class CustomConfigTests(unittest.TestCase):
    """自定义 URL / 模型 / 代理策略。"""

    def test_custom_values_are_applied(self) -> None:
        config = OllamaConfig.from_env(
            env={
                ENV_OLLAMA_BASE_URL: "http://192.168.1.50:11434/",
                ENV_OLLAMA_MODEL: "deepseek-r1:7b",
                ENV_OLLAMA_USE_PROXY: "false",
            }
        )
        self.assertTrue(config.valid)
        self.assertEqual(config.base_url, "http://192.168.1.50:11434")  # 尾部斜杠被归一
        self.assertEqual(config.model, "deepseek-r1:7b")
        self.assertIs(config.use_proxy, False)
        self.assertEqual(config.proxy_mode, PROXY_MODE_DIRECT)
        self.assertEqual(config.raw_base_url, "http://192.168.1.50:11434/")

    def test_https_and_subpath_are_preserved(self) -> None:
        config = OllamaConfig.from_env(env={ENV_OLLAMA_BASE_URL: "https://ollama.example.com/proxy/"})
        self.assertTrue(config.valid)
        self.assertEqual(config.base_url, "https://ollama.example.com/proxy")

    def test_use_proxy_true_tokens(self) -> None:
        for token in ("true", "TRUE", "1", "yes", "on", "  True  "):
            with self.subTest(token=token):
                config = OllamaConfig.from_env(env={ENV_OLLAMA_USE_PROXY: token})
                self.assertTrue(config.valid)
                self.assertIs(config.use_proxy, True)

    def test_use_proxy_false_tokens(self) -> None:
        for token in ("false", "FALSE", "0", "no", "off"):
            with self.subTest(token=token):
                config = OllamaConfig.from_env(env={ENV_OLLAMA_USE_PROXY: token})
                self.assertTrue(config.valid)
                self.assertIs(config.use_proxy, False)


class InvalidConfigTests(unittest.TestCase):
    """非法配置必须显式暴露，不得静默生效。"""

    def test_invalid_url_is_reported_and_falls_back_to_default(self) -> None:
        config = OllamaConfig.from_env(env={ENV_OLLAMA_BASE_URL: "ftp://example.com"})
        self.assertFalse(config.valid)
        self.assertTrue(any(ENV_OLLAMA_BASE_URL in e for e in config.errors))
        self.assertEqual(config.base_url, DEFAULT_OLLAMA_BASE_URL)  # 生效值回退默认
        self.assertEqual(config.raw_base_url, "ftp://example.com")  # 原始值保留以便展示

    def test_empty_url_is_invalid(self) -> None:
        config = OllamaConfig.from_env(env={ENV_OLLAMA_BASE_URL: "   "})
        self.assertFalse(config.valid)
        self.assertIn("不能为空", "；".join(config.errors))

    def test_url_with_blank_is_invalid(self) -> None:
        config = OllamaConfig.from_env(env={ENV_OLLAMA_BASE_URL: "http://127.0.0.1:11434 x"})
        self.assertFalse(config.valid)

    def test_empty_model_is_invalid(self) -> None:
        config = OllamaConfig.from_env(env={ENV_OLLAMA_MODEL: "   "})
        self.assertFalse(config.valid)
        self.assertEqual(config.model, DEFAULT_OLLAMA_MODEL)
        self.assertTrue(any(ENV_OLLAMA_MODEL in e for e in config.errors))

    def test_model_with_inner_space_is_invalid(self) -> None:
        config = OllamaConfig.from_env(env={ENV_OLLAMA_MODEL: "qwen 2.5:7b"})
        self.assertFalse(config.valid)

    def test_invalid_proxy_token_is_invalid(self) -> None:
        config = OllamaConfig.from_env(env={ENV_OLLAMA_USE_PROXY: "maybe"})
        self.assertFalse(config.valid)
        self.assertTrue(any(ENV_OLLAMA_USE_PROXY in e for e in config.errors))
        self.assertIs(config.use_proxy, True)  # 生效值回退默认

    def test_multiple_errors_are_all_reported(self) -> None:
        config = OllamaConfig.from_env(
            env={
                ENV_OLLAMA_BASE_URL: "not-a-url",
                ENV_OLLAMA_MODEL: "",
                ENV_OLLAMA_USE_PROXY: "sometimes",
            }
        )
        self.assertFalse(config.valid)
        self.assertEqual(len(config.errors), 3)
        joined = "；".join(config.errors)
        for env_name in (ENV_OLLAMA_BASE_URL, ENV_OLLAMA_MODEL, ENV_OLLAMA_USE_PROXY):
            self.assertIn(env_name, joined)


class OverrideTests(unittest.TestCase):
    """显式参数优先于环境变量（保持既有 `InternalAIService(...)` 调用语义）。"""

    def test_explicit_values_win_over_env(self) -> None:
        base = OllamaConfig.from_env(
            env={ENV_OLLAMA_BASE_URL: "http://env-host:11434", ENV_OLLAMA_MODEL: "env-model"}
        )
        config = base.with_overrides(base_url="http://arg-host:1234/", model="arg-model", use_proxy=False)
        self.assertTrue(config.valid)
        self.assertEqual(config.base_url, "http://arg-host:1234")
        self.assertEqual(config.model, "arg-model")
        self.assertIs(config.use_proxy, False)

    def test_none_override_keeps_existing_value(self) -> None:
        base = OllamaConfig.from_env(env={ENV_OLLAMA_MODEL: "env-model"})
        config = base.with_overrides(base_url=None, model=None, use_proxy=None)
        self.assertEqual(config.model, "env-model")
        self.assertEqual(config.base_url, DEFAULT_OLLAMA_BASE_URL)

    def test_invalid_override_is_reported(self) -> None:
        base = OllamaConfig.from_env(env={})
        config = base.with_overrides(base_url="still-not-a-url")
        self.assertFalse(config.valid)
        self.assertTrue(any("显式 base_url" in e for e in config.errors))

    def test_with_model_only_replaces_model(self) -> None:
        base = OllamaConfig.from_env(env={})
        config = base.with_model("another:latest")
        self.assertEqual(config.model, "another:latest")
        self.assertEqual(config.base_url, base.base_url)
        self.assertIs(config.use_proxy, base.use_proxy)


class ProxyEnvNamingTests(unittest.TestCase):
    """代理开关的环境变量命名（含 `_proxy` 结尾命名风险的回归防护）。

    背景：CPython ``urllib.request.getproxies()`` 会把**任何**以 `_proxy` 结尾的环境变量
    当作代理配置（``getproxies_environment() or getproxies_registry()``），
    因此 ``LOCALRAG_OLLAMA_USE_PROXY`` 这类名字会让系统代理从 urllib 视野中消失。
    正式名称改为 ``..._PROXY_MODE`` / ``..._PROXY_ENABLED``，旧名仍然兼容但会给出提示。
    """

    def test_proxy_mode_direct(self) -> None:
        config = OllamaConfig.from_env(env={ENV_OLLAMA_PROXY_MODE: "direct"})
        self.assertTrue(config.valid)
        self.assertIs(config.use_proxy, False)
        self.assertEqual(config.proxy_mode, PROXY_MODE_DIRECT)
        self.assertEqual(config.proxy_source, ENV_OLLAMA_PROXY_MODE)
        self.assertEqual(config.warnings, ())

    def test_proxy_mode_system(self) -> None:
        config = OllamaConfig.from_env(env={ENV_OLLAMA_PROXY_MODE: "SYSTEM"})
        self.assertTrue(config.valid)
        self.assertIs(config.use_proxy, True)
        self.assertEqual(config.proxy_mode, PROXY_MODE_SYSTEM)

    def test_proxy_enabled_false(self) -> None:
        config = OllamaConfig.from_env(env={ENV_OLLAMA_PROXY_ENABLED: "false"})
        self.assertTrue(config.valid)
        self.assertIs(config.use_proxy, False)
        self.assertEqual(config.proxy_source, ENV_OLLAMA_PROXY_ENABLED)

    def test_invalid_proxy_mode_is_reported(self) -> None:
        config = OllamaConfig.from_env(env={ENV_OLLAMA_PROXY_MODE: "sometimes"})
        self.assertFalse(config.valid)
        self.assertTrue(any(ENV_OLLAMA_PROXY_MODE in e for e in config.errors))

    def test_legacy_name_still_works_but_warns(self) -> None:
        config = OllamaConfig.from_env(env={ENV_OLLAMA_USE_PROXY: "false"})
        self.assertTrue(config.valid)  # 兼容：仍然生效
        self.assertIs(config.use_proxy, False)
        self.assertEqual(config.proxy_source, ENV_OLLAMA_USE_PROXY)
        self.assertEqual(len(config.warnings), 1)
        self.assertIn("_proxy", config.warnings[0])
        self.assertIn(ENV_OLLAMA_PROXY_MODE, config.warnings[0])

    def test_new_names_take_precedence_over_legacy(self) -> None:
        config = OllamaConfig.from_env(
            env={
                ENV_OLLAMA_USE_PROXY: "false",
                ENV_OLLAMA_PROXY_MODE: "system",
                ENV_OLLAMA_PROXY_ENABLED: "false",
            }
        )
        self.assertTrue(config.valid)
        self.assertIs(config.use_proxy, True)  # PROXY_MODE 优先
        self.assertEqual(config.proxy_source, ENV_OLLAMA_PROXY_MODE)
        self.assertEqual(len(config.warnings), 1)  # 仍然提示旧名风险

    def test_describe_exposes_proxy_source_and_warnings(self) -> None:
        config = OllamaConfig.from_env(env={ENV_OLLAMA_PROXY_MODE: "direct"})
        described = config.describe()
        self.assertEqual(described["proxySource"], ENV_OLLAMA_PROXY_MODE)
        self.assertEqual(described["warnings"], [])
        legacy = OllamaConfig.from_env(env={ENV_OLLAMA_USE_PROXY: "true"})
        self.assertEqual(len(legacy.describe()["warnings"]), 1)

    def test_normalize_proxy_mode_accepts_aliases(self) -> None:
        for token in ("system", "proxy", "auto", "default", "true", "1"):
            with self.subTest(token=token):
                self.assertIs(normalize_proxy_mode(token), True)
        for token in ("direct", "none", "off", "bypass", "false", "0"):
            with self.subTest(token=token):
                self.assertIs(normalize_proxy_mode(token), False)


class NormalizerTests(unittest.TestCase):
    """三个归一化函数的边界行为。"""

    def test_normalize_base_url_strips_trailing_slash(self) -> None:
        self.assertEqual(normalize_base_url("http://host:11434/"), "http://host:11434")
        self.assertEqual(normalize_base_url(" http://host:11434 "), "http://host:11434")

    def test_normalize_base_url_rejects_missing_scheme_and_host(self) -> None:
        for value in ("host:11434", "http://", "", "  "):
            with self.subTest(value=value):
                with self.assertRaises(ValueError):
                    normalize_base_url(value)

    def test_normalize_model_strips_and_rejects_blank(self) -> None:
        self.assertEqual(normalize_model("  qwen2.5:7b  "), "qwen2.5:7b")
        for value in ("", "   ", "a b", "x" * 201):
            with self.subTest(value=value):
                with self.assertRaises(ValueError):
                    normalize_model(value)

    def test_normalize_use_proxy_accepts_bool_and_tokens(self) -> None:
        self.assertIs(normalize_use_proxy(True), True)
        self.assertIs(normalize_use_proxy(False), False)
        self.assertIs(normalize_use_proxy("yes"), True)
        self.assertIs(normalize_use_proxy("NO"), False)
        with self.assertRaises(ValueError):
            normalize_use_proxy("perhaps")


class DescribeAndRedactionTests(unittest.TestCase):
    """状态接口使用的配置描述必须脱敏。"""

    def test_describe_has_no_credentials(self) -> None:
        config = OllamaConfig.from_env(
            env={ENV_OLLAMA_BASE_URL: "http://user:secret@10.0.0.5:11434", ENV_OLLAMA_USE_PROXY: "false"}
        )
        described = config.describe()
        serialized = str(described)
        self.assertNotIn("secret", serialized)
        self.assertNotIn("user:", serialized)
        self.assertEqual(described["baseUrl"], "http://10.0.0.5:11434")
        self.assertEqual(described["proxyMode"], PROXY_MODE_DIRECT)
        self.assertFalse(described["useProxy"])
        self.assertTrue(described["valid"])

    def test_describe_reports_errors_when_invalid(self) -> None:
        config = OllamaConfig.from_env(env={ENV_OLLAMA_USE_PROXY: "nope"})
        described = config.describe()
        self.assertFalse(described["valid"])
        self.assertEqual(len(described["errors"]), 1)

    def test_describe_accepts_model_override_view(self) -> None:
        config = OllamaConfig.from_env(env={})
        self.assertEqual(config.describe(model="runtime-model")["model"], "runtime-model")

    def test_redact_url(self) -> None:
        self.assertEqual(redact_url("http://u:p@h:8080/x"), "http://h:8080/x")
        self.assertEqual(redact_url("http://h:11434"), "http://h:11434")


if __name__ == "__main__":
    unittest.main()
