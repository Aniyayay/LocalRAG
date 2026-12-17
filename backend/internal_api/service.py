"""内部 AI 服务的运行状态封装。

职责：
- 管理 BGE Embedding 模型的加载状态（只加载一次，失败要如实报告，不伪装成功）；
- 持有内存中的 FAISS / BM25 / Hybrid 检索器，用现有 PHASE 2 模块构建与查询；
- 维护"索引版本"：document_id → Chunk 映射、chunk_id → Embedding 字节、FAISS、
  BM25、HybridRetriever 视为同一版本，更新时整体成功替换或整体保留旧版本；
- 问答能力（PHASE 4.2-C）：用当前索引版本的 HybridRetriever 快照装配**轻量** RAGPipeline
  并执行一次问答。Pipeline 不缓存、不重复加载模型、不重建索引；问答期间不持有索引锁；
- 探测本机 Ollama 可达性与版本（只读 GET /api/version，不启动/停止服务）；
- 汇总健康检查所需状态。

PHASE 6-D-1 起，Ollama 相关能力扩展为（**不改变问答契约**）：

- 配置统一入口：地址 / 模型 / 代理策略来自 `backend.ollama_config`（环境变量优先，缺省回退既有默认值）；
- HTTP 通信统一入口：`/api/version`、`/api/tags`、`/api/show` 均经 `backend.ollama_client.OllamaHttpClient`，
  与 `/api/chat` 共用同一地址与代理策略；
- 只读状态（`ollama_status`）、Q&A 预检查（`ollama_precheck`，只用 tags + show，**禁止 generate**）、
  进程内模型切换（`set_ollama_model`，只改内存、不持久化、不下载模型）。

Embedding 格式（既定约束，不改变）：512 维 float32、小端序、每条 2048 字节；
本模块只做长度/维度/有限值校验与字节级转换，不重新计算、不重新归一化。
"""

from __future__ import annotations

import base64
import binascii
import threading
from datetime import datetime, timezone

import numpy as np

from backend.bm25_retriever import BM25Retriever
from backend.chunking import Chunk
from backend.embedding import EMBEDDING_DIM, BgeEmbedder
from backend.hybrid_retriever import HybridRetriever
from backend.ollama_client import (
    DEFAULT_SHOW_TIMEOUT,
    DEFAULT_TAGS_TIMEOUT,
    KIND_CONFIG_INVALID,
    KIND_NOT_SUPPORTED,
    OllamaConfigInvalidError,
    OllamaError,
    OllamaHttpClient,
    OllamaHttpStatusError,
    OllamaModelNotFoundError,
    apply_opener,
    make_opener,
)
from backend.ollama_config import (
    DEFAULT_OLLAMA_BASE_URL,
    DEFAULT_OLLAMA_MODEL,
    DEFAULT_OLLAMA_USE_PROXY,
    ENV_OLLAMA_BASE_URL,
    ENV_OLLAMA_MODEL,
    ENV_OLLAMA_USE_PROXY,
    OllamaConfig,
    normalize_model,
)
from backend.rag_pipeline import OllamaChatClient, RAGAnswer, RAGPipeline
from backend.vector_store import FaissVectorStore

# 问答生成超时：必须短于 Java 侧对内部服务的读取超时（60s），
# 这样"生成过慢"由 Python 主动返回 502，而不是让 Java 先断开、Python 继续空转。
DEFAULT_OLLAMA_CHAT_TIMEOUT = 55.0
DEFAULT_OLLAMA_VERSION_TIMEOUT = 2.0
EMBEDDING_MODEL_NAME = "bge-small-zh-v1.5"
EMBEDDING_BYTE_LENGTH = EMBEDDING_DIM * 4  # 2048

# Ollama 状态/预检查的三种可达性表述（与实施准备文档一致）
OLLAMA_STATE_UNKNOWN = "UNKNOWN"
OLLAMA_STATE_REACHABLE = "REACHABLE"
OLLAMA_STATE_UNREACHABLE = "UNREACHABLE"


def _utc_now() -> str:
    """ISO-8601 UTC 时间戳（带时区），用于状态快照。"""
    return datetime.now(timezone.utc).isoformat()



class EmbeddingNotReadyError(RuntimeError):
    """Embedding 模型尚未就绪（加载失败或未完成），调用方应返回 503。"""


