import re
import sys
import types
import zipfile
from pathlib import Path

from ebooklib import epub
from PySide6.QtCore import QUrl
from PySide6.QtGui import QImage
from pypdf import PdfWriter
import pytest

from readest_python.importers import (
    SUPPORTED_FORMATS,
    extract_document_sections,
    format_for,
    import_book,
    partial_hash,
)


def test_format_and_hash(tmp_path):
    source = tmp_path / "book.epub"
    source.write_bytes(b"EPUB")

    assert format_for(source) == "EPUB"
    assert len(partial_hash(source)) == 64


def test_mobi_and_azw3_are_recognized_and_importable(tmp_path):
    for extension, expected_format in ((".mobi", "MOBI"), (".azw3", "AZW3")):
        source = tmp_path / f"kindle-book{extension}"
        source.write_bytes(b"unencrypted Kindle fixture")

        assert extension in SUPPORTED_FORMATS
        assert format_for(source) == expected_format
        book, _ = import_book(source, tmp_path / "library")
        assert book.format == expected_format
        assert Path(book.file_path).is_file()


def test_kindle_books_unpack_with_assets_and_clean_temporary_files(
    tmp_path, monkeypatch
):
    unpacked = tmp_path / "unpacked"
    unpacked.mkdir()
    (unpacked / "cover.png").write_bytes(b"image")
    (tmp_path / "outside.png").write_bytes(b"outside")
    (unpacked / "book.html").write_text(
        "<html><body><h1>Kindle Sample</h1><img src='cover.png'>"
        "<img src='../outside.png'></body></html>",
        encoding="utf-8",
    )
    fake_mobi = types.ModuleType("mobi")
    fake_mobi.extract = lambda _source: (str(unpacked), str(unpacked / "book.html"))
    monkeypatch.setitem(sys.modules, "mobi", fake_mobi)

    source = tmp_path / "book.azw3"
    source.write_bytes(b"fixture")
    sections = extract_document_sections(source)

    assert sections[0][0] == "Kindle Sample"
    assert "data:image/png;base64,aW1hZ2U=" in sections[0][1]
    assert "data:image/png;base64,b3V0c2lkZQ==" not in sections[0][1]
    assert not unpacked.exists()


def test_kindle_formats_show_actionable_message_without_optional_unpacker(
    tmp_path, monkeypatch
):
    monkeypatch.setitem(sys.modules, "mobi", None)
    source = tmp_path / "book.mobi"
    source.write_bytes(b"fixture")

    with pytest.raises(RuntimeError, match=r"\.\[kindle\]"):
        extract_document_sections(source)


def test_text_and_cbz_sections_are_navigable(tmp_path):
    text = tmp_path / "sample.txt"
    text.write_text("First line\nSecond line", encoding="utf-8")
    assert extract_document_sections(text) == [
        ("sample", "<p>First line</p><p>Second line</p>")
    ]

    comic = tmp_path / "comic.cbz"
    with zipfile.ZipFile(comic, "w") as archive:
        archive.writestr("page10.png", b"page 10")
        archive.writestr("page2.png", b"page 2")
        archive.writestr("page1.jpg", b"page 1")
    sections = extract_document_sections(comic)
    assert [title for title, _ in sections] == ["page1.jpg", "page2.png", "page10.png"]
    assert all("file:///" in content for _, content in sections)


def test_content_hash_includes_bytes_after_first_four_megabytes(tmp_path):
    from readest_python.importers import file_hash

    first = tmp_path / "first.epub"
    second = tmp_path / "second.epub"
    shared_prefix = b"a" * (4 * 1024 * 1024)
    first.write_bytes(shared_prefix + b"x")
    second.write_bytes(shared_prefix + b"y")

    assert file_hash(first) != file_hash(second)


def test_epub_spine_and_pdf_pages_produce_navigation_sections(tmp_path):
    epub_book = epub.EpubBook()
    epub_book.set_identifier("navigation-test")
    epub_book.set_title("Navigation Test")
    epub_book.set_language("en")
    chapter_one = epub.EpubHtml(title="First chapter", file_name="first.xhtml", lang="en")
    chapter_one.content = "<html><body><h1>First chapter</h1></body></html>"
    chapter_two = epub.EpubHtml(title="Second chapter", file_name="second.xhtml", lang="en")
    chapter_two.content = "<html><body><h1>Second chapter</h1></body></html>"
    epub_book.add_item(chapter_one)
    epub_book.add_item(chapter_two)
    epub_book.add_item(epub.EpubNav())
    epub_book.add_item(epub.EpubNcx())
    epub_book.spine = [chapter_two, chapter_one]
    epub_path = tmp_path / "navigation.epub"
    epub.write_epub(str(epub_path), epub_book)

    assert [title for title, _ in extract_document_sections(epub_path)] == [
        "Second chapter",
        "First chapter",
    ]

    pdf_writer = PdfWriter()
    pdf_writer.add_blank_page(width=612, height=792)
    pdf_writer.add_blank_page(width=612, height=792)
    pdf_path = tmp_path / "navigation.pdf"
    with pdf_path.open("wb") as target:
        pdf_writer.write(target)
    pdf_sections = extract_document_sections(pdf_path)
    assert [title for title, _ in pdf_sections] == [
        "Page 1",
        "Page 2",
    ]
    image_uri = re.search(r'<img src="([^"]+)"', pdf_sections[0][1])
    assert image_uri is not None
    assert Path(QUrl(image_uri.group(1)).toLocalFile()).is_file()
    imported, _ = import_book(pdf_path, tmp_path / "library")
    assert imported.cover_path is not None
    assert not QImage(imported.cover_path).isNull()


def test_epub_without_ncx_uses_spine_and_imports_cover(tmp_path):
    cover_source = tmp_path / "cover.png"
    cover_image = QImage(24, 36, QImage.Format.Format_RGB32)
    cover_image.fill(0xFF336699)
    assert cover_image.save(str(cover_source), "PNG")

    book = epub.EpubBook()
    book.set_identifier("no-ncx-test")
    book.set_title("No NCX Test")
    book.set_language("en")
    chapter = epub.EpubHtml(title="First chapter", file_name="chapter.xhtml", lang="en")
    chapter.content = (
        "<html><body><h1>First chapter</h1><p>Reader content</p>"
        "<img src='images/cover.png'></body></html>"
    )
    cover = epub.EpubItem(
        uid="cover-image",
        file_name="images/cover.png",
        media_type="image/png",
        content=cover_source.read_bytes(),
    )
    cover.properties = ["cover-image"]
    book.add_item(chapter)
    book.add_item(cover)
    book.spine = [chapter]
    source = tmp_path / "no-ncx.epub"
    epub.write_epub(str(source), book)

    sections = extract_document_sections(source)
    assert [title for title, _ in sections] == ["First chapter"]
    assert "data:image/png;base64," in sections[0][1]
    imported, _ = import_book(source, tmp_path / "library")
    assert imported.cover_path is not None
    thumbnail = QImage(imported.cover_path)
    assert not thumbnail.isNull()
    assert thumbnail.width() <= 360
    assert thumbnail.height() <= 540
