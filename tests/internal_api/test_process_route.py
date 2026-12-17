"""内部 AI 服务：文档处理接口测试（真实 Uvicorn + 临时样本文件）。"""

from __future__ import annotations

import base64
import os
import unittest
import uuid
from pathlib import Path

import docx
import pymupdf
import requests

from backend.internal_api.app import create_app
from backend.internal_api.service import EMBEDDING_BYTE_LENGTH, InternalAIService
from tests.internal_api.support import UvicornTestServer

TMP_ROOT = Path(".tmp") / "test-internal-api"


def _run_dir() -> Path:
    directory = TMP_ROOT / uuid.uuid4().hex
    directory.mkdir(parents=True, exist_ok=True)
    return directory


def _make_pdf(path: Path) -> None:
    document = pymupdf.open()
    page = document.new_page()
    page.insert_text((72, 72), "LocalRAG test document 2007.")
    document.save(str(path))
    document.close()


def _make_docx(path: Path) -> None:
    document = docx.Document()
    document.add_paragraph("青岚测试研究所成立于2007年。")
    document.save(str(path))


class ProcessRouteTest(unittest.TestCase):
    """真实模型下的文档处理：PDF / DOCX / TXT 成功与常见失败。"""

    @classmethod
    def setUpClass(cls) -> None:
        cls._old_tmp = os.environ.get("LOCALRAG_INTERNAL_TMP_DIR")
        cls._tmp_dir = str((Path(".tmp") / "internal-api-tmp").resolve())
        Path(cls._tmp_dir).mkdir(parents=True, exist_ok=True)
        os.environ["LOCALRAG_INTERNAL_TMP_DIR"] = cls._tmp_dir
        cls.run_dir = _run_dir()
        cls.service = InternalAIService(
            ollama_base_url="http://127.0.0.1:1", ollama_version_timeout=0.5
        )
        cls.server = UvicornTestServer(create_app(cls.service)).start()

    @classmethod
    def tearDownClass(cls) -> None:
        cls.server.stop()
        if cls._old_tmp is None:
            os.environ.pop("LOCALRAG_INTERNAL_TMP_DIR", None)
        else:
            os.environ["LOCALRAG_INTERNAL_TMP_DIR"] = cls._old_tmp

    def _post(self, name: str, content: bytes, document_id: str = "doc-proc", **form):
        data = {"document_id": document_id, **form}
        files = {"file": (name, content)}
        return requests.post(
            self.server.base_url + "/internal/documents/process",
            files=files,
            data=data,
            timeout=120,
        )

    def _assert_chunks_payload(self, data: dict) -> None:
        self.assertGreater(len(data["chunks"]), 0)
        for index, chunk in enumerate(data["chunks"]):
            self.assertEqual(chunk["chunk_id"], f"{data['document_id']}:{index:05d}")
            self.assertEqual(chunk["document_id"], data["document_id"])
            self.assertEqual(chunk["chunk_index"], index)
            self.assertIsInstance(chunk["metadata"], dict)
            raw = base64.b64decode(chunk["embedding_base64"], validate=True)
            self.assertEqual(len(raw), EMBEDDING_BYTE_LENGTH)

    def test_txt_success(self) -> None:
        content = "研究所成立于2007年。\n食堂供应红豆汤。".encode("utf-8")
        response = self._post("sample.txt", content)
        self.assertEqual(response.status_code, 200, response.text)
        data = response.json()
        self.assertEqual(data["document_id"], "doc-proc")
        self.assertEqual(data["page_count"], 1)
        self.assertIsInstance(data["warnings"], list)
        self._assert_chunks_payload(data)

    def test_pdf_success(self) -> None:
        pdf_path = self.run_dir / "sample.pdf"
        _make_pdf(pdf_path)
        response = self._post("sample.pdf", pdf_path.read_bytes())
        self.assertEqual(response.status_code, 200, response.text)
        self.assertEqual(response.json()["page_count"], 1)
        self._assert_chunks_payload(response.json())

    def test_docx_success(self) -> None:
        docx_path = self.run_dir / "sample.docx"
        _make_docx(docx_path)
        response = self._post("sample.docx", docx_path.read_bytes())
        self.assertEqual(response.status_code, 200, response.text)
        self._assert_chunks_payload(response.json())

    def test_unsupported_format_returns_400(self) -> None:
        response = self._post("sample.md", b"# not supported")
        self.assertEqual(response.status_code, 400, response.text)

    def test_empty_txt_returns_empty_chunks(self) -> None:
        response = self._post("empty.txt", b"")
        self.assertEqual(response.status_code, 200, response.text)
        data = response.json()
        self.assertEqual(data["chunks"], [])
        self.assertEqual(data["page_count"], 1)

    def test_corrupt_pdf_returns_422(self) -> None:
        response = self._post("broken.pdf", b"not a real pdf content")
        self.assertEqual(response.status_code, 422, response.text)

    def test_invalid_chunk_params_returns_422(self) -> None:
        response = self._post("sample.txt", "测试内容".encode("utf-8"), chunk_size="10")
        self.assertEqual(response.status_code, 422, response.text)

    def test_too_many_chunks_returns_422_without_embedding(self) -> None:
        # 无标点长文本会按字符硬切（每块 256 字符），生成超过 2000 个 Chunk；
        # 现在在 embedding 之前提前终止，返回明确的业务错误（422）。
        response = self._post("big.txt", ("测" * 700_000).encode("utf-8"))
        self.assertEqual(response.status_code, 422, response.text)
        self.assertIn("2000", response.json()["detail"])


