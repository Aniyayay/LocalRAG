"""Ollama HTTP 通信的统一入口（PHASE 6-D-1）。

职责边界：

- 所有对 Ollama 的只读查询（``/api/version``、``/api/tags``、``/api/show``）都经本模块发出，
  **共用同一份配置（地址）与同一套代理策略**；
- 把底层异常归一为可区分的错误类型（代理问题 / 不可达 / 超时 / HTTP 错误 / 响应解析错误），
  便于状态接口如实说明"为什么不可用"；
- 提供 :func:`make_opener` 与 :func:`apply_opener`，让既有 ``OllamaChatClient``
  （``/api/chat``）复用同一代理策略，**不改变其异常文案与问答契约**。

明确不做：

- 不调用 ``/api/generate``、``/api/pull``、``/api/delete``（本阶段禁止生成探测与模型管理）；
- 不启动/停止 Ollama，不读写任何文件，不修改系统代理；
- 不记录完整 URL 中的用户凭据（统一经 :func:`backend.ollama_config.redact_url` 脱敏）。
"""

from __future__ import annotations

import json
import socket
import urllib.error
import urllib.request
from typing import Any
from urllib.parse import urlsplit

from backend.ollama_config import OllamaConfig, redact_url

# ---------------------------------------------------------------------------
# 超时（秒）：只读查询必须短超时，避免健康/状态接口把请求拖住
# ---------------------------------------------------------------------------

DEFAULT_VERSION_TIMEOUT = 2.0
DEFAULT_TAGS_TIMEOUT = 5.0
DEFAULT_SHOW_TIMEOUT = 5.0

# 响应体最多回显多少字节到错误信息里（避免把整页 HTML/大 JSON 塞进日志）
_MAX_BODY_SNIPPET = 200

# 错误种类（对外稳定标识，Java/前端可据此分流，不必解析中文文案）
KIND_CONFIG_INVALID = "config_invalid"
KIND_UNREACHABLE = "unreachable"
KIND_PROXY_UNREACHABLE = "proxy_unreachable"
KIND_TIMEOUT = "timeout"
KIND_HTTP_ERROR = "http_error"
KIND_INVALID_RESPONSE = "invalid_response"
KIND_NOT_SUPPORTED = "not_supported"
KIND_MODEL_MISSING = "model_missing"


class OllamaError(RuntimeError):
    """Ollama 通信相关错误的基类（不伪装成"检索无据"的拒答）。"""

    kind: str = "error"

    def __init__(
        self,
        message: str,
        *,
        kind: str | None = None,
        status_code: int | None = None,
        detail: str | None = None,
    ) -> None:
        super().__init__(message)
        if kind is not None:
            self.kind = kind
        self.status_code = status_code
        self.detail = detail

    def describe(self) -> dict:
        """结构化描述（供状态接口直接内联）。"""
        payload: dict[str, Any] = {"kind": self.kind, "message": str(self)}
        if self.status_code is not None:
            payload["statusCode"] = self.status_code
        if self.detail:
            payload["detail"] = self.detail
        return payload


class OllamaConfigInvalidError(OllamaError):
    """配置非法，因此无法（也不允许）尝试连接。"""

    kind = KIND_CONFIG_INVALID


class OllamaUnreachableError(OllamaError):
    """连不上 Ollama（直连模式下的连接失败，或非代理原因的失败）。"""

    kind = KIND_UNREACHABLE


class OllamaProxyError(OllamaError):
    """经由系统代理时失败（代理本身不可用或拒绝转发）。"""

    kind = KIND_PROXY_UNREACHABLE


class OllamaTimeoutError(OllamaError):
    """请求超时。"""

    kind = KIND_TIMEOUT


class OllamaHttpStatusError(OllamaError):
    """Ollama 返回了 HTTP 错误状态码（如 404 表示模型不存在）。"""

    kind = KIND_HTTP_ERROR


class OllamaResponseFormatError(OllamaError):
    """响应不是合法 JSON，或结构不符合预期。"""

    kind = KIND_INVALID_RESPONSE


class OllamaModelNotFoundError(OllamaError):
    """选定模型不在 ``/api/tags`` 返回的已安装列表中（本应用不会自动下载）。"""

    kind = KIND_MODEL_MISSING


# ---------------------------------------------------------------------------
# 代理策略
# ---------------------------------------------------------------------------


