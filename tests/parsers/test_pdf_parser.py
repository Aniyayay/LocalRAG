"""PDF 解析器单元测试。

测试用例运行时会自行生成临时 PDF 样本（写入项目 .tmp 测试目录，避免依赖外部文件）。
"""

import os
import time
import unittest

import pymupdf

from backend.parsers import (
    DocumentReadError,
    ParsedDocument,
    ParserError,
    UnsupportedFormatError,
)
from backend.parsers.pdf_parser import parse_pdf

# tests/parsers/test_pdf_parser.py -> 项目根目录
PROJECT_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
SCRATCH_ROOT = os.path.join(PROJECT_ROOT, ".tmp", "test-pdf-parser")


class PdfParserTests(unittest.TestCase):
    """parse_pdf 的行为与异常映射。"""

    def setUp(self):
        os.makedirs(SCRATCH_ROOT, exist_ok=True)
        # 测试样本写入项目 .tmp 目录（平台临时目录在受限环境中不可写）。
        # 用 os.makedirs 创建运行目录（mkdtemp 的 0o700 权限在受限环境下不可写）。
        self.tmpdir = os.path.join(SCRATCH_ROOT, f"run-{time.time_ns()}-{os.getpid()}")
        os.makedirs(self.tmpdir, exist_ok=True)

    # ---------- 样本生成辅助 ----------

    def _make_pdf(self, pages, name="sample.pdf", metadata=None):
        """生成 PDF：pages 为文本列表，None 表示空白页。"""
        path = os.path.join(self.tmpdir, name)
        doc = pymupdf.open()
        try:
            for content in pages:
                page = doc.new_page()
                if content:
                    page.insert_text((72, 72), content, fontsize=12)
            if metadata:
                doc.set_metadata(metadata)
            doc.save(path)
        finally:
            doc.close()
        return path

    def _make_cjk_pdf(self, text, name="cjk.pdf"):
        path = os.path.join(self.tmpdir, name)
        doc = pymupdf.open()
        try:
            page = doc.new_page()
            # PyMuPDF 内置中文字体（china-s）
            page.insert_text((72, 72), text, fontname="china-s", fontsize=12)
            doc.save(path)
        finally:
            doc.close()
        return path

    def _make_encrypted_pdf(self, name="encrypted.pdf"):
        path = os.path.join(self.tmpdir, name)
        doc = pymupdf.open()
        try:
            doc.new_page().insert_text((72, 72), "secret-content")
            doc.save(
                path,
                encryption=pymupdf.PDF_ENCRYPT_AES_256,
                user_pw="user-pass",
                owner_pw="owner-pass",
            )
        finally:
            doc.close()
        return path

    def _make_zero_page_pdf(self, name="zero.pdf"):
        """手工构造一个 0 页的合法 PDF（PyMuPDF 不允许保存 0 页文档）。"""
        path = os.path.join(self.tmpdir, name)
        content = bytearray(b"%PDF-1.4\n")
        offsets = {}

        def add_object(num, body):
            offsets[num] = len(content)
            content.extend(f"{num} 0 obj\n".encode())
            content.extend(body)
            content.extend(b"\nendobj\n")

        add_object(1, b"<< /Type /Catalog /Pages 2 0 R >>")
        add_object(2, b"<< /Type /Pages /Kids [ ] /Count 0 >>")
        xref_offset = len(content)
        content.extend(b"xref\n0 3\n")
        content.extend(b"0000000000 65535 f \n")
        content.extend(f"{offsets[1]:010d} 00000 n \n".encode())
        content.extend(f"{offsets[2]:010d} 00000 n \n".encode())
        content.extend(b"trailer\n<< /Size 3 /Root 1 0 R >>\nstartxref\n")
        content.extend(str(xref_offset).encode())
        content.extend(b"\n%%EOF\n")
        with open(path, "wb") as handle:
            handle.write(bytes(content))
        return path

    # ---------- 用例 1：单页 PDF ----------

    def test_single_page(self):
        path = self._make_pdf(["Hello single page"])
        doc = parse_pdf(path)
        self.assertIsInstance(doc, ParsedDocument)
        self.assertEqual(doc.page_count, 1)
        self.assertEqual(len(doc.page_texts), 1)
        self.assertIn("Hello single page", doc.page_texts[0])
        self.assertIn("Hello single page", doc.text)

    # ---------- 用例 2：多页 PDF ----------

    def test_multiple_pages(self):
        path = self._make_pdf(["PAGE-1", "PAGE-2", "PAGE-3"])
        doc = parse_pdf(path)
        self.assertEqual(doc.page_count, 3)
        self.assertEqual(len(doc.page_texts), 3)
        self.assertIn("PAGE-1", doc.page_texts[0])
        self.assertIn("PAGE-2", doc.page_texts[1])
        self.assertIn("PAGE-3", doc.page_texts[2])

    # ---------- 用例 3：中文文本 ----------

    def test_chinese_text(self):
        path = self._make_cjk_pdf("中文测试文本，包含标点。")
        doc = parse_pdf(path)
        self.assertIn("中文测试文本", doc.text)
        self.assertIn("包含标点", doc.text)

    # ---------- 用例 4：空白页 warning ----------

    def test_blank_page_warning(self):
        path = self._make_pdf(["ONLY-PAGE", None])
        doc = parse_pdf(path)
        self.assertEqual(doc.page_count, 2)
        self.assertEqual(doc.page_texts[1].strip(), "")
        self.assertIn("ONLY-PAGE", doc.text)
        self.assertTrue(any("第 2 页" in w for w in doc.warnings), doc.warnings)

    # ---------- 用例 5：部分空白页 ----------

    def test_partial_blank_pages(self):
        path = self._make_pdf(["PAGE-A", None, "PAGE-C"])
        doc = parse_pdf(path)
        self.assertEqual(doc.page_count, 3)
        self.assertEqual(doc.page_texts[1].strip(), "")
        self.assertIn("PAGE-A", doc.page_texts[0])
        self.assertIn("PAGE-C", doc.page_texts[2])
        self.assertTrue(any("第 2 页" in w for w in doc.warnings), doc.warnings)
        # 部分页面有文本时不应出现"整份扫描件"级别的 warning
        self.assertFalse(any("所有页面均未提取到文本" in w for w in doc.warnings))

    # ---------- 用例 6：全空 PDF warning ----------

    def test_all_blank_warning(self):
        path = self._make_pdf([None, None])
        doc = parse_pdf(path)
        self.assertEqual(doc.page_count, 2)
        self.assertEqual(doc.text.strip(), "")
        self.assertEqual(doc.page_texts, ["", ""])
        self.assertTrue(doc.warnings, "全空 PDF 应有 warning")
        self.assertTrue(any("扫描" in w or "OCR" in w for w in doc.warnings), doc.warnings)

    # ---------- 用例 7：加密 PDF ----------

    def test_encrypted_pdf(self):
        path = self._make_encrypted_pdf()
        with self.assertRaises(DocumentReadError) as ctx:
            parse_pdf(path)
        self.assertIsInstance(ctx.exception, ParserError)
        self.assertIn("加密", str(ctx.exception))

    # ---------- 用例 8：损坏 PDF ----------

    def test_corrupt_pdf(self):
        path = os.path.join(self.tmpdir, "corrupt.pdf")
        with open(path, "wb") as handle:
            handle.write(b"this is not a valid pdf file at all")
        with self.assertRaises(DocumentReadError) as ctx:
            parse_pdf(path)
        self.assertIsInstance(ctx.exception, ParserError)

    # ---------- 用例 9：文件不存在 ----------

    def test_missing_file(self):
        path = os.path.join(self.tmpdir, "does-not-exist.pdf")
        with self.assertRaises(DocumentReadError) as ctx:
            parse_pdf(path)
        self.assertIn("不存在", str(ctx.exception))

    # ---------- 用例 10：页数与 page_texts 一致 ----------

    def test_page_count_matches_page_texts(self):
        path = self._make_pdf(["A", "B", "C", "D"])
        doc = parse_pdf(path)
        self.assertEqual(doc.page_count, 4)
        self.assertEqual(len(doc.page_texts), doc.page_count)

    # ---------- 用例 11：页面文本顺序 ----------

    def test_page_order(self):
        path = self._make_pdf(["MARK-FIRST", "MARK-SECOND", "MARK-THIRD"])
        doc = parse_pdf(path)
        self.assertIn("MARK-FIRST", doc.page_texts[0])
        self.assertIn("MARK-SECOND", doc.page_texts[1])
        self.assertIn("MARK-THIRD", doc.page_texts[2])
        i1 = doc.text.find("MARK-FIRST")
        i2 = doc.text.find("MARK-SECOND")
        i3 = doc.text.find("MARK-THIRD")
        self.assertTrue(i1 != -1 and i2 != -1 and i3 != -1)
        self.assertLess(i1, i2)
        self.assertLess(i2, i3)

    # ---------- 用例 12：元数据字段 ----------

    def test_metadata_fields(self):
        path = self._make_pdf(
            ["meta page"],
            metadata={"title": "测试标题", "author": "测试作者"},
        )
        doc = parse_pdf(path)
        self.assertEqual(doc.file_name, "sample.pdf")
        self.assertEqual(doc.file_type, "pdf")
        self.assertEqual(doc.file_size, os.path.getsize(path))
        self.assertEqual(doc.page_count, 1)
        self.assertEqual(doc.metadata["source_path"], os.path.abspath(path))
        self.assertEqual(doc.metadata["file_name"], "sample.pdf")
        self.assertEqual(doc.metadata["file_type"], "pdf")
        self.assertEqual(doc.metadata["file_size"], os.path.getsize(path))
        self.assertEqual(doc.metadata["page_count"], 1)
        self.assertEqual(doc.metadata.get("title"), "测试标题")
        self.assertEqual(doc.metadata.get("author"), "测试作者")

    # ---------- 用例 13：文件句柄释放 ----------

    def test_file_handle_released(self):
        path = self._make_pdf(["release-check"])
        parse_pdf(path)
        # Windows 上若句柄未释放，删除/重开都会失败
        os.remove(path)
        self.assertFalse(os.path.exists(path))

    # ---------- 用例 14：扩展名与内容检查分离 ----------

    def test_unsupported_extension(self):
        path = self._make_pdf(["valid pdf content"], name="valid.pdf.txt")
        with self.assertRaises(UnsupportedFormatError):
            parse_pdf(path)

    def test_no_extension(self):
        path = self._make_pdf(["valid pdf content"], name="noext")
        with self.assertRaises(UnsupportedFormatError):
            parse_pdf(path)

    def test_uppercase_extension_accepted(self):
        path = self._make_pdf(["upper case ext"], name="upper.PDF")
        doc = parse_pdf(path)
        self.assertEqual(doc.file_type, "pdf")
        self.assertIn("upper case ext", doc.text)

    def test_pdf_extension_with_non_pdf_content(self):
        path = os.path.join(self.tmpdir, "fake.pdf")
        with open(path, "wb") as handle:
            handle.write(b"plain text pretending to be pdf")
        with self.assertRaises(DocumentReadError):
            parse_pdf(path)

    # ---------- 用例 15：零页 PDF ----------

    def test_zero_page_pdf(self):
        path = self._make_zero_page_pdf()
        doc = parse_pdf(path)
        self.assertEqual(doc.page_count, 0)
        self.assertEqual(doc.page_texts, [])
        self.assertEqual(doc.text, "")
        self.assertTrue(any("0" in w and "页" in w for w in doc.warnings), doc.warnings)


if __name__ == "__main__":
    unittest.main()
