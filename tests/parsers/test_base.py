"""ParsedDocument 数据模型与异常体系的单元测试。"""

import unittest

from backend.parsers import (
    DecodeError,
    DocumentReadError,
    ParsedDocument,
    ParserError,
    UnsupportedFormatError,
)


def make_document() -> ParsedDocument:
    """构造一个字段齐全的 ParsedDocument 实例。"""
    return ParsedDocument(
        file_name="sample.txt",
        file_type="txt",
        file_size=5,
        text="hello",
        page_texts=["hello"],
        page_count=1,
    )


class ParsedDocumentTests(unittest.TestCase):
    """ParsedDocument 实例化与字段语义。"""

    def test_instantiation(self):
        doc = make_document()
        self.assertIsInstance(doc, ParsedDocument)

    def test_required_fields(self):
        doc = make_document()
        self.assertEqual(doc.file_name, "sample.txt")
        self.assertEqual(doc.file_type, "txt")
        self.assertEqual(doc.file_size, 5)
        self.assertEqual(doc.text, "hello")
        self.assertEqual(doc.page_texts, ["hello"])
        self.assertEqual(doc.page_count, 1)

    def test_metadata_default_empty_dict(self):
        doc = make_document()
        self.assertEqual(doc.metadata, {})
        self.assertIsInstance(doc.metadata, dict)

    def test_warnings_default_empty_list(self):
        doc = make_document()
        self.assertEqual(doc.warnings, [])
        self.assertIsInstance(doc.warnings, list)

    def test_metadata_not_shared_between_instances(self):
        first = make_document()
        second = make_document()
        first.metadata["title"] = "第一份"
        self.assertEqual(second.metadata, {})
        self.assertIsNot(first.metadata, second.metadata)

    def test_warnings_not_shared_between_instances(self):
        first = make_document()
        second = make_document()
        first.warnings.append("第一份的警告")
        self.assertEqual(second.warnings, [])
        self.assertIsNot(first.warnings, second.warnings)

    def test_page_texts_not_shared_between_instances(self):
        first = make_document()
        second = make_document()
        first.page_texts.append("新增单元")
        self.assertEqual(second.page_texts, ["hello"])
        self.assertIsNot(first.page_texts, second.page_texts)


class ExceptionTests(unittest.TestCase):
    """异常体系继承关系与捕获行为。"""

    def test_parser_error_inherits_exception(self):
        self.assertTrue(issubclass(ParserError, Exception))

    def test_specific_errors_inherit_parser_error(self):
        for error_cls in (UnsupportedFormatError, DecodeError, DocumentReadError):
            self.assertTrue(issubclass(error_cls, ParserError))

    def test_specific_errors_are_catchable_as_parser_error(self):
        for error_cls in (UnsupportedFormatError, DecodeError, DocumentReadError):
            with self.assertRaises(ParserError):
                raise error_cls("测试异常")

    def test_exception_message_preserved(self):
        with self.assertRaises(UnsupportedFormatError) as ctx:
            raise UnsupportedFormatError("不支持的格式: .xlsx")
        self.assertEqual(str(ctx.exception), "不支持的格式: .xlsx")


class ImportTests(unittest.TestCase):
    """backend.parsers 公开导出。"""

    def test_public_symbols_importable(self):
        from backend.parsers import (
            DecodeError as ExportedDecodeError,
            DocumentReadError as ExportedDocumentReadError,
            ParsedDocument as ExportedParsedDocument,
            ParserError as ExportedParserError,
            UnsupportedFormatError as ExportedUnsupportedFormatError,
        )

        self.assertIs(ExportedParsedDocument, ParsedDocument)
        self.assertIs(ExportedParserError, ParserError)
        self.assertIs(ExportedUnsupportedFormatError, UnsupportedFormatError)
        self.assertIs(ExportedDecodeError, DecodeError)
        self.assertIs(ExportedDocumentReadError, DocumentReadError)

    def test_all_lists_public_symbols(self):
        import backend.parsers as parsers

        self.assertEqual(
            sorted(parsers.__all__),
            sorted(
                [
                    "ParsedDocument",
                    "ParserError",
                    "UnsupportedFormatError",
                    "DecodeError",
                    "DocumentReadError",
                ]
            ),
        )


if __name__ == "__main__":
    unittest.main()
