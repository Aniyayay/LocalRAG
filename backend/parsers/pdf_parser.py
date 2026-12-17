"""PDF 文档解析器。

使用 PyMuPDF（pymupdf）提取 PDF 文本与元数据，输出统一的 ParsedDocument。
"""

from __future__ import annotations

import os

import pymupdf

from .base import (
    DocumentReadError,
    ParsedDocument,
    ParserError,
    UnsupportedFormatError,
)

_SUPPORTED_SUFFIX = ".pdf"


def parse_pdf(path: str | os.PathLike) -> ParsedDocument:
    """解析一个 PDF 文件，返回统一的 ParsedDocument。

    行为约定：
    - 逐页提取文本，`page_texts` 与 PDF 实际页数一一对应，保持原始页序；
    - `text` 按页面顺序以 "\\n" 拼接；
    - 空白页在 `page_texts` 中保留空字符串，并记录 warning；
    - 全部页面均无文本时返回空 `text` 并记录 warning（提示可能为扫描版，不执行 OCR）；
    - 页数为 0 的 PDF 返回 0 页并记录 warning；
    - 加密 PDF（无法在无密码下读取）转为 DocumentReadError；
    - 文件不存在 / 无法读取 / 损坏或非有效 PDF 转为 DocumentReadError；
    - 扩展名不是 .pdf 时转为 UnsupportedFormatError（扩展名检查与内容检查分开）。

    参数：
        path: PDF 文件路径（str 或 os.PathLike）。

    返回：
        ParsedDocument。

    异常：
        DocumentReadError: 文件不存在、不可读、损坏或加密无法读取。
        UnsupportedFormatError: 扩展名不是 .pdf。
    """
    file_path = os.fspath(path)
    file_name = os.path.basename(file_path)
    file_type = os.path.splitext(file_name)[1].lstrip(".").lower()

    if not os.path.exists(file_path):
        raise DocumentReadError(f"文件不存在: {file_path}")
    if os.path.isdir(file_path):
        raise DocumentReadError(f"路径是目录，无法作为 PDF 读取: {file_path}")
    if file_type != "pdf":
        raise UnsupportedFormatError(
            f"不支持的文件类型: {file_type or '(无扩展名)'}；parse_pdf 仅支持 .pdf 文件: {file_path}"
        )

    try:
        file_size = os.path.getsize(file_path)
    except OSError as exc:
        raise DocumentReadError(f"无法读取文件属性: {file_path}: {exc}") from None

    try:
        doc = pymupdf.open(file_path)
    except Exception as exc:  # PyMuPDF 打开失败（损坏 / 非 PDF / 无权限等）
        raise DocumentReadError(
            f"无法打开 PDF（文件损坏或不是有效的 PDF）: {file_path}: {exc}"
        ) from None

    try:
        if doc.needs_pass:
            raise DocumentReadError(f"PDF 已加密，无法在无密码情况下读取: {file_path}")

        page_count = int(doc.page_count)
        page_texts: list[str] = []
        warnings: list[str] = []

        if page_count == 0:
            warnings.append("PDF 不包含任何页面（页数为 0）")

        for index in range(page_count):
            try:
                page = doc.load_page(index)
                page_text = page.get_text("text") or ""
            except Exception as exc:
                warnings.append(f"第 {index + 1} 页文本提取失败: {type(exc).__name__}")
                page_text = ""
            page_texts.append(page_text)

        text = "\n".join(page_texts)

        blank_pages = [str(i + 1) for i, page_text in enumerate(page_texts) if not page_text.strip()]
        if blank_pages:
            shown = "、".join(blank_pages[:10])
            suffix = "" if len(blank_pages) <= 10 else f" 等共 {len(blank_pages)} 页"
            warnings.append(f"以下页面没有可提取的文本: 第 {shown} 页{suffix}")

        if page_count > 0 and not text.strip():
            warnings.append("所有页面均未提取到文本，可能为扫描版 PDF（未执行 OCR）")

        metadata: dict = {
            "source_path": os.path.abspath(file_path),
            "file_name": file_name,
            "file_type": file_type,
            "file_size": file_size,
            "page_count": page_count,
        }
        try:
            raw_meta = doc.metadata or {}
        except Exception:
            raw_meta = {}
        meta_key_map = {
            "title": "title",
            "author": "author",
            "subject": "subject",
            "keywords": "keywords",
            "creator": "creator",
            "producer": "producer",
            "creationDate": "creation_date",
            "modDate": "mod_date",
        }
        for source_key, target_key in meta_key_map.items():
            value = raw_meta.get(source_key)
            if isinstance(value, str) and value.strip():
                metadata[target_key] = value.strip()

        return ParsedDocument(
            file_name=file_name,
            file_type=file_type,
            file_size=file_size,
            text=text,
            page_texts=page_texts,
            page_count=page_count,
            metadata=metadata,
            warnings=warnings,
        )
    finally:
        try:
            doc.close()
        except Exception:
            pass
