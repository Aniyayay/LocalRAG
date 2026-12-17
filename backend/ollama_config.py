"""Ollama 连接的统一配置入口（PHASE 6-D-1）。

职责边界（本模块**只做**这些事）：

1. 从环境变量读取 Ollama 连接配置，缺失时回落到既有默认值；
2. 对 URL、模型名、代理开关做合法性校验，把问题显式暴露为 ``errors``；
3. 提供"生效值"与"原始值"两套视图，便于状态接口如实展示；
4. 提供 URL 脱敏，避免把可能包含凭据的地址写进日志或响应。

本模块**不做**的事：

- 不做任何网络 I/O（全部在 ``backend.ollama_client``）；
- 不读写任何文件（配置持久化由 Java 负责，环境变量由启动器注入）；
- 不判断 Ollama 是否安装、进程归属或是否由 LocalRAG 启动（属 PHASE 6-D-4 启动器职责）。

设计要点（与 PHASE 6-D 实施准备文档 §5.2 一致）：

- **非法配置不会静默生效**：一旦校验失败，``valid=False``，``errors`` 记录全部问题；
  上层（状态/预检查/问答）据此明确报错，而不是带着不确定的地址继续请求。
- **生效值回退默认**：``base_url`` / ``model`` / ``use_proxy`` 在非法时取默认值，
  保证对象始终处于可用形态（不会因为一个坏环境变量导致整个 AI 服务无法构造），
  但 ``valid=False`` 会让所有 Ollama 能力显式不可用。
- ``raw_*`` 保留用户原始输入，便于在状态接口里显示"你配置了什么"。
"""

from __future__ import annotations

import os
from dataclasses import dataclass, field
from urllib.parse import urlsplit, urlunsplit

# ---------------------------------------------------------------------------
# 默认值（保持 PHASE 2 / 4 / 6-A 既有取值，不得改动）
# ---------------------------------------------------------------------------

DEFAULT_OLLAMA_BASE_URL = "http://127.0.0.1:11434"
DEFAULT_OLLAMA_MODEL = "qwen2.5:7b"
DEFAULT_OLLAMA_USE_PROXY = True

# ---------------------------------------------------------------------------
# 环境变量名（PHASE 6-D-1 最终命名，Java 与启动器按此对接）
#
# 【重要】代理开关**不能**命名为 `*_proxy` 结尾（例如 `LOCALRAG_OLLAMA_USE_PROXY`）：
# CPython 的 `urllib.request.getproxies_environment()` 会把**任何**以 `_proxy` 结尾的
# 环境变量当作代理配置，并以"环境变量优先、命中即不再读注册表"的方式返回
# （`getproxies()` 实现为 `getproxies_environment() or getproxies_registry()`）。
# 实测：设置 `LOCALRAG_OLLAMA_USE_PROXY=false` 后
# `urllib.request.getproxies()` 变成 `{'localrag_ollama_use': 'false'}`，
# 系统代理 127.0.0.1:7897 从 urllib 视野中消失——这会静默改变全部 HTTP 行为。
# 因此正式名称使用 `..._PROXY_MODE` / `..._PROXY_ENABLED`；
# 旧名 `LOCALRAG_OLLAMA_USE_PROXY` 仍被读取（兼容），但会产生一条 warnings 提示。
# ---------------------------------------------------------------------------

ENV_OLLAMA_BASE_URL = "LOCALRAG_OLLAMA_BASE_URL"
ENV_OLLAMA_MODEL = "LOCALRAG_OLLAMA_MODEL"
ENV_OLLAMA_PROXY_MODE = "LOCALRAG_OLLAMA_PROXY_MODE"
ENV_OLLAMA_PROXY_ENABLED = "LOCALRAG_OLLAMA_PROXY_ENABLED"
# 兼容旧名（不推荐；见上方说明）
ENV_OLLAMA_USE_PROXY = "LOCALRAG_OLLAMA_USE_PROXY"

# 代理策略的对外表述（供状态接口展示，不参与判定）
PROXY_MODE_SYSTEM = "system"
PROXY_MODE_DIRECT = "direct"

