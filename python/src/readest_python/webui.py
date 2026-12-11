from __future__ import annotations

import base64
import json
import math
import sqlite3
from pathlib import Path

from PySide6.QtCore import QObject, Qt, QUrl, Signal, Slot
from PySide6.QtGui import QAction, QCloseEvent
from PySide6.QtWidgets import QApplication, QFileDialog, QMainWindow
from PySide6.QtWebChannel import QWebChannel
from PySide6.QtWebEngineWidgets import QWebEngineView

from .app import MainWindow
from .importers import extract_cover
from .i18n import translation_templates
from .models import AnnotationKind, Book, ReadingStatus


class BackendBridge(QObject):
    toggleFullscreenRequested = Signal()

    def __init__(self, backend: MainWindow, parent: QObject | None = None) -> None:
        super().__init__(parent)
        self.backend = backend
        self._cover_attempted: set[str] = set()

    def _collections(self) -> list[dict[str, object]]:
        return [
            {"id": collection_id, "name": name}
            for collection_id, name in self.backend.store.list_collections()
        ]

    def _book_collections(self) -> dict[str, list[str]]:
        rows = self.backend.store.connection.execute(
            """
            SELECT cb.book_hash, c.name
            FROM collection_books cb
            JOIN collections c ON c.id=cb.collection_id
            ORDER BY c.name COLLATE NOCASE
            """
        ).fetchall()
        result: dict[str, list[str]] = {}
        for row in rows:
            result.setdefault(str(row["book_hash"]), []).append(str(row["name"]))
        return result

    def _book_payload(self, book: Book, collections: dict[str, list[str]]) -> dict[str, object]:
        annotations = self.backend.store.list_annotations(book.hash)
        return {
            "hash": book.hash,
            "title": book.title,
            "author": book.author,
            "format": book.format.upper(),
            "progress": book.progress,
            "status": book.reading_status.value,
            "tags": book.tags,
            "collections": collections.get(book.hash, []),
            "createdAt": book.created_at,
            "updatedAt": book.updated_at,
            "hasCover": (
                book.format.upper() in {"EPUB", "PDF"}
                or bool(book.cover_path and Path(book.cover_path).is_file())
            ),
            "annotationCounts": {
                kind.value: sum(1 for annotation in annotations if annotation.kind == kind)
                for kind in AnnotationKind
            },
        }

    def _library_payload(self) -> dict[str, object]:
        books = self.backend.store.list_books(sort_by="recent")
        collections = self._book_collections()
        book_payloads = [self._book_payload(book, collections) for book in books]
        annotations = [
            annotation
            for book in books
            for annotation in self.backend.store.list_annotations(book.hash)
        ]
        reading = sum(book.reading_status == ReadingStatus.READING for book in books)
        finished = sum(book.reading_status == ReadingStatus.FINISHED for book in books)
        formats = sorted({book.format.upper() for book in books})
        continue_book = next(
            (book for book in books if book.reading_status == ReadingStatus.READING),
            books[0] if books else None,
        )
        return {
            "books": book_payloads,
            "collections": self._collections(),
            "stats": {
                "books": len(books),
                "reading": reading,
                "finished": finished,
                "formats": len(formats),
                "annotations": len(annotations),
                "formatCounts": {
                    format_name: sum(book.format.upper() == format_name for book in books)
                    for format_name in formats
                },
            },
            "continueHash": continue_book.hash if continue_book else None,
        }

    @Slot(result=str)
    def libraryData(self) -> str:
        return json.dumps(self._library_payload(), ensure_ascii=False)

    @Slot(str, result=str)
    def bookCover(self, book_hash: str) -> str:
        book = self.backend.store.get_book(book_hash)
        if book is None:
            return ""
        if book.cover_path is None or not Path(book.cover_path).is_file():
            if (
                book.format.upper() not in {"EPUB", "PDF"}
                or book_hash in self._cover_attempted
            ):
                return ""
            self._cover_attempted.add(book_hash)
            cover_path_text = extract_cover(
                Path(book.file_path), self.backend.library_root, book.hash
            )
            if cover_path_text is None:
                return ""
            self.backend.store.set_book_cover(book.hash, cover_path_text)
            book.cover_path = cover_path_text
        cover_path = Path(book.cover_path)
        if not cover_path.is_file():
            return ""
        encoded = base64.b64encode(cover_path.read_bytes()).decode("ascii")
        return f"data:image/jpeg;base64,{encoded}"

    @Slot(result=str)
    def translations(self) -> str:
        language = self.backend.interface_language
        return json.dumps(translation_templates(language), ensure_ascii=False)

    @Slot(str, result=str)
    def openBook(self, book_hash: str) -> str:
        book = self.backend.store.get_book(book_hash)
        if book is None:
            return json.dumps({"error": "This book is no longer in the library."})

        item = next(
            (
                self.backend.library_list.item(index)
                for index in range(self.backend.library_list.count())
                if self.backend.library_list.item(index).data(Qt.ItemDataRole.UserRole)
                == book_hash
            ),
            None,
        )
        if item is None:
            return json.dumps({"error": "This book is not available in the current library view."})
        if self.backend.current_hash != book_hash:
            self.backend.open_selected(item)
        if self.backend.current_hash != book_hash:
            return json.dumps({"error": self.backend.reader.toPlainText()})

        return json.dumps(
            {
                "book": self._book_payload(book, self._book_collections()),
                "html": self.backend.reader.toHtml(),
                "sections": [title for title, _content in self.backend._sections],
                "language": self.backend._book_language,
                "annotations": [
                    {
                        "id": annotation.id,
                        "kind": annotation.kind.value,
                        "text": annotation.text,
                        "location": annotation.location,
                        "color": annotation.color,
                    }
                    for annotation in self.backend.store.list_annotations(book_hash)
                ],
            },
            ensure_ascii=False,
        )

    @Slot(result=str)
    def importBooks(self) -> str:
        self.backend.import_books()
        return json.dumps(self._library_payload(), ensure_ascii=False)

    @Slot(str, float, result=bool)
    def saveProgress(self, book_hash: str, progress: float) -> bool:
        if not math.isfinite(progress) or self.backend.store.get_book(book_hash) is None:
            return False
        self.backend._loading_book = True
        try:
            scrollbar = self.backend.reader.verticalScrollBar()
            scrollbar.setValue(
                round(scrollbar.maximum() * max(0.0, min(progress, 1.0)))
            )
        finally:
            self.backend._loading_book = False
        self.backend.store.set_progress(book_hash, progress)
        self.backend.refresh_library()
        return True

    @Slot(str, str, str, float, result=str)
    def addAnnotation(
        self, book_hash: str, kind_text: str, text: str, progress: float
    ) -> str:
        try:
            kind = AnnotationKind(kind_text)
        except ValueError:
            return json.dumps({"error": "Unsupported annotation type."})
        normalized_text = text.strip()
        if not normalized_text:
            return json.dumps({"error": "Annotation text cannot be empty."})
        if not math.isfinite(progress) or self.backend.store.get_book(book_hash) is None:
            return json.dumps({"error": "This book is no longer available."})
        location = json.dumps({"progress": max(0.0, min(progress, 1.0))})
        annotation_id = self.backend.store.add_annotation(
            book_hash,
            kind,
            normalized_text,
            location,
            "#b4dc83" if kind == AnnotationKind.HIGHLIGHT else None,
        )
        return json.dumps({"id": annotation_id})

    @Slot(str, str, str, str, result=str)
    def saveBookDetails(
        self, book_hash: str, title: str, author: str, collection_name: str
    ) -> str:
        book = self.backend.store.get_book(book_hash)
        if book is None:
            return json.dumps({"error": "This book is no longer in the library."})
        try:
            self.backend.store.update_book_metadata(
                book_hash, title, author, book.tags
            )
            collection_id = next(
                (
                    collection_id
                    for collection_id, name in self.backend.store.list_collections()
                    if name == collection_name
                ),
                None,
            )
            self.backend.store.set_book_collection(book_hash, collection_id)
        except (ValueError, sqlite3.IntegrityError) as exc:
            return json.dumps({"error": str(exc)})
        self.backend.refresh_library()
        return self.libraryData()

    @Slot(str, result=str)
    def createCollection(self, name: str) -> str:
        try:
            self.backend.store.create_collection(name)
        except (ValueError, sqlite3.IntegrityError) as exc:
            return json.dumps({"error": str(exc)})
        self.backend.refresh_library()
        return self.libraryData()

    @Slot(str, result=str)
    def removeBook(self, book_hash: str) -> str:
        if self.backend.store.get_book(book_hash) is None:
            return json.dumps({"error": "This book is no longer in the library."})
        if self.backend.current_hash == book_hash:
            self.stopSpeech()
            self.backend.current_hash = None
        self.backend.store.delete_book(book_hash)
        self.backend.refresh_library()
        return self.libraryData()

    @Slot(result=str)
    def settingsData(self) -> str:
        voices = []
        if self.backend.native_speech is not None:
            voices = [
                {
                    "name": voice.name(),
                    "data": f"{voice.locale().name()}|{voice.name()}",
                }
                for voice in self.backend.native_speech.availableVoices()
            ]
        return json.dumps(
            {
                "language": self.backend.interface_language,
                "readerTheme": str(self.backend.settings.value("readerTheme", "warm")),
                "readerWidth": str(self.backend.settings.value("uiReaderWidth", "650")),
                "speechBackend": str(self.backend.settings.value("speechBackend", "windows")),
                "speechLanguage": str(self.backend.settings.value("speechLanguage", "auto")),
                "speechRate": int(self.backend.settings.value("speechRate", 10)),
                "piperModel": str(self.backend.settings.value("piperModel", "")),
                "nativeVoice": str(self.backend.settings.value("nativeVoice", "")),
                "fontSize": int(self.backend.settings.value("uiFontSize", 16)),
                "pageView": self.backend.settings.value(
                    "pageView", self.backend._page_view, type=bool
                ),
                "voices": voices,
            },
            ensure_ascii=False,
        )

    @Slot(str)
    def setReaderTheme(self, theme: str) -> None:
        if theme not in {"warm", "soft", "night"}:
            return
        self.backend._reader_theme = theme
        self.backend.settings.setValue("readerTheme", theme)
        self.backend._apply_theme()

    @Slot(int, bool)
    def saveReaderDisplay(self, font_size: int, page_view: bool) -> None:
        if not 12 <= font_size <= 24:
            return
        self.backend.settings.setValue("uiFontSize", font_size)
        self.backend.settings.setValue("pageView", page_view)

    @Slot(str, str, str, str, str, int, str, str, result=str)
    def saveSettings(
        self,
        language: str,
        reader_theme: str,
        reader_width: str,
        speech_backend: str,
        speech_language: str,
        speech_rate: int,
        piper_model: str,
        native_voice: str,
    ) -> str:
        if language not in {"en", "fr", "ar"}:
            return json.dumps({"error": "Unsupported interface language."})
        if reader_theme not in {"warm", "soft", "night"}:
            return json.dumps({"error": "Unsupported reader theme."})
        if reader_width not in {"540", "650", "780"}:
            return json.dumps({"error": "Unsupported reader width."})
        if speech_backend not in {"windows", "piper"}:
            return json.dumps({"error": "Unsupported speech engine."})
        if speech_language not in {"auto", "en", "fr", "ar"}:
            return json.dumps({"error": "Unsupported speech language."})
        if not 5 <= speech_rate <= 20:
            return json.dumps({"error": "Speech rate must be between 0.5x and 2.0x."})

        self.backend.interface_language = language
        self.backend._reader_theme = reader_theme
        self.backend._piper_model = piper_model.strip()
        self.backend._speech_rate = speech_rate
        for key, value in (
            ("interfaceLanguage", language),
            ("readerTheme", reader_theme),
            ("uiReaderWidth", reader_width),
            ("speechBackend", speech_backend),
            ("speechLanguage", speech_language),
            ("speechRate", speech_rate),
            ("piperModel", self.backend._piper_model),
            ("nativeVoice", native_voice),
        ):
            self.backend.settings.setValue(key, value)
        self.backend.interface_language_combo.blockSignals(True)
        self.backend.interface_language_combo.setCurrentIndex(
            max(0, self.backend.interface_language_combo.findData(language))
        )
        self.backend.interface_language_combo.blockSignals(False)
        self.backend.speech_backend_combo.setCurrentIndex(
            max(0, self.backend.speech_backend_combo.findData(speech_backend))
        )
        self.backend.speech_language_combo.setCurrentIndex(
            max(0, self.backend.speech_language_combo.findData(speech_language))
        )
        self.backend.speed_slider.setValue(speech_rate)
        self.backend.piper_model_edit.setText(self.backend._piper_model)
        self.backend._retranslate_ui()
        self.backend._apply_theme()
        self.backend._refresh_speech_controls()
        voice_index = self.backend.voice_combo.findData(native_voice)
        if voice_index >= 0:
            self.backend.voice_combo.setCurrentIndex(voice_index)
        return self.settingsData()

    @Slot(result=str)
    def choosePiperModel(self) -> str:
        path, _filter = QFileDialog.getOpenFileName(
            self.backend,
            self.backend._tr("choose_model"),
            "",
            self.backend._tr("piper_file_filter") + " (*.onnx)",
        )
        return path

    @Slot()
    def toggleSpeech(self) -> None:
        self.backend._toggle_speech()

    @Slot()
    def stopSpeech(self) -> None:
        if self.backend._speech_active:
            self.backend._stop_speech()

    @Slot(result=str)
    def speechState(self) -> str:
        segment = self.backend._active_speech_segment
        return json.dumps(
            {
                "active": self.backend._speech_active,
                "paused": self.backend._speech_paused,
                "status": self.backend.speech_status.text(),
                "segment": segment.text if segment else "",
            },
            ensure_ascii=False,
        )

    @Slot()
    def toggleFullscreen(self) -> None:
        self.toggleFullscreenRequested.emit()


