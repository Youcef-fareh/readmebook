# Readest Python for Windows

Readest Python is a local Windows ebook reader. Its desktop app uses PySide6
for the library, reader, annotations, progress, and speech services. The
separate HTML prototype remains available at the project root as a UI
reference. It does not require the separate Kotlin, Rust, or Tauri projects.

## Library and reading features

- Import EPUB, PDF, MOBI, AZW3, TXT, HTML, Markdown, CBZ, and FB2 files into a
  local library. MOBI/AZW3 support uses the optional `mobi` unpacker and works
  with unencrypted Kindle files.
- Display EPUB covers from their package metadata and PDF cover thumbnails
  from the first page.
- Search by title, author, or tag; sort by title, author, recent activity, or
  reading progress; filter by reading status or collection.
- View a live library dashboard with reading-status totals, format counts, and
  quick access to books in the current filter.
- Edit book titles, authors, and tags, and organize books in multiple
  collections. Exact duplicate imports are skipped without changing saved
  metadata or reading progress.
- Navigate EPUB sections, PDF pages, CBZ images, and FB2 sections.
- Switch between continuous scroll and a keyboard-navigable page-by-page reader.
- Save reading position, change text size, switch between scroll and page
  navigation, cycle warm/sepia/night reading surfaces, and add bookmarks,
  highlights, and notes. The application shell also has light and dark themes.
- Read aloud with Windows voices or optional offline Piper voices, with
  synchronized highlighting. The interface and speech controls support
  English, French, and Arabic; matching Windows voices must be installed in
  Windows Settings.
- Store library data and annotations in `%LOCALAPPDATA%\Readest\readest.sqlite3`.

The desktop library uses actual library records and does not ship sample books
or sample reading text.

PDF text is extracted when available. Pages without a text layer are rendered
for visual reading, but OCR is not provided, so scanned text is not searchable
or available to read aloud. The original imported files are kept when a
library entry is removed.

## Text-to-speech

Windows speech uses the voices installed in Windows and requires no extra
package. For Piper, install the optional dependency:

```powershell
.venv\Scripts\python -m pip install -e ".[piper]"
```

Choose a licensed Piper `.onnx` voice model in the reader controls and keep its
matching `.onnx.json` configuration file beside it. Voice models are not
downloaded automatically. Native Windows voices provide word-level highlighting;
Piper highlights the phrase currently being played.

MOBI and AZW3 files are unpacked locally. Install Kindle support if needed:

```powershell
.venv\Scripts\python -m pip install -e ".[kindle]"
```

The optional `mobi` package is GPL-3.0-only and supports unencrypted Kindle
files; DRM-protected files are not supported. The optional `piper-tts` package
is GPL-3.0-or-later. The Windows build includes both extras; review their
licenses before redistributing it.

## Windows desktop build

The Windows packaging workflow creates a standalone app directory and a ZIP
artifact. To build it locally:

```powershell
py -m pip install -e ".[build,kindle,piper]"
.\build_windows.ps1
```

The automated build runs on pushes to the `pyt` branch and can also be started
manually from GitHub Actions. Its Windows artifact includes Kindle and Piper
support; Piper voice models remain user-provided local files.

## Accessibility

The reader and its controls expose accessible names and descriptions to
assistive technology. Keyboard users can move through the library and reader
controls with Tab, navigate sections using the section selector, and turn pages
with Page Up/Page Down or Space in page view. The app announces opened books and
page changes to screen readers. Screen-reader behavior depends on the platform
accessibility bridge and installed assistive technology.

## Development

```powershell
cd python
py -m venv .venv
.venv\Scripts\python -m pip install -e ".[dev]"
.venv\Scripts\readest
.venv\Scripts\python -m pytest
```