def resolve_system_proxies() -> dict[str, str]:
    """解析当前**实际生效**的系统代理（只读，不修改系统设置）。

    CPython 的 ``getproxies()`` 语义是 ``getproxies_environment() or getproxies_registry()``：
    只要环境里存在任意以 ``_proxy`` 结尾的变量，注册表里的代理就不会被读取。
    为此这里做一次兜底合并，保证"系统代理模式"真的拿到系统代理，而不是静默直连。
    """
    proxies = dict(urllib.request.getproxies() or {})
    result = {key: proxies[key] for key in ("http", "https") if proxies.get(key)}
    if result:
        return result
    registry_getter = getattr(urllib.request, "getproxies_registry", None)
    if registry_getter is None:  # pragma: no cover - 非 Windows 平台
        return {}
    try:
        registry_proxies = registry_getter() or {}
    except Exception:  # pragma: no cover - 注册表不可读
        return {}
    return {key: registry_proxies[key] for key in ("http", "https") if registry_proxies.get(key)}


def _proxy_env_polluted() -> bool:
    """判断 urllib 的代理探测是否被 `*_proxy` 环境变量"污染"（有键但没有 http/https）。"""
    try:
        raw = dict(urllib.request.getproxies() or {})
    except Exception:  # pragma: no cover
        return False
    return bool(raw) and not (raw.get("http") or raw.get("https"))


def make_opener(use_proxy: bool):
    """按代理策略构造 urllib opener。

    - ``use_proxy=False`` → 返回 ``ProxyHandler({})`` 的 opener：**显式禁用代理**，确保直连。
    - ``use_proxy=True`` → 默认返回 ``None``，表示沿用 urllib 默认行为（即系统代理设置），
      从而保持既有代码路径与既有测试（patch ``urlopen``）可用；
      **例外**：当检测到代理探测被 `*_proxy` 环境变量污染时，返回一个用真实系统代理
      构造的 opener，避免"系统代理模式下静默直连"这种不明确状态。
    """
    if not use_proxy:
        return urllib.request.build_opener(urllib.request.ProxyHandler({}))
    if _proxy_env_polluted():
        proxies = resolve_system_proxies()
        if proxies:
            return urllib.request.build_opener(urllib.request.ProxyHandler(proxies))
    return None


def apply_opener(client: object, opener) -> None:
    """把 opener 注入到任意"支持该属性"的客户端（含测试替身），不改变其构造签名。"""
    try:
        setattr(client, "_opener", opener)
    except Exception:  # pragma: no cover - 只读属性等极端情况
        pass


def effective_proxy_for(url: str) -> str | None:
    """返回该地址在当前系统代理设置下**实际会使用**的代理；不使用代理时返回 ``None``。

    仅用于错误归类（判断失败是否由代理引起），不改变任何系统设置。

    实现上对 urllib 的一个已知陷阱做了兜底：``getproxies()`` 的语义是
    "环境变量优先、命中即不读注册表"（``getproxies_environment() or getproxies_registry()``），
    因此只要环境里存在任意以 ``_proxy`` 结尾的变量（哪怕与本模块无关），
    系统代理就会从视野中消失。若环境来源的结果里没有 http/https 项，这里再补读一次注册表。
    """
    try:
        parts = urlsplit(url)
        host = parts.hostname or ""
    except ValueError:  # pragma: no cover - 畸形地址
        return None
    if not host:
        return None
    try:
        if urllib.request.proxy_bypass(host):
            return None
    except Exception:  # pragma: no cover - 平台差异
        pass
    try:
        proxies = dict(urllib.request.getproxies() or {})
    except Exception:  # pragma: no cover
        return None
    http_proxy = proxies.get("http") or proxies.get("https")
    if http_proxy:
        return http_proxy
    # 兜底：环境变量里可能混入了非标准键，导致注册表代理未被读取
    registry_getter = getattr(urllib.request, "getproxies_registry", None)
    if registry_getter is not None:
        try:
            registry_proxies = registry_getter() or {}
        except Exception:  # pragma: no cover
            registry_proxies = {}
        return registry_proxies.get("http") or registry_proxies.get("https")
    return None


# ---------------------------------------------------------------------------
# HTTP 客户端
# ---------------------------------------------------------------------------


