from __future__ import annotations

import importlib.util
import json
import os
import queue
import sqlite3
import zipfile
from pathlib import Path

from PySide6.QtCore import QPoint, QSettings, QSize, QTimer, QUrl, Qt, Signal
from PySide6.QtGui import (
    QAction,
    QAccessible,
    QAccessibleAnnouncementEvent,
    QColor,
    QCloseEvent,
    QIcon,
    QKeyEvent,
    QPalette,
    QPixmap,
    QTextCharFormat,
    QTextCursor,
    QWheelEvent,
)
from PySide6.QtMultimedia import QAudioOutput, QMediaPlayer
from PySide6.QtTextToSpeech import QTextToSpeech
from PySide6.QtWidgets import (
    QApplication,
    QComboBox,
    QDialog,
    QDialogButtonBox,
    QFileDialog,
    QFrame,
    QFormLayout,
    QGridLayout,
    QHBoxLayout,
    QInputDialog,
    QLabel,
    QLineEdit,
    QListWidget,
    QListWidgetItem,
    QMainWindow,
    QMessageBox,
    QPushButton,
    QProgressBar,
    QScrollArea,
    QSlider,
    QSizePolicy,
    QStackedWidget,
    QSplitter,
    QTextBrowser,
    QVBoxLayout,
    QWidget,
)

from .importers import (
    SUPPORTED_FORMATS,
    extract_cover,
    extract_document_sections,
    import_book,
    render_document_sections,
)
from .models import AnnotationKind, Book, ReadingStatus
from .i18n import translate
from .speech import PiperQueueWorker, SpeechSegment, split_speech_text
from .storage import LibraryStore


class AccessibleReader(QTextBrowser):
    pageTurnRequested = Signal(int)
    viewportResized = Signal()

    def __init__(self, parent: QWidget | None = None) -> None:
        super().__init__(parent)
        self.page_mode = False

    def keyPressEvent(self, event: QKeyEvent) -> None:
        if self.page_mode:
            if event.key() in (Qt.Key.Key_PageDown, Qt.Key.Key_Down, Qt.Key.Key_Space):
                self.pageTurnRequested.emit(1)
                event.accept()
                return
            if event.key() in (
                Qt.Key.Key_PageUp,
                Qt.Key.Key_Up,
                Qt.Key.Key_Backspace,
            ):
                self.pageTurnRequested.emit(-1)
                event.accept()
                return
        super().keyPressEvent(event)

    def wheelEvent(self, event: QWheelEvent) -> None:
        if self.page_mode:
            vertical_delta = event.angleDelta().y()
            if vertical_delta:
                self.pageTurnRequested.emit(-1 if vertical_delta > 0 else 1)
                event.accept()
                return
        super().wheelEvent(event)

    def resizeEvent(self, event) -> None:
        super().resizeEvent(event)
        self.viewportResized.emit()

    def set_page_mode(self, enabled: bool) -> None:
        self.page_mode = enabled