class IndexNotReadyError(RuntimeError):
    """检索索引尚未构建（Java 启动恢复尚未完成 rebuild），调用方应返回 503。

    与"索引已构建但没有命中"严格区分：后者由 RAGPipeline 返回正常拒答
    （`refused=True` + 固定拒答文案），不是错误。
    """


def decode_embedding_base64(data: str) -> bytes:
    """把 Base64 的 512 维 float32 小端向量解码为 2048 字节，并校验合法性。

    校验项：Base64 合法、长度恰为 2048、维度 512、数值全为有限值。
    不重新计算、不重新归一化。
    """
    if not isinstance(data, str) or not data:
        raise ValueError("embedding_base64 必须是非空字符串")
    try:
        raw = base64.b64decode(data, validate=True)
    except (binascii.Error, ValueError) as exc:  # binascii.Error 是 ValueError 子类
        raise ValueError("embedding_base64 不是合法 Base64") from exc
    if len(raw) != EMBEDDING_BYTE_LENGTH:
        raise ValueError(
            f"embedding 长度必须为 {EMBEDDING_BYTE_LENGTH} 字节，实际为 {len(raw)} 字节"
        )
    values = np.frombuffer(raw, dtype="<f4")
    if values.shape != (EMBEDDING_DIM,):
        raise ValueError(f"embedding 维度必须为 {EMBEDDING_DIM}")
    if not np.isfinite(values).all():
        raise ValueError("embedding 包含 NaN 或 Infinity")
    return raw


def embedding_bytes_to_matrix(embeddings: dict[str, bytes], chunks: list[Chunk]) -> np.ndarray:
    """按 chunk 顺序把 2048 字节向量拼成 (n, 512) float32 矩阵（不改变数值）。"""
    if not chunks:
        return np.zeros((0, EMBEDDING_DIM), dtype=np.float32)
    missing = [chunk.chunk_id for chunk in chunks if chunk.chunk_id not in embeddings]
    if missing:
        raise ValueError(f"缺少 chunk 的 embedding: {missing[0]}")
    return np.vstack(
        [np.frombuffer(embeddings[chunk.chunk_id], dtype="<f4") for chunk in chunks]
    ).astype(np.float32, copy=False)


