"""内部 AI 服务的文档处理封装。

只做调度与封装：按扩展名分派到现有 PDF / DOCX / TXT Parser，
再用现有 chunking.split_document 切片；不修改任何解析或切片逻辑。

切片时携带 Chunk 数上限（默认 2000，与内部服务业务限制一致），超过上限时
split_document 会在生成过程中提前抛出 ChunkLimitExceeded（ValueError 子类），
调用方可在 Embedding 之前快速返回业务错误。
"""

from __future__ import annotations

import os
from pathlib import Path

from backend.chunking import Chunk, split_document
from backend.parsers.base import ParsedDocument, UnsupportedFormatError
from backend.parsers.docx_parser import parse_docx
from backend.parsers.pdf_parser import parse_pdf
from backend.parsers.txt_parser import parse_txt

SUPPORTED_EXTENSIONS = frozenset({".pdf", ".docx", ".txt"})
DEFAULT_CHUNK_SIZE = 256
DEFAULT_OVERLAP = 48
DEFAULT_MAX_CHUNKS_PER_DOCUMENT = 2000


def parse_document(path: str | os.PathLike) -> ParsedDocument:
    """按扩展名分派到对应解析器（扩展名检查先于内容解析）。"""
    suffix = Path(path).suffix.lower()
    if suffix == ".pdf":
        return parse_pdf(path)
    if suffix == ".docx":
        return parse_docx(path)
    if suffix == ".txt":
        return parse_txt(path)
    raise UnsupportedFormatError(f"不支持的文档格式: {suffix or '<无扩展名>'}")


def process_document(
    path: str | os.PathLike,
    document_id: str,
    *,
    chunk_size: int = DEFAULT_CHUNK_SIZE,
    overlap: int = DEFAULT_OVERLAP,
    max_chunks: int | None = DEFAULT_MAX_CHUNKS_PER_DOCUMENT,
) -> tuple[ParsedDocument, list[Chunk]]:
    """解析并切分一份文档，返回 (解析结果, Chunk 列表)。

    参数与 PHASE 2 默认值一致（chunk_size=256、overlap=48），不做任何调整。
    max_chunks 默认 2000（内部服务业务上限），超过时抛 ChunkLimitExceeded。
    """
    document = parse_document(path)
    chunks = split_document(
        document,
        document_id,
        chunk_size=chunk_size,
        overlap=overlap,
        max_chunks=max_chunks,
    )
    return document, chunks
