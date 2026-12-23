"""内部 AI 服务问答接口测试（PHASE 4.2-D）。

覆盖 `POST /internal/rag/answer`：请求校验、成功响应契约（来源十字段 / retrieval 三字段 /
hits 真实计数 / 不泄露内部对象）、空检索拒答、五类异常映射（422/503/502/500）与错误信息安全性。

全部离线：真实 uvicorn（随机端口）+ Fake Embedder / Fake LLM，不启动 Ollama、
不加载 BGE 模型、不执行真实生成。
"""

import unittest

import numpy as np
import requests

from backend.chunking import Chunk
from backend.hybrid_retriever import HybridSearchResult
from backend.internal_api.app import create_app
from backend.internal_api.service import InternalAIService
from backend.rag_pipeline import REFUSAL_ANSWER
from tests.internal_api.support import UvicornTestServer

RAG_PATH = "/internal/rag/answer"
FAKE_MODEL = "fake-llm"

# 与 backend/embedding.py::_check_token_lengths 的真实消息格式一致（PHASE 2 测试已断言该格式）
TOKEN_OVERFLOW_MESSAGE = (
    "输入序号 0 的 Token 数 602 超过最大长度 512；请先拆分文本，或显式设置 allow_truncate=True 允许截断"
)

SOURCE_FIELDS = {
    "chunk_id",
    "document_id",
    "source_file",
    "source_type",
    "page_number",
    "chunk_index",
    "start_offset",
    "end_offset",
    "score",
    "snippet",
}


# ---------- 测试辅助对象 ----------


def make_chunk(
    index: int,
    text: str,
    *,
    document_id: str = "doc",
    source_file: str = "rag.txt",
    source_type: str = "txt",
    page_number: int = 1,
) -> Chunk:
    """构造一个来源属性可控的 Chunk（用于验证 PDF / DOCX / TXT 三种来源的字段映射）。"""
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


class FakeEmbedder:
    """确定性假 Embedder：所有文本映射到同一个单位向量；可按需注入异常。"""

    #: 由 set_error 注入；None 表示正常工作
    error_cls = None
    error_message = None

    def __init__(self, dim: int = 512):
        self.dim = dim
        self.calls = []

    def set_error(self, error_cls, message) -> None:
        self.error_cls = error_cls
        self.error_message = message

    def _matrix(self, count: int) -> np.ndarray:
        matrix = np.zeros((count, self.dim), dtype=np.float32)
        if count:
            matrix[:, 0] = 1.0
        return matrix

    def embed(self, texts):
        self.calls.append(list(texts))
        if self.error_cls is not None:
            raise self.error_cls(self.error_message)
        return self._matrix(len(texts))

    def embed_chunks(self, chunks):
        return [chunk.chunk_id for chunk in chunks], self._matrix(len(chunks))


class FakeLLM:
    def __init__(self, answer: str = "基于检索资料的回答。", error: BaseException | None = None):
        self.model = FAKE_MODEL
        self.answer = answer
        self.error = error
        self.calls = []

    def chat(self, messages):
        self.calls.append(messages)
        if self.error is not None:
            raise self.error
        return self.answer


class BrokenRetriever:
    """检索阶段必失败的替身（用于验证"检索异常 → 500，不伪装拒答"）。"""

    def search(self, query, query_embedding, top_k=5, candidate_k=20):
        raise RuntimeError("FAISS 检索失败")


