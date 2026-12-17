"""DOCX 文档解析器。

使用 python-docx 提取 DOCX 正文（段落 + 表格，保持原文档顺序）与核心属性，
输出统一的 ParsedDocument。

DOCX 没有可靠的物理分页信息，因此整份文档按一个逻辑文本单元处理：
page_texts 长度为 1，page_count 为 1（空文档同样保留一个逻辑单元）。
"""

from __future__ import annotations

import os
from datetime import datetime

import docx
from docx.table import Table
from docx.text.paragraph import Paragraph

from .base import DocumentReadError, ParsedDocument, ParserError, UnsupportedFormatError

_SUPPORTED_SUFFIX = ".docx"


def parse_docx(path: str | os.PathLike) -> ParsedDocument:
    """解析一个 DOCX 文件，返回统一的 ParsedDocument。

    行为约定：
    - 使用 Document.iter_inner_content() 按文档原始顺序遍历段落与表格；
    - 段落文本直接收集，纯空白段落跳过；
    - 表格逐行提取：单元格以 "\\t" 分隔、行以 "\\n" 分隔，单元格内多段落以 "\\n" 连接；
      完全为空的表格跳过；非空表格保留行列结构；
    - 各非空文档块以 "\\n" 连接为 text；
    - page_texts=[text]、page_count=1（DOCX 无可靠分页）；
    - 空文档同样保留一个逻辑单元并记录 warning；
    - 文件不存在 / 目录 / 损坏或非 DOCX 内容 / 不可读 → DocumentReadError；
    - 扩展名不是 .docx（含 .doc）→ UnsupportedFormatError。

    参数：
        path: DOCX 文件路径（str 或 os.PathLike）。

    返回：
        ParsedDocument。

    异常：
        DocumentReadError: 文件不存在、路径是目录、不可读、损坏或非有效 DOCX。
        UnsupportedFormatError: 扩展名不是 .docx。
    """
    file_path = os.fspath(path)
    file_name = os.path.basename(file_path)
    file_type = os.path.splitext(file_name)[1].lstrip(".").lower()

    if not os.path.exists(file_path):
        raise DocumentReadError(f"文件不存在: {file_path}")
    if os.path.isdir(file_path):
        raise DocumentReadError(f"路径是目录，无法作为 DOCX 读取: {file_path}")
    if file_type != "docx":
        raise UnsupportedFormatError(
            f"不支持的文件类型: {file_type or '(无扩展名)'}；parse_docx 仅支持 .docx 文件: {file_path}"
        )

    try:
        file_size = os.path.getsize(file_path)
    except OSError as exc:
        raise DocumentReadError(f"无法读取文件属性: {file_path}: {exc}") from None

    # 不依赖 os.access（在 ACL/沙箱环境下不可靠）：直接尝试打开，失败统一转 DocumentReadError。
    try:
        document = docx.Document(file_path)
    except Exception as exc:  # python-docx / lxml / zipfile 的底层异常不向上层暴露
        raise DocumentReadError(
            f"无法打开 DOCX（文件损坏、加密或不是有效的 DOCX）: {file_path}: {exc}"
        ) from None

    warnings: list[str] = []
    blocks: list[str] = []

    # 按文档原始顺序遍历段落与表格，避免"先段落再表格"破坏阅读顺序。
    for item in document.iter_inner_content():
        if isinstance(item, Paragraph):
            paragraph_text = item.text
            if paragraph_text.strip():
                blocks.append(paragraph_text)
        elif isinstance(item, Table):
            table_text = _table_to_text(item)
            if table_text.strip():
                blocks.append(table_text)

    text = "\n".join(blocks)
    if not text.strip():
        warnings.append("文档中没有可提取的文本（文档为空或仅包含空白内容）")

    metadata: dict = {
        "source_path": os.path.abspath(file_path),
        "file_name": file_name,
        "file_type": file_type,
        "file_size": file_size,
        "page_count": 1,
    }
    core = _core_properties(document)
    if core is not None:
        for key in ("title", "subject", "author", "keywords", "comments"):
            value = getattr(core, key, "") or ""
            value = value.strip() if isinstance(value, str) else ""
            if value:
                metadata[key] = value
        for key in ("created", "modified"):
            value = getattr(core, key, None)
            if isinstance(value, datetime):
                metadata[key] = value.isoformat()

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


def _table_to_text(table: Table) -> str:
    """把表格转为文本：单元格以 \\t 分隔、行以 \\n 分隔；单元格内多段落以 \\n 连接。"""
    rows: list[str] = []
    for row in table.rows:
        cell_texts: list[str] = []
        for cell in row.cells:
            cell_paragraphs = [paragraph.text for paragraph in cell.paragraphs]
            cell_texts.append("\n".join(cell_paragraphs))
        row_text = "\t".join(cell_texts)
        if row_text.strip():
            rows.append(row_text)
    return "\n".join(rows)


def _core_properties(document):
    """安全读取核心属性；读取失败返回 None。"""
    try:
        return document.core_properties
    except Exception:
        return None
