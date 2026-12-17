"""内部 AI 服务层 RAG 装配测试（PHASE 4.2-C）。

覆盖 `InternalAIService.answer_question` 的服务层行为：索引未构建 / Embedding 未就绪 /
空索引拒答 / 正常问答 / 参数透传 / Pipeline 不缓存 / Embedder 与 LLM 客户端复用 /
索引版本快照 / 异常原样传播 / LLM 客户端工厂与 55 秒超时默认值。

全部离线：使用 Fake Embedder / Fake LLM / 受控 Fake 检索器，不启动 Ollama、
不加载 BGE 模型、不访问网络。
"""

import unittest
from unittest.mock import patch

import numpy as np

from backend.chunking import Chunk
from backend.hybrid_retriever import HybridSearchResult
from backend.internal_api.service import (
    DEFAULT_OLLAMA_BASE_URL,
    DEFAULT_OLLAMA_CHAT_TIMEOUT,
    DEFAULT_OLLAMA_MODEL,
    EmbeddingNotReadyError,
    IndexNotReadyError,
    InternalAIService,
)
from backend.rag_pipeline import REFUSAL_ANSWER, LlmGenerationError, RAGAnswer, RAGPipeline


# ---------- 测试辅助对象 ----------


def make_chunk(
    index: int,
    text: str = "测试内容",
    *,
    document_id: str = "doc",
    source_file: str = "a.txt",
    source_type: str = "txt",
    page_number: int = 1,
) -> Chunk:
    return Chunk(
        chunk_id=f"{document_id}:{index:05d}",
        document_id=document_id,
        chunk_index=index,
        text=text,
        source_file=source_file,
        source_type=source_type,
        page_number=page_number,
        start_offset=0,
        end_offset=len(text),
        metadata={},
    )


def make_result(chunk: Chunk, score: float = 0.03) -> HybridSearchResult:
    return HybridSearchResult(chunk=chunk, score=score, ranks={"vector": 1})


class FakeEmbedder:
    """确定性假 Embedder：所有文本映射到同一个单位向量（满足 FAISS 归一化校验）。"""

    def __init__(self, dim: int = 512):
        self.dim = dim
        self.calls = []

    def _matrix(self, count: int) -> np.ndarray:
        matrix = np.zeros((count, self.dim), dtype=np.float32)
        if count:
            matrix[:, 0] = 1.0
        return matrix

    def embed(self, texts):
        self.calls.append(list(texts))
        return self._matrix(len(texts))

    def embed_chunks(self, chunks):
        return [chunk.chunk_id for chunk in chunks], self._matrix(len(chunks))


class FakeLLM:
    """假 LLM 客户端：记录 messages，可指定固定回答或抛出异常。"""

    def __init__(self, answer: str = "这是答案", error: BaseException | None = None, model: str = "fake-llm"):
        self.model = model
        self.calls = []
        self._answer = answer
        self._error = error

    def chat(self, messages):
        self.calls.append(messages)
        if self._error is not None:
            raise self._error
        return self._answer


class RecordingHybrid:
    """受控假检索器：记录 (query, top_k, candidate_k)，可注入异常或副作用。"""

    def __init__(self, results=None, error: BaseException | None = None, on_search=None):
        self.results = list(results or [])
        self.error = error
        self.on_search = on_search
        self.calls = []

    def search(self, query, query_embedding, top_k=5, candidate_k=20):
        self.calls.append((query, top_k, candidate_k))
        if self.on_search is not None:
            self.on_search()
        if self.error is not None:
            raise self.error
        return list(self.results)


class CapturingChatClient:
    """替换 OllamaChatClient 的捕获实现：只记录构造参数，不发任何请求。"""

    instances = []

    def __init__(self, base_url=None, model=None, timeout=None):
        self.base_url = base_url
        self.model = model
        self.timeout = timeout
        CapturingChatClient.instances.append(self)

    def chat(self, messages):  # pragma: no cover - 本类不参与问答调用
        return "捕获实现的回答"


# ---------- 用例 ----------