class RagApiTestBase(unittest.TestCase):
    """启动一个真实 uvicorn 服务（Fake 依赖），并提供通用断言工具。"""

    chunks: list[Chunk] = []
    build_index = True

    @classmethod
    def make_service(cls) -> tuple[InternalAIService, FakeEmbedder, FakeLLM]:
        embedder = FakeEmbedder()
        llm = FakeLLM()
        service = InternalAIService(
            embedder_factory=lambda: embedder,
            llm_client_factory=lambda: llm,
        )
        if cls.build_index:
            service.build_index(list(cls.chunks))
        return service, embedder, llm

    @classmethod
    def setUpClass(cls) -> None:
        cls.service, cls.embedder, cls.llm = cls.make_service()
        cls.server = UvicornTestServer(create_app(cls.service)).start()

    @classmethod
    def tearDownClass(cls) -> None:
        cls.server.stop()

    def setUp(self) -> None:
        self.llm.calls.clear()
        self.llm.error = None
        self.embedder.calls.clear()
        self.embedder.error_cls = None
        self.embedder.error_message = None

    def post(self, body: dict) -> requests.Response:
        return requests.post(self.server.base_url + RAG_PATH, json=body, timeout=10)

    def ask(self, question: str = "什么是 RAG？", **params) -> requests.Response:
        return self.post({"question": question, **params})


