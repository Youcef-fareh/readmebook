# Readest Kotlin App: Web and Windows

## Purpose

Explore a new Kotlin implementation of Readest for **Web (including an
installable PWA) and Windows desktop only**. This is a gradual re-platforming
project, not a direct language conversion: the existing React/Next.js and
Tauri/Rust application remains unchanged while the new app is developed and
evaluated separately.

The feature scope below follows the selected items in
[`docs/feature-selection-checklist.md`](../docs/feature-selection-checklist.md).
An unchecked item is outside the initial target scope, not necessarily
permanently rejected.

## Platform scope

- **Web:** browser application with PWA installation and offline support where
  browser capabilities allow.
- **Windows:** desktop application with Windows file access and desktop
  integrations.
- **Not in this project:** Android, iOS/iPadOS, macOS, and Linux.

## Proposed technology direction

- Write the new application and shared domain logic in **Kotlin**.
- Evaluate **Compose Multiplatform** for shared UI and a Kotlin/Wasm web target,
  alongside a Kotlin/JVM Windows desktop target.
- Use Gradle Wrapper for reproducible builds; do not require a separately
  installed Gradle command.
- Use VS Code as the editor. IntelliJ IDEA is optional and is not a project
  requirement.
- Keep the initial client-only. Do not build a new Ktor backend yet; decide the
  API, authentication, and sync approach separately.
- Do not add Rust to the new application.

Compose Multiplatform for Web/Wasm has different maturity and browser API
coverage from its JVM desktop target. Start with a small compatibility
prototype before committing to it for the complete product.

## Selected product features

### Library and formats

- Import books and documents, organize the library, and open supported files
  from the Windows file manager.
- Support the selected formats: EPUB, PDF, MOBI, KF8/AZW3, FB2, CBZ, TXT, HTML,
  and Markdown.
- Support library search, custom shelves, book metadata lookup, audiobook and
  podcast shelves, and in-place book storage where the platform permits it.
- Allow users to scan folders on Windows. In a browser, use browser-supported
  file selection and permissions instead of assuming unrestricted filesystem
  access.

### Reading and reading data

- Provide scrolling and paginated modes, layout and font controls, themes,
  navigation, and full-text search.
- Include parallel reading, code highlighting, reading ruler and focus aids,
  paragraph-by-paragraph reading, RSVP speed reading, and e-ink-friendly
  presentation.
- Support highlights, annotations, bookmarks, notes, per-book settings,
  progress tracking, backup and restore, and Moon+ Reader-compatible
  annotation import/export.
- Advanced reading statistics are selected but marked planned in the source
  checklist; treat them as a later milestone, not an MVP dependency.

### Dictionaries, audio, and capture

- Support importing custom dictionaries, including Yomitan packs.
- Support audiobook playback and management, text-to-speech, EPUB 3 Media
  Overlays, paired audiobook files, offline audio downloads where supported,
  and synchronized playback controls.
- Support clipping web pages and importing web novels and selected chapters.

### Windows integrations and shared quality

- Include Windows file thumbnails, desktop file-open/command-line support, and
  an app updater.
- Provide keyboard navigation, readable contrast and focus, RTL layout,
  reduced motion, and English, Arabic, and French localization.
- Windows thumbnail shell integration may require a separate Windows-native
  component or interop layer. Keep it out of the shared Kotlin UI and validate
  the implementation approach early; it must not introduce Rust.

## Reader and rendering strategy

The current project relies on web reading/rendering technology, including
`foliate-js` and PDF.js. Replacing the complete EPUB/PDF rendering stack with
Kotlin would be a major independent effort and risks losing format behavior.

For the first prototype, investigate retaining the reader engine as a
JavaScript module and connecting it to the Kotlin application through a narrow,
typed boundary:

- In Web, use browser JavaScript interop.
- On Windows, evaluate an embedded browser/WebView bridge compatible with the
  selected desktop UI.
