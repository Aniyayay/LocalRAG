"""TXT 解析器单元测试。

测试样本统一写入项目 .tmp 测试目录（本机系统临时目录不可写），不依赖外部文件。
"""

import os
import time
import unittest

from backend.parsers import (
    DecodeError,
    DocumentReadError,
    ParsedDocument,
    ParserError,
    UnsupportedFormatError,
)
from backend.parsers.txt_parser import parse_txt

# tests/parsers/test_txt_parser.py -> 项目根目录
PROJECT_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
SCRATCH_ROOT = os.path.join(PROJECT_ROOT, ".tmp", "test-txt-parser")

UTF8_BOM = b"\xef\xbb\xbf"


class TxtParserTests(unittest.TestCase):
    """parse_txt 的编码、空内容与异常映射。"""

    def setUp(self):
        os.makedirs(SCRATCH_ROOT, exist_ok=True)
        # 用 os.makedirs 创建运行目录（mkdtemp 的 0o700 权限在受限环境下不可写）。
        self.tmpdir = os.path.join(SCRATCH_ROOT, f"run-{time.time_ns()}-{os.getpid()}")
        os.makedirs(self.tmpdir, exist_ok=True)

    # ---------- 样本生成辅助 ----------

    def _path(self, name="sample.txt"):
        return os.path.join(self.tmpdir, name)

    def _write(self, data: bytes, name="sample.txt") -> str:
        path = self._path(name)
        with open(path, "wb") as handle:
            handle.write(data)
        return path

    # ---------- 用例 1：UTF-8 无 BOM ----------

    def test_utf8_no_bom(self):
        path = self._write("第一行内容\n第二行内容".encode("utf-8"))
        doc = parse_txt(path)
        self.assertIsInstance(doc, ParsedDocument)
        self.assertIn("第一行内容", doc.text)
        self.assertIn("第二行内容", doc.text)
        self.assertEqual(doc.metadata.get("encoding"), "utf-8-sig")

    # ---------- 用例 2：UTF-8 BOM ----------

    def test_utf8_bom(self):
        path = self._write(UTF8_BOM + "带BOM的内容".encode("utf-8"))
        doc = parse_txt(path)
        self.assertIn("带BOM的内容", doc.text)
        self.assertNotIn("\ufeff", doc.text)  # BOM 应被剥离
        self.assertEqual(doc.metadata.get("encoding"), "utf-8-sig")

    # ---------- 用例 3：GB18030 中文 ----------

    def test_gb18030_chinese(self):
        path = self._write("中文测试内容".encode("gb18030"))
        doc = parse_txt(path)
        self.assertIn("中文测试内容", doc.text)
        self.assertEqual(doc.metadata.get("encoding"), "gb18030")

    # ---------- 用例 4：GBK 中文（回退到 GB18030） ----------

    def test_gbk_chinese(self):
        path = self._write("简体中文内容".encode("gbk"))
        doc = parse_txt(path)
        self.assertIn("简体中文内容", doc.text)
        self.assertEqual(doc.metadata.get("encoding"), "gb18030")

    # ---------- 用例 5：多行文本 ----------

    def test_multi_line(self):
        path = self._write("第一行\r\n第二行\n第三行".encode("utf-8"))
        doc = parse_txt(path)
        self.assertIn("第一行", doc.text)
        self.assertIn("第二行", doc.text)
        self.assertIn("第三行", doc.text)

    # ---------- 用例 6：空文件（0 字节） ----------

    def test_empty_file(self):
        path = self._write(b"")
        doc = parse_txt(path)
        self.assertEqual(doc.text, "")
        self.assertEqual(doc.page_count, 1)
        self.assertEqual(doc.page_texts, [""])
        self.assertTrue(any("文件为空" in w for w in doc.warnings), doc.warnings)

    # ---------- 用例 7：仅 BOM 文件 ----------

    def test_bom_only_file(self):
        path = self._write(UTF8_BOM)
        doc = parse_txt(path)
        self.assertEqual(doc.text, "")
        self.assertEqual(doc.page_count, 1)
        self.assertEqual(doc.page_texts, [""])
        self.assertTrue(any("BOM" in w for w in doc.warnings), doc.warnings)

    # ---------- 用例 8：纯空白文件 ----------

    def test_whitespace_only_file(self):
        path = self._write(b" \n\t\r\n  ")
        doc = parse_txt(path)
        self.assertEqual(doc.page_count, 1)
        self.assertEqual(doc.text, " \n\t\r\n  ")  # 保留原始文本
        self.assertFalse(doc.text.strip())  # 仅空白
        self.assertTrue(any("空白" in w for w in doc.warnings), doc.warnings)

    # ---------- 用例 9：文件不存在 ----------

    def test_missing_file(self):
        path = os.path.join(self.tmpdir, "does-not-exist.txt")
        with self.assertRaises(DocumentReadError) as ctx:
            parse_txt(path)
        self.assertIn("不存在", str(ctx.exception))

    # ---------- 用例 10：路径指向目录 ----------

    def test_directory_path(self):
        with self.assertRaises(DocumentReadError) as ctx:
            parse_txt(self.tmpdir)
        self.assertIn("目录", str(ctx.exception))

    # ---------- 用例 11：扩展名错误 ----------

    def test_unsupported_extension(self):
        path = self._write("有效文本内容".encode("utf-8"), name="sample.md")
        with self.assertRaises(UnsupportedFormatError):
            parse_txt(path)

    # ---------- 用例 12：大写 .TXT ----------

    def test_uppercase_extension(self):
        path = self._write("大写扩展名内容".encode("utf-8"), name="upper.TXT")
        doc = parse_txt(path)
        self.assertEqual(doc.file_type, "txt")
        self.assertIn("大写扩展名内容", doc.text)

    # ---------- 用例 13：无效字节触发 DecodeError ----------

    def test_decode_error(self):
        path = self._write(b"\xff\xfe\xfd\x00")
        with self.assertRaises(DecodeError) as ctx:
            parse_txt(path)
        self.assertIsInstance(ctx.exception, ParserError)
        self.assertIn("解码", str(ctx.exception))

    # ---------- 用例 14：metadata 完整性 ----------

    def test_metadata_fields(self):
        path = self._write("metadata 检查内容\n".encode("utf-8"))
        doc = parse_txt(path)
        self.assertEqual(doc.file_name, "sample.txt")
        self.assertEqual(doc.file_type, "txt")
        self.assertEqual(doc.metadata.get("source_path"), os.path.abspath(path))
        self.assertEqual(doc.metadata.get("file_name"), "sample.txt")
        self.assertEqual(doc.metadata.get("file_type"), "txt")
        self.assertEqual(doc.metadata.get("file_size"), os.path.getsize(path))
        self.assertEqual(doc.metadata.get("page_count"), 1)
        self.assertEqual(doc.metadata.get("encoding"), "utf-8-sig")

    # ---------- 用例 15：page_count=1 且 page_texts 长度为 1 ----------

    def test_page_count_and_page_texts(self):
        path = self._write("page unit content".encode("utf-8"))
        doc = parse_txt(path)
        self.assertEqual(doc.page_count, 1)
        self.assertEqual(len(doc.page_texts), 1)
        self.assertEqual(doc.page_texts[0], doc.text)

    # ---------- 用例 16：file_size 正确 ----------

    def test_file_size(self):
        path = self._write("size check text".encode("utf-8"))
        doc = parse_txt(path)
        self.assertEqual(doc.file_size, os.path.getsize(path))
        self.assertEqual(doc.metadata.get("file_size"), os.path.getsize(path))

    # ---------- 用例 17：source_path 为绝对路径 ----------

    def test_source_path_absolute(self):
        path = self._write("path check".encode("utf-8"))
        doc = parse_txt(path)
        self.assertTrue(os.path.isabs(doc.metadata["source_path"]))
        self.assertEqual(doc.metadata["source_path"], os.path.abspath(path))

    # ---------- 用例 18：文件句柄释放 ----------

    def test_file_handle_released(self):
        path = self._write("release-check".encode("utf-8"))
        parse_txt(path)
        os.remove(path)  # Windows 上若句柄未释放会失败
        self.assertFalse(os.path.exists(path))


if __name__ == "__main__":
    unittest.main()