_TRUE_TOKENS = frozenset({"1", "true", "yes", "on", "y"})
_FALSE_TOKENS = frozenset({"0", "false", "no", "off", "n"})

_MAX_MODEL_NAME_LENGTH = 200

# 旧名带来的额外提示（不阻断，只记录）
LEGACY_PROXY_ENV_WARNING = (
    f"{ENV_OLLAMA_USE_PROXY} 以 _proxy 结尾，会被 CPython urllib 当作代理设置，"
    f"从而屏蔽系统代理探测；建议改用 {ENV_OLLAMA_PROXY_MODE}=system|direct "
    f"或 {ENV_OLLAMA_PROXY_ENABLED}=true|false"
)


class OllamaConfigValidationError(ValueError):
    """单个配置项校验失败（内部使用；聚合后由 ``OllamaConfig.from_env`` 收集）。"""


def normalize_base_url(value: object) -> str:
    """校验并归一化 Ollama 地址（去掉尾部斜杠）；非法时抛 ``OllamaConfigValidationError``。

    接受 ``http://`` / ``https://``，必须包含主机名，不允许空白字符。
    """
    if not isinstance(value, str):
        raise OllamaConfigValidationError("地址必须是字符串")
    candidate = value.strip()
    if not candidate:
        raise OllamaConfigValidationError("地址不能为空")
    if any(ch.isspace() for ch in candidate):
        raise OllamaConfigValidationError("地址不能包含空白字符")
    parts = urlsplit(candidate)
    if parts.scheme not in ("http", "https"):
        raise OllamaConfigValidationError("地址必须以 http:// 或 https:// 开头")
    if not parts.hostname:
        raise OllamaConfigValidationError("地址缺少主机名")
    try:
        parts.port  # noqa: B018 - 触发端口合法性校验
    except ValueError as exc:  # pragma: no cover - 端口越界等
        raise OllamaConfigValidationError(f"地址端口非法: {exc}") from None
    path = parts.path.rstrip("/")
    return urlunsplit((parts.scheme, parts.netloc, path, "", ""))


def normalize_model(value: object) -> str:
    """校验并归一化模型名；非法时抛 ``OllamaConfigValidationError``。

    模型名不允许包含空白（``qwen 2.5`` 这类会被 Ollama 拒绝），且长度有上限。
    """
    if not isinstance(value, str):
        raise OllamaConfigValidationError("模型名必须是字符串")
    candidate = value.strip()
    if not candidate:
        raise OllamaConfigValidationError("模型名不能为空")
    if any(ch.isspace() for ch in candidate):
        raise OllamaConfigValidationError("模型名不能包含空白字符")
    if len(candidate) > _MAX_MODEL_NAME_LENGTH:
        raise OllamaConfigValidationError(f"模型名过长（上限 {_MAX_MODEL_NAME_LENGTH} 字符）")
    return candidate


def normalize_use_proxy(value: object) -> bool:
    """校验代理开关；非法时抛 ``OllamaConfigValidationError``。

    接受 ``true/false``、``1/0``、``yes/no``、``on/off``（大小写不敏感）。
    """
    if isinstance(value, bool):
        return value
    if not isinstance(value, str):
        raise OllamaConfigValidationError("代理开关必须是 true 或 false")
    token = value.strip().lower()
    if not token:
        raise OllamaConfigValidationError("代理开关不能为空")
    if token in _TRUE_TOKENS:
        return True
    if token in _FALSE_TOKENS:
        return False
    raise OllamaConfigValidationError("代理开关只能是 true 或 false")


def normalize_proxy_mode(value: object) -> bool:
    """校验代理模式（``system`` / ``direct``），返回等价的布尔值。

    ``system`` → ``True``（沿用系统代理）、``direct`` → ``False``（显式直连）。
    同时接受 ``true/false`` 等价取值，便于与 ``..._PROXY_ENABLED`` 统一处理。
    """
    if isinstance(value, bool):
        return value
    if not isinstance(value, str):
        raise OllamaConfigValidationError("代理模式必须是 system 或 direct")
    token = value.strip().lower()
    if not token:
        raise OllamaConfigValidationError("代理模式不能为空")
    if token in (PROXY_MODE_SYSTEM, "proxy", "auto", "default"):
        return True
    if token in (PROXY_MODE_DIRECT, "none", "off", "bypass"):
        return False
    return normalize_use_proxy(token)


