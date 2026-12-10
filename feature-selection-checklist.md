# ReadBookMe Feature Selection Checklist

Tick the boxes for features you want to keep in your target app. An unticked box
means "not selected yet"; it does not automatically mean the feature should be
removed.

This inventory is based on the repository README and app architecture docs.
Some features vary by platform or may require external services. Items marked
**Planned** are not presented as finished features in the README.

## 1. Platforms and app surfaces

- [x] **Web app** — use ReadBookMe in a browser.
- [x] **Progressive Web App (PWA)** — installable web experience with offline support.
- [x] **Windows desktop app** — native Tauri app.
- [ ] **Android app** — native Tauri app.
- [ ] **macOS desktop app** — native Tauri app.
- [ ] **Linux desktop app** — native Tauri app.
- [ ] **iPhone/iPad app** — native Tauri app.
- [ ] **Send to ReadBookMe browser extension** — send pages or articles to the library.
- [x] **Windows thumbnail shell extension** — show book thumbnails in Windows.

## 2. Book formats and library

- [x] **Multi-format reading** — EPUB, PDF, MOBI, KF8/AZW3, FB2, CBZ, TXT, HTML, and Markdown.
- [x] **Import books and documents** — add local files to the library.
- [x] **Open books from the file manager** — file associations and "Open with" support where available.
- [x] **Library organization** — manage, select, sort, group, and search books.
- [x] **Custom bookshelves** — create shelves with filters, grouping, sorting, and custom order.
- [x] **Book metadata lookup** — retrieve book information from sources such as Google Books and Open Library.
- [ ] **OPDS catalogs** — browse and download books from OPDS sources.
- [ ] **Calibre integration** — connect to Calibre catalogs and libraries.
- [ ] **Cloud book storage** — upload, download, and manage book files in cloud storage.
- [x] **In-place book storage** — keep imported books at their existing local paths where supported.
- [ ] **Remote libraries** — browse cloud-backed books and download a book when needed.
- [x] **Audiobook and podcast library shelves** — organize audio content separately.

## 3. Reading experience

- [x] **Scrolling and paginated reading modes**.
- [x] **Reading layout controls** — font, size, spacing, margins, and page layout.
- [x] **Themes and appearance** — light/dark modes, colors, and reading backgrounds.
- [x] **Custom fonts and reading assets** — import fonts and other supported assets.
- [x] **Table of contents and reading navigation**.
- [x] **Full-text search** — search inside a book and across the library.
- [x] **Parallel reading** — view two books or documents side by side.
- [ ] **Footnote popovers and link navigation**.
- [x] **Code syntax highlighting** — display code examples with syntax colors.
- [x] **Reading ruler and focus aids** — help keep attention on selected text or paragraphs.
- [x] **Paragraph-by-paragraph reading mode**.
- [x] **Speed reading / RSVP** — show words in a rapid serial presentation mode.
- [ ] **Vertical and specialized text layouts** — including Japanese ruby/Warichu support where available.
- [ ] **Traditional/Simplified Chinese conversion**.
- [x] **E-ink-friendly presentation and controls**.

## 4. Notes, annotations, and reading data

- [x] **Highlights and annotations**.
- [x] **Bookmarks and reading notes**.
- [x] **Notebook side panel/editor**.
- [x] **Per-book reading settings**.
- [x] **Reading progress and finished-reading status**.
- [x] **Back up and restore app data**.
- [ ] **Export highlights and reading progress to Readwise**.
- [ ] **Export reading progress and highlights to Hardcover**.
- [x] **Import/export annotations with Moon+ Reader-compatible files**.
- [x] **Advanced reading statistics** — **Planned** in the README.

## 5. Lookup, translation, and AI

- [ ] **Online dictionary lookup** — including Wikipedia and Wiktionary sources.
- [x] **Custom dictionaries** — import supported local dictionary packs, including Yomitan.
- [mabye in future ] **Multi-source word lookup** — search enabled local and online dictionaries together.
- [ mabye in future] **Text and book translation** — DeepL, Google, Azure, and Yandex providers.
- [ mabye in future] **AI chat about a book** — ask questions using book content.
- [ mabye in future] **Book-scoped AI search (RAG)** — retrieve relevant passages for AI answers.
- [ mabye in future ] **AI-powered book/chapter summaries** — **Planned** in the README.

## 6. Audio and narration

- [x ] **Audiobook playback and management**.
- [ x] **Text-to-speech / Read Aloud** — use browser, native-device, or Edge voices where available.
- [ x] **Read-Along narration** — play EPUB 3 Media Overlays with timed text highlighting.
- [ x] **Pair an EPUB with a separate audiobook** — for example, DRM-free MP3, M4A, or M4B.
- [ x] **Offline audio downloads** — keep supported Read Aloud audio available offline.
- [ x] **Playback controls and reading synchronization**.

## 7. Web capture and sharing

- [ x] **Clip web pages into books**.
- [ x] **Import web novels and selected chapters** — including their images where supported.
- [ ] **Send articles from a browser extension**.
- [ ] **Send books/articles to an in-app inbox by email**.
- [ ] **Share links to supported book content**.
- [ ] **Sanitize and convert captured articles to EPUB**.

## 8. Sync and external services

- [ ] **Sync reading progress, notes, bookmarks, and settings across ReadBookMe devices**.
- [ ] **Sync book files across ReadBookMe devices**.
- [ ] **Encrypted replica sync** — sync selected app data between devices.
- [ ] **KOReader-compatible progress/annotation sync**.
- [ ] **Third-party file sync: WebDAV**.
- [ ] **Third-party file sync: Google Drive**.
- [ ] **Third-party file sync: S3-compatible storage**.
- [ ] **Third-party file sync: OneDrive**.
- [ ] **Third-party file sync: iCloud**.
- [ ] **OPDS subscription and automatic-download support**.
- [ ] **Account sign-in and subscription management**.

## 9. Native-device and desktop integrations

- [ x] **Native file picker and filesystem access**.
- [ x] **Scan folders for books**.
- [ ] **Native sharing, clipboard, and open-link integrations** where supported.
- [ ] **Deep links and app links**.
- [ x] **Desktop app updater**.
- [ x] **Windows file thumbnails**.
- [ x] **Desktop command-line/file-open support**.
- [ ] **Discord Rich Presence** on supported desktop targets.
- [ x] **Native text-to-speech voices** where supported.
- [ ] **Paper/page-curl transitions** on supported mobile devices.

## 10. Accessibility and languages

- [ x] **Keyboard navigation and shortcuts**.
- [ ] **Screen-reader support** — VoiceOver, TalkBack, NVDA, and Orca as applicable.
- [ x] **Readable contrast, visible focus, and accessible action sizes**.
- [ x] **Right-to-left layout support**.
- [ x] **Reduced-motion support**.
- [ x] **Localization and translated interface* arabic -english-french*.

## 11. Optional future feature

- [ ] **Handwriting annotations with a pen** — **Planned** in the README.

## Notes

- Target platforms can have different capabilities; selecting a feature does
  not mean every platform supports it in exactly the same way.
- Some features depend on external accounts, providers, credentials, or
  separately deployed services.
- Use the checked items as product-scope preferences; confirm implementation
  and migration effort before deciding to remove existing code.