class OllamaHttpClient:
    """Ollama 只读查询客户端（version / tags / show），共用一套配置与代理策略。"""

    def __init__(
        self,
        config: OllamaConfig,
        *,
        version_timeout: float = DEFAULT_VERSION_TIMEOUT,
        tags_timeout: float = DEFAULT_TAGS_TIMEOUT,
        show_timeout: float = DEFAULT_SHOW_TIMEOUT,
        opener=None,
        use_explicit_opener: bool | None = None,
    ) -> None:
        self._config = config
        self._version_timeout = float(version_timeout)
        self._tags_timeout = float(tags_timeout)
        self._show_timeout = float(show_timeout)
        if opener is None and use_explicit_opener is None:
            opener = make_opener(config.use_proxy)
        self._opener = opener

    # ---------- 基础 ----------

    @property
    def config(self) -> OllamaConfig:
        return self._config

    @property
    def base_url(self) -> str:
        return self._config.base_url

    @property
    def uses_system_proxy(self) -> bool:
        """当前是否走系统代理（``_opener is None`` 表示沿用 urllib 默认行为）。"""
        return self._opener is None

    def _ensure_config_valid(self) -> None:
        if not self._config.valid:
            raise OllamaConfigInvalidError(
                "Ollama 配置无效：" + "；".join(self._config.errors),
                detail="；".join(self._config.errors),
            )

    def _request(
        self,
        path: str,
        *,
        timeout: float,
        payload: dict[str, Any] | None = None,
    ) -> bytes:
        """发出一次请求并返回原始响应体；所有底层异常在此归一。"""
        self._ensure_config_valid()
        url = self._config.base_url.rstrip("/") + path
        data = None
        headers = {"Accept": "application/json"}
        method = "GET"
        if payload is not None:
            data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            headers["Content-Type"] = "application/json"
            method = "POST"
        request = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            if self._opener is None:
                # 沿用 urllib 默认行为（系统代理）；保持该调用路径可被既有测试 patch
                with urllib.request.urlopen(request, timeout=timeout) as response:
                    return response.read()
            with self._opener.open(request, timeout=timeout) as response:
                return response.read()
        except urllib.error.HTTPError as exc:
            raise OllamaHttpStatusError(
                f"Ollama 返回 HTTP {exc.code}（{path}）",
                status_code=int(exc.code),
                detail=_read_error_body(exc),
            ) from None
        except urllib.error.URLError as exc:
            raise self._translate_url_error(exc, path) from None
        except (socket.timeout, TimeoutError):
            raise OllamaTimeoutError(
                f"Ollama 请求超时（{path}，{timeout:g} 秒）",
                detail=f"目标地址 {redact_url(url)}",
            ) from None
        except OSError as exc:
            raise OllamaUnreachableError(
                f"无法连接 Ollama（{path}）：{exc}",
                detail=f"目标地址 {redact_url(url)}",
            ) from None

    def _translate_url_error(self, exc: urllib.error.URLError, path: str) -> OllamaError:
        """把 URLError 归类为"代理问题 / 不可达 / 超时"。"""
        reason = getattr(exc, "reason", exc)
        target = redact_url(self._config.base_url)
        if isinstance(reason, (socket.timeout, TimeoutError)):
            return OllamaTimeoutError(
                f"Ollama 请求超时（{path}）：{reason}",
                detail=f"目标地址 {target}",
            )
        if self._opener is None:  # 走系统代理
            proxy = effective_proxy_for(self._config.base_url)
            if proxy:
                return OllamaProxyError(
                    f"经系统代理 {redact_url(proxy)} 无法连接 Ollama（{path}）：{reason}",
                    detail=f"目标地址 {target}；代理 {redact_url(proxy)}",
                )
        return OllamaUnreachableError(
            f"无法连接 Ollama（{path}）：{reason}",
            detail=f"目标地址 {target}",
        )

    def _request_json(self, path: str, *, timeout: float, payload: dict[str, Any] | None = None) -> Any:
        raw = self._request(path, timeout=timeout, payload=payload)
        try:
            return json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError) as exc:
            raise OllamaResponseFormatError(
                f"Ollama 响应不是合法 JSON（{path}）：{exc}",
                detail=f"响应片段：{raw[:_MAX_BODY_SNIPPET]!r}",
            ) from None

    # ---------- 三个只读接口 ----------

    def version(self) -> str:
        """``GET /api/version`` → 版本字符串。"""
        payload = self._request_json("/api/version", timeout=self._version_timeout)
        version = payload.get("version") if isinstance(payload, dict) else None
        if not isinstance(version, str) or not version.strip():
            raise OllamaResponseFormatError("Ollama 响应缺少 version 字段", detail=repr(payload)[:_MAX_BODY_SNIPPET])
        return version.strip()

    def tags(self) -> list[dict[str, Any]]:
        """``GET /api/tags`` → 已安装模型列表（归一为 name/size/modifiedAt）。

        返回 ``[]`` 表示"请求成功但没有任何模型"，与"请求失败"严格区分（失败会抛异常）。
        """
        payload = self._request_json("/api/tags", timeout=self._tags_timeout)
        if not isinstance(payload, dict) or "models" not in payload:
            raise OllamaResponseFormatError("Ollama /api/tags 响应结构不合法", detail=repr(payload)[:_MAX_BODY_SNIPPET])
        raw_models = payload.get("models")
        if not isinstance(raw_models, list):
            raise OllamaResponseFormatError("Ollama /api/tags 的 models 不是数组", detail=repr(raw_models)[:_MAX_BODY_SNIPPET])
        models: list[dict[str, Any]] = []
        for item in raw_models:
            if not isinstance(item, dict):
                continue
            name = item.get("name") or item.get("model")
            if not isinstance(name, str) or not name.strip():
                continue
            models.append(
                {
                    "name": name.strip(),
                    "size": item.get("size") if isinstance(item.get("size"), int) else None,
                    "modifiedAt": item.get("modified_at") if isinstance(item.get("modified_at"), str) else None,
                }
            )
        return models

    def show(self, model: str) -> dict[str, Any]:
        """``POST /api/show`` → 指定模型的元信息（只读取，不加载、不生成）。

        返回精简字段（不返回 license/template/modelfile 等大字段）。
        """
        payload = self._request_json("/api/show", timeout=self._show_timeout, payload={"name": model})
        if not isinstance(payload, dict):
            raise OllamaResponseFormatError("Ollama /api/show 响应不是对象", detail=repr(payload)[:_MAX_BODY_SNIPPET])
        details = payload.get("details") if isinstance(payload.get("details"), dict) else {}
        capabilities = payload.get("capabilities")
        return {
            "name": model,
            "family": details.get("family") if isinstance(details.get("family"), str) else None,
            "parameterSize": details.get("parameter_size") if isinstance(details.get("parameter_size"), str) else None,
            "quantizationLevel": (
                details.get("quantization_level") if isinstance(details.get("quantization_level"), str) else None
            ),
            "capabilities": [c for c in capabilities if isinstance(c, str)] if isinstance(capabilities, list) else [],
            "modifiedAt": payload.get("modified_at") if isinstance(payload.get("modified_at"), str) else None,
            "hasModelInfo": isinstance(payload.get("model_info"), dict),
        }


