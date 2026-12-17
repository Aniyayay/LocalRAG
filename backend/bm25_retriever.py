"""BM25 关键词检索模块。

职责单一：基于 rank-bm25 的 BM25Okapi 在内存中构建关键词索引、
检索与清空，并维护 "BM25 文档下标 <-> Chunk 列表下标" 的映射。

约定：
- 分词使用 jieba 精确模式 + 规则化清理（丢弃纯空白/纯标点 token，英文与数字小写）；
- 复用 vector_store.SearchResult（不重复定义）；
- 不调参（BM25Okapi 使用默认 k1=1.5、b=0.75）；
- 不实现 RRF、持久化、增量索引。
"""

from __future__ import annotations

import jieba
from rank_bm25 import BM25Okapi

from .chunking import Chunk
from .vector_store import SearchResult


def _tokenize(text: str) -> list[str]:
    """把文本切成 BM25 使用的 token 列表（规则在 PHASE 2-D-0 冻结）。"""
    tokens = jieba.lcut(text)
    result: list[str] = []
    for token in tokens:
        token = token.strip()
        if not token:
            continue
        # 丢弃纯标点/符号 token：不含任何 CJK 字符、字母或数字
        if all(not (ch.isalnum() or "\u4e00" <= ch <= "\u9fff") for ch in token):
            continue
        result.append(token.lower())
    return result


class BM25Retriever:
    """内存 BM25 关键词检索器（文档下标与 Chunk 列表下标一一对应）。"""

    def __init__(self):
        self._chunks: list[Chunk] = []
        self._chunk_ids: list[str] = []
        self._tokenized_corpus: list[list[str]] = []
        self._bm25: BM25Okapi | None = None

    # ---------- 公开接口 ----------

    def build(self, chunks: list[Chunk]) -> None:
        """用 Chunk 列表整体重建关键词索引（先校验，后原子替换）。"""
        if not isinstance(chunks, list):
            raise TypeError("chunks 必须是 list[Chunk]")
        for index, chunk in enumerate(chunks):
            if not isinstance(chunk, Chunk):
                raise TypeError(f"chunks[{index}] 必须是 Chunk，实际为 {type(chunk).__name__}")

        seen: set[str] = set()
        for chunk in chunks:
            if chunk.chunk_id in seen:
                raise ValueError(f"chunk_id 重复: {chunk.chunk_id}")
            seen.add(chunk.chunk_id)

        # 临时构建（全部成功后才替换实例状态）
        new_chunks = list(chunks)
        new_chunk_ids = [chunk.chunk_id for chunk in chunks]
        new_tokenized = [_tokenize(chunk.text) for chunk in chunks]
        bm25: BM25Okapi | None = None
        if any(new_tokenized):
            # 至少一个非空文档才构造 BM25Okapi（全空语料会 ZeroDivisionError）；
            # 混合空文档 + 非空文档已被 PHASE 2-D-0 验证可正常工作。
            bm25 = BM25Okapi(new_tokenized)

        self._chunks = new_chunks
        self._chunk_ids = new_chunk_ids
        self._tokenized_corpus = new_tokenized
        self._bm25 = bm25

    def search(self, query: str, top_k: int = 5) -> list[SearchResult]:
        """检索与查询关键词最匹配的 top_k 个 Chunk（按 BM25 分数降序）。"""
        if not isinstance(query, str):
            raise TypeError("query 必须是 str")
        if isinstance(top_k, bool) or not isinstance(top_k, int):
            raise ValueError("top_k 必须是正整数")
        if top_k <= 0:
            raise ValueError("top_k 必须是正整数")

        if self._bm25 is None:
            return []

        query_tokens = _tokenize(query)
        if not query_tokens:
            return []

        scores = self._bm25.get_scores(query_tokens)
        # 以 query token 与文档 token 的实际交集判定候选：
        # rank-bm25 在 df == N/2 时 IDF 恰为 0，匹配文档的原始分数也会是 0，
        # 不能再用 score != 0 过滤（否则真实命中会被错误排除）；也不人为提升分数。
        query_token_set = set(query_tokens)
        matched = [
            (float(score), index)
            for index, score in enumerate(scores)
            if query_token_set.intersection(self._tokenized_corpus[index])
        ]
        if not matched:
            return []
        matched.sort(key=lambda pair: (-pair[0], pair[1]))
        return [
            SearchResult(chunk=self._chunks[index], score=score)
            for score, index in matched[:top_k]
        ]

    def clear(self) -> None:
        """同步清空全部映射与 BM25 状态。"""
        self._chunks = []
        self._chunk_ids = []
        self._tokenized_corpus = []
        self._bm25 = None

    def __len__(self) -> int:
        return len(self._chunks)