class AnswerQuestionRagTests(unittest.TestCase):
    """服务层问答装配的完整行为。"""

    def _make_service(self, *, chunks=None, llm=None, embedder=None, build=True):
        embedder = embedder if embedder is not None else FakeEmbedder()
        llm = llm if llm is not None else FakeLLM()
        embedder_calls = []
        llm_calls = []

        def embedder_factory():
            embedder_calls.append(1)
            return embedder

        def llm_factory():
            llm_calls.append(1)
            return llm

        service = InternalAIService(
            embedder_factory=embedder_factory,
            llm_client_factory=llm_factory,
        )
        if build and chunks is not None:
            service.build_index(chunks)
        return service, embedder, llm, embedder_calls, llm_calls

    # ---------- 1/2/3：三种"未就绪"与空索引的区分 ----------

    def test_index_not_ready_raises_when_hybrid_missing(self):
        """索引从未构建 → IndexNotReadyError（不是空检索拒答）。"""
        service, _, llm, _, _ = self._make_service(build=False)

        with self.assertRaises(IndexNotReadyError):
            service.answer_question("问题？", top_k=5, candidate_k=20)

        self.assertEqual(llm.calls, [], "索引未就绪时不得调用 LLM")
        self.assertIsNone(service.hybrid_retriever)

    def test_index_not_ready_is_runtime_error_subclass(self):
        self.assertTrue(issubclass(IndexNotReadyError, RuntimeError))

    def test_embedding_not_ready_keeps_embedding_error(self):
        """Embedding 未就绪 → 保留 EmbeddingNotReadyError，且优先于索引检查。"""
        def failing_factory():
            raise RuntimeError("本地 BGE 模型目录不存在")

        service = InternalAIService(embedder_factory=failing_factory, llm_client_factory=FakeLLM)

        with self.assertRaises(EmbeddingNotReadyError) as ctx:
            service.answer_question("问题？", top_k=5, candidate_k=20)

        self.assertNotIsInstance(ctx.exception, IndexNotReadyError)
        self.assertIn("本地 BGE 模型目录不存在", str(ctx.exception))

    def test_built_but_empty_index_returns_refusal_not_error(self):
        """索引已构建但没有数据 → 正常拒答，而不是 IndexNotReadyError。"""
        service, _, llm, _, _ = self._make_service(chunks=[])

        self.assertIsNotNone(service.hybrid_retriever, "build_index 后应存在 HybridRetriever")
        result = service.answer_question("问题？", top_k=5, candidate_k=20)

        self.assertIsInstance(result, RAGAnswer)
        self.assertTrue(result.refused)
        self.assertEqual(result.answer, REFUSAL_ANSWER)
        self.assertEqual(result.sources, [])
        self.assertEqual(llm.calls, [], "空检索不得调用 LLM")

    # ---------- 4：正常问答 ----------

    def test_normal_answer_returns_rag_answer(self):
        chunks = [make_chunk(0, "检索增强生成是先从资料中检索再生成回答。")]
        service, _, llm, _, _ = self._make_service(chunks=chunks)

        result = service.answer_question("什么是 RAG？", top_k=5, candidate_k=20)

        self.assertIsInstance(result, RAGAnswer)
        self.assertFalse(result.refused)
        self.assertEqual(result.answer, "这是答案")
        self.assertEqual(result.model, "fake-llm")
        self.assertEqual(len(result.sources), 1)
        source = result.sources[0]
        self.assertEqual(source.chunk_id, "doc:00000")
        self.assertEqual(source.document_id, "doc")
        self.assertEqual(source.chunk_index, 0)
        self.assertEqual(source.snippet, "检索增强生成是先从资料中检索再生成回答。")
        self.assertEqual(len(llm.calls), 1)

    # ---------- 5：参数透传 ----------

    def test_top_k_and_candidate_k_passed_to_retriever_and_pipeline(self):
        hybrid = RecordingHybrid([make_result(make_chunk(0))])
        service, _, _, _, _ = self._make_service(build=False)
        service._hybrid_retriever = hybrid  # 测试替身：在快照边界注入受控检索器

        service.answer_question("问题？", top_k=3, candidate_k=8)

        self.assertEqual(len(hybrid.calls), 1)
        query, top_k, candidate_k = hybrid.calls[0]
        self.assertEqual(query, "问题？")
        self.assertEqual(top_k, 3)
        self.assertEqual(candidate_k, 8)

    def test_top_k_limits_number_of_sources(self):
        chunks = [make_chunk(index, f"第 {index} 段内容") for index in range(5)]
        service, _, _, _, _ = self._make_service(chunks=chunks)

        result = service.answer_question("问题？", top_k=2, candidate_k=5)

        self.assertEqual(len(result.sources), 2)
        self.assertEqual(len(result.retrieval), 2)

    # ---------- 6/7/8/12：Pipeline 不缓存、Embedder/LLM 复用、工厂只调用一次 ----------

    def test_new_pipeline_created_per_request(self):
        created = []
        real_pipeline = RAGPipeline

        class CountingPipeline(real_pipeline):
            def __init__(self, *args, **kwargs):
                super().__init__(*args, **kwargs)
                created.append(self)

        service, _, _, _, _ = self._make_service(chunks=[make_chunk(0)])

        with patch("backend.internal_api.service.RAGPipeline", CountingPipeline):
            service.answer_question("问题一？", top_k=5, candidate_k=20)
            service.answer_question("问题二？", top_k=5, candidate_k=20)

        self.assertEqual(len(created), 2, "每次问答都应新建 Pipeline（不缓存）")
        self.assertIsNot(created[0], created[1])

    def test_embedder_loaded_once_and_reused_across_requests(self):
        service, embedder, _, embedder_calls, _ = self._make_service(chunks=[make_chunk(0)])

        service.answer_question("问题一？", top_k=5, candidate_k=20)
        service.answer_question("问题二？", top_k=5, candidate_k=20)

        self.assertEqual(len(embedder_calls), 1, "Embedder 工厂只应被调用一次（不重复加载）")
        self.assertIs(service.embedder, embedder)
        self.assertEqual(
            embedder.calls, [["问题一？"], ["问题二？"]],
            "两次请求应复用同一个 Embedder 实例",
        )

    def test_llm_client_created_once_and_reused_across_requests(self):
        service, _, llm, _, llm_calls = self._make_service(chunks=[make_chunk(0)])

        self.assertEqual(len(llm_calls), 1, "LLM 客户端工厂应只在初始化时调用一次")
        service.answer_question("问题一？", top_k=5, candidate_k=20)
        service.answer_question("问题二？", top_k=5, candidate_k=20)

        self.assertEqual(len(llm_calls), 1, "后续问答不得重复创建 LLM 客户端")
        self.assertEqual(len(llm.calls), 2, "同一个 LLM 客户端应被两次问答复用")

    # ---------- 9：索引版本快照与锁 ----------

    def test_request_uses_snapshot_even_if_index_swapped_during_search(self):
        """检索进行中把索引换成另一版本：本次请求仍使用开始时取得的快照。"""
        snapshot_chunk = make_chunk(0, "快照版本内容", document_id="snap")
        replacement_chunk = make_chunk(0, "替换版本内容", document_id="new")
        replacement = RecordingHybrid([make_result(replacement_chunk)])

        service, _, _, _, _ = self._make_service(build=False)
        hybrid = RecordingHybrid(
            [make_result(snapshot_chunk)],
            on_search=lambda: setattr(service, "_hybrid_retriever", replacement),
        )
        service._hybrid_retriever = hybrid

        result = service.answer_question("问题？", top_k=5, candidate_k=20)

        self.assertEqual([source.chunk_id for source in result.sources], ["snap:00000"])
        self.assertEqual(service.hybrid_retriever, replacement, "检索期间索引确已被替换")

    def test_index_lock_not_held_during_search_and_generation(self):
        """问答的检索与生成阶段都不得持有索引锁（否则并发重建会被长时间阻塞）。"""
        probes = {}
        service, _, _, _, _ = self._make_service(build=False)

        def probe_lock() -> bool:
            acquired = service._lock.acquire(blocking=False)
            if acquired:
                service._lock.release()
            return acquired

        class ProbeLLM(FakeLLM):
            def chat(self, messages):
                probes["during_generation"] = probe_lock()
                return super().chat(messages)

        service._llm_client = ProbeLLM()
        service._hybrid_retriever = RecordingHybrid(
            [make_result(make_chunk(0))],
            on_search=lambda: probes.__setitem__("during_search", probe_lock()),
        )

        service.answer_question("问题？", top_k=5, candidate_k=20)

        self.assertTrue(probes["during_search"], "检索阶段不得持有索引锁")
        self.assertTrue(probes["during_generation"], "生成阶段不得持有索引锁")

    # ---------- 10/11：异常原样传播 ----------

    def test_retrieval_error_propagates_unchanged(self):
        error = RuntimeError("FAISS 检索失败")
        service, _, llm, _, _ = self._make_service(build=False)
        service._hybrid_retriever = RecordingHybrid([], error=error)

        with self.assertRaises(RuntimeError) as ctx:
            service.answer_question("问题？", top_k=5, candidate_k=20)

        self.assertIs(ctx.exception, error)
        self.assertNotIsInstance(ctx.exception, IndexNotReadyError)
        self.assertNotIsInstance(ctx.exception, LlmGenerationError)
        self.assertEqual(llm.calls, [])

    def test_llm_generation_error_propagates_unchanged(self):
        original = RuntimeError("无法连接 Ollama 服务")
        service, _, _, _, _ = self._make_service(
            chunks=[make_chunk(0)], llm=FakeLLM(error=original)
        )

        with self.assertRaises(LlmGenerationError) as ctx:
            service.answer_question("问题？", top_k=5, candidate_k=20)

        self.assertIs(ctx.exception.__cause__, original, "生成异常必须保留原始异常链")
        self.assertNotIsInstance(ctx.exception, IndexNotReadyError)

    def test_fake_llm_never_touches_real_ollama(self):
        service, _, _, _, _ = self._make_service(chunks=[make_chunk(0)])

        def forbidden_urlopen(*args, **kwargs):
            raise AssertionError("问答不应访问真实 Ollama")

        with patch("urllib.request.urlopen", side_effect=forbidden_urlopen):
            result = service.answer_question("问题？", top_k=5, candidate_k=20)

        self.assertEqual(result.answer, "这是答案")


