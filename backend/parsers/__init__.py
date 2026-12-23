"""LocalRAG 文档解析模块。

当前阶段仅提供统一数据模型与异常体系；
parse_document 入口将在 PHASE 2-A-2 等后续阶段实现。
"""

from .base import (
    DecodeError,
    DocumentReadError,
    ParsedDocument,
    ParserError,
    UnsupportedFormatError,
)

__all__ = [
    "ParsedDocument",
    "ParserError",
    "UnsupportedFormatError",
    "DecodeError",
    "DocumentReadError",
]
