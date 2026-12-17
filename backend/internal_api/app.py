"""内部 AI 服务入口（FastAPI 应用工厂与运行入口）。

- 只监听 127.0.0.1:8001，不面向浏览器，不暴露 /api/* 公开接口；
- 应用生命周期：启动时加载 Embedding 模型，关闭时释放（本阶段无持久资源）；
- 统一内部错误响应：HTTPException 与未捕获异常都返回 JSON。

本阶段实现：
- GET  /internal/health                       健康检查（模型 / 索引 / Ollama 状态）
- GET  /internal/index/status                 索引状态查询
- POST /internal/documents/process            文档解析 + 切片 + Embedding（返回 Base64 向量）
- POST /internal/index/documents              单文档索引 upsert（幂等）
- DELETE /internal/index/documents/{id}       单文档索引删除（幂等）
- POST /internal/index/rebuild                全量索引重建（服务重启恢复入口）
- POST /internal/rag/answer                   问答（PHASE 4.2-D：检索 + 生成，返回来源十字段）

PHASE 6-D-1 新增（只读状态 + 运行时模型切换，均不改变既有问答契约）：
- GET  /internal/ollama/status                Ollama 只读状态（配置 / 可达性 / 版本 / 模型列表）
- GET  /internal/ollama/precheck              Q&A 预检查（可达 → tags → 模型存在 → show）
- PUT  /internal/ollama/model                 进程内切换模型（只改内存，不持久化、不下载模型）
"""

from __future__ import annotations

import base64
import os
import shutil
import uuid
from contextlib import asynccontextmanager
from pathlib import Path

import numpy as np
from fastapi import FastAPI, File, Form, HTTPException, Request, UploadFile
from fastapi.responses import JSONResponse

from backend.internal_api.processing import (
    DEFAULT_CHUNK_SIZE,
    DEFAULT_OVERLAP,
    SUPPORTED_EXTENSIONS,
    process_document,
)
from backend.internal_api.schemas import (
    ChunkPayload,
    IndexDocumentRequest,
    IndexRebuildRequest,
    OllamaModelSwitchRequest,
    RAGAnswerRequest,
    RAGAnswerResponse,
    RAGRetrievalResponse,
    RAGSourceResponse,
)
from backend.internal_api.service import (
    EMBEDDING_BYTE_LENGTH,
    EMBEDDING_DIM,
    EmbeddingNotReadyError,
    IndexNotReadyError,
    InternalAIService,
    decode_embedding_base64,
)
from backend.ollama_client import (
    KIND_NOT_SUPPORTED,
    KIND_PROXY_UNREACHABLE,
    KIND_TIMEOUT,
    KIND_UNREACHABLE,
    OllamaConfigInvalidError,
    OllamaError,
    OllamaModelNotFoundError,
)
from backend.parsers.base import DecodeError, DocumentReadError, ParserError, UnsupportedFormatError
from backend.rag_pipeline import LlmGenerationError

DEFAULT_HOST = "127.0.0.1"
DEFAULT_PORT = 8001
SERVICE_NAME = "localrag-internal-ai"
SERVICE_VERSION = "0.1.0"
DEFAULT_MAX_UPLOAD_BYTES = 50 * 1024 * 1024
DEFAULT_MAX_CHUNKS_PER_DOCUMENT = 2000


def _max_upload_bytes() -> int:
    """单文件大小上限：默认 50MB，可用环境变量 LOCALRAG_INTERNAL_MAX_UPLOAD_BYTES 覆盖。"""
    raw = os.environ.get("LOCALRAG_INTERNAL_MAX_UPLOAD_BYTES")
    if not raw:
        return DEFAULT_MAX_UPLOAD_BYTES
    try:
        value = int(raw)
    except ValueError:
        return DEFAULT_MAX_UPLOAD_BYTES
    return value if value > 0 else DEFAULT_MAX_UPLOAD_BYTES