class InternalAIService:
    """内部 AI 服务的状态与能力封装（单实例常驻）。"""

    def __init__(
        self,
        *,
        embedder_factory=None,
        llm_client_factory=None,
        ollama_base_url: str | None = None,
        ollama_model: str | None = None,
        ollama_chat_timeout: float = DEFAULT_OLLAMA_CHAT_TIMEOUT,
        ollama_version_timeout: float = DEFAULT_OLLAMA_VERSION_TIMEOUT,
        ollama_use_proxy: bool | None = None,
        ollama_config: OllamaConfig | None = None,
        ollama_tags_timeout: float = DEFAULT_TAGS_TIMEOUT,
        ollama_show_timeout: float = DEFAULT_SHOW_TIMEOUT,
    ):
        self._embedder_factory = embedder_factory
        self._llm_client_factory = llm_client_factory

        # ---- Ollama 配置（PHASE 6-D-1）----
        # 优先级：显式参数 > 传入的 OllamaConfig > 环境变量 > 模块默认值。
        # 未传显式参数时行为与 PHASE 6-D 之前完全一致（默认地址/模型）。
        base_config = ollama_config if ollama_config is not None else OllamaConfig.from_env()
        config = base_config.with_overrides(
            base_url=ollama_base_url,
            model=ollama_model,
            use_proxy=ollama_use_proxy,
        )
        self._ollama_config = config
        self._ollama_base_url = config.base_url
        self._ollama_version_timeout = float(ollama_version_timeout)
        self._ollama_chat_timeout = float(ollama_chat_timeout)
        self._ollama_http = OllamaHttpClient(
            config,
            version_timeout=self._ollama_version_timeout,
            tags_timeout=float(ollama_tags_timeout),
            show_timeout=float(ollama_show_timeout),
        )

        # 运行时模型状态：读写都走 `_ollama_lock`，保证"切换"与"读取"看到一致的值，
        # 且客户端与模型标识总是同时更新（不出现"配置已换、客户端没换"的中间态）。
        self._ollama_lock = threading.Lock()
        self._ollama_model = config.model

        # LLM 客户端只在服务初始化时创建一次：每次问答都会新建轻量 Pipeline，
        # 但不会重复创建客户端（D4）。模型切换时整体替换该客户端。
        if llm_client_factory is not None:
            self._llm_client = llm_client_factory()
        else:
            self._llm_client = self._build_llm_client(config.model)

        self._lock = threading.Lock()
        self._embedder: BgeEmbedder | None = None
        self._embedder_loaded = False
        self._embedder_error: str | None = None

        self._vector_store = FaissVectorStore(EMBEDDING_DIM)
        self._bm25_retriever = BM25Retriever()
        self._hybrid_retriever: HybridRetriever | None = None
        self._chunks_by_document: dict[str, list[Chunk]] = {}
        self._embedding_by_chunk: dict[str, bytes] = {}
        self._index_built = False

    # ---------- 生命周期 ----------

    def startup(self) -> None:
        """服务启动：加载 Embedding 模型（失败只记录状态，不阻断服务）。"""
        self.ensure_embedder()

    def shutdown(self) -> None:
        """服务关闭：本阶段无持久化资源需要释放。"""

    # ---------- Embedding 模型 ----------

    def ensure_embedder(self) -> None:
        """确保 BGE 模型已加载（幂等、线程安全）；失败记录错误状态。"""
        with self._lock:
            if self._embedder_loaded or self._embedder_error is not None:
                return
            try:
                factory = self._embedder_factory or BgeEmbedder
                self._embedder = factory()
                self._embedder_loaded = True
            except Exception as exc:  # noqa: BLE001 - 加载失败需要如实上报
                self._embedder_error = f"{exc.__class__.__name__}: {exc}"

    @property
    def embedder(self) -> BgeEmbedder:
        """已加载的 Embedding 模型；未就绪时抛 EmbeddingNotReadyError。"""
        self.ensure_embedder()
        if not self._embedder_loaded:
            raise EmbeddingNotReadyError(f"BGE Embedding 模型未就绪: {self._embedder_error}")
        return self._embedder

    @property
    def embedder_status(self) -> dict:
        return {
            "model": EMBEDDING_MODEL_NAME,
            "loaded": self._embedder_loaded,
            "error": self._embedder_error,
        }

    # ---------- 索引版本（候选构建 + 原子替换） ----------

    @staticmethod
    def _flatten_chunks(corpus: dict[str, list[Chunk]]) -> list[Chunk]:
        return [chunk for document_id in sorted(corpus) for chunk in corpus[document_id]]

    def _build_stores(
        self,
        corpus: dict[str, list[Chunk]],
        embedding_by_chunk: dict[str, bytes],
    ) -> tuple[FaissVectorStore, BM25Retriever, HybridRetriever]:
        """基于候选 corpus 构建全新的 FAISS / BM25 / Hybrid（失败即抛错，旧版本不受影响）。"""
        chunks = self._flatten_chunks(corpus)
        matrix = embedding_bytes_to_matrix(embedding_by_chunk, chunks)
        vector_store = FaissVectorStore(EMBEDDING_DIM)
        vector_store.build(chunks, matrix)
        bm25_retriever = BM25Retriever()
        bm25_retriever.build(chunks)
        hybrid_retriever = HybridRetriever(vector_store, bm25_retriever)
        return vector_store, bm25_retriever, hybrid_retriever

    def _swap_index_version(
        self,
        corpus: dict[str, list[Chunk]],
        embedding_by_chunk: dict[str, bytes],
        vector_store: FaissVectorStore,
        bm25_retriever: BM25Retriever,
        hybrid_retriever: HybridRetriever,
    ) -> None:
        """一次性替换同一索引版本的全部组成部分（调用方需持有 self._lock）。"""
        self._chunks_by_document = corpus
        self._embedding_by_chunk = embedding_by_chunk
        self._vector_store = vector_store
        self._bm25_retriever = bm25_retriever
        self._hybrid_retriever = hybrid_retriever
        self._index_built = True

    def build_index(self, chunks: list[Chunk]) -> dict:
        """用完整 Chunk 列表整体重建内存索引（FAISS + BM25 + Hybrid）。

        保留原有的"全量覆盖"语义：chunks 被视为当前应有的完整集合，
        调用方需自行保证；失败时保持旧索引不变。该接口会重新计算 Embedding，
        仅用于全量重建；单文档增量请使用 upsert_document / remove_document。
        """
        if not isinstance(chunks, list) or not all(isinstance(c, Chunk) for c in chunks):
            raise TypeError("chunks 必须是 list[Chunk]")

        embedder = self.embedder
        chunk_ids, matrix = embedder.embed_chunks(chunks)
        embedding_by_chunk = {
            chunk_id: matrix[index].astype("<f4", copy=False).tobytes()
            for index, chunk_id in enumerate(chunk_ids)
        }
        with self._lock:
            vector_store = FaissVectorStore(EMBEDDING_DIM)
            vector_store.build(chunks, matrix)
            bm25_retriever = BM25Retriever()
            bm25_retriever.build(chunks)
            hybrid_retriever = HybridRetriever(vector_store, bm25_retriever)
            by_document: dict[str, list[Chunk]] = {}
            for chunk in chunks:
                by_document.setdefault(chunk.document_id, []).append(chunk)
            self._swap_index_version(
                by_document, embedding_by_chunk, vector_store, bm25_retriever, hybrid_retriever
            )
        return self.index_status()

    def upsert_document(
        self,
        document_id: str,
        chunks: list[Chunk],
        embedding_by_chunk: dict[str, bytes],
    ) -> dict:
        """以 document_id 为单位替换索引中的该文档数据（幂等；不影响其他文档）。

        两阶段：先构建候选版本（新 corpus + 新 FAISS/BM25/Hybrid），全部成功后才
        整体替换；任一步失败都保留旧版本。不重新计算 Embedding。
        """
        if not isinstance(document_id, str) or not document_id.strip():
            raise ValueError("document_id 必须是非空字符串")
        if not isinstance(chunks, list) or not all(isinstance(c, Chunk) for c in chunks):
            raise ValueError("chunks 必须是 list[Chunk]")
        if not isinstance(embedding_by_chunk, dict):
            raise ValueError("embedding_by_chunk 必须是 dict")

        new_chunk_ids = [chunk.chunk_id for chunk in chunks]
        if len(set(new_chunk_ids)) != len(new_chunk_ids):
            raise ValueError("chunks 中存在重复的 chunk_id")
        for chunk in chunks:
            if chunk.document_id != document_id:
                raise ValueError(f"chunk {chunk.chunk_id} 的 document_id 与请求不一致")
            if chunk.chunk_id not in embedding_by_chunk:
                raise ValueError(f"缺少 chunk 的 embedding: {chunk.chunk_id}")

        with self._lock:
            old_document_chunks = self._chunks_by_document.get(document_id, [])
            old_ids = {chunk.chunk_id for chunk in old_document_chunks}
            other_ids = {
                chunk.chunk_id
                for doc_id, doc_chunks in self._chunks_by_document.items()
                if doc_id != document_id
                for chunk in doc_chunks
            }
            conflicts = set(new_chunk_ids) & other_ids
            if conflicts:
                raise ValueError(f"chunk_id 与其他文档冲突: {conflicts.pop()}")

            corpus = dict(self._chunks_by_document)
            corpus[document_id] = list(chunks)
            embeddings = dict(self._embedding_by_chunk)
            for chunk_id in old_ids - set(new_chunk_ids):
                embeddings.pop(chunk_id, None)
            for chunk_id in new_chunk_ids:
                embeddings[chunk_id] = embedding_by_chunk[chunk_id]

            vector_store, bm25_retriever, hybrid_retriever = self._build_stores(corpus, embeddings)
            self._swap_index_version(
                corpus, embeddings, vector_store, bm25_retriever, hybrid_retriever
            )
        return self.index_status()

    def remove_document(self, document_id: str) -> dict:
        """从索引中移除指定文档的全部 Chunk；不存在时幂等返回（不影响其他文档）。"""
        if not isinstance(document_id, str) or not document_id.strip():
            raise ValueError("document_id 必须是非空字符串")

        with self._lock:
            corpus = dict(self._chunks_by_document)
            embeddings = dict(self._embedding_by_chunk)
            removed_chunks = corpus.pop(document_id, [])
            for chunk in removed_chunks:
                embeddings.pop(chunk.chunk_id, None)

            vector_store, bm25_retriever, hybrid_retriever = self._build_stores(corpus, embeddings)
            self._swap_index_version(
                corpus, embeddings, vector_store, bm25_retriever, hybrid_retriever
            )
        return {"deleted": len(removed_chunks) > 0, **self.index_status()}

    def rebuild(
        self,
        documents: list[tuple[str, list[Chunk], dict[str, bytes]]],
    ) -> dict:
        """用 Java 提供的全量文档数据重建索引（服务重启后的恢复入口）。

        全部文档先校验再构建；任一步失败都保留旧索引；空文档集合可重建为空索引。
        不重新计算 Embedding。
        """
        if not isinstance(documents, list):
            raise ValueError("documents 必须是 list")

        corpus: dict[str, list[Chunk]] = {}
        embedding_by_chunk: dict[str, bytes] = {}
        seen_chunk_ids: set[str] = set()
        for document_id, chunks, embeddings in documents:
            if not isinstance(document_id, str) or not document_id.strip():
                raise ValueError("document_id 必须是非空字符串")
            if document_id in corpus:
                raise ValueError(f"重复的 document_id: {document_id}")
            if not isinstance(chunks, list) or not all(isinstance(c, Chunk) for c in chunks):
                raise ValueError("chunks 必须是 list[Chunk]")
            for chunk in chunks:
                if chunk.document_id != document_id:
                    raise ValueError(f"chunk {chunk.chunk_id} 的 document_id 与文档不一致")
                if chunk.chunk_id in seen_chunk_ids:
                    raise ValueError(f"重复的 chunk_id: {chunk.chunk_id}")
                if chunk.chunk_id not in embeddings:
                    raise ValueError(f"缺少 chunk 的 embedding: {chunk.chunk_id}")
                seen_chunk_ids.add(chunk.chunk_id)
            corpus[document_id] = list(chunks)
            embedding_by_chunk.update(embeddings)

        with self._lock:
            vector_store, bm25_retriever, hybrid_retriever = self._build_stores(
                corpus, embedding_by_chunk
            )
            self._swap_index_version(
                corpus, embedding_by_chunk, vector_store, bm25_retriever, hybrid_retriever
            )
        return self.index_status()

    @property
    def hybrid_retriever(self) -> HybridRetriever | None:
        """当前混合检索器（索引未构建时为 None）。"""
        return self._hybrid_retriever

    @property
    def vector_store(self) -> FaissVectorStore:
        """当前 FAISS 向量库（供后续接口与测试复用）。"""
        return self._vector_store

    @property
    def bm25_retriever(self) -> BM25Retriever:
        """当前 BM25 检索器（供后续接口与测试复用）。"""
        return self._bm25_retriever

    def index_status(self) -> dict:
        chunk_count = sum(len(chunks) for chunks in self._chunks_by_document.values())
        return {
            "document_count": len(self._chunks_by_document),
            "chunk_count": chunk_count,
            "faiss_ready": chunk_count > 0,
            "bm25_ready": chunk_count > 0,
            "index_built": self._index_built,
            "embedding_loaded": self._embedder_loaded,
        }

    # ---------- 问答（PHASE 4.2-C） ----------

    def _snapshot_hybrid_retriever(self) -> HybridRetriever | None:
        """在最小锁范围内取当前 `HybridRetriever` 引用，即"当前索引版本"的快照。

        索引版本由 `_swap_index_version` 在同一个 `self._lock` 下**整体**替换，
        因此锁内读到的引用一定属于某个完整且自洽的版本；释放锁后该引用继续有效，
        本次问答全程使用它——即使期间发生重建，本次请求内部仍保持一致。
        """
        with self._lock:
            return self._hybrid_retriever

    def answer_question(self, question: str, *, top_k: int, candidate_k: int) -> RAGAnswer:
        """用当前索引版本执行一次问答（服务层入口；HTTP 路由由 PHASE 4.2-D 接入）。

        流程：

        1. 取 Embedder —— 未就绪时抛 `EmbeddingNotReadyError`，不继续执行无效检索；
        2. 锁内快照当前 `HybridRetriever` —— 为 `None` 时抛 `IndexNotReadyError`，
           **不**把"索引还没构建"当成"检索无结果"；
        3. 释放锁后新建**轻量** `RAGPipeline`（不缓存、不重载模型、不重建索引）；
        4. 原样透传 `top_k` / `candidate_k`，调用 `pipeline.answer`。

        异常一律**不捕获、不改写**：嵌入/检索阶段的异常保持原类型上抛；生成阶段由
        `RAGPipeline` 抛 `LlmGenerationError`（PHASE 4.2-B），语义为上游模型故障。

        :raises EmbeddingNotReadyError: BGE Embedding 模型未就绪
        :raises IndexNotReadyError: 检索索引尚未构建
        """
        embedder = self.embedder
        hybrid_retriever = self._snapshot_hybrid_retriever()
        if hybrid_retriever is None:
            raise IndexNotReadyError("检索索引尚未构建，请稍后重试")
        pipeline = RAGPipeline(
            embedder,
            hybrid_retriever,
            self._llm_client,
            top_k=top_k,
            candidate_k=candidate_k,
        )
        return pipeline.answer(question)

    # ---------- Ollama：客户端构造与运行时模型 ----------

    def _build_llm_client(self, model: str):
        """按当前配置构造 LLM 客户端；配置非法时返回"明确报错"的占位客户端。

        占位客户端的作用：**绝不**用默认值冒充用户配置去请求 Ollama，
        也**绝不**让配置错误静默退化。它被调用时抛 `OllamaConfigInvalidError`，
        由 RAGPipeline 包装为 `LlmGenerationError` → 上层 502，文案可读。
        """
        config = self._ollama_config
        if not config.valid:
            from backend.ollama_client import InvalidOllamaClient

            return InvalidOllamaClient(model=model, reason="；".join(config.errors))
        client = OllamaChatClient(
            base_url=config.base_url,
            model=model,
            timeout=self._ollama_chat_timeout,
        )
        opener = make_opener(config.use_proxy)
        if opener is not None:
            apply_opener(client, opener)
        return client

    @property
    def ollama_model(self) -> str:
        """当前运行时模型（线程安全读取）。"""
        with self._ollama_lock:
            return self._ollama_model

    @property
    def ollama_config(self) -> OllamaConfig:
        """当前生效的 Ollama 配置快照（只读）。"""
        return self._ollama_config

    def set_ollama_model(self, model: object) -> dict:
        """校验并切换运行时模型（只改本进程内存，不持久化、不下载）。

        校验顺序（任一步失败都**保留旧模型**，不会出现"配置说切了、运行时没切"）：

        1. 模型名合法（非空、无空白、长度上限）；
        2. `/api/tags` 可达且列表中确实存在该模型（不在列表 → 不下载、直接拒绝）；
        3. `POST /api/show` 能读到该模型信息；
        4. 以上全通过后才整体替换客户端与模型标识。

        :raises ValueError: 模型名非法（→ 422）
        :raises OllamaModelNotFoundError: 模型未安装（→ 422）
        :raises OllamaConfigInvalidError: 配置非法（→ 503）
        :raises OllamaError: 其他通信故障（→ 502/503，由路由层映射）
        """
        requested = normalize_model(model)  # ValueError → 路由层 422

        if self._llm_client_factory is not None:
            raise OllamaError(
                "当前实例注入了自定义 LLM 客户端，不支持运行时模型切换",
                kind=KIND_NOT_SUPPORTED,
            )

        config = self._ollama_config
        if not config.valid:
            raise OllamaConfigInvalidError(
                "Ollama 配置无效：" + "；".join(config.errors),
                detail="；".join(config.errors),
            )

        with self._ollama_lock:
            previous = self._ollama_model

        # 2) 必须在已安装列表中（不做下载）
        models = self._ollama_http.tags()
        names = [item["name"] for item in models]
        if requested not in names:
            raise OllamaModelNotFoundError(
                f"模型 {requested} 未安装，本应用不会自动下载模型",
                detail=f"已安装模型：{', '.join(names) if names else '（无）'}",
            )

        # 3) 必须能读到模型信息
        self._ollama_http.show(requested)

        # 4) 原子替换（客户端与模型标识同时更新）
        client = OllamaChatClient(
            base_url=config.base_url,
            model=requested,
            timeout=self._ollama_chat_timeout,
        )
        opener = make_opener(config.use_proxy)
        if opener is not None:
            apply_opener(client, opener)
        with self._ollama_lock:
            self._llm_client = client
            self._ollama_model = requested

        return {
            "model": requested,
            "previousModel": previous,
            "appliedAt": _utc_now(),
            "verified": {"tags": True, "show": True},
            "persisted": False,
        }

    # ---------- Ollama 探测 ----------

    def check_ollama(self) -> dict:
        """只读探测本机 Ollama：GET /api/version（短超时），不启动/停止服务。

        返回字段（既有契约 + PHASE 6-D-1 扩展）：

        - ``reachable`` / ``version`` / ``error``：保持 PHASE 4/5 既有语义（调用方已依赖）；
        - ``state``：``REACHABLE`` / ``UNREACHABLE`` / ``UNKNOWN``（配置非法时无法判断）；
        - ``errorKind``：失败原因分类（proxy_unreachable / unreachable / timeout / http_error /
          invalid_response / config_invalid），便于上层分流，不必解析中文文案；
        - ``model`` / ``proxyMode`` / ``configValid``：当前生效的配置视图。
        """
        config = self._ollama_config
        base = {
            "model": self.ollama_model,
            "proxyMode": config.proxy_mode,
            "configValid": config.valid,
        }
        if not config.valid:
            return {
                "reachable": False,
                "version": None,
                "error": "Ollama 配置无效：" + "；".join(config.errors),
                "state": OLLAMA_STATE_UNKNOWN,
                "errorKind": KIND_CONFIG_INVALID,
                **base,
            }
        try:
            version = self._ollama_http.version()
        except OllamaError as exc:
            return {
                "reachable": False,
                "version": None,
                "error": str(exc),
                "state": OLLAMA_STATE_UNREACHABLE,
                "errorKind": exc.kind,
                **base,
            }
        return {
            "reachable": True,
            "version": version,
            "error": None,
            "state": OLLAMA_STATE_REACHABLE,
            "errorKind": None,
            **base,
        }

    # ---------- Ollama 只读状态 ----------

    def ollama_status(self) -> dict:
        """Ollama 只读状态汇总（供 Java 聚合转发，供前端展示）。

        严格区分三种事实，**不因"本地配置了地址"就宣称 Ollama 已运行**：

        - ``state=UNKNOWN``：无法判断（配置非法，因此本轮未发起任何请求）；
        - ``state=UNREACHABLE``：确实尝试连接但失败（``reason`` 说明原因与类别）；
        - ``state=REACHABLE``：``/api/version`` 成功（``version`` 有值）。

        ``models=None`` 表示"模型列表读取失败"，``models=[]`` 表示"读取成功但没有模型"。
        """
        config = self._ollama_config
        model = self.ollama_model
        result = {
            "config": config.describe(model=model),
            "state": OLLAMA_STATE_UNKNOWN,
            "reachable": False,
            "version": None,
            "proxyMode": config.proxy_mode,
            "selectedModel": model,
            "selectedModelInstalled": None,
            "models": None,
            "modelCount": None,
            "reason": None,
            "errorKind": None,
            "checkedAt": _utc_now(),
        }

        if not config.valid:
            result["reason"] = "Ollama 配置无效：" + "；".join(config.errors)
            result["errorKind"] = KIND_CONFIG_INVALID
            return result

        probe = self.check_ollama()
        result["reachable"] = bool(probe["reachable"])
        result["version"] = probe["version"]
        result["state"] = probe["state"]
        if not result["reachable"]:
            result["reason"] = probe["error"]
            result["errorKind"] = probe["errorKind"]
            return result

        try:
            models = self._ollama_http.tags()
        except OllamaError as exc:
            # 能连上但读不到列表：状态仍是 REACHABLE（服务在跑），但模型事实未知
            result["reason"] = f"模型列表读取失败：{exc}"
            result["errorKind"] = exc.kind
            return result

        result["models"] = models
        result["modelCount"] = len(models)
        names = [item["name"] for item in models]
        result["selectedModelInstalled"] = model in names
        if not result["selectedModelInstalled"]:
            if names:
                result["reason"] = f"已连接，但没有模型 {model}（本应用不会自动下载模型）"
            else:
                result["reason"] = "已连接，但没有任何可用模型（本应用不会自动下载模型）"
        return result

    # ---------- Ollama Q&A 预检查（D-7：只用 tags + show，禁止 generate）----------

    def ollama_precheck(self) -> dict:
        """问答能力预检查：可达 → tags → 模型存在 → show，四项全过才是 Q&A READY。

        **不使用 `/api/generate`，不产生任何生成请求。**

        语义边界：``qaReady=true`` 只表示"启动预检查通过"，**不保证实际推理必然成功**；
        真正的生成验证发生在首次真实提问，失败时只把问答标记为暂不可用。
        """
        config = self._ollama_config
        model = self.ollama_model
        checks: list[dict] = []

        def add(name: str, ok: bool, detail: str, **extra) -> None:
            item = {"name": name, "ok": bool(ok), "detail": detail}
            item.update(extra)
            checks.append(item)

        def finish(qa_ready: bool, reason: str | None, supported: bool | None = None) -> dict:
            return {
                "qaReady": bool(qa_ready),
                "checks": checks,
                "reason": reason,
                "model": model,
                "showSupported": supported,
                "config": config.describe(model=model),
                "checkedAt": _utc_now(),
                "note": "预检查通过只代表可连接且模型信息可读，是否真的能推理由首次真实提问决定",
            }

        if not config.valid:
            reason = "Ollama 配置无效：" + "；".join(config.errors)
            for name in ("reachable", "tags", "modelInstalled", "show"):
                add(name, False, reason)
            return finish(False, reason, supported=None)

        # 1) 服务可达
        probe = self.check_ollama()
        if not probe["reachable"]:
            add("reachable", False, str(probe["error"]), errorKind=probe["errorKind"])
            add("tags", False, "未连接，跳过 /api/tags")
            add("modelInstalled", False, "未连接，无法确认模型是否安装")
            add("show", False, "未连接，跳过 /api/show", supported=None)
            return finish(False, str(probe["error"]), supported=None)
        add("reachable", True, f"Ollama 可达，版本 {probe['version']}", version=probe["version"])

        # 2) /api/tags
        try:
            models = self._ollama_http.tags()
        except OllamaError as exc:
            add("tags", False, f"/api/tags 失败：{exc}", errorKind=exc.kind)
            add("modelInstalled", False, "模型列表不可用，无法确认模型是否存在")
            add("show", False, "模型列表不可用，跳过 /api/show", supported=None)
            return finish(False, f"模型列表读取失败：{exc}", supported=None)
        names = [item["name"] for item in models]
        add("tags", True, f"/api/tags 成功，共 {len(names)} 个模型", modelCount=len(names))

        # 3) 选定模型是否在列表中
        installed = model in names
        if installed:
            add("modelInstalled", True, f"模型 {model} 已安装")
        else:
            detail = (
                f"已连接，但没有模型 {model}（本应用不会自动下载模型）"
                if names
                else "已连接，但没有任何可用模型（本应用不会自动下载模型）"
            )
            add("modelInstalled", False, detail, installedModels=names)
            add("show", False, "模型未安装，跳过 /api/show", supported=None)
            return finish(False, detail, supported=None)

        # 4) /api/show
        try:
            info = self._ollama_http.show(model)
        except OllamaHttpStatusError as exc:
            # 模型在 tags 中却取不到 show → 该版本很可能不支持 /api/show（6-A A-12 的降级路径）
            supported = exc.status_code != 404
            if supported:
                detail = f"/api/show 失败：{exc}"
                add("show", False, detail, supported=None, statusCode=exc.status_code)
            else:
                detail = "该 Ollama 版本可能不支持 /api/show，无法确认模型信息（不标记 Q&A READY）"
                add("show", False, detail, supported=False, statusCode=exc.status_code)
            return finish(False, detail, supported=False if not supported else None)
        except OllamaError as exc:
            detail = f"/api/show 失败：{exc}"
            add("show", False, detail, supported=None, errorKind=exc.kind)
            return finish(False, detail, supported=None)

        family = info.get("family") or "未知"
        add("show", True, f"/api/show 成功（family={family}）", supported=True)
        return finish(True, None, supported=True)

    # ---------- 健康检查 ----------

    def health(self) -> dict:
        """汇总健康状态；Ollama 不可达不影响服务启动，只体现在状态字段中。

        PHASE 6-D-1 保持既有字段与语义不变（``status`` 仍由 embedding 与 ollama 可达性决定），
        仅在 ``ollama`` 段追加 ``state`` / ``errorKind`` / ``model`` / ``proxyMode`` / ``configValid``。
        ``tags`` 与 ``show`` **不在健康检查里调用**：健康检查会被前端高频轮询，
        不能让两次额外 HTTP 拖慢它；Q&A 预检查由 `/internal/ollama/precheck` 提供。
        """
        embedding = self.embedder_status
        ollama = self.check_ollama()
        index = self.index_status()
        ready = embedding["loaded"] and ollama["reachable"]
        return {
            "status": "ok" if ready else "degraded",
            "service": {"name": "localrag-internal-ai", "version": "0.1.0"},
            "embedding": embedding,
            "index": index,
            "ollama": ollama,
        }