class RagAnswerSuccessTests(RagApiTestBase):
    """正常问答与响应契约（items 1/11/12/13/14/15/16/17）。"""

    chunks = [
        make_chunk(0, "检索增强生成（RAG）是先从资料中检索再生成回答的方法。"),
        make_chunk(1, "混合检索使用 FAISS 向量检索与 BM25 关键词检索。"),
        make_chunk(2, "RRF 融合只使用两路检索的排名，不使用原始分数。"),
    ]

    def test_01_normal_request_returns_200(self):
        response = self.ask("什么是 RAG？")

        self.assertEqual(response.status_code, 200)
        body = response.json()
        self.assertEqual(
            set(body.keys()), {"answer", "refused", "model", "sources", "retrieval"}
        )

    def test_13_answer_refused_model_follow_contract(self):
        body = self.ask("什么是 RAG？").json()

        self.assertEqual(body["answer"], "基于检索资料的回答。")
        self.assertFalse(body["refused"])
        self.assertEqual(body["model"], FAKE_MODEL, "model 必须来自实际 LLM 客户端配置")

    def test_14_each_source_has_exactly_ten_fields(self):
        body = self.ask("什么是 RAG？").json()

        self.assertTrue(body["sources"])
        for source in body["sources"]:
            self.assertEqual(set(source.keys()), SOURCE_FIELDS)
            self.assertIsInstance(source["chunk_id"], str)
            self.assertIsInstance(source["document_id"], str)
            self.assertIsInstance(source["source_file"], str)
            self.assertIsInstance(source["source_type"], str)
            self.assertIsInstance(source["page_number"], int)
            self.assertIsInstance(source["chunk_index"], int)
            self.assertIsInstance(source["start_offset"], int)
            self.assertIsInstance(source["end_offset"], int)
            self.assertIsInstance(source["score"], float)
            self.assertIsInstance(source["snippet"], str)

    def test_15_retrieval_has_exactly_three_fields(self):
        retrieval = self.ask("什么是 RAG？").json()["retrieval"]

        self.assertEqual(set(retrieval.keys()), {"top_k", "candidate_k", "hits"})
        self.assertEqual(retrieval["top_k"], 5)
        self.assertEqual(retrieval["candidate_k"], 20)

    def test_16_hits_equals_real_retrieval_count(self):
        body = self.ask("什么是 RAG？").json()

        self.assertEqual(body["retrieval"]["hits"], 3, "索引共 3 个 Chunk，hits 应为真实命中数")
        self.assertEqual(body["retrieval"]["hits"], len(body["sources"]))

    def test_17_no_internal_objects_leaked(self):
        raw = self.ask("什么是 RAG？").text

        for leaked in ("metadata", "ranks", "\"text\"", "HybridSearchResult", "embedding"):
            self.assertNotIn(leaked, raw, f"响应不得包含内部对象字段: {leaked}")

    def test_11_defaults_used_when_params_missing(self):
        retrieval = self.ask("什么是 RAG？").json()["retrieval"]

        self.assertEqual(retrieval["top_k"], 5)
        self.assertEqual(retrieval["candidate_k"], 20)

    def test_top_k_limits_hits(self):
        retrieval = self.ask("什么是 RAG？", top_k=2, candidate_k=3).json()["retrieval"]

        self.assertEqual(retrieval["top_k"], 2)
        self.assertEqual(retrieval["candidate_k"], 3)
        self.assertEqual(retrieval["hits"], 2)

    # ---------- PHASE 4.3 A1/A2：合法参数组合下的 API 层回显与来源数量 ----------

    def test_a1_minimal_legal_params_return_single_source(self):
        """A1：top_k=1 / candidate_k=1 → 200、参数回显、恰好 1 条来源。

        注意：本类是 Python 内部接口（`/internal/rag/answer`）测试，
        响应不包含 Java 层的 `persisted`/`warning`/`saveError` 字段。
        """
        response = self.ask("什么是 RAG？", top_k=1, candidate_k=1)

        self.assertEqual(response.status_code, 200, response.text)
        body = response.json()
        self.assertEqual(set(body.keys()), {"answer", "refused", "model", "sources", "retrieval"})
        retrieval = body["retrieval"]
        self.assertEqual(set(retrieval.keys()), {"top_k", "candidate_k", "hits"})
        self.assertEqual(retrieval["top_k"], 1)
        self.assertEqual(retrieval["candidate_k"], 1)
        self.assertEqual(retrieval["hits"], 1)
        self.assertEqual(len(body["sources"]), 1, "top_k=1 时只应返回 1 条来源")
        self.assertFalse(body["refused"])

    def test_a2_top_k_two_with_wider_candidate_pool(self):
        """A2：top_k=2 / candidate_k=5 → 200、参数回显、恰好 2 条来源。"""
        response = self.ask("什么是 RAG？", top_k=2, candidate_k=5)

        self.assertEqual(response.status_code, 200, response.text)
        body = response.json()
        retrieval = body["retrieval"]
        self.assertEqual(retrieval["top_k"], 2)
        self.assertEqual(retrieval["candidate_k"], 5)
        self.assertEqual(retrieval["hits"], 2)
        self.assertEqual(len(body["sources"]), 2, "top_k=2 且语料 3 Chunk 时应返回 2 条来源")
        self.assertEqual(len({source["chunk_id"] for source in body["sources"]}), 2,
                         "来源不得重复")

    # ---------- PHASE 4.4 T14/T15：上下文预算后的契约一致性 ----------

    def test_t14_hits_equals_sources_at_defaults(self):
        """T14：默认参数下 `retrieval.hits == len(sources)`，且 retrieval 仍恰好 3 字段。"""
        body = self.ask("什么是 RAG？").json()

        self.assertFalse(body["refused"])
        retrieval = body["retrieval"]
        self.assertEqual(set(retrieval.keys()), {"top_k", "candidate_k", "hits"})
        self.assertEqual(retrieval["top_k"], 5)
        self.assertEqual(retrieval["candidate_k"], 20)
        self.assertGreaterEqual(len(body["sources"]), 1)
        self.assertEqual(retrieval["hits"], len(body["sources"]))

    def test_t15_long_question_still_returns_sources(self):
        """T15：900 字符问题会收紧上下文预算，但仍应返回至少 1 条来源。"""
        response = self.ask("问" * 900)

        self.assertEqual(response.status_code, 200, response.text)
        body = response.json()
        self.assertFalse(body["refused"], "预算收紧不应导致正常问题被拒答")
        self.assertGreaterEqual(len(body["sources"]), 1)
        self.assertEqual(body["retrieval"]["hits"], len(body["sources"]))