def _save_upload_to_temp(upload: UploadFile, suffix: str) -> tuple[Path, Path]:
    """把上传文件流式写入临时目录（保留原文件名），返回 (工作目录, 文件路径)。

    临时根目录默认使用系统临时目录，可用 LOCALRAG_INTERNAL_TMP_DIR 覆盖（测试/受限环境用）。
    超过大小上限时抛 HTTPException(413)，并清理已写入内容。
    """
    base_dir = Path(os.environ.get("LOCALRAG_INTERNAL_TMP_DIR") or os.environ.get("TEMP") or "/tmp")
    base_dir.mkdir(parents=True, exist_ok=True)
    # 使用 os.makedirs + UUID 目录（与项目既有测试目录约定一致，避免 tempfile.mkdtemp
    # 在受限 ACL 环境下创建出无法写入的 0o700 目录）。
    workdir = base_dir / f"localrag-doc-{uuid.uuid4().hex}"
    workdir.mkdir(parents=True, exist_ok=True)

    original_name = Path(upload.filename or "upload").name
    if not original_name or original_name in {".", ".."}:
        original_name = "upload" + suffix
    target = workdir / original_name

    max_bytes = _max_upload_bytes()
    size = 0
    with open(target, "wb") as out:
        while True:
            block = upload.file.read(1024 * 1024)
            if not block:
                break
            size += len(block)
            if size > max_bytes:
                out.close()
                shutil.rmtree(workdir, ignore_errors=True)
                raise HTTPException(
                    status_code=413,
                    detail=f"文件超过大小限制（最大 {max_bytes} 字节）",
                )
            out.write(block)
    return workdir, target


def _payload_chunks(document_id: str, chunks: list[ChunkPayload]) -> tuple[list, dict[str, bytes]]:
    """把请求中的 ChunkPayload 列表转换为 Chunk 对象与 embedding 字节映射。"""
    chunk_ids = [chunk.chunk_id for chunk in chunks]
    if len(set(chunk_ids)) != len(chunk_ids):
        raise HTTPException(status_code=422, detail="chunks 中存在重复的 chunk_id")
    if len(chunks) > DEFAULT_MAX_CHUNKS_PER_DOCUMENT:
        raise HTTPException(
            status_code=413,
            detail=f"单个文档 Chunk 数量超过限制（最大 {DEFAULT_MAX_CHUNKS_PER_DOCUMENT}）",
        )

    from backend.chunking import Chunk

    result = []
    embedding_by_chunk: dict[str, bytes] = {}
    for chunk in chunks:
        if not chunk.chunk_id.startswith(f"{document_id}:"):
            raise HTTPException(
                status_code=422,
                detail=f"chunk_id 必须以 document_id 前缀开头: {chunk.chunk_id}",
            )
        try:
            raw = decode_embedding_base64(chunk.embedding_base64)
        except ValueError as exc:
            raise HTTPException(status_code=422, detail=str(exc)) from exc
        result.append(
            Chunk(
                chunk_id=chunk.chunk_id,
                document_id=document_id,
                chunk_index=chunk.chunk_index,
                text=chunk.text,
                source_file=chunk.source_file,
                source_type=chunk.source_type,
                page_number=chunk.page_number,
                start_offset=chunk.start_offset,
                end_offset=chunk.end_offset,
                metadata=chunk.metadata or {},
            )
        )
        embedding_by_chunk[chunk.chunk_id] = raw
    return result, embedding_by_chunk


@asynccontextmanager
async def _lifespan(app: FastAPI):
    """应用生命周期：启动加载模型、关闭时释放。"""
    service: InternalAIService = app.state.service
    service.startup()
    try:
        yield
    finally:
        service.shutdown()


async def _http_exception_handler(request: Request, exc: HTTPException) -> JSONResponse:
    return JSONResponse(
        status_code=exc.status_code,
        content={"detail": exc.detail, "error": "HTTP_ERROR"},
    )


async def _unhandled_exception_handler(request: Request, exc: Exception) -> JSONResponse:
    return JSONResponse(
        status_code=500,
        content={"detail": "内部服务错误", "error": exc.__class__.__name__},
    )


# BGE Token 超限的识别标记：`backend.embedding.BgeEmbedder._check_token_lengths` 在
# `allow_truncate=False` 且输入 Token 数超过 max_length 时抛 ValueError，消息固定包含
# 以下两个片段（该消息格式由 PHASE 2 的 `tests/test_embedding.py` 断言，属稳定契约）。
# 仅用于把"问题过长"与其他内部 ValueError 区分开——不修改 Embedding 算法与上限。
_TOKEN_OVERFLOW_MARKERS = ("Token 数", "超过最大长度")


