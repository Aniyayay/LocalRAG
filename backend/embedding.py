"""本地 BGE Embedding 模块。

使用本地 models/bge-small-zh-v1.5（BertModel，512 维）在 CPU 上生成文本向量：
- CLS Pooling（last_hidden_state[:, 0]）
- L2 Normalize（F.normalize(p=2, dim=1)）
- 输出 NumPy float32，(n, 512)

模型只在本类实例初始化时本地离线加载一次；不访问网络、不使用 GPU、
不引入 sentence-transformers，也不修改全局 PyTorch 线程设置。
"""

from __future__ import annotations

import os
import warnings
from pathlib import Path

import numpy as np
import torch
import torch.nn.functional as F
from transformers import BertModel, BertTokenizerFast

from .chunking import Chunk

# backend/embedding.py -> backend/ -> 项目根目录
_PROJECT_ROOT = Path(__file__).resolve().parent.parent
DEFAULT_MODEL_DIR = _PROJECT_ROOT / "models" / "bge-small-zh-v1.5"
EMBEDDING_DIM = 512


class BgeEmbedder:
    """本地 BGE 文本向量生成器（CPU，离线）。"""

    def __init__(
        self,
        model_dir: str | os.PathLike | None = None,
        *,
        batch_size: int = 16,
        max_length: int = 512,
        allow_truncate: bool = False,
    ):
        if isinstance(batch_size, bool) or not isinstance(batch_size, int) or batch_size <= 0:
            raise ValueError("batch_size 必须是正整数")
        if (
            isinstance(max_length, bool)
            or not isinstance(max_length, int)
            or not 1 <= max_length <= EMBEDDING_DIM
        ):
            raise ValueError("max_length 必须是 [1, 512] 范围内的整数（模型最大位置长度 512）")
        if not isinstance(allow_truncate, bool):
            raise TypeError("allow_truncate 必须是 bool")

        self.batch_size = batch_size
        self.max_length = max_length
        self.allow_truncate = allow_truncate
        self.model_dir = self._resolve_model_dir(model_dir)

        if not self.model_dir.is_dir():
            raise FileNotFoundError(f"本地 BGE 模型目录不存在: {self.model_dir}")

        # 强制离线：不访问 Hugging Face Hub。
        os.environ["HF_HUB_OFFLINE"] = "1"
        os.environ["TRANSFORMERS_OFFLINE"] = "1"

        try:
            self._tokenizer = BertTokenizerFast.from_pretrained(
                str(self.model_dir), local_files_only=True
            )
            self._model = BertModel.from_pretrained(str(self.model_dir), local_files_only=True)
        except Exception as exc:
            raise RuntimeError(f"加载本地 BGE 模型失败: {self.model_dir}: {exc}") from None

        self._model.eval()
        self._model.to("cpu")

    # ---------- 公开接口 ----------

    def embed(self, texts: list[str]) -> np.ndarray:
        """把文本列表编码为 (n, 512) 的 float32 矩阵，行序与输入顺序一致。"""
        self._validate_texts(texts)
        count = len(texts)
        if count == 0:
            return np.zeros((0, EMBEDDING_DIM), dtype=np.float32)

        self._check_token_lengths(texts)
        batches: list[np.ndarray] = []
        for start in range(0, count, self.batch_size):
            batches.append(self._encode_batch(texts[start : start + self.batch_size]))
        matrix = np.vstack(batches).astype(np.float32, copy=False)
        self._validate_output(matrix)
        return matrix

    def embed_chunks(self, chunks: list[Chunk]) -> tuple[list[str], np.ndarray]:
        """对 Chunk 列表编码，返回 (chunk_ids, embeddings)，二者按下标严格对应。"""
        if not isinstance(chunks, list):
            raise TypeError("chunks 必须是 list[Chunk]")
        for index, chunk in enumerate(chunks):
            if not isinstance(chunk, Chunk):
                raise TypeError(f"chunks[{index}] 必须是 Chunk，实际为 {type(chunk).__name__}")

        if not chunks:
            return [], np.zeros((0, EMBEDDING_DIM), dtype=np.float32)

        chunk_ids = [chunk.chunk_id for chunk in chunks]
        matrix = self.embed([chunk.text for chunk in chunks])
        return chunk_ids, matrix

    # ---------- 内部实现 ----------

    def _resolve_model_dir(self, model_dir: str | os.PathLike | None) -> Path:
        """默认模型目录基于本文件位置定位（与当前工作目录无关）；
        调用方传入的相对路径按当前工作目录（Path.cwd()）解析。"""
        if model_dir is None:
            return DEFAULT_MODEL_DIR
        path = Path(model_dir)
        if not path.is_absolute():
            path = Path.cwd() / path
        return path

    def _validate_texts(self, texts: list[str]) -> None:
        if not isinstance(texts, list):
            raise TypeError("texts 必须是 list[str]")
        for index, text in enumerate(texts):
            if not isinstance(text, str):
                raise TypeError(f"texts[{index}] 必须是 str，实际为 {type(text).__name__}")

    def _check_token_lengths(self, texts: list[str]) -> None:
        """推理前检查 Token 长度（与实际推理使用同一 Tokenizer 配置：含特殊 Token）。"""
        encoded = self._tokenizer(
            texts,
            add_special_tokens=True,
            truncation=False,
            padding=False,
        )
        for index, input_ids in enumerate(encoded["input_ids"]):
            token_count = len(input_ids)
            if token_count > self.max_length:
                if self.allow_truncate:
                    warnings.warn(
                        f"输入序号 {index} 被截断：原始 Token 数 {token_count} 超过最大长度 "
                        f"{self.max_length}（推理时仅保留前 {self.max_length} 个 Token）",
                        stacklevel=2,
                    )
                else:
                    raise ValueError(
                        f"输入序号 {index} 的 Token 数 {token_count} 超过最大长度 {self.max_length}；"
                        "请先拆分文本，或显式设置 allow_truncate=True 允许截断"
                    )

    def _encode_batch(self, batch: list[str]) -> np.ndarray:
        encoded = self._tokenizer(
            batch,
            add_special_tokens=True,
            padding=True,
            truncation=True,
            max_length=self.max_length,
            return_tensors="pt",
        )
        with torch.inference_mode():
            outputs = self._model(**encoded)
            cls_vectors = outputs.last_hidden_state[:, 0, :]
            normalized = F.normalize(cls_vectors, p=2, dim=1, eps=1e-12)
        return normalized.cpu().numpy().astype(np.float32, copy=False)

    def _validate_output(self, matrix: np.ndarray) -> None:
        if matrix.ndim != 2 or matrix.shape[1] != EMBEDDING_DIM:
            raise RuntimeError(f"embedding 输出形状异常: {matrix.shape}，期望 (n, {EMBEDDING_DIM})")
        if not np.all(np.isfinite(matrix)):
            raise RuntimeError("embedding 输出包含 NaN 或 Inf")
        norms = np.linalg.norm(matrix, axis=1)
        if np.any(np.abs(norms - 1.0) > 1e-5):
            bad = np.where(np.abs(norms - 1.0) > 1e-5)[0]
            raise RuntimeError(f"embedding 向量未正确 L2 归一化，异常行: {bad.tolist()}")
