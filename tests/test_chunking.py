"""Chunking 单元测试。

所有样本均为内存构造的 ParsedDocument，不读取或写入任何真实文件。
"""

import unittest

from backend.chunking import Chunk, ChunkLimitExceeded, split_document
from backend.parsers.base import ParsedDocument


def make_doc(text, file_type="txt", name="sample.txt", page_texts=None):
    if page_texts is None:
        page_texts = [text]
    return ParsedDocument(
        file_name=name,
        file_type=file_type,
        file_size=len(text.encode("utf-8")),
        text=text,
        page_texts=page_texts,
        page_count=len(page_texts),
        metadata={},
        warnings=[],
    )


def normalize(text):
    return text.replace("\r\n", "\n").replace("\r", "\n")


def global_text_of(doc):
    return "\n".join(normalize(page) for page in doc.page_texts)


def page_bounds(doc):
    """返回每页在全局规范化文本中的 (start, end) 区间列表。"""
    bounds = []
    offset = 0
    for page in doc.page_texts:
        normalized = normalize(page)
        bounds.append((offset, offset + len(normalized)))
        offset += len(normalized) + 1
    return bounds


class ChunkModelTests(unittest.TestCase):
    def test_paragraph_chunks_valid(self):
        text = "".join(f"第{i}句话内容。" for i in range(30))  # 约 210 字符
        doc = make_doc(text)
        chunks = split_document(doc, "doc-1", chunk_size=64, overlap=16)
        self.assertTrue(chunks)
        normalized = normalize(text)
        self.assertEqual(chunks[0].start_offset, 0)
        self.assertEqual(chunks[-1].end_offset, len(normalized))
        for chunk in chunks:
            self.assertLessEqual(len(chunk.text), 64)
            self.assertTrue(chunk.text.strip())
            self.assertEqual(chunk.text, normalized[chunk.start_offset:chunk.end_offset])
        for previous, current in zip(chunks, chunks[1:]):
            self.assertEqual(current.chunk_index, previous.chunk_index + 1)
            self.assertLessEqual(current.start_offset, previous.end_offset)
            self.assertGreater(current.start_offset, previous.start_offset)

    def test_long_paragraph_hard_split(self):
        text = "长" * 300 + "。"
        doc = make_doc(text)
        chunks = split_document(doc, "doc-2", chunk_size=64, overlap=8)
        self.assertGreater(len(chunks), 1)
        self.assertEqual(chunks[0].start_offset, 0)
        self.assertEqual(chunks[-1].end_offset, len(normalize(text)))
        for chunk in chunks:
            self.assertLessEqual(len(chunk.text), 64)
            self.assertTrue(chunk.text)
        for previous, current in zip(chunks, chunks[1:]):
            self.assertLessEqual(current.start_offset, previous.end_offset)

    def test_short_sentences_merged(self):
        text = "".join(f"句子{i:02d}。" for i in range(20))  # 每句约 5 字符
        doc = make_doc(text)
        chunks = split_document(doc, "doc-3", chunk_size=64, overlap=8)
        self.assertLess(len(chunks), 20)  # 合并后 Chunk 数明显少于句子数
        for chunk in chunks:
            self.assertLessEqual(len(chunk.text), 64)

    def test_chinese_punctuation_boundaries(self):
        text = "第一句话内容比较长一些啊。" * 6  # 每句 12 字符，size 64
        doc = make_doc(text)
        chunks = split_document(doc, "doc-4", chunk_size=64, overlap=16)
        self.assertGreater(len(chunks), 1)
        for chunk in chunks:
            self.assertTrue(chunk.text.strip())
            self.assertIn(chunk.text.strip()[-1], "。！？；")

    def test_english_punctuation_boundaries(self):
        text = "First sentence. Second sentence! Third sentence? Fourth; Fifth."
        doc = make_doc(text)
        chunks = split_document(doc, "doc-5", chunk_size=64, overlap=8)
        for chunk in chunks:
            self.assertTrue(chunk.text.strip())
            self.assertIn(chunk.text.strip()[-1], ".!?;")

    def test_mixed_cn_en(self):
        text = "中文句子。English sentence! 混合 mixed? 结束。"
        doc = make_doc(text)
        chunks = split_document(doc, "doc-6", chunk_size=64, overlap=8)
        normalized = normalize(text)
        covered_end = 0
        for chunk in chunks:
            self.assertIn(chunk.text.strip()[-1], "。！？；!?;")
            self.assertEqual(chunk.text, normalized[chunk.start_offset:chunk.end_offset])
            covered_end = max(covered_end, chunk.end_offset)
        self.assertEqual(covered_end, len(normalized))

    def test_empty_document(self):
        doc = make_doc("", page_texts=[""])
        self.assertEqual(split_document(doc, "doc-7"), [])

    def test_whitespace_only_document(self):
        doc = make_doc(" \n\t\r\n  ")
        self.assertEqual(split_document(doc, "doc-8"), [])

    def test_no_page_texts(self):
        doc = make_doc("", page_texts=[])
        self.assertEqual(split_document(doc, "doc-9"), [])

    def test_chunk_index_sequential_and_ids_stable(self):
        text = "".join(f"第{i}句话内容。" for i in range(20))
        doc = make_doc(text)
        first = split_document(doc, "doc-10", chunk_size=64, overlap=8)
        second = split_document(doc, "doc-10", chunk_size=64, overlap=8)
        self.assertGreater(len(first), 1)
        self.assertEqual([c.chunk_index for c in first], list(range(len(first))))
        self.assertEqual([c.chunk_id for c in first], [c.chunk_id for c in second])
        self.assertEqual(len({c.chunk_id for c in first}), len(first))
        for chunk in first:
            self.assertEqual(chunk.chunk_id, f"doc-10:{chunk.chunk_index:05d}")

    def test_offset_invariant(self):
        text = "第一段内容。第二段内容更长一些，包含更多字符。\n\n第三段内容！第四段结束。" * 5
        doc = make_doc(text)
        normalized = normalize(text)
        chunks = split_document(doc, "doc-11", chunk_size=64, overlap=8)
        self.assertTrue(chunks)
        for chunk in chunks:
            self.assertEqual(chunk.text, normalized[chunk.start_offset:chunk.end_offset])
            self.assertLess(chunk.start_offset, chunk.end_offset)

    def test_overlap_behavior(self):
        # 每句 14 字符，size 64，overlap 20：单元回退应形成 >= 20 的重叠
        text = "".join("甲乙丙丁戊己庚辛壬癸子丑寅卯。" for _ in range(8))
        doc = make_doc(text)
        chunks = split_document(doc, "doc-12", chunk_size=64, overlap=20)
        self.assertGreater(len(chunks), 1)
        for previous, current in zip(chunks, chunks[1:]):
            self.assertLessEqual(current.start_offset, previous.end_offset)
            self.assertGreaterEqual(previous.end_offset - current.start_offset, 20)

    def test_single_unit_char_fallback_overlap(self):
        # 每句 40 字符、size 64、overlap 4：单句 Chunk 无法按单元回退时按字符边界回退（规范允许）
        text = ("甲" * 39 + "。") * 2
        doc = make_doc(text)
        chunks = split_document(doc, "doc-13", chunk_size=64, overlap=4)
        self.assertEqual(len(chunks), 2)
        self.assertEqual(chunks[0].end_offset, 40)
        self.assertEqual(chunks[1].start_offset, chunks[0].end_offset - 4)
        self.assertEqual(chunks[1].end_offset, len(normalize(text)))
        self.assertEqual(chunks[1].text[:4], chunks[0].text[-4:])

    def test_hard_split_terminates(self):
        text = "A" * 1000
        doc = make_doc(text)
        chunks = split_document(doc, "doc-14", chunk_size=64, overlap=8)
        self.assertGreaterEqual(len(chunks), 15)
        for chunk in chunks:
            self.assertLessEqual(len(chunk.text), 64)
            self.assertTrue(chunk.text)
        for previous, current in zip(chunks, chunks[1:]):
            self.assertLessEqual(current.start_offset, previous.end_offset)
            self.assertGreater(current.start_offset, previous.start_offset)

    def test_crlf_cr_normalization(self):
        text = "行一\r\n行二\r行三"
        doc = make_doc(text)
        normalized = normalize(text)
        chunks = split_document(doc, "doc-15", chunk_size=64, overlap=8)
        self.assertEqual(len(chunks), 1)
        self.assertEqual(chunks[0].text, normalized)
        self.assertNotIn("\r", chunks[0].text)
        self.assertEqual(chunks[0].text, normalized[chunks[0].start_offset:chunks[0].end_offset])

    def test_table_chars_preserved(self):
        text = "A\tB\nC\tD\nE\tF"
        doc = make_doc(text, file_type="docx", name="table.docx")
        chunks = split_document(doc, "doc-16", chunk_size=64, overlap=8)
        self.assertEqual(len(chunks), 1)
        self.assertIn("\t", chunks[0].text)
        self.assertIn("\n", chunks[0].text)
        self.assertEqual(chunks[0].source_type, "docx")

    def test_parameter_validation(self):
        doc = make_doc("内容。")
        with self.assertRaises(ValueError):
            split_document(doc, "")
        with self.assertRaises(ValueError):
            split_document(doc, "   ")
        with self.assertRaises(ValueError):
            split_document(doc, "doc", chunk_size=63)
        with self.assertRaises(ValueError):
            split_document(doc, "doc", chunk_size=513)
        with self.assertRaises(ValueError):
            split_document(doc, "doc", chunk_size=64, overlap=-1)
        with self.assertRaises(ValueError):
            split_document(doc, "doc", chunk_size=64, overlap=32)  # 必须 < 64 // 2
        # 合法边界值可正常调用
        self.assertIsInstance(
            split_document(make_doc("内容。"), "doc", chunk_size=64, overlap=31), list
        )
        self.assertIsInstance(
            split_document(make_doc("内容。"), "doc", chunk_size=512, overlap=0), list
        )


