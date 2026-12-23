"""文档切片器。

把统一解析结果（ParsedDocument）切成适合后续 Embedding / 检索的 Chunk。

设计要点：
- 段落 / 句子优先：先按句末标点切成完整句子单元，再贪心合并到接近 chunk_size；
- 超长单元兜底硬切（按字符），保证不产生超长 Chunk；
- PDF 按页独立切片（Chunk 不跨页），offset 使用全局规范化文本坐标；
- DOCX/TXT 视 page_texts 为逻辑单元（page_number 恒为 1）；
- 换行统一规范化：\\r\\n / \\r -> \\n；
- Overlap 优先按完整句子单元回退；无法回退时按字符回退；单单元 Chunk 允许连续不重叠；
- 支持 max_chunks 提前终止：Chunk 数超过上限时抛 ChunkLimitExceeded，避免为超长
  输入生成全部无用的 Chunk（调用方可在 Embedding 之前快速拒绝）；
- 纯标准库实现，不引入第三方依赖。
"""

from __future__ import annotations

import re
from bisect import bisect_right
from dataclasses import dataclass, field

from .parsers.base import ParsedDocument

_SENTENCE_END = frozenset("。！？；!?;")
# 与逐字符扫描等价的替代实现：句末标点（中文分号/问号/叹号等）或
# 后接空白/结尾的英文句点。使用正则的 finditer 在 C 层扫描，避免超长文本的
# Python 级逐字符循环。
_SENTENCE_PATTERN = re.compile(r"[。！？；!?;]|\.(?=\s|$)")


class ChunkLimitExceeded(ValueError):
    """Chunk 数量超过调用方允许的上限（在生成过程中提前抛出）。"""

    def __init__(self, limit: int):
        self.limit = limit
        super().__init__(
            f"文档超过 {limit} 个 Chunk 限制（最多 {limit} 个），请精简内容或拆分文档后重试"
        )


@dataclass
class Chunk:
    """一个文档切片。"""

    chunk_id: str
    document_id: str
    chunk_index: int
    text: str
    source_file: str
    source_type: str
    page_number: int
    start_offset: int
    end_offset: int
    metadata: dict = field(default_factory=dict)


def split_document(
    document: ParsedDocument,
    document_id: str,
    *,
    chunk_size: int = 256,
    overlap: int = 48,
    max_chunks: int | None = None,
) -> list[Chunk]:
    """把 ParsedDocument 切分为按文档顺序排列的 Chunk 列表。

    参数：
        document: 统一解析结果。
        document_id: 调用方提供的稳定逻辑 ID（不得用绝对路径替代）。
        chunk_size: 单个 Chunk 的最大字符数（Unicode 字符，非 Token），范围 [64, 512]。
        overlap: 相邻 Chunk 的目标重叠字符数，0 <= overlap < chunk_size // 2。
        max_chunks: 可选的 Chunk 数量上限；超过时抛 ChunkLimitExceeded，
            在生成过程中提前终止，不继续生成剩余 Chunk。

    返回：
        list[Chunk]；空文档或纯空白文档返回 []。

    异常：
        ValueError: 参数不合法。
        ChunkLimitExceeded: Chunk 数量超过 max_chunks。
    """
    _validate_params(document_id, chunk_size, overlap)
    _validate_max_chunks(max_chunks)

    page_texts = list(document.page_texts or [])
    normalized_pages = [_normalize_newlines(page_text) for page_text in page_texts]
    page_starts: list[int] = []
    offset = 0
    for page_text in normalized_pages:
        page_starts.append(offset)
        offset += len(page_text) + 1  # 页间以 "\n" 连接，计入全局偏移

    chunks: list[Chunk] = []
    for page_index, page_text in enumerate(normalized_pages):
        if not page_text.strip():
            continue  # 空白页 / 空白逻辑单元不产生 Chunk
        base = page_starts[page_index]
        for local_start, local_end in _iter_page_spans(page_text, chunk_size, overlap):
            if max_chunks is not None and len(chunks) >= max_chunks:
                raise ChunkLimitExceeded(max_chunks)
            chunk_index = len(chunks)
            chunks.append(
                Chunk(
                    chunk_id=f"{document_id}:{chunk_index:05d}",
                    document_id=document_id,
                    chunk_index=chunk_index,
                    text=page_text[local_start:local_end],
                    source_file=document.file_name,
                    source_type=document.file_type,
                    page_number=page_index + 1,
                    start_offset=base + local_start,
                    end_offset=base + local_end,
                    metadata={},
                )
            )
    return chunks