class OllamaClientDefaultsTests(unittest.TestCase):
    """LLM 客户端默认值与注入方式（D6：Chat 超时 55 秒）。"""

    def setUp(self):
        CapturingChatClient.instances.clear()

    def test_default_ollama_chat_timeout_is_55_seconds(self):
        self.assertEqual(DEFAULT_OLLAMA_CHAT_TIMEOUT, 55.0)

        with patch("backend.internal_api.service.OllamaChatClient", CapturingChatClient):
            InternalAIService()

        self.assertEqual(len(CapturingChatClient.instances), 1, "初始化时应创建且仅创建一个 LLM 客户端")
        client = CapturingChatClient.instances[0]
        self.assertEqual(client.timeout, 55.0)
        self.assertEqual(client.base_url, DEFAULT_OLLAMA_BASE_URL)
        self.assertEqual(client.model, DEFAULT_OLLAMA_MODEL)
        self.assertEqual(DEFAULT_OLLAMA_MODEL, "qwen2.5:7b")

    def test_ollama_still_uses_existing_base_url_and_version_timeout(self):
        """既有 ollama_base_url / ollama_version_timeout 参数语义保持不变。"""
        with patch("backend.internal_api.service.OllamaChatClient", CapturingChatClient):
            service = InternalAIService(
                ollama_base_url="http://127.0.0.1:1/", ollama_version_timeout=0.5
            )

        client = CapturingChatClient.instances[0]
        self.assertEqual(client.base_url, "http://127.0.0.1:1", "末尾斜杠应被规范化去除")
        self.assertEqual(service._ollama_version_timeout, 0.5)
        self.assertEqual(client.timeout, 55.0)

    def test_custom_chat_timeout_is_forwarded(self):
        with patch("backend.internal_api.service.OllamaChatClient", CapturingChatClient):
            InternalAIService(ollama_chat_timeout=12.5)

        self.assertEqual(CapturingChatClient.instances[0].timeout, 12.5)

    def test_injected_factory_bypasses_default_client(self):
        llm = FakeLLM()
        with patch("backend.internal_api.service.OllamaChatClient", CapturingChatClient):
            service = InternalAIService(llm_client_factory=lambda: llm)

        self.assertEqual(CapturingChatClient.instances, [], "注入工厂时不得再创建默认客户端")
        self.assertIs(service._llm_client, llm)


if __name__ == "__main__":
    unittest.main()
