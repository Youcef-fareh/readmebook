import json
import os
from html.parser import HTMLParser

os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")

from PySide6.QtCore import QSettings
from PySide6.QtWidgets import QApplication

from readest_python.app import MainWindow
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

    settings.clear()
    window.close()