class InvalidOllamaClient:
    """配置非法时使用的占位 LLM 客户端。

    目的：**绝不**带着不确定的地址/模型去请求 Ollama，也绝不静默使用默认模型冒充用户配置。
    它满足 ``RAGPipeline`` 需要的 ``model`` 属性与 ``chat()`` 方法，调用时明确报错
    （由 ``RAGPipeline`` 包装为 ``LlmGenerationError`` → 上层 502，文案可读）。
    """

    def __init__(self, model: str, reason: str) -> None:
        self._model = model or ""
        self._reason = reason

    @property
    def model(self) -> str:
        return self._model

    def chat(self, messages) -> str:  # noqa: ANN001 - 与 OllamaChatClient 保持同签名
        raise OllamaConfigInvalidError(f"Ollama 配置无效，无法生成回答：{self._reason}", detail=self._reason)


def _read_error_body(exc: urllib.error.HTTPError) -> str | None:
    """读取 HTTP 错误的响应体片段（失败时不影响主错误）。"""
    try:
        body = exc.read()
    except Exception:  # pragma: no cover - 流已关闭等
        return None
    if not body:
        return None
    try:
        text = body.decode("utf-8", errors="replace").strip()
    except Exception:  # pragma: no cover
        return None
    return text[:_MAX_BODY_SNIPPET] if text else None