class WebMainWindow(QMainWindow):
    def __init__(self) -> None:
        super().__init__()
        self.setWindowTitle("ReadmeBook")
        self.resize(1440, 960)
        self.backend = MainWindow()
        self.view = QWebEngineView(self)
        self.setCentralWidget(self.view)

        self.bridge = BackendBridge(self.backend, self)
        self.channel = QWebChannel(self.view.page())
        self.channel.registerObject("backend", self.bridge)
        self.view.page().setWebChannel(self.channel)
        self.bridge.toggleFullscreenRequested.connect(self.toggle_fullscreen)

        self.fullscreen_action = QAction("Full Screen", self)
        self.fullscreen_action.setShortcut("F11")
        self.fullscreen_action.triggered.connect(self.toggle_fullscreen)
        self.addAction(self.fullscreen_action)

        page_path = Path(__file__).with_name("ui") / "index.html"
        if not page_path.is_file():
            raise FileNotFoundError(f"Bundled UI asset is missing: {page_path}")
        self.view.setUrl(QUrl.fromLocalFile(str(page_path)))

    def toggle_fullscreen(self) -> None:
        if self.isFullScreen():
            self.showNormal()
        else:
            self.showFullScreen()

    def closeEvent(self, event: QCloseEvent) -> None:
        self.bridge.stopSpeech()
        self.backend.close()
        super().closeEvent(event)


def main() -> int:
    app = QApplication.instance()
    if app is None:
        app = QApplication([])
    app.setApplicationName("ReadmeBook")
    window = WebMainWindow()
    window.show()
    return app.exec()
