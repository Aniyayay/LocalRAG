"""TXT 文档解析器。

使用标准库完成文本文件读取与严格解码，输出统一的 ParsedDocument。

编码策略（按顺序尝试，严格解码，不做静默丢弃或替换）：
1. utf-8-sig：兼容带 BOM 与不带 BOM 的 UTF-8；
2. gb18030：简体中文 Windows 文本的常见回退编码；
3. 两者均严格解码失败 → DecodeError。

注意：这不是通用的"编码自动识别"，GB18030 对部分非 UTF-8 字节序列也能成功解码。
"""

from __future__ import annotations

import os

from .base import (
    DecodeError,
    DocumentReadError,
    ParsedDocument,
    ParserError,
    UnsupportedFormatError,
)

_SUPPORTED_SUFFIX = ".txt"
_ENCODING_ORDER = ("utf-8-sig", "gb18030")
_UTF8_BOM = b"\xef\xbb\xbf"


def parse_txt(path: str | os.PathLike) -> ParsedDocument:
    """解析一个文本文件，返回统一的 ParsedDocument。

    行为约定：
    - 扩展名必须是 .txt（大小写不敏感）；扩展名检查先于内容读取；
    - 扩展名不是 .txt（含无扩展名）→ UnsupportedFormatError；
    - 文件不存在 / 路径是目录 / 读取失败 → DocumentReadError；
    - 解码顺序 utf-8-sig → gb18030，均严格失败 → DecodeError；
    - 整个文件按一个逻辑单元处理：page_texts=[text]、page_count=1；
    - 0 字节文件、仅 UTF-8 BOM 文件、纯空白文件均不抛异常，仅记录 warning；
    - metadata 记录实际成功的编码（encoding）。

    参数：
        path: 文本文件路径（str 或 os.PathLike）。

    返回：
        ParsedDocument。
    """
    file_path = os.fspath(path)
    file_name = os.path.basename(file_path)
    file_type = os.path.splitext(file_name)[1].lstrip(".").lower()

    if not os.path.exists(file_path):
        raise DocumentReadError(f"文件不存在: {file_path}")
    if os.path.isdir(file_path):
        raise DocumentReadError(f"路径是目录，无法作为 TXT 读取: {file_path}")
    if file_type != "txt":
        raise UnsupportedFormatError(
            f"不支持的文件类型: {file_type or '(无扩展名)'}；parse_txt 仅支持 .txt 文件: {file_path}"
        )

    try:
        file_size = os.path.getsize(file_path)
    except OSError as exc:
        raise DocumentReadError(f"无法读取文件属性: {file_path}: {exc}") from None

    # 不依赖 os.access（在 ACL/沙箱环境下不可靠）：直接读取字节，失败统一转 DocumentReadError。
    try:
        with open(file_path, "rb") as handle:
            raw_bytes = handle.read()
    except OSError as exc:
        raise DocumentReadError(f"无法读取文件内容: {file_path}: {exc}") from None

    # 严格解码：utf-8-sig 必须优先，gb18030 仅作为回退。
    text: str | None = None
    encoding: str | None = None
    decode_failures: list[str] = []
    for candidate in _ENCODING_ORDER:
        try:
            text = raw_bytes.decode(candidate)
            encoding = candidate
            break
        except UnicodeDecodeError as exc:
            decode_failures.append(f"{candidate}: {exc.reason or exc}")

    if text is None:
        raise DecodeError(
            "无法解码文本文件（已尝试严格解码 "
            + " 与 ".join(_ENCODING_ORDER)
            + f"）: {file_path}: "
            + "; ".join(decode_failures)
        )

    warnings: list[str] = []
    if file_size == 0:
        warnings.append("文件为空（0 字节）")
    elif raw_bytes == _UTF8_BOM:
        warnings.append("文件仅包含 UTF-8 BOM，没有实际内容")
    elif not text.strip():
        warnings.append("文件只包含空白内容")

    metadata: dict = {
        "source_path": os.path.abspath(file_path),
        "file_name": file_name,
        "file_type": file_type,
        "file_size": file_size,
        "page_count": 1,
        "encoding": encoding,
    }

    return ParsedDocument(
        file_name=file_name,
        file_type=file_type,
        file_size=file_size,
        text=text,
        page_texts=[text],
        page_count=1,
        metadata=metadata,
        warnings=warnings,
    )