def _validate_params(document_id: str, chunk_size: int, overlap: int) -> None:
    if not isinstance(document_id, str) or not document_id.strip():
        raise ValueError("document_id 不能为空或纯空白")
    if isinstance(chunk_size, bool) or not isinstance(chunk_size, int) or not 64 <= chunk_size <= 512:
        raise ValueError("chunk_size 必须是 [64, 512] 范围内的整数")
    if isinstance(overlap, bool) or not isinstance(overlap, int) or overlap < 0:
        raise ValueError("overlap 必须是非负整数")
    if overlap >= chunk_size // 2:
        raise ValueError("overlap 必须小于 chunk_size // 2")


def _validate_max_chunks(max_chunks: int | None) -> None:
    if max_chunks is None:
        return
    if isinstance(max_chunks, bool) or not isinstance(max_chunks, int) or max_chunks <= 0:
        raise ValueError("max_chunks 必须是正整数或 None")


def _normalize_newlines(text: str) -> str:
    return text.replace("\r\n", "\n").replace("\r", "\n")


def _sentence_spans(text: str) -> list[tuple[int, int]]:
    """按句末标点切出完整句子单元（左闭右开区间，保留标点）。"""
    spans: list[tuple[int, int]] = []
    start = 0
    for match in _SENTENCE_PATTERN.finditer(text):
        cut = match.end()
        if text[start:cut].strip():
            spans.append((start, cut))
        start = cut
    if text[start:].strip():
        spans.append((start, len(text)))
    return spans


def _split_oversized(text: str, spans: list[tuple[int, int]], size: int) -> list[tuple[int, int]]:
    """把超过 size 的句子单元按字符硬切，保证每个单元不超过 size。"""
    result: list[tuple[int, int]] = []
    for start, end in spans:
        if end - start <= size:
            result.append((start, end))
            continue
        position = start
        while position < end:
            cut = min(position + size, end)
            if text[position:cut].strip():
                result.append((position, cut))
            position = cut
    return result


def _iter_page_spans(text: str, size: int, overlap: int):
    """在单个页面 / 逻辑单元内切分，惰性产出页内 (start, end) 区间。"""
    spans = _split_oversized(text, _sentence_spans(text), size)
    if not spans:
        return

    starts = [start for start, _ in spans]
    total_units = len(spans)
    total_len = len(text)
    start = spans[0][0]
    previous_end = -1

    while start < total_len:
        index = bisect_right(starts, start) - 1
        if index < 0:
            index = 0
        if index >= total_units:
            break  # 只剩尾部空白
        end = spans[index][1]
        if start >= end:
            # start 落在单元间隙/空白处：跳到下一个单元的起点
            index += 1
            if index >= total_units:
                break
            start = spans[index][0]
            end = spans[index][1]

        # 贪心合并后续完整单元（含单元之间的空白），不超过 size
        next_index = index + 1
        while next_index < total_units and spans[next_index][1] - start <= size:
            end = spans[next_index][1]
            next_index += 1

        if end <= previous_end:
            # 保证每个 Chunk 都有新增文本：回退到上一 Chunk 的结尾重新切分
            start = previous_end
            continue

        yield start, end
        previous_end = end

        if end >= total_len or next_index >= total_units:
            break
        start = _next_start(spans, next_index, start, end, overlap, size)


def _next_start(
    spans: list[tuple[int, int]],
    next_index: int,
    chunk_start: int,
    chunk_end: int,
    overlap: int,
    size: int,
) -> int:
    """计算下一个 Chunk 的起始字符位置（保证严格前进，不产生遗漏）。

    只扫描"位于当前 Chunk 内"的单元（unit_start > chunk_start），
    避免对每个 Chunk 复制/扫描整个前缀列表（原实现为 O(n^2)）。
    """
    if overlap > 0:
        # 优先按完整句子单元回退：取最后一个满足"回退长度 >= overlap"的单元起点
        index = next_index - 1
        while index >= 0:
            unit_start = spans[index][0]
            if unit_start <= chunk_start:
                break
            if chunk_end - unit_start >= overlap:
                return unit_start
            index -= 1
        # 单元回退无法形成有效重叠时，按字符边界回退；
        # 但必须保证下一个 Chunk 能覆盖到新的单元（否则退化为连续切分，避免产生无新增文本的 Chunk）。
        candidate = chunk_end - overlap
        if (
            candidate > chunk_start
            and next_index < len(spans)
            and spans[next_index][1] - candidate <= size
        ):
            return candidate
    return chunk_end  # 连续切分（单单元过短等情况），保证前进且不重叠