class RagAnswerSourceFormatTests(RagApiTestBase):
    """G1/G2：PDF / DOCX / TXT 三种来源经真实 SourceCitation 构造后经 HTTP 序列化返回。

    目的：补齐"DOCX 来源从未经过 SourceCitation → HTTP 响应链路"（G1）与
    "PDF 来源只做过单元级断言、未走过 HTTP 响应序列化"（G2）两处覆盖缺口。

    数据按三种格式各自的真实特性构造：PDF 页码为 2（物理页，实际可能 >1）、
    DOCX / TXT 页码恒为 1（逻辑单元，见 PHASE 2 chunking 契约）。
    来源记录由 `RAGPipeline` 从同一个 `HybridSearchResult.chunk` 逐字段生成，
    本用例不直接构造最终的 HTTP JSON，因此不会绕过 SourceCitation 逻辑。
    """

    pdf_chunk = make_chunk(
        0,
        "PDF 手册第一段：混合检索使用 FAISS 向量检索与 BM25 关键词检索。",
        document_id="doc-pdf",
        source_file="manual.pdf",
        source_type="pdf",
        page_number=2,
    )
    docx_chunk = make_chunk(
        1,
        "DOCX 规范第二段：RRF 融合只使用两路检索的排名，不使用原始分数。",
        document_id="doc-docx",
        source_file="spec.docx",
        source_type="docx",
        page_number=1,
    )
    txt_chunk = make_chunk(
        2,
        "TXT 说明第三段：来源字段全部取自同一个 Chunk，不做推测。",
        document_id="doc-txt",
        source_file="notes.txt",
        source_type="txt",
        page_number=1,
    )
    chunks = [pdf_chunk, docx_chunk, txt_chunk]

    def test_sources_cover_pdf_docx_txt_with_all_ten_fields(self):
        response = self.ask("什么是 RAG？")

        self.assertEqual(response.status_code, 200, response.text)
        body = response.json()
        sources = body["sources"]
        self.assertEqual(len(sources), 3, "三种格式各应产生一条来源")

        # 1) 三种 source_type 均出现，且页码与格式真实特性一致
        by_type = {source["source_type"]: source for source in sources}
        self.assertEqual(set(by_type), {"pdf", "docx", "txt"})
        self.assertEqual(by_type["pdf"]["page_number"], 2, "PDF 页码应原样取自物理页 2")
        self.assertEqual(by_type["docx"]["page_number"], 1, "DOCX 页码恒为 1（逻辑单元）")
        self.assertEqual(by_type["txt"]["page_number"], 1, "TXT 页码恒为 1（逻辑单元）")

        # 2) 十字段齐全 + 全部非 None + 字段类型符合契约
        for source in sources:
            self.assertEqual(set(source.keys()), SOURCE_FIELDS, "来源必须恰好十个字段")
            for field, value in source.items():
                self.assertIsNotNone(value, f"来源字段 {field} 不得为 None: {source}")
            self.assertIsInstance(source["chunk_id"], str)
            self.assertIsInstance(source["document_id"], str)
            self.assertIsInstance(source["source_file"], str)
            self.assertIsInstance(source["source_type"], str)
            self.assertIsInstance(source["page_number"], int)
            self.assertIsInstance(source["chunk_index"], int)
            self.assertIsInstance(source["start_offset"], int)
            self.assertIsInstance(source["end_offset"], int)
            self.assertIsInstance(source["score"], float)
            self.assertIsInstance(source["snippet"], str)
            self.assertNotIn("metadata", source)

        # 3) 每个字段都来自同一个 Chunk（逐字段与构造的 Chunk 比对）
        for chunk in self.chunks:
            source = by_type[chunk.source_type]
            self.assertEqual(source["chunk_id"], chunk.chunk_id)
            self.assertEqual(source["document_id"], chunk.document_id)
            self.assertEqual(source["source_file"], chunk.source_file)
            self.assertEqual(source["source_type"], chunk.source_type)
            self.assertEqual(source["page_number"], chunk.page_number)
            self.assertEqual(source["chunk_index"], chunk.chunk_index)
            self.assertEqual(source["start_offset"], chunk.start_offset)
            self.assertEqual(source["end_offset"], chunk.end_offset)
            self.assertEqual(source["snippet"], chunk.text[:120])

        # 4) retrieval 仍严格为冻结契约的三字段，hits 为真实检索结果数
        retrieval = body["retrieval"]
        self.assertEqual(set(retrieval.keys()), {"top_k", "candidate_k", "hits"})
        self.assertEqual(retrieval["top_k"], 5)
        self.assertEqual(retrieval["candidate_k"], 20)
        self.assertEqual(retrieval["hits"], 3)


