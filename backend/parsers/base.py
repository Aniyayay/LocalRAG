"""文档解析器基础数据模型与异常体系。

本模块只定义与具体解析器实现（PDF / DOCX / TXT）无关的通用结构，
供后续阶段复用。
"""

from __future__ import annotations

from dataclasses import dataclass, field


@dataclass
class ParsedDocument:
    """一份文档的统一解析结果。

    字段说明：
    - file_name: 源文件名（含扩展名）。
    - file_type: 文件类型，小写扩展名（如 "pdf" / "docx" / "txt"）。
    - file_size: 源文件字节数。
    - text: 完整提取文本。
    - page_texts: 按页面或逻辑文本单元保留的文本边界。
    - page_count: PDF 为实际页数；DOCX / TXT 为逻辑文本单元数
      （成功解析时为 1，空文档也保留一个逻辑单元）。
    - metadata: 补充信息（标题、作者、源路径、TXT 编码等）。
    - warnings: 不影响解析流程完成的非致命问题记录。
    """

    file_name: str
    file_type: str
    file_size: int
    text: str
    page_texts: list[str]
    page_count: int
    metadata: dict = field(default_factory=dict)
    warnings: list[str] = field(default_factory=list)


class ParserError(Exception):
    """所有文档解析相关错误的基类。

    后续各解析器应将底层第三方库异常转换为本异常体系下的具体异常，
    避免直接向上层暴露第三方库异常。
    """


class UnsupportedFormatError(ParserError):
    """文件格式不受支持（如未知扩展名）。"""


class DecodeError(ParserError):
    """文本编码无法识别或解码失败。"""


class DocumentReadError(ParserError):
    """文件无法读取（不存在、无权限、损坏等）。"""
