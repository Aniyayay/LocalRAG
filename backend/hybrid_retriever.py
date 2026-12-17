"""RRF（Reciprocal Rank Fusion）混合检索模块。

职责单一：持有 FAISS 向量检索器与 BM25 关键词检索器，
把两路检索结果按排名用 RRF 融合，输出统一的 HybridSearchResult 列表。

约定：
- 只使用两路结果的排名（1/(k+rank)），不读取、不累加原始分数；
- 融合键为 chunk_id；同一 chunk_id 对应不同 Chunk 对象时抛 ValueError；
- 不加载 BGE 模型、不生成 query_embedding（由上层提供）；
- 纯标准库实现，不引入新依赖。
"""

from __future__ import annotations

from dataclasses import dataclass

from .chunking import Chunk


@dataclass
class HybridSearchResult:
    """RRF 融合后的单条结果。"""

    chunk: Chunk
    score: float          # RRF 融合分数（不可与余弦/BM25 分数直接比较）
    ranks: dict[str, int]  # 原始排名，例如 {"vector": 2, "bm25": 1}；未命中的通道不写入


class HybridRetriever:
    """RRF 混合检索器（组合 FAISS 与 BM25 两路检索结果）。"""

    def __init__(self, vector_store, bm25_retriever, rrf_k: int = 60):
        if isinstance(rrf_k, bool) or not isinstance(rrf_k, int) or rrf_k <= 0:
            raise ValueError("rrf_k 必须是正整数")
        if not (hasattr(vector_store, "search") and hasattr(bm25_retriever, "search")):
            raise TypeError("vector_store 与 bm25_retriever 都必须提供 search 方法")
        self._vector_store = vector_store
        self._bm25_retriever = bm25_retriever
        self.rrf_k = rrf_k

    def search(
        self,
        query: str,
        query_embedding,
        top_k: int = 5,
        candidate_k: int = 20,
    ) -> list[HybridSearchResult]:
        """两路各取 candidate_k 个候选，RRF 融合后按 top_k 截断返回。"""
        if not isinstance(query, str):
            raise TypeError("query 必须是 str")
        if isinstance(top_k, bool) or not isinstance(top_k, int) or top_k <= 0:
            raise ValueError("top_k 必须是正整数")
        if isinstance(candidate_k, bool) or not isinstance(candidate_k, int) or candidate_k <= 0:
            raise ValueError("candidate_k 必须是正整数")
        if candidate_k < top_k:
            raise ValueError("candidate_k 必须大于或等于 top_k")

        # query_embedding 交由 FAISS 检索器执行既有校验
        vector_results = self._vector_store.search(query_embedding, top_k=candidate_k)
        bm25_results = self._bm25_retriever.search(query, top_k=candidate_k)

        entries: dict[str, dict] = {}
        first_order: list[str] = []

        def scan(results, channel: str) -> None:
            for rank, result in enumerate(results, start=1):
                chunk_id = result.chunk.chunk_id
                if chunk_id in entries:
                    entry = entries[chunk_id]
                    if entry["chunk"] is not result.chunk:
                        raise ValueError(f"chunk_id 对应不同 Chunk 对象: {chunk_id}")
                    if channel in entry["ranks"]:
                        continue  # 同一路内重复：只保留首次排名，不重复计分
                    entry["score"] += 1.0 / (self.rrf_k + rank)
                    entry["ranks"][channel] = rank
                else:
                    entries[chunk_id] = {
                        "chunk": result.chunk,
                        "score": 1.0 / (self.rrf_k + rank),
                        "first_order": len(first_order),
                        "ranks": {channel: rank},
                    }
                    first_order.append(chunk_id)

        scan(vector_results, "vector")
        scan(bm25_results, "bm25")

        # 排序：RRF 分数降序；同分按首次出现顺序（vector 列表先于 bm25 列表）
        fused = sorted(entries.values(), key=lambda entry: (-entry["score"], entry["first_order"]))
        return [
            HybridSearchResult(
                chunk=entry["chunk"],
                score=float(entry["score"]),
                ranks=dict(entry["ranks"]),
            )
            for entry in fused[:top_k]
        ]
