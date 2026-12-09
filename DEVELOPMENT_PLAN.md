# Development Plan

## 1. Foundation and feasibility

- [x] Generate and verify the Gradle Wrapper.
- [ ] Run the shared screen in Kotlin/Wasm and on Windows/JVM.
- [x] Confirm Gradle task names and dependency resolution.
- [ ] Confirm browser PWA install and offline shell behavior.
- [ ] Create a narrow JavaScript reader bridge for the feasibility prototype.
- [ ] Evaluate Windows WebView2 and file-system interop.
- [ ] Decide storage libraries for desktop and browser.
- [ ] Document the build, run, and packaging commands.

## 2. Core reading MVP

- [ ] Create domain models for books, libraries, shelves, and reading progress.
- [ ] Implement native file import and Windows folder scanning.
- [ ] Implement browser file import and browser storage limits.
- [ ] Add EPUB and PDF rendering to the reader bridge.
- [ ] Add table of contents, navigation, search, progress, and per-book settings.
- [ ] Add paginated and scrolling modes.
- [ ] Add local metadata persistence and in-place Windows book storage.
- [ ] Add backup and restore.

## 3. Library and selected formats

- [ ] Support TXT, HTML, Markdown, MOBI, KF8/AZW3, FB2, and CBZ.
- [ ] Add sorting, grouping, search, and custom shelves.
- [ ] Add metadata lookup.
- [ ] Add audiobook and podcast library shelves.
- [ ] Add custom-font and reading-assets import.
- [ ] Keep unsupported or future services behind explicit feature boundaries.

## 4. Reading features

- [ ] Add highlights, annotations, bookmarks, and the notebook.
- [ ] Import/export Moon+ Reader-compatible annotation data.
- [ ] Add themes, layout controls, code highlighting, and e-ink presentation.
- [ ] Add reading ruler, paragraph reading, RSVP, and parallel reading.
- [ ] Add full-text search and reading status.

## 5. Audio, dictionaries, and capture

- [ ] Add local dictionary import and Yomitan pack support.
- [ ] Add audiobook playback and paired EPUB/audiobook support.
- [ ] Add text-to-speech and EPUB 3 Media Overlays.
- [ ] Add synchronized playback controls and offline audio.
- [ ] Add web-page clipping and web-novel chapter import.

## 6. Windows integration

- [ ] Add file associations and command-line file opening.
- [ ] Add native folder scanning and file-open integration.
- [ ] Add MSI/EXE packaging and app signing.
- [ ] Add an updater.
- [ ] Validate a Windows thumbnail-shell implementation without Rust.

## 7. Quality and localization

- [ ] Add keyboard navigation and visible focus.
- [ ] Verify contrast, touch targets, reduced motion, and RTL layout.
- [ ] Localize English, Arabic, and French.
- [ ] Add automated unit, UI, browser, and desktop smoke tests.
- [ ] Add crash/error reporting that does not leak book content or credentials.

## 8. Delivery decision

- [ ] Compare feature coverage and accessibility.
- [ ] Compare performance and PWA/offline limitations.
- [ ] Compare desktop install, update, and file integration.
- [ ] Decide whether to migrate users, maintain both apps, or stop the prototype.