- Keep reader commands, events, and serialized data explicit so a future
  renderer replacement remains possible.
- Verify rendering, selection, search, annotations, navigation, and
  accessibility before expanding the bridge.

This keeps the new app's application logic Kotlin-based without incorrectly
assuming every mature web-format renderer already has a Kotlin equivalent.
Initialize and inspect the existing `packages/foliate-js` submodule before
depending on it; it was empty in the local checkout during the initial
environment inspection.

## Data and storage direction

Storage details should be confirmed with a prototype rather than treated as
final architecture:

- **Windows:** local app data and book files in user-selected locations; use a
  Kotlin-compatible database/storage layer for library metadata, progress, and
  annotations.
- **Web:** IndexedDB and/or browser-supported origin-private storage for local
  app data and offline PWA use. Browser quotas, eviction, and user permissions
  mean this is not equivalent to unrestricted desktop storage.
- **Book files:** preserve in-place paths on Windows where selected; make
  browser import/export and storage limits visible to the user.
- **Backend:** defer new server implementation, accounts, cross-device sync,
  and cloud book storage decisions. Do not claim offline browser data is
  automatically backed up or synchronized.

## Out of initial scope

The checklist does not select OPDS/Calibre, cloud or remote book libraries,
online dictionary lookup, translation and AI features, browser extensions,
email inbox, sharing links, cross-device or third-party sync, account and
subscription management, Discord presence, or handwriting annotations.
Screen-reader support is also not selected in the checklist, but should still
be evaluated against baseline accessibility expectations during prototyping.

## Suggested milestones

1. **Feasibility prototype:** verify a Kotlin/Wasm web screen, Kotlin/JVM
   Windows screen, shared state, Gradle Wrapper builds, and a small JS reader
   bridge on the target machine.
2. **Core reading MVP:** library import, EPUB/PDF rendering, reading
   navigation, progress, local persistence, and essential settings.
3. **Parity in selected scope:** add remaining selected formats, annotations,
   search, audio, dictionaries, shelves, localization, and platform-specific
   integrations.
4. **Migration decision:** compare feature coverage, reliability, accessibility,
   performance, and maintenance cost with the existing application before
   deciding whether to migrate users or retire any existing code.

## Local development requirements

Based on the local Windows environment inspection:

- **JDK 21 (Temurin):** already installed and configured as `JAVA_HOME`.
- **Gradle:** use a project Gradle Wrapper. A standalone `gradle` command was
  not found on PATH; Gradle distributions and Compose artifacts were present
  in the local Gradle cache.
- **VS Code:** use the Kotlin and Gradle extensions as needed; IntelliJ is not
  required.
- **Node.js:** already installed. Needed only if the retained JavaScript reader
  or its tooling is part of the development workflow.
- **Rust/Cargo and Visual Studio/MSVC:** not needed for this Kotlin project.
- **Android Studio and Android SDK:** not needed for the Web + Windows scope.
- **WebView2:** present locally; confirm the chosen desktop embedding strategy
  before deciding whether it is a runtime requirement.

At inspection time, the machine had an older dual-core CPU, about 8 GB RAM,
approximately 50 GB free disk space, and about 2.9 GB already in the Gradle
cache. Builds may be slow. A rough initial estimate is **3–6 GB additional
storage** for wrapper/dependency downloads and VS Code extensions; it depends
on the selected renderer bridge and build artifacts. IntelliJ and Android
toolchains are excluded from this estimate.

## Decisions to revisit after the prototype

- Confirm Compose Multiplatform Web/Wasm meets the required browser and PWA
  needs.
- Choose the Windows WebView/interop implementation for the retained reader.
- Choose the Kotlin-compatible local database and browser persistence layer.
- Decide whether existing service APIs can be reused temporarily and how
  authentication/sync should work.
- Define Windows installer, updater, file associations, and thumbnail
  integration without Rust.