class RagAnswerRefusalTests(RagApiTestBase):
    """已经构建但没有命中的索引 → 正常拒答（item 18）。"""

    chunks: list[Chunk] = []

    def test_18_empty_index_returns_refusal_with_zero_hits(self):
        response = self.ask("知识库里没有的问题")

        self.assertEqual(response.status_code, 200)
        body = response.json()
        self.assertTrue(body["refused"])
        self.assertEqual(body["answer"], REFUSAL_ANSWER)
        self.assertEqual(body["sources"], [])
        self.assertEqual(body["retrieval"]["hits"], 0)
        self.assertEqual(self.llm.calls, [], "空检索不得调用 LLM")
        self.assertEqual(body["model"], FAKE_MODEL, "拒答时 model 仍取客户端配置，不伪造调用")


class RagAnswerValidationTests(RagApiTestBase):
    """请求参数校验（items 2-10 + 额外字段）。"""

    chunks = [make_chunk(0, "唯一的一段资料内容。")]

    def assert_422(self, response: requests.Response) -> None:
        self.assertEqual(response.status_code, 422, response.text)
        self.assertNotIn("refused", response.text)

    def test_02_empty_question_returns_422(self):
        self.assert_422(self.ask(""))

    def test_03_whitespace_question_returns_422(self):
        self.assert_422(self.ask("   \t\n  "))

    def test_04_question_over_1000_chars_returns_422(self):
        self.assert_422(self.ask("问" * 1001))

    def test_05_top_k_below_min_returns_422(self):
        self.assert_422(self.ask("问题？", top_k=0))

    def test_06_top_k_above_max_returns_422(self):
        self.assert_422(self.ask("问题？", top_k=21))

    def test_07_candidate_k_below_min_returns_422(self):
        self.assert_422(self.ask("问题？", candidate_k=0))

    def test_08_candidate_k_above_max_returns_422(self):
        self.assert_422(self.ask("问题？", candidate_k=101))

    def test_09_candidate_k_smaller_than_top_k_returns_422(self):
        self.assert_422(self.ask("问题？", top_k=10, candidate_k=5))

    def test_10_boolean_params_are_rejected(self):
        self.assert_422(self.post({"question": "问题？", "top_k": True}))
        self.assert_422(self.post({"question": "问题？", "candidate_k": False}))

    def test_extra_field_is_rejected(self):
        self.assert_422(self.post({"question": "问题？", "conversationId": "conv-1"}))

    def test_validation_failure_never_touches_embedding_or_llm(self):
        before = len(self.embedder.calls)
        self.ask("问" * 1001)

        self.assertEqual(len(self.embedder.calls), before, "参数校验失败不得进入向量化")
        self.assertEqual(self.llm.calls, [], "参数校验失败不得调用 LLM")


