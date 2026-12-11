import os

os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")

from PySide6.QtCore import QSettings, Qt
from PySide6.QtTest import QTest
from PySide6.QtWidgets import QApplication

from readest_python.app import AccessibleReader, MainWindow
from readest_python.models import Book


def _application():
    return QApplication.instance() or QApplication([])


def test_reader_page_view_maps_keyboard_navigation_to_page_turns():
    _application()
    reader = AccessibleReader()
    reader.setAccessibleName("Book content")
    reader.setAccessibleDescription("Page view instructions")
    reader.set_page_mode(True)
    reader.show()
    directions = []
    reader.pageTurnRequested.connect(directions.append)

    QTest.keyClick(reader, Qt.Key.Key_PageDown)
    QTest.keyClick(reader, Qt.Key.Key_Space)
    QTest.keyClick(reader, Qt.Key.Key_PageUp)

    assert directions == [1, 1, -1]
    assert reader.accessibleName() == "Book content"
    assert reader.accessibleDescription() == "Page view instructions"
    reader.close()


def test_main_window_exposes_and_switches_reader_modes(tmp_path, monkeypatch):
    _application()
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
    settings.setValue("pageView", False)

    window = MainWindow()
    window.show()
    assert window.workspace_stack.currentWidget() is window.dashboard_page
    assert "#b4dc83" in window.styleSheet()
    assert window.fullscreen_action.shortcut().toString() == "F11"
    window.fullscreen_action.trigger()
    _application().processEvents()
    assert window.isFullScreen()
    assert window.fullscreen_action.isChecked()
    window.fullscreen_action.trigger()
    _application().processEvents()
    assert not window.isFullScreen()
    assert not window.fullscreen_action.isChecked()
    source = tmp_path / "sample.txt"
    source.write_text(
        "\n".join(f"Paragraph {index}" for index in range(120)),
        encoding="utf-8",
    )
    window.store.upsert_book(
        Book(
            hash="reader-accessibility",
            format="TXT",
            title="Accessible sample",
            author="",
            file_path=str(source),
        )
    )
    window.refresh_library()
    assert window.dashboard_stats["books_in_library"].text() == "1"
    assert window.dashboard_grid.count() == 1
    window.open_selected(window.library_list.item(0))
    _application().processEvents()
    assert window.workspace_stack.currentWidget() is window.reader_page

    window._cycle_reader_theme()
    assert window._reader_theme == "soft"
    window._cycle_reader_theme()
    assert window._reader_theme == "night"

    window._set_page_view(True)
    _application().processEvents()
    assert window.reader.page_mode
    assert window.reader.accessibleName() == "Accessible sample"
    assert "Page view" in window.reader.accessibleDescription()
    assert window.page_status_label.text().startswith("Page 1 of ")
    window._turn_page(1)
    assert window.page_status_label.text().startswith("Page 2 of ")

    window._set_page_view(False)
    assert not window.reader.page_mode
    assert window.reader.accessibleDescription().startswith("Book text")
    window._return_to_dashboard()
    assert window.workspace_stack.currentWidget() is window.dashboard_page
    assert window.current_hash is None
    window.close()
    settings.clear()