def _is_token_overflow(exc: ValueError) -> bool:
    """判断一个 ValueError 是否确为 BGE Token 超限（而非其他内部错误）。"""
    message = str(exc)
    return all(marker in message for marker in _TOKEN_OVERFLOW_MARKERS)


def create_app(service: InternalAIService | None = None) -> FastAPI:
    """创建内部服务应用；可注入自带状态的服务实例（测试用）。"""
    svc = service if service is not None else InternalAIService()
    app = FastAPI(
        title=SERVICE_NAME,
        version=SERVICE_VERSION,
        lifespan=_lifespan,
        docs_url=None,
        redoc_url=None,
        openapi_url=None,
    )
    app.state.service = svc
    app.add_exception_handler(HTTPException, _http_exception_handler)
    app.add_exception_handler(Exception, _unhandled_exception_handler)

    @app.get("/internal/health")
    def health() -> dict:
        """健康检查：服务状态、索引计数、模型状态、Ollama 可达性。"""
        return svc.health()

    @app.get("/internal/index/status")
    def index_status() -> dict:
        """索引状态：文档数、Chunk 数、索引构建与模型加载是否就绪。"""
        return svc.index_status()

    # ---------- Ollama（PHASE 6-D-1）----------

    @app.get("/internal/ollama/status")
    def ollama_status() -> dict:
        """Ollama 只读状态：配置视图 + 可达性/版本 + 已安装模型列表。

        语义要点：

        - `state` 严格区分 `UNKNOWN`（无法判断，如配置非法）/ `UNREACHABLE` / `REACHABLE`，
          **不因为配置了地址就宣称 Ollama 已运行**；
        - `models=None` 表示"模型列表读取失败"，`models=[]` 表示"读取成功但没有模型"；
        - 只调用 `/api/version` 与 `/api/tags`（不调用 `/api/show`、不调用 `/api/generate`）；
        - 不判断 Ollama 是否安装、进程归属或是否由 LocalRAG 启动（属启动器阶段职责）。
        """
        return svc.ollama_status()

    @app.get("/internal/ollama/precheck")
    def ollama_precheck() -> dict:
        """Q&A 预检查：可达 → `/api/tags` → 模型存在 → `POST /api/show`，四项全过才是 Q&A READY。

        **禁止**用 `/api/generate` 做启动探测（D-7）；`qaReady=true` 仅代表预检查通过，
        不保证实际推理必然成功——真正的生成验证在首次真实提问时发生。
        """
        return svc.ollama_precheck()

    @app.put("/internal/ollama/model")
    def switch_ollama_model(payload: OllamaModelSwitchRequest) -> dict:
        """切换本进程内使用的 Ollama 模型（不持久化、不下载、不改 Ollama 配置）。

        状态码约定：

        - 200：切换成功（已通过 `/api/tags` + `/api/show` 双重校验）；
        - 422：模型名非法，或该模型未安装（**不会自动下载**）；
        - 409：当前实例注入了自定义 LLM 客户端，不支持运行时切换；
        - 503：Ollama 不可达 / 超时，或配置非法（无法校验）；
        - 502：Ollama 返回 HTTP 错误或响应不合法。

        任一步失败都**保留旧模型**，不会出现"接口说切了、运行时还在用旧模型"的模糊状态。
        """
        try:
            return svc.set_ollama_model(payload.model)
        except OllamaModelNotFoundError as exc:
            raise HTTPException(status_code=422, detail=str(exc)) from exc
        except OllamaConfigInvalidError as exc:
            raise HTTPException(status_code=503, detail=str(exc)) from exc
        except ValueError as exc:  # 模型名非法（normalize_model）
            raise HTTPException(status_code=422, detail=str(exc)) from exc
        except OllamaError as exc:
            if exc.kind == KIND_NOT_SUPPORTED:
                raise HTTPException(status_code=409, detail=str(exc)) from exc
            if exc.kind in (KIND_UNREACHABLE, KIND_PROXY_UNREACHABLE, KIND_TIMEOUT):
                raise HTTPException(
                    status_code=503,
                    detail=f"无法连接 Ollama，模型未切换：{exc}",
                ) from exc
            raise HTTPException(
                status_code=502,
                detail=f"与 Ollama 交互失败，模型未切换：{exc}",
            ) from exc

    @app.post("/internal/documents/process")
    def process_uploaded_document(
        file: UploadFile = File(...),
        document_id: str = Form(...),
        chunk_size: int = Form(DEFAULT_CHUNK_SIZE),
        overlap: int = Form(DEFAULT_OVERLAP),
    ) -> dict:
        """解析 + 切片 + Embedding，返回带 Base64 向量的 Chunk 列表。"""
        if not document_id or not document_id.strip():
            raise HTTPException(status_code=422, detail="document_id 不能为空")

        suffix = Path(file.filename or "").suffix.lower()
        if suffix not in SUPPORTED_EXTENSIONS:
            raise HTTPException(
                status_code=400,
                detail=f"不支持的文档格式: {suffix or '<无扩展名>'}",
            )

        workdir: Path | None = None
        try:
            workdir, path = _save_upload_to_temp(file, suffix)
            try:
                document, chunks = process_document(
                    path,
                    document_id,
                    chunk_size=chunk_size,
                    overlap=overlap,
                )
            except UnsupportedFormatError as exc:
                raise HTTPException(status_code=400, detail=str(exc)) from exc
            except (DecodeError, DocumentReadError) as exc:
                raise HTTPException(status_code=422, detail=str(exc)) from exc
            except ParserError as exc:
                raise HTTPException(status_code=500, detail="文档解析失败") from exc
            except ValueError as exc:
                raise HTTPException(status_code=422, detail=str(exc)) from exc

            if len(chunks) > DEFAULT_MAX_CHUNKS_PER_DOCUMENT:
                raise HTTPException(
                    status_code=413,
                    detail=f"单个文档 Chunk 数量超过限制（最大 {DEFAULT_MAX_CHUNKS_PER_DOCUMENT}）",
                )
            if not chunks:
                return {
                    "document_id": document_id,
                    "page_count": document.page_count,
                    "warnings": list(document.warnings),
                    "chunks": [],
                }

            try:
                embedder = svc.embedder
            except EmbeddingNotReadyError as exc:
                raise HTTPException(
                    status_code=503,
                    detail="Embedding 模型未就绪，请稍后重试",
                ) from exc
            try:
                _, matrix = embedder.embed_chunks(chunks)
            except ValueError as exc:
                raise HTTPException(status_code=422, detail=str(exc)) from exc
            except RuntimeError as exc:
                raise HTTPException(status_code=500, detail="Embedding 生成失败") from exc

            if matrix.shape != (len(chunks), EMBEDDING_DIM) or not np.isfinite(matrix).all():
                raise HTTPException(status_code=500, detail="Embedding 结果校验失败")

            payload = []
            for index, chunk in enumerate(chunks):
                embedding = matrix[index].astype("<f4", copy=False).tobytes()
                if len(embedding) != EMBEDDING_BYTE_LENGTH:
                    raise HTTPException(status_code=500, detail="Embedding 结果长度异常")
                payload.append(
                    {
                        "chunk_id": chunk.chunk_id,
                        "document_id": chunk.document_id,
                        "chunk_index": chunk.chunk_index,
                        "text": chunk.text,
                        "source_file": chunk.source_file,
                        "source_type": chunk.source_type,
                        "page_number": chunk.page_number,
                        "start_offset": chunk.start_offset,
                        "end_offset": chunk.end_offset,
                        "metadata": chunk.metadata,
                        "embedding_base64": base64.b64encode(embedding).decode("ascii"),
                    }
                )
            return {
                "document_id": document_id,
                "page_count": document.page_count,
                "warnings": list(document.warnings),
                "chunks": payload,
            }
        finally:
            if workdir is not None:
                shutil.rmtree(workdir, ignore_errors=True)

    @app.post("/internal/index/documents")
    def index_document(payload: IndexDocumentRequest) -> dict:
        """以 document_id 为单位 upsert 索引数据（幂等；不影响其他文档）。"""
        chunks, embedding_by_chunk = _payload_chunks(payload.document_id, payload.chunks)
        try:
            status = svc.upsert_document(payload.document_id, chunks, embedding_by_chunk)
        except ValueError as exc:
            raise HTTPException(status_code=422, detail=str(exc)) from exc
        except RuntimeError as exc:
            raise HTTPException(status_code=500, detail="索引构建失败") from exc
        return {
            "document_id": payload.document_id,
            "chunk_count": len(chunks),
            "index": status,
        }

    @app.delete("/internal/index/documents/{document_id}")
    def delete_document(document_id: str) -> dict:
        """删除指定文档的索引数据（幂等；不影响其他文档）。"""
        try:
            return svc.remove_document(document_id)
        except ValueError as exc:
            raise HTTPException(status_code=422, detail=str(exc)) from exc
        except RuntimeError as exc:
            raise HTTPException(status_code=500, detail="索引重建失败") from exc

    @app.post("/internal/index/rebuild")
    def rebuild_index(payload: IndexRebuildRequest) -> dict:
        """全量重建索引（服务重启后的恢复入口；空集合重建为空索引）。"""
        documents: list[tuple[str, list, dict[str, bytes]]] = []
        for document in payload.documents:
            chunks, embedding_by_chunk = _payload_chunks(document.document_id, document.chunks)
            documents.append((document.document_id, chunks, embedding_by_chunk))
        try:
            status = svc.rebuild(documents)
        except ValueError as exc:
            raise HTTPException(status_code=422, detail=str(exc)) from exc
        except RuntimeError as exc:
            raise HTTPException(status_code=500, detail="索引重建失败") from exc
        return {
            "document_count": len(documents),
            "chunk_count": sum(len(chunks) for _, chunks, _ in documents),
            "index": status,
        }

    @app.post("/internal/rag/answer")
    def rag_answer(payload: RAGAnswerRequest) -> dict:
        """问答：混合检索 + 上下文构建 + Ollama 生成，返回答案与真实来源。

        语义要点：

        - 成功（含"检索无据"的程序级拒答）一律 HTTP 200；拒答时 `refused=true`、
          `answer` 为固定拒答文案、`sources=[]`、`retrieval.hits=0`，且 LLM 零调用；
        - 服务未就绪（Embedding 未加载 / 索引未构建）→ 503，不得伪装成拒答；
        - 生成阶段故障（Ollama 不可达/超时/响应非法）→ 502，不得伪装成拒答；
        - 问题过长（BGE Token 超限）→ 422，不静默截断；
        - 其他检索/内部异常 → 500（由统一异常出口处理），不返回 traceback 与本地路径。
        """
        try:
            result = svc.answer_question(
                payload.question,
                top_k=payload.top_k,
                candidate_k=payload.candidate_k,
            )
        except (EmbeddingNotReadyError, IndexNotReadyError) as exc:
            raise HTTPException(
                status_code=503,
                detail="检索服务未就绪，请稍后重试",
            ) from exc
        except LlmGenerationError as exc:
            raise HTTPException(
                status_code=502,
                detail="模型生成失败，请稍后重试",
            ) from exc
        except ValueError as exc:
            if _is_token_overflow(exc):
                raise HTTPException(
                    status_code=422,
                    detail="问题过长，超过模型可处理的最大长度，请缩短后重试",
                ) from exc
            raise HTTPException(status_code=500, detail="内部服务错误") from exc

        sources = [
            RAGSourceResponse(
                chunk_id=source.chunk_id,
                document_id=source.document_id,
                source_file=source.source_file,
                source_type=source.source_type,
                page_number=source.page_number,
                chunk_index=source.chunk_index,
                start_offset=source.start_offset,
                end_offset=source.end_offset,
                score=source.score,
                snippet=source.snippet,
            )
            for source in result.sources
        ]
        retrieval = RAGRetrievalResponse(
            top_k=payload.top_k,
            candidate_k=payload.candidate_k,
            hits=len(result.retrieval),
        )
        response = RAGAnswerResponse(
            answer=result.answer,
            refused=result.refused,
            model=result.model,
            sources=sources,
            retrieval=retrieval,
        )
        return response.model_dump()

    return app


app = create_app()


def run(host: str = DEFAULT_HOST, port: int = DEFAULT_PORT) -> None:
    """以 uvicorn 启动内部服务（默认 127.0.0.1:8001）。"""
    import uvicorn

    uvicorn.run(app, host=host, port=port, log_level="info")


if __name__ == "__main__":
    run()
