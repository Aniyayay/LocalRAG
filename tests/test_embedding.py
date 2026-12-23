"""Embedding 模块单元测试。

使用本地 BGE 模型（models/bge-small-zh-v1.5），全程离线、CPU、内存样本，
不读取或写入任何文件。
"""

import os
import unittest
import warnings

import numpy as np
import torch

from backend.chunking import Chunk
from backend.embedding import DEFAULT_MODEL_DIR, EMBEDDING_DIM, BgeEmbedder


def make_chunk(index, text):
    return Chunk(
        chunk_id=f"doc-1:{index:05d}",
        document_id="doc-1",
        chunk_index=index,
        text=text,
        source_file="sample.txt",
        source_type="txt",
        page_number=1,
        start_offset=index * 10,
        end_offset=index * 10 + len(text),
        metadata={},
    )


class EmbeddingTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.embedder = BgeEmbedder()

    # ---------- 1. 模型加载 ----------

    def test_model_loads_offline_locally(self):
        embedder = self.embedder
        self.assertTrue(embedder.model_dir.is_dir())
        self.assertEqual(embedder.model_dir, DEFAULT_MODEL_DIR)
        self.assertEqual(os.environ.get("HF_HUB_OFFLINE"), "1")
        self.assertEqual(os.environ.get("TRANSFORMERS_OFFLINE"), "1")
        self.assertFalse(embedder._model.training)  # eval 状态

    # ---------- 2-5. 输出形状 / dtype / 范数 / 数值有效性 ----------

    def test_output_shape(self):
        matrix = self.embedder.embed(["一段中文测试文本。"])
        self.assertEqual(matrix.shape, (1, EMBEDDING_DIM))

    def test_output_dtype_float32(self):
        matrix = self.embedder.embed(["一段中文测试文本。"])
        self.assertEqual(matrix.dtype, np.float32)

    def test_l2_norm_close_to_one(self):
        matrix = self.embedder.embed(["第一段文本。", "second text sample.", "123 456 7890"])
        norms = np.linalg.norm(matrix, axis=1)
        self.assertTrue(np.all(np.abs(norms - 1.0) <= 1e-5), norms)

    def test_no_nan_or_inf(self):
        matrix = self.embedder.embed(["正常文本。", "", "   ", "混合 English 文本 123。"])
        self.assertTrue(np.all(np.isfinite(matrix)))

    # ---------- 6-7. 单条/批量一致性与顺序 ----------

    def test_single_vs_batch_consistent(self):
        single = self.embedder.embed(["Hello embedding"])
        batch = self.embedder.embed(["Hello embedding", "另一段文本。"])
        self.assertTrue(np.allclose(single[0], batch[0], atol=1e-5))

    def test_order_preserved(self):
        texts = ["Alpha 第一段。", "Beta 第二段。", "Gamma 第三段。"]
        matrix = self.embedder.embed(texts)
        for index, text in enumerate(texts):
            row = self.embedder.embed([text])[0]
            self.assertTrue(np.allclose(matrix[index], row, atol=1e-5))

    # ---------- 8-10. 输入校验 ----------

    def test_empty_list(self):
        matrix = self.embedder.embed([])
        self.assertEqual(matrix.shape, (0, EMBEDDING_DIM))
        self.assertEqual(matrix.dtype, np.float32)

    def test_non_list_raises_type_error(self):
        with self.assertRaises(TypeError):
            self.embedder.embed("not a list")
        with self.assertRaises(TypeError):
            self.embedder.embed(None)

    def test_non_str_element_raises_type_error(self):
        with self.assertRaises(TypeError):
            self.embedder.embed(["ok", 123])

    # ---------- 11. 空字符串 / 纯空白 ----------

    def test_blank_texts(self):
        matrix = self.embedder.embed(["", "   "])
        self.assertEqual(matrix.shape, (2, EMBEDDING_DIM))
        self.assertTrue(np.all(np.isfinite(matrix)))
        norms = np.linalg.norm(matrix, axis=1)
        self.assertTrue(np.all(np.abs(norms - 1.0) <= 1e-5), norms)

    # ---------- 12-13. 超长文本默认拒绝与错误信息 ----------

    def test_overlong_text_rejected_by_default(self):
        with self.assertRaises(ValueError):
            self.embedder.embed(["测" * 600])

    def test_error_message_contains_index_count_and_limit(self):
        with self.assertRaises(ValueError) as ctx:
            self.embedder.embed(["短文本。", "测" * 600])
        message = str(ctx.exception)
        self.assertIn("序号 1", message)
        self.assertIn("602", message)  # 600 内容 token + [CLS] + [SEP]
        self.assertIn("512", message)

    # ---------- 14. allow_truncate=True 的截断与警告 ----------

    def test_allow_truncate_warns_and_encodes(self):
        embedder = BgeEmbedder(allow_truncate=True)
        with warnings.catch_warnings(record=True) as caught:
            warnings.simplefilter("always")
            matrix = embedder.embed(["测" * 600])
        self.assertEqual(matrix.shape, (1, EMBEDDING_DIM))
        self.assertTrue(np.all(np.isfinite(matrix)))
        self.assertTrue(any("截断" in str(w.message) for w in caught), [str(w.message) for w in caught])
        self.assertTrue(any("602" in str(w.message) for w in caught))

    # ---------- 15. batch_size=1 与 16 一致 ----------

    def test_batch_size_consistency(self):
        texts = ["第一段内容。", "Second paragraph content.", "混合 mixed 文本 2026。"]
        small = BgeEmbedder(batch_size=1).embed(texts)
        big = self.embedder.embed(texts)  # batch_size=16
        self.assertTrue(np.allclose(small, big, atol=1e-5))

    # ---------- 16-17. embed_chunks ----------

    def test_embed_chunks_alignment(self):
        chunks = [
            make_chunk(0, "第一块内容。"),
            make_chunk(1, "第二块内容。"),
            make_chunk(2, "第三块内容。"),
        ]
        chunk_ids, matrix = self.embedder.embed_chunks(chunks)
        self.assertEqual(chunk_ids, [c.chunk_id for c in chunks])
        self.assertEqual(matrix.shape, (3, EMBEDDING_DIM))
        for index, chunk in enumerate(chunks):
            row = self.embedder.embed([chunk.text])[0]
            self.assertTrue(np.allclose(matrix[index], row, atol=1e-5))

    def test_embed_chunks_empty(self):
        chunk_ids, matrix = self.embedder.embed_chunks([])
        self.assertEqual(chunk_ids, [])
        self.assertEqual(matrix.shape, (0, EMBEDDING_DIM))
        self.assertEqual(matrix.dtype, np.float32)

    def test_embed_chunks_non_list_and_non_chunk(self):
        with self.assertRaises(TypeError):
            self.embedder.embed_chunks("not a list")
        with self.assertRaises(TypeError):
            self.embedder.embed_chunks(["not a chunk"])

    # ---------- 18-19. 非法参数 ----------

    def test_invalid_batch_size_rejected(self):
        for bad in (0, -1, 1.5, "16"):
            with self.assertRaises(ValueError):
                BgeEmbedder(batch_size=bad)

    def test_invalid_max_length_rejected(self):
        for bad in (0, 513, "512"):
            with self.assertRaises(ValueError):
                BgeEmbedder(max_length=bad)

    # ---------- 20. 模型不存在 ----------

    def test_missing_model_dir_raises(self):
        missing = DEFAULT_MODEL_DIR.parent / "no-such-model-dir"
        with self.assertRaises(FileNotFoundError) as ctx:
            BgeEmbedder(model_dir=missing)
        self.assertIn("模型目录", str(ctx.exception))

    # ---------- 21. eval 状态贯穿推理 ----------

    def test_model_stays_in_eval_mode(self):
        self.embedder.embed(["eval 状态检查。"])
        self.assertFalse(self.embedder._model.training)

    # ---------- 22. 不访问在线 Hub（环境标志） ----------

    def test_offline_flags_set(self):
        self.assertEqual(os.environ.get("HF_HUB_OFFLINE"), "1")
        self.assertEqual(os.environ.get("TRANSFORMERS_OFFLINE"), "1")

    # ---------- 默认路径与工作目录无关 ----------

    def test_default_path_independent_of_cwd(self):
        old_cwd = os.getcwd()
        try:
            project_root = DEFAULT_MODEL_DIR.parent.parent
            os.chdir(str(project_root.parent))  # 切到项目根目录之外
            self.assertNotEqual(os.getcwd(), old_cwd)
            embedder = BgeEmbedder()
            self.assertEqual(embedder.model_dir, DEFAULT_MODEL_DIR)
            matrix = embedder.embed(["工作目录无关性测试。"])
            self.assertEqual(matrix.shape, (1, EMBEDDING_DIM))
        finally:
            os.chdir(old_cwd)

    # ---------- 相对路径解析规则 ----------

    def test_relative_model_dir_resolved_from_cwd(self):
        project_root = DEFAULT_MODEL_DIR.parent.parent
        old_cwd = os.getcwd()
        try:
            os.chdir(str(project_root))
            embedder = BgeEmbedder(model_dir="models/bge-small-zh-v1.5")
            self.assertEqual(embedder.model_dir, DEFAULT_MODEL_DIR)
        finally:
            os.chdir(old_cwd)

    # ---------- 不修改全局 PyTorch 线程数 ----------

    def test_global_torch_threads_unchanged(self):
        before = torch.get_num_threads()
        self.embedder.embed(["线程数检查。"])
        self.assertEqual(torch.get_num_threads(), before)


if __name__ == "__main__":
    unittest.main()