class ProcessLimitTest(unittest.TestCase):
    """文件大小上限（通过环境变量注入较小的上限，避免真的上传 50MB）。"""

    @classmethod
    def setUpClass(cls) -> None:
        cls._old_limit = os.environ.get("LOCALRAG_INTERNAL_MAX_UPLOAD_BYTES")
        os.environ["LOCALRAG_INTERNAL_MAX_UPLOAD_BYTES"] = "1024"
        cls._old_tmp = os.environ.get("LOCALRAG_INTERNAL_TMP_DIR")
        cls._tmp_dir = str((Path(".tmp") / "internal-api-tmp").resolve())
        Path(cls._tmp_dir).mkdir(parents=True, exist_ok=True)
        os.environ["LOCALRAG_INTERNAL_TMP_DIR"] = cls._tmp_dir
        cls.service = InternalAIService(
            ollama_base_url="http://127.0.0.1:1", ollama_version_timeout=0.5
        )
        cls.server = UvicornTestServer(create_app(cls.service)).start()

    @classmethod
    def tearDownClass(cls) -> None:
        cls.server.stop()
        if cls._old_limit is None:
            os.environ.pop("LOCALRAG_INTERNAL_MAX_UPLOAD_BYTES", None)
        else:
            os.environ["LOCALRAG_INTERNAL_MAX_UPLOAD_BYTES"] = cls._old_limit
        if cls._old_tmp is None:
            os.environ.pop("LOCALRAG_INTERNAL_TMP_DIR", None)
        else:
            os.environ["LOCALRAG_INTERNAL_TMP_DIR"] = cls._old_tmp

    def test_oversize_upload_returns_413(self) -> None:
        response = requests.post(
            self.server.base_url + "/internal/documents/process",
            files={"file": ("big.txt", b"x" * 4096)},
            data={"document_id": "doc-big"},
            timeout=60,
        )
        self.assertEqual(response.status_code, 413, response.text)

    def test_small_upload_still_works(self) -> None:
        response = requests.post(
            self.server.base_url + "/internal/documents/process",
            files={"file": ("small.txt", "测试内容".encode("utf-8"))},
            data={"document_id": "doc-small"},
            timeout=60,
        )
        self.assertEqual(response.status_code, 200, response.text)


class OverLimitEmbeddingGuardTest(unittest.TestCase):
    """超过 2000 Chunk 时必须提前拒绝，且不得调用 Embedding、不得污染索引。"""

    @classmethod
    def setUpClass(cls) -> None:
        cls._old_tmp = os.environ.get("LOCALRAG_INTERNAL_TMP_DIR")
        cls._tmp_dir = str((Path(".tmp") / "internal-api-tmp").resolve())
        Path(cls._tmp_dir).mkdir(parents=True, exist_ok=True)
        os.environ["LOCALRAG_INTERNAL_TMP_DIR"] = cls._tmp_dir

        class ForbiddenEmbedder:
            def embed(self, texts):  # noqa: D401 - 测试桩
                raise AssertionError("超限文档不得调用 Embedding")

            def embed_chunks(self, chunks):  # noqa: D401 - 测试桩
                raise AssertionError("超限文档不得调用 Embedding")

        cls.service = InternalAIService(
            embedder_factory=ForbiddenEmbedder,
            ollama_base_url="http://127.0.0.1:1",
            ollama_version_timeout=0.5,
        )
        cls.server = UvicornTestServer(create_app(cls.service)).start()

    @classmethod
    def tearDownClass(cls) -> None:
        cls.server.stop()
        if cls._old_tmp is None:
            os.environ.pop("LOCALRAG_INTERNAL_TMP_DIR", None)
        else:
            os.environ["LOCALRAG_INTERNAL_TMP_DIR"] = cls._old_tmp

    def test_over_limit_rejected_without_embedding(self) -> None:
        response = requests.post(
            self.server.base_url + "/internal/documents/process",
            files={"file": ("over.txt", ("x" * 700_000).encode("utf-8"))},
            data={"document_id": "doc-over"},
            timeout=120,
        )
        self.assertEqual(response.status_code, 422, response.text)
        self.assertIn("2000", response.json()["detail"])
        status = requests.get(self.server.base_url + "/internal/index/status", timeout=30).json()
        self.assertEqual(status["document_count"], 0)
        self.assertEqual(status["chunk_count"], 0)


class ProcessModelNotReadyTest(unittest.TestCase):
    """Embedding 模型未就绪时，处理接口返回 503 而不是伪造结果。"""

    @classmethod
    def setUpClass(cls) -> None:
        def failing_factory():
            raise RuntimeError("模拟模型加载失败")

        cls._old_tmp = os.environ.get("LOCALRAG_INTERNAL_TMP_DIR")
        cls._tmp_dir = str((Path(".tmp") / "internal-api-tmp").resolve())
        Path(cls._tmp_dir).mkdir(parents=True, exist_ok=True)
        os.environ["LOCALRAG_INTERNAL_TMP_DIR"] = cls._tmp_dir
        cls.service = InternalAIService(
            embedder_factory=failing_factory,
            ollama_base_url="http://127.0.0.1:1",
            ollama_version_timeout=0.5,
        )
        cls.server = UvicornTestServer(create_app(cls.service)).start()

    @classmethod
    def tearDownClass(cls) -> None:
        cls.server.stop()
        if cls._old_tmp is None:
            os.environ.pop("LOCALRAG_INTERNAL_TMP_DIR", None)
        else:
            os.environ["LOCALRAG_INTERNAL_TMP_DIR"] = cls._old_tmp

    def test_process_returns_503(self) -> None:
        response = requests.post(
            self.server.base_url + "/internal/documents/process",
            files={"file": ("sample.txt", "测试内容".encode("utf-8"))},
            data={"document_id": "doc-nomodel"},
            timeout=60,
        )
        self.assertEqual(response.status_code, 503, response.text)


if __name__ == "__main__":
    unittest.main()