class PdfSourceTests(unittest.TestCase):
    def setUp(self):
        self.pages = [
            "第一页第一句内容。第一页第二句内容。",
            "第二页第一句内容。",
            "第三页第一句内容。第三页第二句内容。",
        ]
        self.doc = make_doc(
            "".join(self.pages),
            file_type="pdf",
            name="sample.pdf",
            page_texts=self.pages,
        )

    def test_pdf_page_number_tracking(self):
        chunks = split_document(self.doc, "pdf-1", chunk_size=64, overlap=8)
        self.assertTrue(chunks)
        self.assertEqual({c.page_number for c in chunks}, {1, 2, 3})
        for chunk in chunks:
            self.assertEqual(chunk.source_type, "pdf")
            self.assertEqual(chunk.source_file, "sample.pdf")
            self.assertTrue(chunk.chunk_id.startswith("pdf-1:"))

    def test_pdf_no_cross_page(self):
        chunks = split_document(self.doc, "pdf-2", chunk_size=64, overlap=8)
        bounds = page_bounds(self.doc)
        for chunk in chunks:
            page_start, page_end = bounds[chunk.page_number - 1]
            self.assertGreaterEqual(chunk.start_offset, page_start)
            self.assertLessEqual(chunk.end_offset, page_end)

    def test_pdf_global_offsets(self):
        chunks = split_document(self.doc, "pdf-3", chunk_size=64, overlap=8)
        global_text = global_text_of(self.doc)
        for chunk in chunks:
            self.assertEqual(chunk.text, global_text[chunk.start_offset:chunk.end_offset])

    def test_docx_txt_logical_unit(self):
        for file_type, name in (("docx", "doc.docx"), ("txt", "doc.txt")):
            doc = make_doc("一段内容。第二段内容。", file_type=file_type, name=name)
            chunks = split_document(doc, f"unit-{file_type}", chunk_size=64, overlap=8)
            self.assertTrue(chunks)
            for chunk in chunks:
                self.assertEqual(chunk.page_number, 1)
                self.assertEqual(chunk.source_type, file_type)
                self.assertEqual(chunk.source_file, name)


