"""DOCX 解析器单元测试。

测试用例运行时会使用 python-docx 自行生成临时 DOCX 样本，
统一写入项目 .tmp 测试目录（本机系统临时目录不可写），不依赖外部文件。
"""

import os
import time
import unittest
from datetime import datetime

import docx
from docx import Document

from backend.parsers import (
    DocumentReadError,
    ParsedDocument,
    ParserError,
    UnsupportedFormatError,
)
from backend.parsers.docx_parser import parse_docx

# tests/parsers/test_docx_parser.py -> 项目根目录
PROJECT_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
SCRATCH_ROOT = os.path.join(PROJECT_ROOT, ".tmp", "test-docx-parser")


class DocxParserTests(unittest.TestCase):
    """parse_docx 的行为与异常映射。"""

    def setUp(self):
        os.makedirs(SCRATCH_ROOT, exist_ok=True)
        # 用 os.makedirs 创建运行目录（mkdtemp 的 0o700 权限在受限环境下不可写）。
        self.tmpdir = os.path.join(SCRATCH_ROOT, f"run-{time.time_ns()}-{os.getpid()}")
        os.makedirs(self.tmpdir, exist_ok=True)

    # ---------- 样本生成辅助 ----------

    def _path(self, name="sample.docx"):
        return os.path.join(self.tmpdir, name)

    def _save(self, document, name="sample.docx"):
        path = self._path(name)
        document.save(path)
        return path

    # ---------- 用例 1：单段落 ----------

    def test_single_paragraph(self):
        document = Document()
        document.add_paragraph("Hello single paragraph")
        path = self._save(document)
        doc = parse_docx(path)
        self.assertIsInstance(doc, ParsedDocument)
        self.assertIn("Hello single paragraph", doc.text)
        self.assertEqual(doc.page_count, 1)

    # ---------- 用例 2：多段落 ----------

    def test_multiple_paragraphs(self):
        document = Document()
        document.add_paragraph("FIRST-PARAGRAPH")
        document.add_paragraph("SECOND-PARAGRAPH")
        document.add_paragraph("THIRD-PARAGRAPH")
        path = self._save(document)
        doc = parse_docx(path)
        i1 = doc.text.find("FIRST-PARAGRAPH")
        i2 = doc.text.find("SECOND-PARAGRAPH")
        i3 = doc.text.find("THIRD-PARAGRAPH")
        self.assertTrue(i1 != -1 and i2 != -1 and i3 != -1)
        self.assertLess(i1, i2)
        self.assertLess(i2, i3)

    # ---------- 用例 3：中文文本 ----------

    def test_chinese_text(self):
        document = Document()
        document.add_paragraph("中文段落测试，包含标点。")
        path = self._save(document)
        doc = parse_docx(path)
        self.assertIn("中文段落测试", doc.text)
        self.assertIn("包含标点", doc.text)

    # ---------- 用例 4：段落与表格交错顺序 ----------

    def test_interleaved_paragraphs_and_tables(self):
        document = Document()
        document.add_paragraph("P1")
        table1 = document.add_table(rows=1, cols=1)
        table1.cell(0, 0).text = "TABLE1"
        document.add_paragraph("P2")
        table2 = document.add_table(rows=1, cols=1)
        table2.cell(0, 0).text = "TABLE2"
        path = self._save(document)
        doc = parse_docx(path)
        self.assertEqual(doc.text, "P1\nTABLE1\nP2\nTABLE2")
        i1 = doc.text.find("P1")
        i2 = doc.text.find("TABLE1")
        i3 = doc.text.find("P2")
        i4 = doc.text.find("TABLE2")
        self.assertLess(i1, i2)
        self.assertLess(i2, i3)
        self.assertLess(i3, i4)

    # ---------- 用例 5：表格多行多列 ----------

    def test_table_multi_rows_cols(self):
        document = Document()
        table = document.add_table(rows=2, cols=2)
        table.cell(0, 0).text = "A"
        table.cell(0, 1).text = "B"
        table.cell(1, 0).text = "C"
        table.cell(1, 1).text = "D"
        path = self._save(document)
        doc = parse_docx(path)
        self.assertIn("A\tB", doc.text)
        self.assertIn("C\tD", doc.text)
        # 单元格以 \t 分隔、行以 \n 分隔：保持行列结构
        self.assertIn("A\tB\nC\tD", doc.text)

    # ---------- 用例 6：单元格内多个段落 ----------

    def test_multi_paragraph_cell(self):
        document = Document()
        table = document.add_table(rows=1, cols=1)
        cell = table.cell(0, 0)
        cell.text = "inner-first"
        cell.add_paragraph("inner-second")
        path = self._save(document)
        doc = parse_docx(path)
        self.assertIn("inner-first\ninner-second", doc.text)

    # ---------- 用例 7：空段落跳过 ----------

    def test_empty_paragraph_skipped(self):
        document = Document()
        document.add_paragraph("A")
        document.add_paragraph("")
        document.add_paragraph("   ")
        document.add_paragraph("B")
        path = self._save(document)
        doc = parse_docx(path)
        self.assertEqual(doc.text, "A\nB")

    # ---------- 用例 8：空表格跳过 ----------

    def test_empty_table_skipped(self):
        document = Document()
        document.add_paragraph("ONLY-TEXT")
        document.add_table(rows=2, cols=2)  # 所有单元格为空
        path = self._save(document)
        doc = parse_docx(path)
        self.assertEqual(doc.text, "ONLY-TEXT")
        self.assertNotIn("\t", doc.text)

    # ---------- 用例 9：空文档 ----------

    def test_empty_document(self):
        document = Document()
        path = self._save(document)
        doc = parse_docx(path)
        self.assertEqual(doc.text, "")
        self.assertEqual(doc.page_count, 1)
        self.assertEqual(doc.page_texts, [""])
        self.assertTrue(doc.warnings, "空文档应有 warning")
        self.assertTrue(any("可提取的文本" in w for w in doc.warnings), doc.warnings)

    # ---------- 用例 10：文件不存在 ----------

    def test_missing_file(self):
        path = os.path.join(self.tmpdir, "does-not-exist.docx")
        with self.assertRaises(DocumentReadError) as ctx:
            parse_docx(path)
        self.assertIn("不存在", str(ctx.exception))

    # ---------- 用例 11：路径指向目录 ----------

    def test_directory_path(self):
        with self.assertRaises(DocumentReadError) as ctx:
            parse_docx(self.tmpdir)
        self.assertIn("目录", str(ctx.exception))

    # ---------- 用例 12：损坏文件 ----------

    def test_corrupt_file(self):
        path = self._path("corrupt.docx")
        with open(path, "wb") as handle:
            handle.write(b"this is not a valid docx file at all")
        with self.assertRaises(DocumentReadError):
            parse_docx(path)

    # ---------- 用例 13：非 ZIP 二进制（模拟无法解析的加密/非 DOCX 输入） ----------

    def test_non_zip_binary(self):
        path = self._path("non-zip.docx")
        # OLE/CFB 魔数开头：加密 DOCX 或旧式二进制文档的典型特征（非 ZIP）。
        with open(path, "wb") as handle:
            handle.write(b"\xd0\xcf\x11\xe0\xa1\xb1\x1a\xe1" + b"\x00" * 512)
        with self.assertRaises(DocumentReadError):
            parse_docx(path)

    # ---------- 用例 14：扩展名错误（内容为合法 DOCX） ----------

    def test_unsupported_extension(self):
        document = Document()
        document.add_paragraph("valid docx content")
        path = self._save(document, name="valid.docx.txt")
        with self.assertRaises(UnsupportedFormatError):
            parse_docx(path)

    def test_legacy_doc_extension(self):
        document = Document()
        document.add_paragraph("legacy doc content")
        path = self._save(document, name="legacy.doc")
        with self.assertRaises(UnsupportedFormatError):
            parse_docx(path)

    def test_no_extension(self):
        document = Document()
        document.add_paragraph("no extension content")
        path = self._save(document, name="noext")
        with self.assertRaises(UnsupportedFormatError):
            parse_docx(path)

    # ---------- 用例 15：大写扩展名 ----------

    def test_uppercase_extension(self):
        document = Document()
        document.add_paragraph("upper case ext")
        path = self._save(document, name="upper.DOCX")
        doc = parse_docx(path)
        self.assertEqual(doc.file_type, "docx")
        self.assertIn("upper case ext", doc.text)

    # ---------- 用例 16：metadata 完整性 ----------

    def test_metadata_fields(self):
        document = Document()
        document.add_paragraph("meta page")
        core = document.core_properties
        core.title = "测试标题"
        core.subject = "测试主题"
        core.author = "测试作者"
        core.keywords = "关键词A, 关键词B"
        core.comments = "备注内容"
        core.created = datetime(2026, 1, 2, 3, 4, 5)
        core.modified = datetime(2026, 1, 3, 4, 5, 6)
        path = self._save(document)
        doc = parse_docx(path)
        self.assertEqual(doc.file_name, "sample.docx")
        self.assertEqual(doc.file_type, "docx")
        self.assertEqual(doc.metadata.get("title"), "测试标题")
        self.assertEqual(doc.metadata.get("subject"), "测试主题")
        self.assertEqual(doc.metadata.get("author"), "测试作者")
        self.assertEqual(doc.metadata.get("keywords"), "关键词A, 关键词B")
        self.assertEqual(doc.metadata.get("comments"), "备注内容")
        self.assertTrue(doc.metadata.get("created", "").startswith("2026-01-02"))
        self.assertTrue(doc.metadata.get("modified", "").startswith("2026-01-03"))

    # ---------- 用例 17：page_count=1 且 page_texts 长度为 1 ----------

    def test_page_count_and_page_texts(self):
        document = Document()
        document.add_paragraph("page unit")
        path = self._save(document)
        doc = parse_docx(path)
        self.assertEqual(doc.page_count, 1)
        self.assertEqual(len(doc.page_texts), 1)
        self.assertEqual(doc.page_texts[0], doc.text)

    # ---------- 用例 18：file_size 正确 ----------

    def test_file_size(self):
        document = Document()
        document.add_paragraph("size check")
        path = self._save(document)
        doc = parse_docx(path)
        self.assertEqual(doc.file_size, os.path.getsize(path))
        self.assertEqual(doc.metadata.get("file_size"), os.path.getsize(path))

    # ---------- 用例 19：source_path 为绝对路径 ----------

    def test_source_path_absolute(self):
        document = Document()
        document.add_paragraph("path check")
        path = self._save(document)
        doc = parse_docx(path)
        self.assertTrue(os.path.isabs(doc.metadata["source_path"]))
        self.assertEqual(doc.metadata["source_path"], os.path.abspath(path))

    # ---------- 附加：句柄释放（合理补充，与 PDF 测试一致） ----------

    def test_file_handle_released(self):
        document = Document()
        document.add_paragraph("release-check")
        path = self._save(document)
        parse_docx(path)
        os.remove(path)  # Windows 上若句柄未释放会失败
        self.assertFalse(os.path.exists(path))


if __name__ == "__main__":
    unittest.main()
