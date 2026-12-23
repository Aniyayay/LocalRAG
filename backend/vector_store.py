"""基于 FAISS IndexFlatIP 的内存向量检索模块。

职责单一：构建/检索/清空内存向量索引，并维护
"FAISS 行号 <-> Chunk 列表下标" 的映射（方案 A）。

约定：
- 向量必须来自 BgeEmbedder（512 维、float32、已 L2 归一化）；
- 归一化向量内积 = 余弦相似度；
- 本模块不偷偷归一化任何向量，输入不满足归一化约束时抛 ValueError；
- 不做持久化、增量索引、多知识库等复杂机制。
"""

from __future__ import annotations

from dataclasses import dataclass

import faiss
import numpy as np

from .chunking import Chunk

_NORM_TOLERANCE = 1e-5


@dataclass
class SearchResult:
    """单条检索结果：原始 Chunk 对象与余弦相似度得分。"""

    chunk: Chunk
    score: float


class FaissVectorStore:
    """内存 FAISS 向量库（精确内积检索，行号与 Chunk 列表下标一一对应）。"""

    def __init__(self, dimension: int = 512):
        if isinstance(dimension, bool) or not isinstance(dimension, int) or dimension <= 0:
            raise ValueError("dimension 必须是正整数")
        self.dimension = dimension
        self._index = faiss.IndexFlatIP(dimension)
        self._chunks: list[Chunk] = []
        self._chunk_ids: list[str] = []

    # ---------- 公开接口 ----------

    def build(self, chunks: list[Chunk], embeddings: np.ndarray) -> None:
        """用 Chunk 列表与对应向量整体重建索引（先校验，后原子替换）。"""
        # 1) chunks 校验
        if not isinstance(chunks, list):
            raise TypeError("chunks 必须是 list[Chunk]")
        for index, chunk in enumerate(chunks):
            if not isinstance(chunk, Chunk):
                raise TypeError(f"chunks[{index}] 必须是 Chunk，实际为 {type(chunk).__name__}")

        # 2) embeddings 校验
        if not isinstance(embeddings, np.ndarray):
            raise TypeError("embeddings 必须是 numpy.ndarray")
        if embeddings.ndim != 2:
            raise ValueError(f"embeddings 必须是二维数组，实际维度 {embeddings.ndim}")
        if embeddings.shape[0] != len(chunks):
            raise ValueError(
                f"embeddings 行数 {embeddings.shape[0]} 与 chunks 数量 {len(chunks)} 不一致"
            )
        if embeddings.shape[1] != self.dimension:
            raise ValueError(
                f"embeddings 列数 {embeddings.shape[1]} 与索引维度 {self.dimension} 不一致"
            )
        if embeddings.dtype != np.float32:
            raise ValueError(f"embeddings dtype 必须是 float32，实际为 {embeddings.dtype}")
        if not np.all(np.isfinite(embeddings)):
            raise ValueError("embeddings 包含 NaN 或 Inf")
        norms = np.linalg.norm(embeddings, axis=1)
        if np.any(np.abs(norms - 1.0) > _NORM_TOLERANCE):
            bad = np.where(np.abs(norms - 1.0) > _NORM_TOLERANCE)[0].tolist()
            raise ValueError(f"embeddings 存在未 L2 归一化的行: {bad}（容差 {_NORM_TOLERANCE}）")

        # 3) chunk_id 唯一性校验
        seen: set[str] = set()
        for chunk in chunks:
            if chunk.chunk_id in seen:
                raise ValueError(f"chunk_id 重复: {chunk.chunk_id}")
            seen.add(chunk.chunk_id)

        # 4) 构建临时索引与映射（全部成功后才原子替换）
        index = faiss.IndexFlatIP(self.dimension)
        if chunks:
            index.add(np.ascontiguousarray(embeddings))
        new_chunks = list(chunks)
        new_chunk_ids = [chunk.chunk_id for chunk in chunks]

        self._index = index
        self._chunks = new_chunks
        self._chunk_ids = new_chunk_ids

    def search(self, query_embedding: np.ndarray, top_k: int = 5) -> list[SearchResult]:
        """检索与查询向量最相似的 top_k 个 Chunk（按余弦相似度降序）。"""
        if isinstance(top_k, bool) or not isinstance(top_k, int):
            raise ValueError("top_k 必须是正整数")
        if top_k <= 0:
            raise ValueError("top_k 必须是正整数")

        query = self._validate_query(query_embedding)

        if not self._chunks:
            return []

        k = min(top_k, len(self._chunks))
        scores, indices = self._index.search(np.ascontiguousarray(query.reshape(1, -1)), k)
        results: list[SearchResult] = []
        for score, index in zip(scores[0], indices[0]):
            if index < 0:  # 过滤 FAISS 的 -1 空位（k <= size 时理论上不会出现）
                continue
            results.append(SearchResult(self._chunks[index], float(score)))
        return results

    def clear(self) -> None:
        """同步清空索引与全部映射。"""
        self._index = faiss.IndexFlatIP(self.dimension)
        self._chunks = []
        self._chunk_ids = []

    def __len__(self) -> int:
        return len(self._chunks)

    # ---------- 内部辅助 ----------

    def _validate_query(self, query_embedding: np.ndarray) -> np.ndarray:
        if not isinstance(query_embedding, np.ndarray):
            raise TypeError("query_embedding 必须是 numpy.ndarray")
        query = query_embedding
        if query.ndim not in (1, 2):
            raise ValueError("query_embedding 形状必须为 (dimension,) 或 (1, dimension)")
        if query.ndim == 2 and query.shape[0] != 1:
            raise ValueError("query_embedding 形状必须为 (dimension,) 或 (1, dimension)")
        if query.shape[-1] != self.dimension:
            raise ValueError(
                f"query_embedding 维度 {query.shape[-1]} 与索引维度 {self.dimension} 不一致"
            )
        if query.dtype != np.float32:
            raise ValueError(f"query_embedding dtype 必须是 float32，实际为 {query.dtype}")
        if not np.all(np.isfinite(query)):
            raise ValueError("query_embedding 包含 NaN 或 Inf")
        norm = float(np.linalg.norm(query.ravel()))
        if abs(norm - 1.0) > _NORM_TOLERANCE:
            raise ValueError(f"query_embedding 未 L2 归一化（norm={norm:.6f}，容差 {_NORM_TOLERANCE}）")
        return query.astype(np.float32, copy=False)
