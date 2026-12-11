import json
import os
from html.parser import HTMLParser

os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")

from PySide6.QtCore import QSettings
from PySide6.QtGui import QImage
from PySide6.QtWidgets import QApplication
from ebooklib import epub
from pypdf import PdfWriter

from readest_python.app import MainWindow
from readest_python.importers import import_book
from readest_python.models import AnnotationKind, Book
from readest_python.webui import BackendBridge


class _TextExtractor(HTMLParser):
    def __init__(self):
        super().__init__()
        self.text = []

    def handle_data(self, data):
        self.text.append(data)


def _app():
    return QApplication.instance() or QApplication([])


def test_web_bridge_uses_library_backend_for_reader_and_annotations(tmp_path, monkeypatch):
    _app()
    monkeypatch.setenv("LOCALAPPDATA", str(tmp_path))
    QSettings.setDefaultFormat(QSettings.Format.IniFormat)
    QSettings.setPath(
        QSettings.Format.IniFormat,
        QSettings.Scope.UserScope,
        str(tmp_path / "settings"),
    )
    settings = QSettings("Readest", "Readest")
    settings.clear()
    settings.setValue("interfaceLanguage", "en")

    window = MainWindow()
    source = tmp_path / "bridge-sample.txt"
    source.write_text("Real library content for the embedded reader.", encoding="utf-8")
    window.store.upsert_book(
        Book(
            hash="bridge-sample",
            format="TXT",
            title="Bridge sample",
            author="Test reader",
            file_path=str(source),
        )
    )
    window.refresh_library()
    bridge = BackendBridge(window)

    translations = json.loads(bridge.translations())
    assert translations["book_progress"] == "Progress {progress:.0%}"
    assert translations["dashboard_book_count"] == "{count} books shown"
    assert "{title}" in translations["remove_book_message"]

    library = json.loads(bridge.libraryData())
    assert library["stats"]["books"] == 1
    assert library["books"][0]["title"] == "Bridge sample"

    opened = json.loads(bridge.openBook("bridge-sample"))
    assert opened["book"]["hash"] == "bridge-sample"
    text = _TextExtractor()
    text.feed(opened["html"])
    assert "Real library content" in "".join(text.text)
    assert opened["sections"]

    assert bridge.saveProgress("bridge-sample", 0.4)
    bridge.addAnnotation(
        "bridge-sample", AnnotationKind.NOTE.value, "A saved note", 0.4
    )
    updated = window.store.get_book("bridge-sample")
    assert updated is not None
    assert updated.progress == 0.4
    assert window.store.list_annotations("bridge-sample")[0].text == "A saved note"

    cover_source = tmp_path / "cover.png"
    cover_image = QImage(24, 36, QImage.Format.Format_RGB32)
    cover_image.fill(0xFF336699)
    assert cover_image.save(str(cover_source), "PNG")

    epub_book = epub.EpubBook()
    epub_book.set_identifier("bridge-epub")
    epub_book.set_title("Bridge EPUB")
    epub_book.set_language("en")
    chapter = epub.EpubHtml(title="EPUB chapter", file_name="chapter.xhtml", lang="en")
    chapter.content = "<html><body><h1>EPUB chapter</h1><p>EPUB reader content</p></body></html>"
    cover = epub.EpubItem(
        uid="cover-image",
        file_name="images/cover.png",
        media_type="image/png",
        content=cover_source.read_bytes(),
    )
    cover.properties = ["cover-image"]
    epub_book.add_item(chapter)
    epub_book.add_item(cover)
    epub_book.spine = [chapter]
    epub_path = tmp_path / "bridge.epub"
    epub.write_epub(str(epub_path), epub_book)

    pdf_writer = PdfWriter()
    pdf_writer.add_blank_page(width=612, height=792)
    pdf_path = tmp_path / "bridge.pdf"
    with pdf_path.open("wb") as target:
        pdf_writer.write(target)

    imported_books = []
    for path in (epub_path, pdf_path):
        imported, _copied = import_book(path, window.library_root)
        imported.cover_path = None
        imported_books.append(imported)
    for imported in imported_books:
        window.store.upsert_book(imported)
    window.refresh_library()
    assert all(
        window.store.get_book(imported.hash).cover_path
        for imported in imported_books
    )
    dashboard_cards = [
        window.dashboard_grid.itemAt(index).widget()
        for index in range(window.dashboard_grid.count())
    ]
    assert any(not card.icon().isNull() for card in dashboard_cards)

    for imported, expected_format in zip(imported_books, ("EPUB", "PDF")):
        opened = json.loads(bridge.openBook(imported.hash))
        assert "error" not in opened
        assert opened["book"]["format"] == expected_format
        assert opened["sections"]
        assert bridge.bookCover(imported.hash).startswith("data:image/jpeg;base64,")
        if expected_format == "PDF":
            assert "file:///" in opened["html"]

    settings.clear()
    window.close()