class ChunkLimitTests(unittest.TestCase):
    """PHASE 3-C-4-4-PYFIX：Chunk 上限提前终止与兼容性。"""

    def test_max_chunks_raises_before_full_generation(self):
        text = "x" * 700_000  # 无标点单行文本，硬切后约 2735 个 Chunk
        doc = make_doc(text)
        with self.assertRaises(ChunkLimitExceeded) as context:
            split_document(doc, "doc-limit", max_chunks=2000)
        self.assertEqual(context.exception.limit, 2000)
        self.assertIn("2000", str(context.exception))
        # 异常是 ValueError 子类，可被既有错误处理体系识别
        self.assertIsInstance(context.exception, ValueError)

    def test_max_chunks_none_keeps_original_behavior(self):
        text = "".join(f"第{i}句话内容。" for i in range(60))
        doc = make_doc(text)
        unlimited = split_document(doc, "doc-none", chunk_size=64, overlap=16)
        limited = split_document(doc, "doc-none", chunk_size=64, overlap=16, max_chunks=10_000)
        self.assertEqual([c.text for c in unlimited], [c.text for c in limited])
        self.assertGreater(len(unlimited), 0)

    def test_max_chunks_large_enough_matches_unlimited(self):
        doc = make_doc("一段内容。第二段内容。")
        unlimited = split_document(doc, "doc-ok")
        limited = split_document(doc, "doc-ok", max_chunks=2)
        self.assertEqual([c.text for c in unlimited], [c.text for c in limited])

    def test_invalid_max_chunks_rejected(self):
        doc = make_doc("一段内容。")
        for invalid in (0, -1, True, 1.5, "2000"):
            with self.assertRaises(ValueError):
                split_document(doc, "doc-bad", max_chunks=invalid)


if __name__ == "__main__":
    unittest.main()