class MainWindow(QMainWindow):
    def __init__(self) -> None:
        super().__init__()
        self.setWindowTitle("Readest")
        self.resize(1280, 820)

        data_root = Path(
            os.environ.get(
                "LOCALAPPDATA", str(Path.home() / "AppData" / "Local")
            )
        ) / "Readest"
        data_root.mkdir(parents=True, exist_ok=True)
        self.library_root = data_root
        self.store = LibraryStore(data_root / "readest.sqlite3")
        self.settings = QSettings("Readest", "Readest")
        self.interface_language = str(self.settings.value("interfaceLanguage", "ar"))
        if self.interface_language not in {"ar", "fr", "en"}:
            self.interface_language = "ar"
        self._speech_language = str(self.settings.value("speechLanguage", "auto"))
        if self._speech_language not in {"auto", "ar", "fr", "en"}:
            self._speech_language = "auto"
        self._piper_model = str(self.settings.value("piperModel", ""))
        self._speech_rate = max(5, min(20, int(self.settings.value("speechRate", 10))))
        self.current_hash: str | None = None
        self._cover_attempted: set[str] = set()
        self._sections: list[tuple[str, str]] = []
        self._speech_segments: list[SpeechSegment] = []
        self._book_language = "en"
        self._loading_book = False
        self._zoom = max(0, min(8, int(self.settings.value("readerZoom", 0))))
        self._layout_mode = max(0, min(2, int(self.settings.value("readerLayout", 0))))
        self._page_view = self.settings.value("pageView", False, type=bool)
        self._last_announced_page: tuple[str, int] | None = None
        self._continue_book_hash: str | None = None
        self._reader_theme = str(self.settings.value("readerTheme", "warm"))
        if self._reader_theme not in {"warm", "soft", "night"}:
            self._reader_theme = "warm"
        self._dark_theme = self.settings.value("darkTheme", True, type=bool)
        self._speech_token = 0
        self._speech_active = False
        self._speech_paused = False
        self._native_segment_pending = False
        self._speech_index = 0
        self._active_speech_segment: SpeechSegment | None = None
        self._piper_worker: PiperQueueWorker | None = None
        self._piper_audio_path: Path | None = None
        self._media_player: QMediaPlayer | None = None
        self._audio_output: QAudioOutput | None = None
        self.native_speech: QTextToSpeech | None = None

        self._build_ui()
        self._create_menu()
        self._create_speech_engine()
        self._retranslate_ui()
        self._apply_theme()
        self._refresh_collections()
        self.refresh_library()

        self._progress_timer = QTimer(self)
        self._progress_timer.setSingleShot(True)
        self._progress_timer.setInterval(500)
        self._progress_timer.timeout.connect(self._persist_progress)

    def _build_ui(self) -> None:
        central = QWidget()
        root_layout = QVBoxLayout(central)
        root_layout.setContentsMargins(0, 0, 0, 0)
        root_layout.setSpacing(0)
        self.setCentralWidget(central)

        app_header = QWidget()
        app_header.setObjectName("topbar")
        app_header_layout = QHBoxLayout(app_header)
        app_header_layout.setContentsMargins(22, 12, 22, 12)
        app_header_layout.setSpacing(11)
        brand_mark = QLabel("R")
        brand_mark.setObjectName("brandMark")
        brand_mark.setAccessibleName("Readest")
        app_header_layout.addWidget(brand_mark)
        brand = QLabel("readest")
        brand.setObjectName("brand")
        app_header_layout.addWidget(brand)
        app_header_layout.addStretch()
        self.search = QLineEdit()
        self.search.setObjectName("librarySearch")
        self.search.setClearButtonEnabled(True)
        self.search.setMaximumWidth(300)
        self.search.textChanged.connect(self.refresh_library)
        app_header_layout.addWidget(self.search)
        self.language_label = QLabel()
        app_header_layout.addWidget(self.language_label)
        self.interface_language_combo = QComboBox()
        self.interface_language_combo.addItem("العربية", "ar")
        self.interface_language_combo.addItem("Français", "fr")
        self.interface_language_combo.addItem("English", "en")
        self.interface_language_combo.setCurrentIndex(
            max(0, self.interface_language_combo.findData(self.interface_language))
        )
        self.interface_language_combo.currentIndexChanged.connect(
            self._change_interface_language
        )
        app_header_layout.addWidget(self.interface_language_combo)
        self.theme_button = QPushButton()
        self.theme_button.clicked.connect(self.toggle_theme)
        app_header_layout.addWidget(self.theme_button)
        self.import_button = QPushButton()
        self.import_button.setObjectName("primaryButton")
        self.import_button.clicked.connect(self.import_books)
        app_header_layout.addWidget(self.import_button)
        root_layout.addWidget(app_header)

        splitter = QSplitter(Qt.Orientation.Horizontal)
        splitter.setHandleWidth(1)
        root_layout.addWidget(splitter, 1)

        sidebar = QWidget()
        sidebar.setObjectName("sidebar")
        sidebar_layout = QVBoxLayout(sidebar)
        sidebar_layout.setContentsMargins(15, 20, 12, 16)
        sidebar_layout.setSpacing(12)

        self.library_heading = QLabel()
        self.library_heading.setObjectName("sectionTitle")
        sidebar_layout.addWidget(self.library_heading)

        self.collection_filter = QComboBox()
        self.collection_filter.currentIndexChanged.connect(self.refresh_library)
        sidebar_layout.addWidget(self.collection_filter)

        filter_row = QHBoxLayout()
        self.status_filter = QComboBox()
        self.status_filter.currentIndexChanged.connect(self.refresh_library)
        filter_row.addWidget(self.status_filter)

        self.sort_order = QComboBox()
        self.sort_order.currentIndexChanged.connect(self.refresh_library)
        filter_row.addWidget(self.sort_order)
        sidebar_layout.addLayout(filter_row)

        self.library_list = QListWidget()
        self.library_list.setObjectName("libraryList")
        self.library_list.currentItemChanged.connect(self.open_selected)
        sidebar_layout.addWidget(self.library_list, 1)

        library_actions = QHBoxLayout()
        self.edit_button = QPushButton()
        self.edit_button.clicked.connect(self.edit_selected_metadata)
        library_actions.addWidget(self.edit_button)
        sidebar_layout.addLayout(library_actions)
        splitter.addWidget(sidebar)

        reader_panel = QWidget()
        reader_panel.setObjectName("readerPanel")
        reader_layout = QVBoxLayout(reader_panel)
        reader_layout.setContentsMargins(12, 16, 16, 16)
        reader_layout.setSpacing(12)

        reader_toolbar = QHBoxLayout()
        self.back_button = QPushButton()
        self.back_button.clicked.connect(self._return_to_dashboard)
        reader_toolbar.addWidget(self.back_button)
        self.book_title = QLabel()
        self.book_title.setObjectName("bookTitle")
        reader_toolbar.addWidget(self.book_title, 1)
        self.section_selector = QComboBox()
        self.section_selector.setMinimumWidth(180)
        self.section_selector.currentIndexChanged.connect(self._navigate_section)
        reader_toolbar.addWidget(self.section_selector)
        self.previous_page_button = QPushButton()
        self.previous_page_button.clicked.connect(lambda: self._turn_page(-1))
        reader_toolbar.addWidget(self.previous_page_button)
        self.page_status_label = QLabel()
        self.page_status_label.setAlignment(Qt.AlignmentFlag.AlignCenter)
        reader_toolbar.addWidget(self.page_status_label)
        self.next_page_button = QPushButton()
        self.next_page_button.clicked.connect(lambda: self._turn_page(1))
        reader_toolbar.addWidget(self.next_page_button)
        self.view_mode_button = QPushButton()
        self.view_mode_button.setCheckable(True)
        self.view_mode_button.setChecked(self._page_view)
        self.view_mode_button.clicked.connect(self._toggle_page_view)
        reader_toolbar.addWidget(self.view_mode_button)
        reader_layout.addLayout(reader_toolbar)

        self.reader = AccessibleReader()
        self.reader.setOpenExternalLinks(True)
        self.reader.setObjectName("reader")
        self.reader.setAccessibleName(self._tr("select_book"))
        self.reader.setAccessibleDescription(self._tr("scroll_instructions"))
        self.reader.setFocusPolicy(Qt.FocusPolicy.StrongFocus)
        self.reader.pageTurnRequested.connect(self._turn_page)
        self.reader.viewportResized.connect(self._update_page_status)
        self.reader.verticalScrollBar().valueChanged.connect(self._queue_progress_save)
        self.reader.set_page_mode(self._page_view)
        self.reader.setVerticalScrollBarPolicy(
            Qt.ScrollBarPolicy.ScrollBarAlwaysOff
            if self._page_view
            else Qt.ScrollBarPolicy.ScrollBarAsNeeded
        )
        reader_container = QWidget()
        reader_container_layout = QHBoxLayout(reader_container)
        reader_container_layout.setContentsMargins(0, 0, 0, 0)
        reader_container_layout.addStretch()
        reader_container_layout.addWidget(self.reader, 1)
        reader_container_layout.addStretch()
        reader_layout.addWidget(reader_container, 1)

        reader_controls = QHBoxLayout()
        self.progress_label = QLabel("0%")
        reader_controls.addWidget(self.progress_label)
        reader_controls.addStretch()

        self.zoom_out_button = QPushButton("A−")
        self.zoom_out_button.clicked.connect(lambda: self._change_zoom(-1))
        reader_controls.addWidget(self.zoom_out_button)
        self.zoom_in_button = QPushButton("A+")
        self.zoom_in_button.clicked.connect(lambda: self._change_zoom(1))
        reader_controls.addWidget(self.zoom_in_button)
        self.layout_button = QPushButton()
        self.layout_button.clicked.connect(self._cycle_layout)
        reader_controls.addWidget(self.layout_button)
        self.reader_theme_button = QPushButton()
        self.reader_theme_button.clicked.connect(self._cycle_reader_theme)
        reader_controls.addWidget(self.reader_theme_button)
        self.bookmark_button = QPushButton()
        self.bookmark_button.clicked.connect(self.add_bookmark)
        reader_controls.addWidget(self.bookmark_button)
        self.highlight_button = QPushButton()
        self.highlight_button.clicked.connect(self.add_highlight)
        reader_controls.addWidget(self.highlight_button)
        self.note_button = QPushButton()
        self.note_button.clicked.connect(self.add_note)
        reader_controls.addWidget(self.note_button)
        self.annotations_button = QPushButton()
        self.annotations_button.clicked.connect(self.show_annotations)
        reader_controls.addWidget(self.annotations_button)
        reader_layout.addLayout(reader_controls)

        self.speech_panel = QFrame()
        self.speech_panel.setObjectName("speechPanel")
        speech_layout = QVBoxLayout(self.speech_panel)
        speech_layout.setContentsMargins(12, 10, 12, 10)
        speech_layout.setSpacing(7)

        speech_settings = QHBoxLayout()
        self.speech_heading = QLabel()
        self.speech_heading.setObjectName("speechHeading")
        speech_settings.addWidget(self.speech_heading)
        self.backend_label = QLabel()
        speech_settings.addWidget(self.backend_label)
        self.speech_backend_combo = QComboBox()
        self.speech_backend_combo.addItem("", "windows")
        self.speech_backend_combo.addItem("", "piper")
        self.speech_backend_combo.setCurrentIndex(
            max(
                0,
                self.speech_backend_combo.findData(
                    self.settings.value("speechBackend", "windows")
                ),
            )
        )
        self.speech_backend_combo.currentIndexChanged.connect(
            self._speech_backend_changed
        )
        speech_settings.addWidget(self.speech_backend_combo)

        self.speech_language_label = QLabel()
        speech_settings.addWidget(self.speech_language_label)
        self.speech_language_combo = QComboBox()
        for language in ("auto", "en", "fr", "ar"):
            self.speech_language_combo.addItem("", language)
        self.speech_language_combo.setCurrentIndex(
            max(0, self.speech_language_combo.findData(self._speech_language))
        )
        self.speech_language_combo.currentIndexChanged.connect(
            self._speech_language_changed
        )
        speech_settings.addWidget(self.speech_language_combo)

        self.voice_label = QLabel()
        speech_settings.addWidget(self.voice_label)
        self.voice_combo = QComboBox()
        self.voice_combo.currentIndexChanged.connect(self._select_native_voice)
        speech_settings.addWidget(self.voice_combo, 1)

        self.speed_label = QLabel()
        speech_settings.addWidget(self.speed_label)
        self.speed_slider = QSlider(Qt.Orientation.Horizontal)
        self.speed_slider.setRange(5, 20)
        self.speed_slider.setValue(self._speech_rate)
        self.speed_slider.setMaximumWidth(110)
        self.speed_slider.valueChanged.connect(self._speech_speed_changed)
        speech_settings.addWidget(self.speed_slider)
        self.speed_value = QLabel()
        self.speed_value.setMinimumWidth(38)
        speech_settings.addWidget(self.speed_value)
        speech_layout.addLayout(speech_settings)

        self.piper_model_row = QWidget()
        model_layout = QHBoxLayout(self.piper_model_row)
        model_layout.setContentsMargins(0, 0, 0, 0)
        self.piper_model_label = QLabel()
        model_layout.addWidget(self.piper_model_label)
        self.piper_model_edit = QLineEdit(self._piper_model)
        self.piper_model_edit.textChanged.connect(self._piper_model_changed)
        model_layout.addWidget(self.piper_model_edit, 1)
        self.piper_model_button = QPushButton()
        self.piper_model_button.clicked.connect(self._choose_piper_model)
        model_layout.addWidget(self.piper_model_button)
        speech_layout.addWidget(self.piper_model_row)

        speech_actions = QHBoxLayout()
        self.speech_play_button = QPushButton()
        self.speech_play_button.setObjectName("speechPlayButton")
        self.speech_play_button.clicked.connect(self._toggle_speech)
        speech_actions.addWidget(self.speech_play_button)
        self.speech_stop_button = QPushButton()
        self.speech_stop_button.clicked.connect(self._stop_speech)
        speech_actions.addWidget(self.speech_stop_button)
        self.speech_status = QLabel()
        self.speech_status.setObjectName("speechStatus")
        speech_actions.addWidget(self.speech_status, 1)
        speech_layout.addLayout(speech_actions)
        reader_layout.addWidget(self.speech_panel)

        self.workspace_stack = QStackedWidget()
        self.dashboard_page = self._build_dashboard()
        self.reader_page = reader_panel
        self.workspace_stack.addWidget(self.dashboard_page)
        self.workspace_stack.addWidget(self.reader_page)
        self.workspace_stack.setCurrentWidget(self.dashboard_page)
        splitter.addWidget(self.workspace_stack)
        splitter.setStretchFactor(0, 1)
        splitter.setStretchFactor(1, 3)
        splitter.setSizes([270, 1010])
        self._apply_reader_layout()

    def _tr(self, key: str, **values: object) -> str:
        return translate(self.interface_language, key, **values)

    def _build_dashboard(self) -> QWidget:
        scroll_area = QScrollArea()
        scroll_area.setWidgetResizable(True)
        scroll_area.setFrameShape(QFrame.Shape.NoFrame)
        page = QWidget()
        page.setObjectName("dashboardPage")
        layout = QVBoxLayout(page)
        layout.setContentsMargins(28, 27, 28, 28)
        layout.setSpacing(18)

        self.dashboard_eyebrow = QLabel()
        self.dashboard_eyebrow.setObjectName("dashboardEyebrow")
        layout.addWidget(self.dashboard_eyebrow)
        self.dashboard_title = QLabel()
        self.dashboard_title.setObjectName("dashboardTitle")
        layout.addWidget(self.dashboard_title)
        self.dashboard_subtitle = QLabel()
        self.dashboard_subtitle.setObjectName("dashboardSubtitle")
        layout.addWidget(self.dashboard_subtitle)

        stats_layout = QGridLayout()
        stats_layout.setSpacing(12)
        self.dashboard_stats: dict[str, QLabel] = {}
        self.dashboard_stat_titles: dict[str, QLabel] = {}
        for index, key in enumerate(
            ("books_in_library", "currently_reading", "finished_books", "formats_in_library")
        ):
            card = QFrame()
            card.setObjectName("statCard")
            card_layout = QVBoxLayout(card)
            card_layout.setContentsMargins(15, 13, 15, 13)
            card_title = QLabel()
            card_title.setObjectName("statTitle")
            self.dashboard_stat_titles[key] = card_title
            card_layout.addWidget(card_title)
            value = QLabel("0")
            value.setObjectName("statValue")
            self.dashboard_stats[key] = value
            card_layout.addWidget(value)
            stats_layout.addWidget(card, 0, index)
        layout.addLayout(stats_layout)

        feature_row = QHBoxLayout()
        feature_row.setSpacing(13)
        self.continue_card = QFrame()
        self.continue_card.setObjectName("continueCard")
        continue_layout = QVBoxLayout(self.continue_card)
        continue_layout.setContentsMargins(20, 17, 20, 17)
        continue_layout.setSpacing(8)
        self.continue_kicker = QLabel()
        self.continue_kicker.setObjectName("continueKicker")
        continue_layout.addWidget(self.continue_kicker)
        self.continue_title = QLabel()
        self.continue_title.setObjectName("continueTitle")
        self.continue_title.setWordWrap(True)
        continue_layout.addWidget(self.continue_title)
        self.continue_author = QLabel()
        self.continue_author.setObjectName("continueAuthor")
        continue_layout.addWidget(self.continue_author)
        self.continue_progress = QProgressBar()
        self.continue_progress.setRange(0, 100)
        self.continue_progress.setTextVisible(False)
        self.continue_progress.setFixedHeight(6)
        continue_layout.addWidget(self.continue_progress)
        self.continue_button = QPushButton()
        self.continue_button.setObjectName("primaryButton")
        self.continue_button.clicked.connect(self._open_continue_book)
        continue_layout.addWidget(self.continue_button, 0, Qt.AlignmentFlag.AlignLeft)
        feature_row.addWidget(self.continue_card, 3)

        overview_card = QFrame()
        overview_card.setObjectName("overviewCard")
        overview_layout = QVBoxLayout(overview_card)
        overview_layout.setContentsMargins(18, 17, 18, 17)
        self.overview_heading = QLabel()
        self.overview_heading.setObjectName("cardHeading")
        overview_layout.addWidget(self.overview_heading)
        self.overview_count = QLabel()
        self.overview_count.setObjectName("overviewCount")
        overview_layout.addWidget(self.overview_count)
        self.overview_detail = QLabel()
        self.overview_detail.setObjectName("dashboardSubtitle")
        self.overview_detail.setWordWrap(True)
        overview_layout.addWidget(self.overview_detail)
        overview_layout.addStretch()
        feature_row.addWidget(overview_card, 2)
        layout.addLayout(feature_row)

        books_header = QHBoxLayout()
        self.dashboard_books_heading = QLabel()
        self.dashboard_books_heading.setObjectName("cardHeading")
        books_header.addWidget(self.dashboard_books_heading)
        books_header.addStretch()
        self.dashboard_books_count = QLabel()
        self.dashboard_books_count.setObjectName("dashboardSubtitle")
        books_header.addWidget(self.dashboard_books_count)
        layout.addLayout(books_header)

        self.dashboard_grid = QGridLayout()
        self.dashboard_grid.setContentsMargins(0, 0, 0, 0)
        self.dashboard_grid.setHorizontalSpacing(12)
        self.dashboard_grid.setVerticalSpacing(12)
        layout.addLayout(self.dashboard_grid)
        self.dashboard_empty = QLabel()
        self.dashboard_empty.setObjectName("emptyState")
        self.dashboard_empty.setAlignment(Qt.AlignmentFlag.AlignCenter)
        self.dashboard_empty.setWordWrap(True)
        layout.addWidget(self.dashboard_empty)
        layout.addStretch()

        scroll_area.setWidget(page)
        return scroll_area

    def _retranslate_dashboard(self) -> None:
        self.dashboard_eyebrow.setText(self._tr("welcome_eyebrow"))
        self.dashboard_title.setText(self._tr("welcome_title"))
        self.dashboard_subtitle.setText(self._tr("welcome_subtitle"))
        for key, label in self.dashboard_stat_titles.items():
            label.setText(self._tr(key))
        self.continue_kicker.setText(self._tr("continue_journey"))
        self.continue_button.setText(self._tr("continue_reading"))
        self.overview_heading.setText(self._tr("library_overview"))
        self.dashboard_books_heading.setText(self._tr("your_books"))
        self.dashboard_empty.setText(self._tr("no_books_yet"))

    def _refresh_dashboard(self, visible_books: list[Book]) -> None:
        all_books = self.store.search("", sort_by="recent")
        reading_books = [
            book for book in all_books if book.reading_status == ReadingStatus.READING
        ]
        finished_books = [
            book for book in all_books if book.reading_status == ReadingStatus.FINISHED
        ]
        formats = {book.format for book in all_books}
        self.dashboard_stats["books_in_library"].setText(str(len(all_books)))
        self.dashboard_stats["currently_reading"].setText(str(len(reading_books)))
        self.dashboard_stats["finished_books"].setText(str(len(finished_books)))
        self.dashboard_stats["formats_in_library"].setText(str(len(formats)))
        self.overview_count.setText(
            self._tr("dashboard_collection_count", count=len(self.store.list_collections()))
        )
        self.overview_detail.setText(
            self._tr("dashboard_formats_detail", count=len(formats))
        )

        continue_book = next(
            (book for book in visible_books if book.reading_status == ReadingStatus.READING),
            visible_books[0] if visible_books else None,
        )
        self._continue_book_hash = continue_book.hash if continue_book else None
        if continue_book is None:
            self.continue_title.setText(self._tr("no_current_book"))
            self.continue_author.clear()
            self.continue_progress.setValue(0)
            self.continue_button.setEnabled(False)
        else:
            self.continue_title.setText(continue_book.title)
            self.continue_author.setText(
                f"{continue_book.author or self._tr('unknown_author')}  ·  "
                f"{continue_book.format}  ·  "
                f"{self._tr('book_progress', progress=continue_book.progress)}"
            )
            self.continue_progress.setValue(round(continue_book.progress * 100))
            self.continue_button.setEnabled(True)

        while self.dashboard_grid.count():
            item = self.dashboard_grid.takeAt(0)
            widget = item.widget()
            if widget is not None:
                widget.deleteLater()
        columns = 3
        for index, book in enumerate(visible_books[:12]):
            if (
                book.format.upper() in {"EPUB", "PDF"}
                and book.hash not in self._cover_attempted
                and (book.cover_path is None or not Path(book.cover_path).is_file())
            ):
                self._cover_attempted.add(book.hash)
                cover_path = extract_cover(
                    Path(book.file_path), self.library_root, book.hash
                )
                if cover_path is not None:
                    self.store.set_book_cover(book.hash, cover_path)
                    book.cover_path = cover_path
            card = QPushButton(
                f"{book.format.upper()}   ·   {self._tr(book.reading_status.value)}\n\n"
                f"{book.title}\n{book.author or self._tr('unknown_author')}\n"
                f"{self._tr('book_progress', progress=book.progress)}"
            )
            if book.cover_path:
                cover = QPixmap(book.cover_path)
                if not cover.isNull():
                    card.setIcon(
                        QIcon(
                            cover.scaled(
                                QSize(72, 105),
                                Qt.AspectRatioMode.KeepAspectRatio,
                                Qt.TransformationMode.SmoothTransformation,
                            )
                        )
                    )
                    card.setIconSize(QSize(72, 105))
            card.setObjectName("bookCard")
            card.setMinimumHeight(142)
            card.setMinimumWidth(150)
            card.setSizePolicy(QSizePolicy.Policy.Expanding, QSizePolicy.Policy.Fixed)
            card.setAccessibleName(
                f"{book.title}, {book.author or self._tr('unknown_author')}"
            )
            card.setAccessibleDescription(
                f"{book.format}, {self._tr(book.reading_status.value)}, "
                f"{self._tr('book_progress', progress=book.progress)}"
            )
            card.clicked.connect(
                lambda _checked=False, book_hash=book.hash: self._open_book_by_hash(
                    book_hash
                )
            )
            self.dashboard_grid.addWidget(card, index // columns, index % columns)
        self.dashboard_books_count.setText(
            self._tr("dashboard_book_count", count=len(visible_books))
        )
        self.dashboard_empty.setVisible(not visible_books)

    def _open_book_by_hash(self, book_hash: str | None) -> None:
        if book_hash is None:
            return
        for index in range(self.library_list.count()):
            item = self.library_list.item(index)
            if item.data(Qt.ItemDataRole.UserRole) == book_hash:
                self.library_list.setCurrentItem(item)
                return

    def _open_continue_book(self) -> None:
        self._open_book_by_hash(self._continue_book_hash)

    def _return_to_dashboard(self) -> None:
        self._stop_speech()
        self._progress_timer.stop()
        self._persist_progress()
        self.current_hash = None
        self._sections = []
        self._speech_segments = []
        self.reader.clear()
        self.library_list.blockSignals(True)
        self.library_list.setCurrentRow(-1)
        self.library_list.blockSignals(False)
        self.book_title.setText(self._tr("select_book"))
        self.workspace_stack.setCurrentWidget(self.dashboard_page)
        self._set_accessibility_metadata()

    def _create_speech_engine(self) -> None:
        engines = QTextToSpeech.availableEngines()
        engine = next((name for name in ("sapi", "winrt") if name in engines), None)
        if engine is None:
            return
        self.native_speech = QTextToSpeech(engine, self)
        self.native_speech.stateChanged.connect(self._native_speech_state_changed)
        self.native_speech.sayingWord.connect(self._native_word_spoken)
        self.native_speech.errorOccurred.connect(self._native_speech_error)

    def _retranslate_ui(self) -> None:
        direction = (
            Qt.LayoutDirection.RightToLeft
            if self.interface_language == "ar"
            else Qt.LayoutDirection.LeftToRight
        )
        self.setLayoutDirection(direction)
        self.language_label.setText(self._tr("interface_language"))
        self.library_heading.setText(self._tr("library"))
        self.search.setPlaceholderText(self._tr("search"))
        self.import_button.setText(self._tr("import_books"))
        self.edit_button.setText(self._tr("edit_details"))
        self.back_button.setText(self._tr("back_to_library"))
        self.book_title.setText(
            self._tr("select_book") if self.current_hash is None else self.book_title.text()
        )
        self.previous_page_button.setText("‹")
        self.previous_page_button.setToolTip(self._tr("previous_page"))
        self.next_page_button.setText("›")
        self.next_page_button.setToolTip(self._tr("next_page"))
        self.view_mode_button.setText(
            self._tr("scroll_view" if self._page_view else "page_view")
        )
        self.view_mode_button.setToolTip(
            self._tr("scroll_view" if self._page_view else "page_view")
        )
        self.zoom_out_button.setToolTip(self._tr("decrease_text"))
        self.zoom_in_button.setToolTip(self._tr("increase_text"))
        self.layout_button.setToolTip(self._tr("width_comfortable"))
        self.reader_theme_button.setText(self._tr(f"reader_theme_{self._reader_theme}"))
        self.reader_theme_button.setToolTip(self._tr("cycle_reader_theme"))
        self.bookmark_button.setText(self._tr("bookmark"))
        self.highlight_button.setText(self._tr("highlight"))
        self.note_button.setText(self._tr("note"))
        self.annotations_button.setText(self._tr("annotations"))
        self.theme_button.setText("☼" if self._dark_theme else "☾")
        self.theme_button.setToolTip(self._tr("toggle_theme"))

        selected_status = self.status_filter.currentData()
        self.status_filter.blockSignals(True)
        self.status_filter.clear()
        self.status_filter.addItem(self._tr("all_statuses"), None)
        for status in ReadingStatus:
            self.status_filter.addItem(self._tr(status.value), status)
        self.status_filter.setCurrentIndex(
            max(0, self.status_filter.findData(selected_status))
        )
        self.status_filter.blockSignals(False)

        selected_sort = self.sort_order.currentData()
        self.sort_order.blockSignals(True)
        self.sort_order.clear()
        for key in ("title", "author", "recent", "progress"):
            self.sort_order.addItem(self._tr(f"sort_{key}"), key)
        self.sort_order.setCurrentIndex(max(0, self.sort_order.findData(selected_sort)))
        self.sort_order.blockSignals(False)

        selected_backend = self.speech_backend_combo.currentData()
        self.speech_backend_combo.blockSignals(True)
        self.speech_backend_combo.setItemText(0, self._tr("windows_engine"))
        self.speech_backend_combo.setItemText(1, self._tr("piper_engine"))
        self.speech_backend_combo.setCurrentIndex(
            max(0, self.speech_backend_combo.findData(selected_backend))
        )
        self.speech_backend_combo.blockSignals(False)
        selected_language = self.speech_language_combo.currentData()
        self.speech_language_combo.blockSignals(True)
        for index, key in enumerate(("auto", "english", "french", "arabic")):
            self.speech_language_combo.setItemText(index, self._tr(key))
        self.speech_language_combo.setCurrentIndex(
            max(0, self.speech_language_combo.findData(selected_language))
        )
        self.speech_language_combo.blockSignals(False)
        self.speech_heading.setText(self._tr("listen"))
        self.backend_label.setText(self._tr("backend"))
        self.speech_language_label.setText(self._tr("speech_language"))
        self.voice_label.setText(self._tr("voice"))
        self.speed_label.setText(self._tr("speed"))
        self.piper_model_label.setText(self._tr("piper_model"))
        self.piper_model_button.setText(self._tr("choose_model"))
        self.speech_play_button.setText(
            self._tr("pause") if self._speech_active and not self._speech_paused
            else self._tr("play")
        )
        self.speech_stop_button.setText(self._tr("stop"))
        self.speed_value.setText(
            self._tr("tts_speed_value", speed=self._speech_rate / 10)
        )
        self._apply_reader_layout()
        self._retranslate_menus()
        self._refresh_speech_controls()
        self._refresh_collections()
        self._retranslate_dashboard()
        self._set_accessibility_metadata()
        self._update_page_status()

    def _set_accessibility_metadata(self) -> None:
        controls = (
            (self.interface_language_combo, "interface_language", "interface_language"),
            (self.search, "search", "search"),
            (self.collection_filter, "collection", "collection"),
            (self.status_filter, "all_statuses", "all_statuses"),
            (self.sort_order, "sort_title", "sort_title"),
            (self.library_list, "library", "library"),
            (self.import_button, "import_books", "import_books"),
            (self.edit_button, "edit_details", "edit_details"),
            (self.back_button, "back_to_library", "back_to_library"),
            (self.section_selector, "section_selector", "section_selector_description"),
            (self.previous_page_button, "previous_page", "previous_page"),
            (self.next_page_button, "next_page", "next_page"),
            (self.view_mode_button, "view_mode", "view_mode_description"),
            (self.zoom_out_button, "decrease_text", "decrease_text"),
            (self.zoom_in_button, "increase_text", "increase_text"),
            (self.layout_button, "reader_layout", "reader_layout"),
            (self.reader_theme_button, "reader_theme", "cycle_reader_theme"),
            (self.bookmark_button, "bookmark", "bookmark"),
            (self.highlight_button, "highlight", "highlight"),
            (self.note_button, "note", "note"),
            (self.annotations_button, "annotations", "annotations"),
            (self.speech_backend_combo, "backend", "backend"),
            (self.speech_language_combo, "speech_language", "speech_language"),
            (self.voice_combo, "voice", "voice"),
            (self.speed_slider, "speed", "speed"),
            (self.piper_model_edit, "piper_model", "piper_model"),
            (self.piper_model_button, "choose_model", "choose_model"),
            (self.speech_play_button, "listen", "listen"),
            (self.speech_stop_button, "stop", "stop"),
            (self.theme_button, "toggle_theme", "toggle_theme"),
            (self.page_status_label, "page_status_name", "page_status_description"),
            (self.progress_label, "reading_progress", "reading_progress"),
        )
        for widget, name_key, description_key in controls:
            widget.setAccessibleName(self._tr(name_key))
            widget.setAccessibleDescription(self._tr(description_key))
        self.reader.setAccessibleName(
            self.book_title.text()
            if self.current_hash is not None
            else self._tr("select_book")
        )
        self.reader.setAccessibleDescription(
            self._tr("page_instructions" if self._page_view else "scroll_instructions")
        )

    def _announce_accessible(self, message: str) -> None:
        event = QAccessibleAnnouncementEvent(self.reader, message)
        event.setPoliteness(QAccessible.AnnouncementPoliteness.Polite)
        QAccessible.updateAccessibility(event)

    def _retranslate_menus(self) -> None:
        self.file_menu.setTitle(self._tr("file_menu"))
        self.library_menu.setTitle(self._tr("library_menu"))
        self.reader_menu.setTitle(self._tr("reader_menu"))
        self.view_menu.setTitle(self._tr("view_menu"))
        for action, key in (
            (self.import_action, "import_action"),
            (self.edit_action, "edit_action"),
            (self.create_collection_action, "create_collection_action"),
            (self.add_to_collection_action, "add_collection_action"),
            (self.remove_collection_action, "remove_collection_action"),
            (self.remove_action, "remove_action"),
            (self.add_bookmark_action, "add_bookmark_action"),
            (self.highlight_action, "highlight_action"),
            (self.add_note_action, "add_note_action"),
            (self.show_annotations_action, "show_annotations_action"),
            (self.theme_action, "toggle_theme"),
            (self.smaller_action, "decrease_text"),
            (self.larger_action, "increase_text"),
            (self.view_mode_action, "toggle_view_mode"),
            (self.fullscreen_action, "toggle_fullscreen"),
        ):
            action.setText(self._tr(key))

    def _change_interface_language(self, index: int) -> None:
        language = self.interface_language_combo.itemData(index)
        if language not in {"ar", "fr", "en"} or language == self.interface_language:
            return
        self.interface_language = language
        self.settings.setValue("interfaceLanguage", language)
        self._retranslate_ui()
        if self.current_hash is not None:
            self.refresh_library()

    def _speech_language_changed(self, _index: int) -> None:
        del _index
        self._speech_language = str(self.speech_language_combo.currentData())
        self.settings.setValue("speechLanguage", self._speech_language)
        self._refresh_speech_controls()

    def _speech_backend_changed(self, _index: int) -> None:
        del _index
        self.settings.setValue("speechBackend", self.speech_backend_combo.currentData())
        self._refresh_speech_controls()

    def _speech_speed_changed(self, value: int) -> None:
        self._speech_rate = value
        self.settings.setValue("speechRate", value)
        self.speed_value.setText(self._tr("tts_speed_value", speed=value / 10))
        if self.native_speech is not None and not self._speech_active:
            self.native_speech.setRate((value - 10) / 10)

    def _create_menu(self) -> None:
        self.file_menu = self.menuBar().addMenu("")
        self.import_action = QAction(self)
        self.import_action.triggered.connect(self.import_books)
        self.file_menu.addAction(self.import_action)

        self.library_menu = self.menuBar().addMenu("")
        self.edit_action = QAction(self)
        self.edit_action.triggered.connect(self.edit_selected_metadata)
        self.library_menu.addAction(self.edit_action)
        self.create_collection_action = QAction(self)
        self.create_collection_action.triggered.connect(self.create_collection)
        self.library_menu.addAction(self.create_collection_action)
        self.add_to_collection_action = QAction(self)
        self.add_to_collection_action.triggered.connect(self.add_selected_to_collection)
        self.library_menu.addAction(self.add_to_collection_action)
        self.remove_collection_action = QAction(self)
        self.remove_collection_action.triggered.connect(self.remove_selected_from_collection)
        self.library_menu.addAction(self.remove_collection_action)
        self.library_menu.addSeparator()
        self.remove_action = QAction(self)
        self.remove_action.triggered.connect(self.remove_selected)
        self.library_menu.addAction(self.remove_action)

        self.reader_menu = self.menuBar().addMenu("")
        for name, callback in (
            ("add_bookmark_action", self.add_bookmark),
            ("highlight_action", self.add_highlight),
            ("add_note_action", self.add_note),
            ("show_annotations_action", self.show_annotations),
        ):
            action = QAction(self)
            action.triggered.connect(callback)
            setattr(self, name.replace("_action", "_action"), action)
            self.reader_menu.addAction(action)

        self.view_menu = self.menuBar().addMenu("")
        self.view_mode_action = QAction(self)
        self.view_mode_action.setShortcut("Ctrl+Alt+P")
        self.view_mode_action.triggered.connect(self._toggle_page_view)
        self.view_menu.addAction(self.view_mode_action)
        self.fullscreen_action = QAction(self)
        self.fullscreen_action.setCheckable(True)
        self.fullscreen_action.setShortcut("F11")
        self.fullscreen_action.triggered.connect(self._toggle_fullscreen)
        self.view_menu.addAction(self.fullscreen_action)
        self.view_menu.addSeparator()
        self.theme_action = QAction(self)
        self.theme_action.triggered.connect(self.toggle_theme)
        self.view_menu.addAction(self.theme_action)
        self.smaller_action = QAction(self)
        self.smaller_action.setShortcut("Ctrl+-")
        self.smaller_action.triggered.connect(lambda: self._change_zoom(-1))
        self.view_menu.addAction(self.smaller_action)
        self.larger_action = QAction(self)
        self.larger_action.setShortcut("Ctrl+=")
        self.larger_action.triggered.connect(lambda: self._change_zoom(1))
        self.view_menu.addAction(self.larger_action)

    def _apply_theme(self) -> None:
        if self._dark_theme:
            colors = {
                "window": "#101613",
                "sidebar": "#131b17",
                "surface": "#18211c",
                "panel": "#1d2922",
                "panel_alt": "#243129",
                "text": "#edf2ea",
                "muted": "#95a397",
                "border": "#29352c",
                "accent": "#b4dc83",
                "accent_hover": "#d0ed9e",
                "accent_ink": "#1a2915",
            }
        else:
            colors = {
                "window": "#f2f1e9",
                "sidebar": "#e9eee7",
                "surface": "#ffffff",
                "panel": "#ffffff",
                "panel_alt": "#edf2eb",
                "text": "#27332b",
                "muted": "#647269",
                "border": "#d9e1d8",
                "accent": "#55753c",
                "accent_hover": "#3e5e2c",
                "accent_ink": "#ffffff",
            }
        app = QApplication.instance()
        if app is not None:
            palette = app.palette()
            palette.setColor(QPalette.ColorRole.Window, QColor(colors["window"]))
            palette.setColor(QPalette.ColorRole.Base, QColor(colors["panel"]))
            palette.setColor(QPalette.ColorRole.AlternateBase, QColor(colors["surface"]))
            palette.setColor(QPalette.ColorRole.Text, QColor(colors["text"]))
            palette.setColor(QPalette.ColorRole.WindowText, QColor(colors["text"]))
            palette.setColor(QPalette.ColorRole.Button, QColor(colors["surface"]))
            palette.setColor(QPalette.ColorRole.ButtonText, QColor(colors["text"]))
            palette.setColor(QPalette.ColorRole.Highlight, QColor(colors["accent"]))
            palette.setColor(QPalette.ColorRole.HighlightedText, QColor(colors["accent_ink"]))
            app.setPalette(palette)
        reader_palette = {
            "warm": ("#f4f0e7", "#30312c"),
            "soft": ("#e8dfca", "#38342c"),
            "night": ("#242b26", "#dce5d9"),
        }
        reader_color, reader_text = reader_palette[self._reader_theme]
        self.setStyleSheet(
            f"""
            QMainWindow, QWidget {{ background: {colors['window']}; color: {colors['text']}; }}
            QWidget#topbar {{ background: {colors['sidebar']}; border-bottom: 1px solid {colors['border']}; }}
            QWidget#sidebar {{ background: {colors['sidebar']}; border-right: 1px solid {colors['border']}; }}
            QWidget#readerPanel, QWidget#dashboardPage {{ background: {colors['window']}; }}
            QMenuBar, QMenu {{ background: {colors['sidebar']}; color: {colors['text']}; }}
            QMenuBar::item:selected, QMenu::item:selected {{ background: {colors['accent']}; color: {colors['accent_ink']}; }}
            QLineEdit, QListWidget, QTextBrowser, QComboBox {{
                background: {colors['surface']}; color: {colors['text']};
                border: 1px solid {colors['border']}; border-radius: 10px; padding: 8px 10px;
            }}
            QLineEdit#librarySearch {{ background: {colors['surface']}; min-height: 20px; }}
            QListWidget#libraryList {{ background: transparent; border: 0; padding: 0; }}
            QListWidget::item {{ background: {colors['surface']}; border: 1px solid {colors['border']}; padding: 13px 11px; margin: 3px 1px; border-radius: 11px; }}
            QListWidget::item:selected {{ background: {colors['panel_alt']}; color: {colors['accent']}; border: 1px solid {colors['accent']}; }}
            QListWidget::item:hover {{ background: {colors['panel_alt']}; }}
            QTextBrowser#reader {{ background: {reader_color}; color: {reader_text}; border: 1px solid {colors['border']}; border-radius: 15px; padding: 24px; }}
            QPushButton {{
                background: {colors['surface']}; color: {colors['text']};
                border: 1px solid {colors['border']}; border-radius: 10px; padding: 9px 12px;
            }}
            QPushButton:hover {{ border-color: {colors['accent']}; color: {colors['accent_hover']}; }}
            QPushButton#primaryButton {{ background: {colors['accent']}; color: {colors['accent_ink']}; border: 0; font-weight: 700; }}
            QPushButton#primaryButton:hover {{ background: {colors['accent_hover']}; color: {colors['accent_ink']}; }}
            QPushButton#bookCard {{ text-align: left; background: {colors['surface']}; border: 1px solid {colors['border']}; border-radius: 13px; padding: 15px; font-size: 12px; }}
            QPushButton#bookCard:hover {{ background: {colors['panel']}; border-color: {colors['accent']}; color: {colors['text']}; }}
            QPushButton#speechPlayButton {{ background: {colors['accent']}; color: {colors['accent_ink']}; font-weight: 700; }}
            QPushButton#speechPlayButton:hover {{ background: {colors['accent_hover']}; color: {colors['accent_ink']}; }}
            QLabel#brandMark {{ background: {colors['accent']}; color: {colors['accent_ink']}; border-radius: 10px; font-size: 17px; font-weight: 800; min-width: 34px; min-height: 34px; qproperty-alignment: AlignCenter; }}
            QLabel#brand {{ color: {colors['text']}; font-size: 18px; font-weight: 800; }}
            QLabel#sectionTitle {{ font-size: 17px; font-weight: 700; }}
            QLabel#bookTitle {{ font-size: 17px; font-weight: 700; }}
            QLabel#dashboardEyebrow {{ color: {colors['accent']}; font-size: 10px; font-weight: 700; letter-spacing: 1.5px; }}
            QLabel#dashboardTitle {{ color: {colors['text']}; font-size: 28px; font-weight: 800; }}
            QLabel#dashboardSubtitle {{ color: {colors['muted']}; font-size: 12px; }}
            QLabel#statTitle {{ color: {colors['muted']}; font-size: 11px; }}
            QLabel#statValue {{ color: {colors['text']}; font-size: 24px; font-weight: 700; }}
            QLabel#cardHeading {{ color: {colors['text']}; font-size: 15px; font-weight: 700; }}
            QLabel#continueKicker {{ color: {colors['accent']}; font-size: 10px; font-weight: 700; letter-spacing: 1px; }}
            QLabel#continueTitle {{ color: {colors['text']}; font-size: 20px; font-weight: 700; }}
            QLabel#continueAuthor {{ color: {colors['muted']}; font-size: 11px; }}
            QLabel#overviewCount {{ color: {colors['accent']}; font-size: 22px; font-weight: 700; }}
            QLabel#emptyState {{ color: {colors['muted']}; padding: 26px; }}
            QFrame#statCard, QFrame#overviewCard {{ background: {colors['surface']}; border: 1px solid {colors['border']}; border-radius: 14px; }}
            QFrame#continueCard {{ background: qlineargradient(x1:0, y1:0, x2:1, y2:1, stop:0 {colors['panel_alt']}, stop:1 {colors['surface']}); border: 1px solid {colors['border']}; border-radius: 16px; }}
            QProgressBar {{ background: {colors['panel_alt']}; border: 0; border-radius: 3px; }}
            QProgressBar::chunk {{ background: {colors['accent']}; border-radius: 3px; }}
            QFrame#speechPanel {{ background: {colors['surface']}; border: 1px solid {colors['border']}; border-radius: 14px; }}
            QLabel#speechHeading {{ color: {colors['accent']}; font-weight: 700; }}
            QLabel#speechStatus {{ color: {colors['muted']}; }}
            QSplitter::handle {{ background: {colors['border']}; width: 1px; }}
            QScrollBar:vertical {{ background: transparent; width: 9px; margin: 2px; }}
            QScrollBar::handle:vertical {{ background: {colors['border']}; border-radius: 4px; min-height: 25px; }}
            QScrollBar::handle:vertical:hover {{ background: {colors['muted']}; }}
            QScrollBar::add-line:vertical, QScrollBar::sub-line:vertical {{ height: 0; }}
            """
        )
        font_size = 18 + self._zoom * 2
        text_direction = "rtl" if self._book_language == "ar" else "ltr"
        text_alignment = "right" if text_direction == "rtl" else "left"
        self.reader.document().setDefaultStyleSheet(
            f"body {{ color: {reader_text}; background: {reader_color}; "
            f"font-family: Georgia, serif; font-size: {font_size}px; "
            f"line-height: 1.9; direction: {text_direction}; text-align: {text_alignment}; }}"
            "p { margin: 0 0 1.1em; } h1, h2, h3 { line-height: 1.3; } img { max-width: 100%; }"
        )
        self._apply_reader_direction()

    def toggle_theme(self) -> None:
        self._dark_theme = not self._dark_theme
        self.settings.setValue("darkTheme", self._dark_theme)
        self._apply_theme()

    def _toggle_fullscreen(self) -> None:
        if self.isFullScreen():
            self.showNormal()
        else:
            self.showFullScreen()
        self.fullscreen_action.setChecked(self.isFullScreen())

    def _change_zoom(self, amount: int) -> None:
        updated = max(0, min(8, self._zoom + amount))
        if updated == self._zoom:
            return
        self._zoom = updated
        self.settings.setValue("readerZoom", self._zoom)
        self._apply_theme()

    def _cycle_layout(self) -> None:
        self._layout_mode = (self._layout_mode + 1) % 3
        self.settings.setValue("readerLayout", self._layout_mode)
        self._apply_reader_layout()

    def _cycle_reader_theme(self) -> None:
        themes = ("warm", "soft", "night")
        self._reader_theme = themes[(themes.index(self._reader_theme) + 1) % len(themes)]
        self.settings.setValue("readerTheme", self._reader_theme)
        self.reader_theme_button.setText(
            self._tr(f"reader_theme_{self._reader_theme}")
        )
        self._apply_theme()

    def _apply_reader_layout(self) -> None:
        labels = (
            self._tr("width_comfortable"),
            self._tr("width_wide"),
            self._tr("width_full"),
        )
        self.reader.setMaximumWidth((780, 1080, 16777215)[self._layout_mode])
        self.layout_button.setText(labels[self._layout_mode])
        self._update_page_status()

    def _toggle_page_view(self, *_args: object) -> None:
        self._set_page_view(not self._page_view)

    def _set_page_view(self, enabled: bool) -> None:
        if self._page_view == enabled:
            self.view_mode_button.setChecked(enabled)
            return
        self._page_view = enabled
        self.settings.setValue("pageView", enabled)
        self.view_mode_button.setChecked(enabled)
        self.reader.set_page_mode(enabled)
        self.reader.setVerticalScrollBarPolicy(
            Qt.ScrollBarPolicy.ScrollBarAlwaysOff
            if enabled
            else Qt.ScrollBarPolicy.ScrollBarAsNeeded
        )
        self.view_mode_button.setText(
            self._tr("scroll_view" if enabled else "page_view")
        )
        self.view_mode_button.setToolTip(
            self._tr("scroll_view" if enabled else "page_view")
        )
        self._set_accessibility_metadata()
        self._last_announced_page = None
        if enabled:
            page_step = max(1, self.reader.viewport().height())
            scrollbar = self.reader.verticalScrollBar()
            scrollbar.setPageStep(page_step)
            scrollbar.setValue(round(scrollbar.value() / page_step) * page_step)
        self._update_page_status()
        self._announce_accessible(
            self._tr("page_view" if enabled else "scroll_view")
        )

    def _turn_page(self, direction: int) -> None:
        if not self._page_view or self.current_hash is None or direction == 0:
            return
        page_step = max(1, self.reader.viewport().height())
        scrollbar = self.reader.verticalScrollBar()
        scrollbar.setPageStep(page_step)
        target = scrollbar.value() + (page_step if direction > 0 else -page_step)
        scrollbar.setValue(max(0, min(target, scrollbar.maximum())))
        self._update_page_status(announce=True)

    def _update_page_status(self, announce: bool = False) -> None:
        if not hasattr(self, "page_status_label"):
            return
        page_mode = self._page_view
        self.page_status_label.setVisible(page_mode)
        self.previous_page_button.setVisible(page_mode)
        self.next_page_button.setVisible(page_mode)
        has_book = self.current_hash is not None
        self.previous_page_button.setEnabled(page_mode and has_book)
        self.next_page_button.setEnabled(page_mode and has_book)
        if not page_mode or not has_book:
            self.page_status_label.clear()
            self._last_announced_page = None
            return

        page_step = max(1, self.reader.viewport().height())
        scrollbar = self.reader.verticalScrollBar()
        scrollbar.setPageStep(page_step)
        total_pages = max(1, (scrollbar.maximum() + page_step) // page_step)
        page = min(total_pages, scrollbar.value() // page_step + 1)
        self.previous_page_button.setEnabled(page > 1)
        self.next_page_button.setEnabled(page < total_pages)
        self.page_status_label.setText(
            self._tr("page_status", page=page, total=total_pages)
        )
        page_marker = (self.current_hash, page)
        if announce and page_marker != self._last_announced_page:
            self._announce_accessible(
                self._tr("page_status", page=page, total=total_pages)
            )
        self._last_announced_page = page_marker

    def _apply_reader_direction(self) -> None:
        direction = (
            Qt.LayoutDirection.RightToLeft
            if self._book_language == "ar"
            else Qt.LayoutDirection.LeftToRight
        )
        self.reader.setLayoutDirection(direction)
        text_option = self.reader.document().defaultTextOption()
        text_option.setTextDirection(direction)
        self.reader.document().setDefaultTextOption(text_option)

    def _detect_text_language(self, text: str) -> str:
        if not text:
            return "en"
        arabic_count = sum("\u0600" <= char <= "\u06ff" for char in text)
        if arabic_count / len(text) > 0.02:
            return "ar"
        french_chars = sum(char in "àâçéèêëîïôùûüÿœæÀÂÇÉÈÊËÎÏÔÙÛÜŸŒÆ" for char in text)
        if french_chars >= 2:
            return "fr"
        return "en"

    def _resolve_speech_language(self) -> str:
        selected = str(self.speech_language_combo.currentData() or "auto")
        if selected != "auto":
            return selected
        text = self.reader.toPlainText()
        return self._detect_text_language(text)

    def _language_label(self, language: str) -> str:
        return self._tr(
            {"ar": "arabic", "fr": "french", "en": "english"}.get(language, "english")
        )

    def _refresh_speech_controls(self) -> None:
        backend = str(self.speech_backend_combo.currentData() or "windows")
        self.piper_model_row.setVisible(backend == "piper")
        self.voice_combo.setVisible(backend == "windows")
        self.voice_label.setVisible(backend == "windows")
        self.voice_combo.blockSignals(True)
        self.voice_combo.clear()

        if backend == "windows":
            language = self._resolve_speech_language()
            voices = (
                self.native_speech.availableVoices()
                if self.native_speech is not None
                else []
            )
            matching_voices = [
                voice
                for voice in voices
                if (
                    voice.locale()
                    .name()
                    .lower()
                    .replace("-", "_")
                    .split("_")[0]
                    == language
                )
            ]
            selected_voice = str(self.settings.value("nativeVoice", ""))
            for voice in matching_voices:
                locale_name = voice.locale().name()
                data = f"{locale_name}|{voice.name()}"
                self.voice_combo.addItem(f"{voice.name()} · {locale_name}", data)
            voice_index = self.voice_combo.findData(selected_voice)
            if voice_index >= 0:
                self.voice_combo.setCurrentIndex(voice_index)
            if not matching_voices:
                self.voice_combo.addItem(self._tr("no_voices"), "")
                self.voice_combo.setEnabled(False)
            else:
                self.voice_combo.setEnabled(not self._speech_active)
        else:
            self.voice_combo.setEnabled(False)
        self.voice_combo.blockSignals(False)
        self.speech_backend_combo.setEnabled(not self._speech_active)
        self.speech_language_combo.setEnabled(not self._speech_active)
        self.speed_slider.setEnabled(not self._speech_active)
        self.piper_model_edit.setEnabled(not self._speech_active)
        self.piper_model_button.setEnabled(not self._speech_active)
        self.speech_play_button.setText(
            self._tr("pause") if self._speech_active and not self._speech_paused
            else self._tr("play")
        )

    def _select_native_voice(self, index: int) -> None:
        if self.native_speech is None or index < 0:
            return
        selected = self.voice_combo.itemData(index)
        if not selected:
            return
        for voice in self.native_speech.availableVoices():
            if f"{voice.locale().name()}|{voice.name()}" == selected:
                self.native_speech.setVoice(voice)
                self.settings.setValue("nativeVoice", selected)
                return

    def _piper_model_changed(self, path_text: str) -> None:
        self._piper_model = path_text.strip()
        self.settings.setValue("piperModel", self._piper_model)

    def _choose_piper_model(self) -> None:
        path_text, _ = QFileDialog.getOpenFileName(
            self,
            self._tr("piper_model"),
            self._piper_model,
            f"{self._tr('piper_file_filter')} (*.onnx)",
        )
        if path_text:
            self.piper_model_edit.setText(path_text)

    def _create_media_player(self) -> None:
        if self._media_player is not None:
            return
        self._audio_output = QAudioOutput(self)
        self._media_player = QMediaPlayer(self)
        self._media_player.setAudioOutput(self._audio_output)
        self._media_player.mediaStatusChanged.connect(self._piper_media_status_changed)
        self._media_player.errorOccurred.connect(self._piper_media_error)

    def _refresh_collections(self) -> None:
        selected_id = self.collection_filter.currentData()
        self.collection_filter.blockSignals(True)
        self.collection_filter.clear()
        self.collection_filter.addItem(self._tr("all_books"), None)
        for collection_id, name in self.store.list_collections():
            self.collection_filter.addItem(name, collection_id)
        target_index = self.collection_filter.findData(selected_id)
        self.collection_filter.setCurrentIndex(max(0, target_index))
        self.collection_filter.blockSignals(False)

    def refresh_library(self) -> None:
        selected_hash = self.current_hash
        status_data = self.status_filter.currentData()
        status = status_data if isinstance(status_data, ReadingStatus) else None
        books = self.store.search(
            self.search.text(),
            sort_by=str(self.sort_order.currentData() or "title"),
            status=status,
            collection_id=self.collection_filter.currentData(),
        )
        self.library_list.blockSignals(True)
        self.library_list.clear()
        selected_item: QListWidgetItem | None = None
        for book in books:
            tags = f"  ·  {', '.join(book.tags)}" if book.tags else ""
            item = QListWidgetItem(
                f"{book.title}\n"
                f"{book.author or self._tr('unknown_author')}  ·  {book.format}"
                f"  ·  {book.progress:.0%}{tags}"
            )
            item.setData(Qt.ItemDataRole.UserRole, book.hash)
            item.setToolTip(f"{book.title}\n{book.author}\n{book.file_path}")
            self.library_list.addItem(item)
            if book.hash == selected_hash:
                selected_item = item
        if selected_item is not None:
            self.library_list.setCurrentItem(selected_item)
        self.library_list.blockSignals(False)
        self._refresh_dashboard(books)

    def import_books(self) -> None:
        filters = (
            f"{self._tr('book_file_filter')} "
            "(*.epub *.pdf *.mobi *.azw3 *.txt *.html *.htm *.md *.cbz *.fb2)"
        )
        paths, _ = QFileDialog.getOpenFileNames(
            self, self._tr("import_books"), "", filters
        )
        errors: list[str] = []
        duplicates: list[str] = []
        for path_text in paths:
            path = Path(path_text)
            if path.suffix.lower() not in SUPPORTED_FORMATS:
                errors.append(self._tr("unsupported_format", name=path.name))
                continue
            try:
                book, _ = import_book(path, self.library_root)
                if not self.store.upsert_book(book):
                    duplicates.append(path.name)
            except (OSError, ValueError, zipfile.BadZipFile) as exc:
                errors.append(f"{path.name}: {exc}")
            except Exception as exc:
                errors.append(f"{path.name}: {exc}")
        self.refresh_library()
        if errors:
            QMessageBox.warning(
                self, self._tr("import_error_title"), "\n".join(errors)
            )
        if duplicates:
            QMessageBox.information(
                self,
                self._tr("duplicates_title"),
                self._tr("duplicates_message", books="\n".join(duplicates)),
            )

    def open_selected(
        self,
        current: QListWidgetItem | None,
        _previous: QListWidgetItem | None = None,
    ) -> None:
        del _previous
        if current is None:
            return
        book_hash = current.data(Qt.ItemDataRole.UserRole)
        book = self.store.get_book(book_hash)
        if book is None:
            return
        self._stop_speech()
        self._progress_timer.stop()
        self._persist_progress()
        self.current_hash = book_hash
        self._loading_book = True
        try:
            self._sections = extract_document_sections(Path(book.file_path))
            self.book_title.setText(book.title)
            self._set_accessibility_metadata()
            self.section_selector.blockSignals(True)
            self.section_selector.clear()
            for index, (title, _) in enumerate(self._sections):
                self.section_selector.addItem(title, index)
            self.section_selector.blockSignals(False)
            self.reader.setHtml(render_document_sections(self._sections))
            self._book_language = self._detect_text_language(self.reader.toPlainText())
            self._speech_segments = split_speech_text(self.reader.toPlainText())
            self._apply_theme()
            self._apply_saved_highlights()
            self.progress_label.setText(f"{book.progress:.0%}")
        except Exception as exc:
            self._sections = []
            self._speech_segments = []
            self._book_language = "en"
            self.current_hash = None
            self.section_selector.clear()
            error_message = self._tr("open_error_message", error=str(exc))
            self.reader.setPlainText(error_message)
            if self.isVisible():
                QMessageBox.warning(
                    self, self._tr("open_error_title"), error_message
                )
            else:
                self.statusBar().showMessage(error_message)
        finally:
            self._loading_book = False
        if self.current_hash is None:
            self.workspace_stack.setCurrentWidget(self.dashboard_page)
            self.book_title.setText(self._tr("select_book"))
        else:
            self.workspace_stack.setCurrentWidget(self.reader_page)
        self._refresh_speech_controls()
        if self.current_hash is not None:
            self._announce_accessible(
                self._tr("book_open_announcement", title=book.title)
            )
        QTimer.singleShot(0, lambda: self._restore_progress(book_hash, book.progress))

    def _restore_progress(self, book_hash: str, progress: float) -> None:
        if self.current_hash != book_hash:
            return
        scrollbar = self.reader.verticalScrollBar()
        self._loading_book = True
        scrollbar.setValue(round(scrollbar.maximum() * progress))
        self._loading_book = False
        self.progress_label.setText(f"{progress:.0%}")
        self._update_page_status()

    def _queue_progress_save(self, value: int) -> None:
        if self.current_hash is None or self._loading_book:
            return
        scrollbar = self.reader.verticalScrollBar()
        progress = value / scrollbar.maximum() if scrollbar.maximum() else 0.0
        self.progress_label.setText(f"{progress:.0%}")
        self._update_page_status(announce=self._page_view)
        self._progress_timer.start()

    def _persist_progress(self) -> None:
        if self.current_hash is None or self._loading_book:
            return
        scrollbar = self.reader.verticalScrollBar()
        progress = scrollbar.value() / scrollbar.maximum() if scrollbar.maximum() else 0.0
        self.store.set_progress(self.current_hash, progress)

    def _current_progress(self) -> float:
        scrollbar = self.reader.verticalScrollBar()
        return scrollbar.value() / scrollbar.maximum() if scrollbar.maximum() else 0.0

    def _navigate_section(self, index: int) -> None:
        if index < 0:
            return
        self.reader.scrollToAnchor(f"section-{index}")

    def _speech_start_index(self) -> int:
        if not self._speech_segments:
            return 0
        cursor_position = self.reader.cursorForPosition(QPoint(12, 12)).position()
        for index, segment in enumerate(self._speech_segments):
            if segment.end > cursor_position:
                return index
        return len(self._speech_segments) - 1

    def _toggle_speech(self) -> None:
        if not self._speech_active:
            self._start_speech()
        elif self._speech_paused:
            self._resume_speech()
        else:
            self._pause_speech()

    def _start_speech(self) -> None:
        if self.current_hash is None:
            QMessageBox.information(self, self._tr("listen"), self._tr("tts_no_book"))
            return
        if not self._speech_segments:
            QMessageBox.information(self, self._tr("listen"), self._tr("tts_no_text"))
            return

        self._speech_token += 1
        self._speech_index = self._speech_start_index()
        self._speech_active = True
        self._speech_paused = False
        backend = str(self.speech_backend_combo.currentData() or "windows")
        self._refresh_speech_controls()

        if backend == "windows":
            language = self._resolve_speech_language()
            if self.native_speech is None:
                self._speech_failed(
                    self._speech_token,
                    self._tr("tts_no_voice", language=self._language_label(language)),
                )
                return
            voice_data = self.voice_combo.currentData()
            if not voice_data:
                self._speech_failed(
                    self._speech_token,
                    self._tr("tts_no_voice", language=self._language_label(language)),
                )
                return
            self._select_native_voice(self.voice_combo.currentIndex())
            self.native_speech.setRate((self._speech_rate - 10) / 10)
            self._speak_next_native_segment()
            return

        model_path = Path(self.piper_model_edit.text()).expanduser()
        if not str(model_path).strip() or not model_path.is_file():
            self._speech_failed(self._speech_token, self._tr("tts_choose_model"))
            return
        config_path = Path(str(model_path) + ".json")
        if not config_path.is_file():
            self._speech_failed(
                self._speech_token,
                self._tr("tts_model_pair", path=config_path),
            )
            return
        if importlib.util.find_spec("piper_tts") is None:
            self._speech_failed(self._speech_token, self._tr("tts_piper_missing"))
            return

        try:
            with config_path.open("r", encoding="utf-8") as config_file:
                model_config = json.load(config_file)
            model_language = str(model_config.get("language", {}).get("code", ""))
        except (OSError, json.JSONDecodeError, AttributeError) as exc:
            self._speech_failed(
                self._speech_token,
                self._tr("tts_failed", error=str(exc)),
            )
            return
        language = self._resolve_speech_language()
        if (
            model_language
            and model_language.replace("-", "_").split("_")[0].lower() != language
        ):
            self._speech_failed(
                self._speech_token,
                self._tr(
                    "tts_model_language",
                    model_language=model_language,
                    selected_language=self._language_label(language),
                ),
            )
            return

        segments = list(enumerate(self._speech_segments))[self._speech_index :]
        self._piper_worker = PiperQueueWorker(
            self._speech_token,
            model_path,
            segments,
            self._speech_rate / 10,
            self,
        )
        self._piper_worker.segment_available.connect(self._piper_segment_available)
        self._piper_worker.synthesis_failed.connect(self._piper_synthesis_failed)
        self._piper_worker.finished.connect(self._piper_worker_finished)
        self.speech_status.setText(self._tr("tts_buffering"))
        self._piper_worker.start()

    def _speak_next_native_segment(self) -> None:
        if not self._speech_active or self._speech_paused:
            return
        if self._speech_index >= len(self._speech_segments):
            self._finish_speech()
            return
        segment = self._speech_segments[self._speech_index]
        self._active_speech_segment = segment
        self._native_segment_pending = True
        self._highlight_speech_range(segment.start, segment.end)
        self.speech_status.setText(self._tr("tts_speaking"))
        if self.native_speech is not None:
            self.native_speech.say(segment.text)

    def _native_speech_state_changed(self, state: QTextToSpeech.State) -> None:
        if (
            state == QTextToSpeech.State.Ready
            and self._speech_active
            and not self._speech_paused
            and self._native_segment_pending
        ):
            self._native_segment_pending = False
            self._speech_index += 1
            QTimer.singleShot(0, self._speak_next_native_segment)

    def _native_word_spoken(
        self,
        _word: str,
        position: int,
        length: int,
        _boundary: int,
    ) -> None:
        del _word, _boundary
        if self._active_speech_segment is None:
            return
        start = self._active_speech_segment.start + position
        self._highlight_speech_range(start, start + length)

    def _native_speech_error(
        self, reason: QTextToSpeech.ErrorReason, error_message: str
    ) -> None:
        if self._speech_active:
            self._speech_failed(
                self._speech_token,
                error_message or f"{self._tr('tts_failed', error=reason)}",
            )

    def _pause_speech(self) -> None:
        if not self._speech_active:
            return
        self._speech_paused = True
        if self.speech_backend_combo.currentData() == "windows":
            if self.native_speech is not None:
                self.native_speech.pause()
        elif self._media_player is not None:
            self._media_player.pause()
        self.speech_status.setText(self._tr("tts_paused"))
        self._refresh_speech_controls()

    def _resume_speech(self) -> None:
        if not self._speech_active:
            return
        self._speech_paused = False
        self._refresh_speech_controls()
        if self.speech_backend_combo.currentData() == "windows":
            if self.native_speech is not None:
                self.native_speech.resume()
        elif self._media_player is not None and self._piper_audio_path is not None:
            self._media_player.play()
            self.speech_status.setText(self._tr("tts_speaking"))
        else:
            self._play_next_piper_segment()

    def _piper_segment_available(self, token: int) -> None:
        if token == self._speech_token:
            self._play_next_piper_segment()

    def _play_next_piper_segment(self) -> None:
        if not self._speech_active or self._speech_paused or self._piper_audio_path:
            return
        worker = self._piper_worker
        if worker is None:
            return
        try:
            index, audio_path = worker.audio_queue.get_nowait()
        except queue.Empty:
            if worker.isRunning():
                self.speech_status.setText(self._tr("tts_buffering"))
            else:
                self._finish_speech()
            return

        self._speech_index = index
        self._active_speech_segment = self._speech_segments[index]
        self._highlight_speech_range(
            self._active_speech_segment.start,
            self._active_speech_segment.end,
        )
        self._piper_audio_path = audio_path
        self._create_media_player()
        self._media_player.setSource(QUrl.fromLocalFile(str(audio_path)))
        self._media_player.play()
        self.speech_status.setText(self._tr("tts_speaking"))

    def _piper_media_status_changed(self, status: QMediaPlayer.MediaStatus) -> None:
        if status != QMediaPlayer.MediaStatus.EndOfMedia:
            return
        self._release_piper_audio()
        self._speech_index += 1
        self._active_speech_segment = None
        QTimer.singleShot(0, self._play_next_piper_segment)

    def _piper_media_error(
        self,
        error: QMediaPlayer.Error,
        error_message: str,
    ) -> None:
        if self._speech_active:
            self._speech_failed(
                self._speech_token,
                self._tr("tts_failed", error=error_message or error),
            )

    def _piper_synthesis_failed(self, token: int, error_message: str) -> None:
        if token == self._speech_token:
            self._speech_failed(
                token,
                self._tr("tts_failed", error=error_message),
            )

    def _piper_worker_finished(self) -> None:
        if self._speech_active and not self._speech_paused:
            self._play_next_piper_segment()

    def _release_piper_audio(self) -> None:
        if self._media_player is not None:
            self._media_player.stop()
            self._media_player.setSource(QUrl())
        audio_path = self._piper_audio_path
        self._piper_audio_path = None
        if audio_path is not None:
            QTimer.singleShot(250, lambda path=audio_path: path.unlink(missing_ok=True))

    def _highlight_speech_range(self, start: int, end: int) -> None:
        character_count = self.reader.document().characterCount()
        start = max(0, min(start, character_count - 1))
        end = max(start, min(end, character_count - 1))
        if end <= start:
            return
        cursor = QTextCursor(self.reader.document())
        cursor.setPosition(start)
        cursor.setPosition(end, QTextCursor.MoveMode.KeepAnchor)
        selection = QTextBrowser.ExtraSelection()
        selection.cursor = cursor
        char_format = QTextCharFormat()
        char_format.setBackground(QColor("#e8a13c" if not self._dark_theme else "#f0b45c"))
        selection.format = char_format
        self.reader.setExtraSelections([selection])
        self.reader.ensureCursorVisible()

    def _clear_speech_highlight(self) -> None:
        self.reader.setExtraSelections([])

    def _finish_speech(self) -> None:
        self._speech_active = False
        self._speech_paused = False
        self._native_segment_pending = False
        self._active_speech_segment = None
        self._clear_speech_highlight()
        self.speech_status.setText(self._tr("tts_finished"))
        self._refresh_speech_controls()

    def _speech_failed(self, token: int, message: str) -> None:
        if token != self._speech_token:
            return
        self._stop_speech()
        self.speech_status.setText(message)
        QMessageBox.warning(self, self._tr("listen"), message)

    def _stop_speech(self) -> None:
        self._speech_token += 1
        self._speech_active = False
        self._speech_paused = False
        self._native_segment_pending = False
        self._active_speech_segment = None
        if self.native_speech is not None:
            self.native_speech.stop()
        self._release_piper_audio()
        worker = self._piper_worker
        self._piper_worker = None
        if worker is not None:
            worker.cancel()
            if worker.isRunning():
                worker.wait()
            while not worker.audio_queue.empty():
                try:
                    _, pending_path = worker.audio_queue.get_nowait()
                    pending_path.unlink(missing_ok=True)
                except queue.Empty:
                    break
            worker.deleteLater()
        self._clear_speech_highlight()
        self.speech_status.clear()
        self._refresh_speech_controls()

    def _apply_saved_highlights(self) -> None:
        for annotation in self.store.list_annotations(self.current_hash or ""):
            if annotation.kind != AnnotationKind.HIGHLIGHT or not annotation.location:
                continue
            try:
                location = json.loads(annotation.location)
                start = int(location["cursor"])
                length = int(location["length"])
            except (ValueError, KeyError, TypeError, json.JSONDecodeError):
                continue
            if start < 0 or length <= 0 or start + length > self.reader.document().characterCount():
                continue
            cursor = QTextCursor(self.reader.document())
            cursor.setPosition(start)
            cursor.setPosition(start + length, QTextCursor.MoveMode.KeepAnchor)
            char_format = QTextCharFormat()
            char_format.setBackground(QColor(annotation.color or "#facc15"))
            cursor.mergeCharFormat(char_format)

    def _require_current_book(self) -> str | None:
        if self.current_hash is None:
            QMessageBox.information(
                self, self._tr("no_book_title"), self._tr("no_book_message")
            )
        return self.current_hash

    def add_bookmark(self) -> None:
        book_hash = self._require_current_book()
        if book_hash is None:
            return
        progress = self._current_progress()
        self.store.add_annotation(
            book_hash,
            AnnotationKind.BOOKMARK,
            self._tr("bookmark_at", progress=progress),
            json.dumps({"progress": progress}),
        )
        self.statusBar().showMessage(self._tr("bookmark_saved"), 2500)

    def add_highlight(self) -> None:
        book_hash = self._require_current_book()
        if book_hash is None:
            return
        cursor = self.reader.textCursor()
        selected_text = cursor.selectedText().replace("\u2029", "\n").strip()
        if not selected_text:
            QMessageBox.information(
                self,
                self._tr("select_text_title"),
                self._tr("select_text_message"),
            )
            return
        location = json.dumps(
            {
                "progress": self._current_progress(),
                "cursor": cursor.selectionStart(),
                "length": cursor.selectionEnd() - cursor.selectionStart(),
            }
        )
        self.store.add_annotation(
            book_hash,
            AnnotationKind.HIGHLIGHT,
            selected_text,
            location,
            "#facc15",
        )
        char_format = QTextCharFormat()
        char_format.setBackground(QColor("#facc15"))
        cursor.mergeCharFormat(char_format)
        self.statusBar().showMessage(self._tr("highlight_saved"), 2500)

    def add_note(self) -> None:
        book_hash = self._require_current_book()
        if book_hash is None:
            return
        note, accepted = QInputDialog.getMultiLineText(
            self, self._tr("note_title"), self._tr("note_prompt"), ""
        )
        if not accepted or not note.strip():
            return
        self.store.add_annotation(
            book_hash,
            AnnotationKind.NOTE,
            note.strip(),
            json.dumps({"progress": self._current_progress()}),
        )
        self.statusBar().showMessage(self._tr("note_saved"), 2500)

    def show_annotations(self) -> None:
        book_hash = self._require_current_book()
        if book_hash is None:
            return
        annotations = self.store.list_annotations(book_hash)
        dialog = QDialog(self)
        dialog.setWindowTitle(self._tr("annotations_title"))
        dialog.resize(520, 360)
        layout = QVBoxLayout(dialog)
        annotation_list = QListWidget()
        for annotation in annotations:
            label = f"{self._tr(annotation.kind.value)}  ·  {annotation.text[:120]}"
            item = QListWidgetItem(label)
            item.setData(Qt.ItemDataRole.UserRole, annotation.id)
            annotation_list.addItem(item)
        layout.addWidget(annotation_list)
        button_row = QHBoxLayout()
        go_button = QPushButton(self._tr("go_to_location"))
        delete_button = QPushButton(self._tr("delete"))
        close_button = QPushButton(self._tr("close"))
        button_row.addWidget(go_button)
        button_row.addWidget(delete_button)
        button_row.addStretch()
        button_row.addWidget(close_button)
        layout.addLayout(button_row)

        def jump_to_selected() -> None:
            selected = annotation_list.currentItem()
            if selected is None:
                return
            annotation = next(
                (entry for entry in annotations if entry.id == selected.data(Qt.ItemDataRole.UserRole)),
                None,
            )
            if annotation is None:
                return
            try:
                location = json.loads(annotation.location or "{}")
                self._restore_progress(book_hash, float(location.get("progress", 0)))
            except (ValueError, TypeError, json.JSONDecodeError):
                return
            dialog.accept()

        def delete_selected() -> None:
            selected = annotation_list.currentItem()
            if selected is None:
                return
            annotation_id = selected.data(Qt.ItemDataRole.UserRole)
            self.store.delete_annotation(annotation_id)
            if any(
                entry.id == annotation_id and entry.kind == AnnotationKind.HIGHLIGHT
                for entry in annotations
            ):
                self._reload_reader_annotations()
            annotations[:] = [entry for entry in annotations if entry.id != annotation_id]
            annotation_list.takeItem(annotation_list.row(selected))

        go_button.clicked.connect(jump_to_selected)
        delete_button.clicked.connect(delete_selected)
        close_button.clicked.connect(dialog.accept)
        if dialog.exec() == QDialog.DialogCode.Accepted:
            self._apply_saved_highlights()

    def _reload_reader_annotations(self) -> None:
        progress = self._current_progress()
        self._loading_book = True
        self.reader.setHtml(render_document_sections(self._sections))
        self._apply_saved_highlights()
        scrollbar = self.reader.verticalScrollBar()
        scrollbar.setValue(round(scrollbar.maximum() * progress))
        self._loading_book = False

    def _selected_book(self) -> Book | None:
        item = self.library_list.currentItem()
        if item is None:
            QMessageBox.information(
                self, self._tr("no_book_title"), self._tr("no_book_message")
            )
            return None
        return self.store.get_book(item.data(Qt.ItemDataRole.UserRole))

    def edit_selected_metadata(self) -> None:
        book = self._selected_book()
        if book is None:
            return
        dialog = QDialog(self)
        dialog.setWindowTitle(self._tr("edit_dialog"))
        form = QFormLayout(dialog)
        title = QLineEdit(book.title)
        author = QLineEdit(book.author)
        tags = QLineEdit(", ".join(book.tags))
        tags.setPlaceholderText(self._tr("comma_tags"))
        form.addRow(self._tr("title"), title)
        form.addRow(self._tr("author"), author)
        form.addRow(self._tr("tags"), tags)
        buttons = QDialogButtonBox(
            QDialogButtonBox.StandardButton.Save
            | QDialogButtonBox.StandardButton.Cancel
        )
        save_button = buttons.button(QDialogButtonBox.StandardButton.Save)
        cancel_button = buttons.button(QDialogButtonBox.StandardButton.Cancel)
        if save_button is not None:
            save_button.setText(self._tr("save"))
        if cancel_button is not None:
            cancel_button.setText(self._tr("cancel"))
        buttons.accepted.connect(dialog.accept)
        buttons.rejected.connect(dialog.reject)
        form.addRow(buttons)
        if dialog.exec() != QDialog.DialogCode.Accepted:
            return
        try:
            self.store.update_book_metadata(
                book.hash,
                title.text(),
                author.text(),
                tags.text().split(","),
            )
        except ValueError as exc:
            QMessageBox.warning(self, self._tr("invalid_details"), str(exc))
            return
        self.refresh_library()
        self.book_title.setText(title.text().strip())

    def create_collection(self) -> None:
        name, accepted = QInputDialog.getText(
            self, self._tr("create_collection_title"), self._tr("collection_name")
        )
        if not accepted:
            return
        try:
            collection_id = self.store.create_collection(name)
        except (ValueError, sqlite3.IntegrityError) as exc:
            QMessageBox.warning(self, self._tr("create_collection_error"), str(exc))
            return
        self._refresh_collections()
        index = self.collection_filter.findData(collection_id)
        if index >= 0:
            self.collection_filter.setCurrentIndex(index)

    def add_selected_to_collection(self) -> None:
        book = self._selected_book()
        collections = self.store.list_collections()
        if book is None:
            return
        if not collections:
            QMessageBox.information(
                self,
                self._tr("no_collections"),
                self._tr("create_first_collection"),
            )
            return
        names = [name for _, name in collections]
        selected, accepted = QInputDialog.getItem(
            self,
            self._tr("add_to_collection_title"),
            self._tr("collection"),
            names,
            0,
            False,
        )
        if not accepted:
            return
        collection_id = next(cid for cid, name in collections if name == selected)
        self.store.add_book_to_collection(book.hash, collection_id)
        self.refresh_library()

    def remove_selected_from_collection(self) -> None:
        book = self._selected_book()
        collection_id = self.collection_filter.currentData()
        if book is None:
            return
        if collection_id is None:
            QMessageBox.information(
                self,
                self._tr("choose_collection"),
                self._tr("choose_collection_message"),
            )
            return
        self.store.remove_book_from_collection(book.hash, collection_id)
        self.refresh_library()

    def remove_selected(self) -> None:
        book = self._selected_book()
        if book is None:
            return
        answer = QMessageBox.question(
            self,
            self._tr("remove_book_title"),
            self._tr("remove_book_message", title=book.title),
        )
        if answer == QMessageBox.StandardButton.Yes:
            if self.current_hash == book.hash:
                self._stop_speech()
            self.store.delete_book(book.hash)
            self.current_hash = None
            self._speech_segments = []
            self.reader.clear()
            self.book_title.setText(self._tr("select_book"))
            self.workspace_stack.setCurrentWidget(self.dashboard_page)
            self.refresh_library()

    def closeEvent(self, event: QCloseEvent) -> None:
        self._stop_speech()
        self._progress_timer.stop()
        self._persist_progress()
        self.store.close()
        super().closeEvent(event)


def main() -> int:
    from .webui import main as web_main

    return web_main()


if __name__ == "__main__":
    raise SystemExit(main())