class RagAnswerReadinessTests(unittest.TestCase):
    """服务未就绪的两种 503（items 19/20）。"""

    def test_20_index_not_ready_returns_503(self):
        service = InternalAIService(
            embedder_factory=FakeEmbedder,
            llm_client_factory=FakeLLM,
        )
        server = UvicornTestServer(create_app(service)).start()
        try:
            response = requests.post(
                server.base_url + RAG_PATH, json={"question": "什么是 RAG？"}, timeout=10
            )
        finally:
            server.stop()

        self.assertEqual(response.status_code, 503)
        body = response.json()
        self.assertIn("未就绪", body["detail"])
        self.assertNotIn("refused", response.text)

    def test_19_embedding_not_ready_returns_503(self):
        def failing_factory():
            raise RuntimeError("本地 BGE 模型目录不存在")

        service = InternalAIService(
            embedder_factory=failing_factory,
            llm_client_factory=FakeLLM,
        )
        server = UvicornTestServer(create_app(service)).start()
        try:
            response = requests.post(
                server.base_url + RAG_PATH, json={"question": "什么是 RAG？"}, timeout=10
            )
        finally:
            server.stop()

        self.assertEqual(response.status_code, 503)
        self.assertIn("未就绪", response.json()["detail"])
        self.assertNotIn("refused", response.text)


class RagAnswerErrorMappingTests(RagApiTestBase):
    """五类异常映射与错误信息安全（items 21-26）。"""

    chunks = [make_chunk(0, "检索增强生成是先从资料中检索再生成回答的方法。")]

    def setUp(self) -> None:
        super().setUp()
        self._original_hybrid = self.service._hybrid_retriever
        self._original_llm = self.service._llm_client

    def tearDown(self) -> None:
        self.service._hybrid_retriever = self._original_hybrid
        self.service._llm_client = self._original_llm

    def test_21_llm_generation_error_returns_502(self):
        self.service._llm_client = FakeLLM(error=RuntimeError("无法连接 Ollama 服务"))

        response = self.ask("什么是 RAG？")

        self.assertEqual(response.status_code, 502)
        self.assertEqual(response.json()["detail"], "模型生成失败，请稍后重试")
        self.assertNotIn("refused", response.text)

    def test_22_token_overflow_returns_422(self):
        self.embedder.set_error(ValueError, TOKEN_OVERFLOW_MESSAGE)

        response = self.ask("长" * 900)

        self.assertEqual(response.status_code, 422)
        self.assertEqual(response.json()["detail"], "问题过长，超过模型可处理的最大长度，请缩短后重试")
        self.assertEqual(self.llm.calls, [], "问题过长不得调用 LLM")

    def test_23_plain_value_error_returns_500_not_422(self):
        self.embedder.set_error(ValueError, "embedding 输出形状异常: (3, 256)")

        response = self.ask("什么是 RAG？")

        self.assertEqual(response.status_code, 500, "普通 ValueError 不得被映射为 422")
        self.assertEqual(response.json()["detail"], "内部服务错误")
        self.assertNotIn("refused", response.text)

    def test_24_plain_runtime_error_returns_500(self):
        self.embedder.set_error(RuntimeError, "模型推理失败")

        response = self.ask("什么是 RAG？")

        self.assertEqual(response.status_code, 500)
        self.assertNotIn("refused", response.text)

    def test_25_retrieval_error_returns_500(self):
        self.service._hybrid_retriever = BrokenRetriever()

        response = self.ask("什么是 RAG？")

        self.assertEqual(response.status_code, 500)
        self.assertNotIn("refused", response.text)

    def test_26_error_body_has_no_traceback_or_local_path(self):
        self.service._hybrid_retriever = BrokenRetriever()
        response = self.ask("什么是 RAG？")

        text = response.text
        for forbidden in ("Traceback", "File \"", ".py", "D:\\", "C:\\", "/home/", "/usr/"):
            self.assertNotIn(forbidden, text, f"错误响应不得包含 {forbidden}: {text}")

    def test_26b_error_response_is_stable_chinese_message(self):
        self.service._hybrid_retriever = BrokenRetriever()
        first = self.ask("什么是 RAG？")
        second = self.ask("什么是 RAG？")

        self.assertEqual(first.status_code, 500)
        self.assertEqual(first.json(), second.json(), "同一故障的错误响应应保持稳定")


if __name__ == "__main__":
    unittest.main()