def redact_url(url: str) -> str:
    """去掉 URL 中的用户信息，避免把凭据写进日志/响应。"""
    try:
        parts = urlsplit(url)
    except ValueError:  # pragma: no cover - 极端畸形输入
        return "<无法解析的地址>"
    if not parts.netloc:
        return url
    host = parts.hostname or ""
    if parts.port:
        host = f"{host}:{parts.port}"
    return urlunsplit((parts.scheme, host, parts.path, "", ""))


@dataclass(frozen=True)
class OllamaConfig:
    """Ollama 连接的生效配置快照（不可变；一次构造、到处只读）。"""

    base_url: str = DEFAULT_OLLAMA_BASE_URL
    model: str = DEFAULT_OLLAMA_MODEL
    use_proxy: bool = DEFAULT_OLLAMA_USE_PROXY
    errors: tuple[str, ...] = field(default_factory=tuple)
    warnings: tuple[str, ...] = field(default_factory=tuple)
    raw_base_url: str | None = None
    raw_model: str | None = None
    raw_use_proxy: str | None = None
    proxy_source: str | None = None

    # ---------- 派生视图 ----------

    @property
    def valid(self) -> bool:
        """配置是否完全合法；``False`` 时不得发起任何 Ollama 请求。"""
        return not self.errors

    @property
    def proxy_mode(self) -> str:
        """``system``（沿用系统代理）或 ``direct``（显式直连）。"""
        return PROXY_MODE_SYSTEM if self.use_proxy else PROXY_MODE_DIRECT

    @property
    def safe_base_url(self) -> str:
        """脱敏后的地址，用于日志与响应。"""
        return redact_url(self.base_url)

    # ---------- 构造 ----------

    @classmethod
    def from_env(cls, env: "os._Environ[str] | dict[str, str] | None" = None) -> "OllamaConfig":
        """从环境变量构造配置；未设置的项使用默认值。

        校验失败的项**不生效**（回退默认值），但会记录到 ``errors`` 并置 ``valid=False``。
        代理开关的读取优先级：``..._PROXY_MODE`` > ``..._PROXY_ENABLED`` > 旧名
        ``..._USE_PROXY``（旧名会在 ``warnings`` 中提示命名风险，见文件头说明）。
        """
        source = os.environ if env is None else env
        raw_base = _read_env(source, ENV_OLLAMA_BASE_URL)
        raw_model = _read_env(source, ENV_OLLAMA_MODEL)

        errors: list[str] = []
        warnings: list[str] = []

        base_url = DEFAULT_OLLAMA_BASE_URL
        if raw_base is not None:
            try:
                base_url = normalize_base_url(raw_base)
            except OllamaConfigValidationError as exc:
                errors.append(f"{ENV_OLLAMA_BASE_URL} 非法：{exc}")

        model = DEFAULT_OLLAMA_MODEL
        if raw_model is not None:
            try:
                model = normalize_model(raw_model)
            except OllamaConfigValidationError as exc:
                errors.append(f"{ENV_OLLAMA_MODEL} 非法：{exc}")

        use_proxy = DEFAULT_OLLAMA_USE_PROXY
        raw_proxy: str | None = None
        proxy_source: str | None = None

        raw_mode = _read_env(source, ENV_OLLAMA_PROXY_MODE)
        raw_enabled = _read_env(source, ENV_OLLAMA_PROXY_ENABLED)
        raw_legacy = _read_env(source, ENV_OLLAMA_USE_PROXY)
        if raw_legacy is not None:
            warnings.append(LEGACY_PROXY_ENV_WARNING)

        if raw_mode is not None:
            raw_proxy, proxy_source = raw_mode, ENV_OLLAMA_PROXY_MODE
            try:
                use_proxy = normalize_proxy_mode(raw_mode)
            except OllamaConfigValidationError as exc:
                errors.append(f"{ENV_OLLAMA_PROXY_MODE} 非法：{exc}")
        elif raw_enabled is not None:
            raw_proxy, proxy_source = raw_enabled, ENV_OLLAMA_PROXY_ENABLED
            try:
                use_proxy = normalize_use_proxy(raw_enabled)
            except OllamaConfigValidationError as exc:
                errors.append(f"{ENV_OLLAMA_PROXY_ENABLED} 非法：{exc}")
        elif raw_legacy is not None:
            raw_proxy, proxy_source = raw_legacy, ENV_OLLAMA_USE_PROXY
            try:
                use_proxy = normalize_use_proxy(raw_legacy)
            except OllamaConfigValidationError as exc:
                errors.append(f"{ENV_OLLAMA_USE_PROXY} 非法：{exc}")

        return cls(
            base_url=base_url,
            model=model,
            use_proxy=use_proxy,
            errors=tuple(errors),
            warnings=tuple(warnings),
            raw_base_url=raw_base,
            raw_model=raw_model,
            raw_use_proxy=raw_proxy,
            proxy_source=proxy_source,
        )

    def with_overrides(
        self,
        *,
        base_url: str | None = None,
        model: str | None = None,
        use_proxy: bool | None = None,
    ) -> "OllamaConfig":
        """在现有配置上应用显式覆盖（显式入参优先于环境变量，保持既有调用语义）。

        覆盖值同样经过校验；覆盖失败时保留原值并把错误追加到 ``errors``。
        """
        errors = list(self.errors)
        new_base = self.base_url
        new_model = self.model
        new_proxy = self.use_proxy
        raw_base = self.raw_base_url
        raw_model = self.raw_model
        raw_proxy = self.raw_use_proxy

        if base_url is not None:
            raw_base = base_url if isinstance(base_url, str) else str(base_url)
            try:
                new_base = normalize_base_url(base_url)
            except OllamaConfigValidationError as exc:
                errors.append(f"显式 base_url 非法：{exc}")

        if model is not None:
            raw_model = model if isinstance(model, str) else str(model)
            try:
                new_model = normalize_model(model)
            except OllamaConfigValidationError as exc:
                errors.append(f"显式 model 非法：{exc}")

        if use_proxy is not None:
            raw_proxy = use_proxy if isinstance(use_proxy, str) else str(use_proxy)
            try:
                new_proxy = normalize_use_proxy(use_proxy)
            except OllamaConfigValidationError as exc:
                errors.append(f"显式 use_proxy 非法：{exc}")

        return OllamaConfig(
            base_url=new_base,
            model=new_model,
            use_proxy=new_proxy,
            errors=tuple(errors),
            warnings=self.warnings,
            raw_base_url=raw_base,
            raw_model=raw_model,
            raw_use_proxy=raw_proxy,
            proxy_source=self.proxy_source,
        )

    def with_model(self, model: str) -> "OllamaConfig":
        """返回仅替换模型的配置副本（用于运行时模型切换；不做校验）。"""
        return OllamaConfig(
            base_url=self.base_url,
            model=model,
            use_proxy=self.use_proxy,
            errors=self.errors,
            warnings=self.warnings,
            raw_base_url=self.raw_base_url,
            raw_model=self.raw_model,
            raw_use_proxy=self.raw_use_proxy,
            proxy_source=self.proxy_source,
        )

    # ---------- 对外描述 ----------

    def describe(self, *, model: str | None = None) -> dict:
        """状态接口使用的配置描述（已脱敏，不含凭据）。"""
        return {
            "baseUrl": self.safe_base_url,
            "model": model if model is not None else self.model,
            "useProxy": self.use_proxy,
            "proxyMode": self.proxy_mode,
            "proxySource": self.proxy_source,
            "valid": self.valid,
            "errors": list(self.errors),
            "warnings": list(self.warnings),
        }


def _read_env(source: object, name: str) -> str | None:
    """读取环境变量：未设置返回 ``None``（区别于设置为空字符串）。"""
    try:
        value = source.get(name)  # type: ignore[union-attr]
    except AttributeError:  # pragma: no cover - 防御性分支
        return None
    if value is None:
        return None
    return value if isinstance(value, str) else str(value)
