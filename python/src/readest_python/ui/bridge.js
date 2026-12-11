(() => {
  const $ = (selector, root = document) => root.querySelector(selector);
  const $$ = (selector, root = document) => [...root.querySelectorAll(selector)];
  const toast = (message) => {
    const element = $("#toast");
    element.textContent = message;
    element.classList.add("show");
    clearTimeout(window.__readmeToastTimer);
    window.__readmeToastTimer = window.setTimeout(
      () => element.classList.remove("show"),
      2400,
    );
  };
  const bookGrid = $("#bookGrid");
  const emptyState = $("#emptyState");
  const readingPage = $("#readingPage");
  const readingPageWrap = $("#readingPageWrap");
  const readerOverlay = $("#readerOverlay");
  const bookByHash = new Map();
  let bridge = null;
  let library = { books: [], collections: [], stats: {}, continueHash: null };
  let translations = {};
  let settings = {};
  let activeFilter = "all";
  let activeCollection = "";
  let activeView = "home";
  let currentBook = null;
  let currentSections = [];
  let currentAnnotations = [];
  let currentSpeechHighlight = "";
  let progressTimer = 0;
  let fontSize = 16;
  let readerMode = "page";
  let readerWidth = 650;

  const t = (key) => translations[key] || key;
  const invoke = (name, ...args) =>
    new Promise((resolve, reject) => {
      try {
        bridge[name](...args, resolve);
      } catch (error) {
        reject(error);
      }
    });
  const invokeJson = async (name, ...args) => {
    const raw = await invoke(name, ...args);
    const value = typeof raw === "string" ? JSON.parse(raw) : raw;
    if (value && value.error) throw new Error(value.error);
    return value;
  };
  const reportError = (error) => toast(error instanceof Error ? error.message : String(error));
  const replaceControl = (selector) => {
    const original = $(selector);
    if (!original) return null;
    const replacement = original.cloneNode(true);
    original.replaceWith(replacement);
    return replacement;
  };

  bookGrid.replaceChildren(emptyState);
  emptyState.style.display = "block";
  $("#contentsList").replaceChildren();
  $("#annotationsList").replaceChildren();
  $("#savedNotes").replaceChildren();
  $(".side-collection").replaceChildren();

  const searchInput = replaceControl("#searchInput");
  const sortSelect = replaceControl("#sortSelect");
  const continueButton = replaceControl("#continueReading");
  const confirmImportButton = replaceControl("#confirmImport");
  const saveSettingsButton = replaceControl("#saveSettings");
  const saveBookButton = replaceControl("#saveBookDetails");
  const closeReaderButton = replaceControl("#closeReader");
  const nextPageButton = replaceControl("#nextPage");
  const previousPageButton = replaceControl("#prevPage");
  const modeButton = replaceControl("#modeButton");

  function localize() {
    const language = settings.language || "en";
    document.documentElement.lang = language;
    document.documentElement.dir = language === "ar" ? "rtl" : "ltr";
    $("#appShell").classList.toggle("rtl", language === "ar");
    $("#searchInput").placeholder = t("search");
    $("#searchInput").setAttribute("aria-label", t("search"));
    $("#importButtonLabel").textContent = t("import_books");
    $("#collectionsHeading").textContent = t("collections");
    $("#createCollectionButton").title = t("create_collection_title");
    $("#createCollectionButton").setAttribute("aria-label", t("create_collection_title"));
    $("#collectionDialogTitle").textContent = t("create_collection_title");
    $("#newCollectionName").previousElementSibling.textContent = t("collection_name");
    $("#saveCollectionButton").textContent = t("save");
    $$("#collectionDialog [data-close-dialog]").forEach((button) => {
      if (button.querySelector("svg")) button.setAttribute("aria-label", t("cancel"));
      else button.textContent = t("cancel");
    });
    $("#continueLabel").textContent = t("continue_reading");
    $("#progressLabel").textContent = t("reading_progress");
    $("#pageTitle").textContent = t("welcome_title");
    $("#pageSubtitle").textContent = t("welcome_subtitle");
    $(".eyebrow").textContent = t("welcome_eyebrow");
    $("#libraryHeading").textContent = t("your_books");
    $("#libraryDescription").textContent = t("dashboard_book_count").replace("{count}", library.books.length);
    $(".stat-label", $$(".stat-card")[0]).textContent = t("books_in_library");
    $(".stat-label", $$(".stat-card")[1]).textContent = t("currently_reading");
    $(".stat-label", $$(".stat-card")[2]).textContent = t("finished_books");
    $(".stat-label", $$(".stat-card")[3]).textContent = t("annotations");
    $(".continue-kicker").lastChild.textContent = ` ${t("continue_journey")}`;
    $("#formatsHeading").textContent = t("formats_in_library");
    $("#modeButton span").textContent = t(readerMode === "page" ? "page_view" : "scroll_view");
    $("#readingThemeButton span").textContent = t(`reader_theme_${settings.readerTheme || "warm"}`);
    $("#todayDate").textContent = new Intl.DateTimeFormat(language, {
      weekday: "long",
      month: "long",
      day: "numeric",
    }).format(new Date());

    const navKeys = {
      home: "library_overview",
      library: "library",
      collections: "collection",
      highlights: "highlight",
      notes: "note",
      bookmarks: "bookmark",
    };
    $$(".nav-item").forEach((item) => {
      const label = $("span", item);
      if (label) label.textContent = t(navKeys[item.dataset.view] || "library");
    });
    const filterLabels = {
      all: "all_books",
      reading: "reading",
      unread: "unread",
      finished: "finished",
    };
    $$(".filter-chip").forEach((chip) => {
      if (chip.dataset.formatChip) return;
      const label = chip.querySelector("span");
      chip.firstChild.textContent = `${t(filterLabels[chip.dataset.filter] || "all_books")} `;
      if (label && chip.dataset.filter === "all") label.textContent = library.books.length;
    });
    document.title = `ReadmeBook — ${t("welcome_title")}`;
  }

  function setReaderWidth(width) {
    readerWidth = Number(width) || 650;
    readingPage.style.width = `min(${readerWidth}px, 100%)`;
  }

  function showCoverFallback(image) {
    image.closest(".book-cover")?.classList.remove("has-cover");
    image.remove();
  }

  function loadBookCover(image) {
    void invoke("bookCover", image.dataset.bookHash)
      .then((source) => {
        if (source) image.src = source;
        else showCoverFallback(image);
      })
      .catch((error) => {
        showCoverFallback(image);
        reportError(error);
      });
  }

  const coverObserver = "IntersectionObserver" in window
    ? new IntersectionObserver((entries, observer) => {
      entries.forEach((entry) => {
        if (!entry.isIntersecting) return;
        observer.unobserve(entry.target);
        loadBookCover(entry.target);
      });
    }, { rootMargin: "100px" })
    : null;

  function updateCard(card, book) {
    card.dataset.title = book.title;
    card.dataset.author = book.author || t("unknown_author");
    card.dataset.format = book.format;
    card.dataset.status = book.status;
    card.dataset.progress = String(Math.round(book.progress * 100));
    card.dataset.collection = book.collections.join("|");
    card.dataset.added = String(Date.parse(book.updatedAt) || 0);
    card.dataset.annotationCounts = JSON.stringify(book.annotationCounts);
    $(".book-title", card).textContent = book.title;
    $(".book-author", card).textContent = book.author || t("unknown_author");
    $(".format-tag", card).textContent = book.format;
    $(".book-meta span:first-child", card).textContent = t(book.status);
    $(".book-meta span:last-child", card).textContent = `${Math.round(book.progress * 100)}%`;
    $(".mini-progress span", card).style.width = `${Math.round(book.progress * 100)}%`;
    card.setAttribute("aria-label", `${book.title}, ${book.author || t("unknown_author")}`);
  }

  function makeBookCard(book, index) {
    const card = document.createElement("article");
    card.className = "book-card";
    card.dataset.id = book.hash;
    card.tabIndex = 0;
    card.setAttribute("role", "button");
    const coverArea = document.createElement("div");
    coverArea.className = "book-cover-area";
    const format = document.createElement("span");
    format.className = "format-tag";
    const menu = document.createElement("div");
    menu.className = "card-menu";
    const menuButton = document.createElement("button");
    menuButton.className = "icon-btn";
    menuButton.type = "button";
    menuButton.setAttribute("aria-label", t("edit_details"));
    menuButton.title = t("edit_details");
    menuButton.innerHTML = '<svg viewBox="0 0 24 24" fill="currentColor"><circle cx="5" cy="12" r="1.7"/><circle cx="12" cy="12" r="1.7"/><circle cx="19" cy="12" r="1.7"/></svg>';
    menu.append(menuButton);
    const cover = document.createElement("div");
    cover.className = `book-cover cover-${(index % 12) + 1}`;
    const coverAuthor = document.createElement("small");
    const coverTitle = document.createElement("strong");
    const coverFooter = document.createElement("em");
    cover.append(coverAuthor, coverTitle, coverFooter);
    coverArea.append(format, menu, cover);

    const info = document.createElement("div");
    info.className = "book-info";
    const titleRow = document.createElement("div");
    titleRow.className = "book-title-row";
    const title = document.createElement("div");
    title.className = "book-title";
    titleRow.append(title);
    const author = document.createElement("div");
    author.className = "book-author";
    const meta = document.createElement("div");
    meta.className = "book-meta";
    const status = document.createElement("span");
    const progress = document.createElement("span");
    meta.append(status, progress);
    const track = document.createElement("div");
    track.className = "mini-progress";
    const fill = document.createElement("span");
    track.append(fill);
    info.append(titleRow, author, meta, track);
    card.append(coverArea, info);

    coverAuthor.textContent = (book.author || t("unknown_author")).slice(0, 30);
    coverTitle.textContent = book.title.slice(0, 42);
    coverFooter.textContent = book.format;
    if (book.hasCover) {
      cover.classList.add("has-cover");
      const image = document.createElement("img");
      image.className = "book-cover-image";
      image.alt = `Cover of ${book.title}`;
      image.dataset.bookHash = book.hash;
      image.loading = "lazy";
      image.addEventListener("error", () => showCoverFallback(image), { once: true });
      cover.append(image);
      if (coverObserver) coverObserver.observe(image);
      else loadBookCover(image);
    }
    updateCard(card, book);
    return card;
  }

  function filterBooks() {
    const query = searchInput.value.trim().toLocaleLowerCase();
    const sort = sortSelect.value;
    const sorted = [...library.books].sort((a, b) => {
      if (sort === "title") return a.title.localeCompare(b.title);
      if (sort === "author") return a.author.localeCompare(b.author);
      if (sort === "progress") return b.progress - a.progress;
      return Date.parse(b.updatedAt) - Date.parse(a.updatedAt);
    });
    const visible = sorted.filter((book) => {
      const searchMatch = `${book.title} ${book.author} ${book.format} ${book.tags.join(" ")}`
        .toLocaleLowerCase()
        .includes(query);
      const statusMatch = activeFilter === "all" ||
        activeFilter === book.status ||
        activeFilter === book.format.toLocaleLowerCase();
      const collectionMatch = !activeCollection || book.collections.includes(activeCollection);
      const annotationMatch = !["highlights", "notes", "bookmarks"].includes(activeView) ||
        (book.annotationCounts[activeView === "highlights" ? "highlight" : activeView === "notes" ? "note" : "bookmark"] || 0) > 0;
      return searchMatch && statusMatch && collectionMatch && annotationMatch;
    });
    bookGrid.replaceChildren();
    visible.forEach((book) => bookGrid.append(makeBookCard(book, sorted.indexOf(book))));
    bookGrid.append(emptyState);
    emptyState.style.display = visible.length ? "none" : "block";
    emptyState.querySelector("strong").textContent = t("no_books_yet");
    $("#allCount").textContent = library.books.length;
    $("#navBookCount").textContent = library.books.length;
    $("#statBooks").textContent = library.stats.books || 0;
    $("#statBooksNote").textContent = t("formats_in_library") + ": " + (library.stats.formats || 0);
    $("#statReading").textContent = library.stats.reading || 0;
    $("#statFinished").textContent = library.stats.finished || 0;
    $("#statAnnotations").textContent = library.stats.annotations || 0;
    $("#storageBookCount").textContent = `${library.books.length} ${library.books.length === 1 ? "book" : "books"}`;
    $("#storageCount").textContent = $("#storageBookCount").textContent;
    $("#storageBar").style.width = `${Math.min(100, library.books.length * 2)}%`;
    $("#collectionsCount").textContent = library.collections.length;
    $("#collectionsLabel").textContent = t("collection");
    $("#formatsCount").textContent = `${library.stats.formats || 0} ${t("formats_in_library").toLocaleLowerCase()}`;
    renderFormatChart(library.stats.formatCounts || {});
    renderContinueCard();
    updateNavigationCounts();
    localize();
  }

  function renderFormatChart(formatCounts) {
    const chart = $("#formatChart");
    chart.replaceChildren();
    const entries = Object.entries(formatCounts).slice(0, 7);
    const maxCount = Math.max(1, ...entries.map(([, count]) => count));
    entries.forEach(([format, count], index) => {
      const column = document.createElement("div");
      column.className = "chart-col";
      const bar = document.createElement("div");
      bar.className = `chart-bar${index === 0 ? " active" : ""}`;
      bar.style.height = `${Math.max(8, (count / maxCount) * 84)}%`;
      const label = document.createElement("small");
      label.textContent = format;
      column.append(bar, label);
      chart.append(column);
    });
  }

  function renderContinueCard() {
    const book = library.books.find((item) => item.hash === library.continueHash);
    $("#continueTitle").textContent = book ? book.title : t("no_current_book");
    $("#continueAuthor").textContent = book
      ? `${book.author || t("unknown_author")} · ${book.format}`
      : "";
    $("#continueDescription").textContent = book
      ? `${t("book_progress").replace("{progress:.0%}", `${Math.round(book.progress * 100)}%`)} · ${book.collections.join(", ")}`
      : t("welcome_subtitle");
    $("#continueProgressLabel").textContent = `${Math.round((book?.progress || 0) * 100)}%`;
    $("#continueProgressBar").style.width = `${Math.round((book?.progress || 0) * 100)}%`;
    $("#continueReading").disabled = !book;
    const hero = $("#heroBook");
    $("strong", hero).textContent = book ? book.title : "ReadmeBook";
    $("em", hero).textContent = book ? (book.author || t("unknown_author")) : "Local library";
  }

  function updateNavigationCounts() {
    const counts = {
      highlights: library.books.reduce((total, book) => total + (book.annotationCounts.highlight || 0), 0),
      notes: library.books.reduce((total, book) => total + (book.annotationCounts.note || 0), 0),
      bookmarks: library.books.reduce((total, book) => total + (book.annotationCounts.bookmark || 0), 0),
    };
    for (const [view, count] of Object.entries(counts)) {
      const badge = $(`.nav-item[data-view="${view}"] .nav-count`);
      if (badge) badge.textContent = count;
    }
  }

  function renderCollections() {
    const container = $(".side-collection");
    container.replaceChildren();
    library.collections.forEach((collection, index) => {
      const button = document.createElement("button");
      button.className = "collection-link";
      button.dataset.collection = collection.name;
      const dot = document.createElement("i");
      dot.className = "collection-dot";
      dot.style.setProperty("--dot", ["#b4dc83", "#d6a77b", "#8fb9d2", "#b6a3d9"][index % 4]);
      const label = document.createElement("span");
      label.textContent = collection.name;
      button.append(dot, label);
      container.append(button);
    });
  }

  function pageMeta(view) {
    const copy = {
      home: ["library_overview", "welcome_title", "welcome_subtitle"],
      library: ["library", "your_books", "welcome_subtitle"],
      collections: ["collection", "your_books", "welcome_subtitle"],
      highlights: ["highlight", "highlight", "welcome_subtitle"],
      notes: ["note", "note", "welcome_subtitle"],
      bookmarks: ["bookmark", "bookmark", "welcome_subtitle"],
    }[view] || ["library_overview", "welcome_title", "welcome_subtitle"];
    return copy.map(t);
  }

  function selectView(view) {
    activeView = view;
    activeCollection = "";
    activeFilter = "all";
    $$(".nav-item").forEach((item) => item.classList.toggle("active", item.dataset.view === view));
    const [label, title, subtitle] = pageMeta(view);
    $("#breadcrumbCurrent").textContent = label;
    $("#pageTitle").textContent = title;
    $("#pageSubtitle").textContent = subtitle;
    $("#libraryHeading").textContent = label;
    $("#overviewHero").style.display = view === "home" ? "grid" : "none";
    $$(".filter-chip").forEach((chip) => chip.classList.toggle("active", chip.dataset.filter === "all"));
    filterBooks();
  }

  function renderFormatFilters() {
    $$("#filterRow [data-format-chip]").forEach((chip) => chip.remove());
    const row = $("#filterRow");
    [...new Set(library.books.map((book) => book.format))].sort().forEach((format) => {
      const chip = document.createElement("button");
      chip.className = "filter-chip";
      chip.dataset.filter = format.toLocaleLowerCase();
      chip.dataset.formatChip = "true";
      chip.textContent = format;
      row.append(chip);
    });
  }

  async function loadLibrary() {
    library = await invokeJson("libraryData");
    bookByHash.clear();
    library.books.forEach((book) => bookByHash.set(book.hash, book));
    renderCollections();
    renderFormatFilters();
    filterBooks();
  }

  async function applyTranslations() {
    translations = await invokeJson("translations");
    localize();
    renderCollections();
    filterBooks();
  }

  function sanitizeBookHtml(html) {
    const parsed = new DOMParser().parseFromString(html, "text/html");
    parsed.querySelectorAll("script, style, iframe, object, embed, form, link, meta, base, video, audio, source, track").forEach((node) => node.remove());
    parsed.querySelectorAll("*").forEach((element) => {
      [...element.attributes].forEach((attribute) => {
        const name = attribute.name.toLowerCase();
        const value = attribute.value.trim().toLowerCase();
        if (name.startsWith("on") || name === "srcdoc") {
          element.removeAttribute(attribute.name);
        } else if (["href", "xlink:href"].includes(name) && !value.startsWith("#")) {
          element.removeAttribute(attribute.name);
        } else if (name === "src" && !value.startsWith("data:image/") && !value.startsWith("file:///")) {
          element.removeAttribute(attribute.name);
        } else if (name === "style" && /url\s*\(/i.test(attribute.value)) {
          element.removeAttribute(attribute.name);
        }
      });
    });
    return parsed.body.innerHTML;
  }

  function clearSpeechHighlight() {
    $$(".speech-highlight", readingPage).forEach((mark) => {
      const parent = mark.parentNode;
      while (mark.firstChild) mark.before(mark.firstChild);
      mark.remove();
      parent?.normalize();
    });
  }

  function highlightText(text, className) {
    const target = text.trim().replace(/\s+/g, " ");
    if (!target) return;
    const blocks = $$("p,h1,h2,h3,h4,li,blockquote,pre", readingPage);
    if (!blocks.length) blocks.push(readingPage);
    for (const block of blocks) {
      const walker = document.createTreeWalker(block, NodeFilter.SHOW_TEXT);
      const rawCharacters = [];
      let node;
      while ((node = walker.nextNode())) {
        for (let offset = 0; offset < node.textContent.length; offset += 1) {
          rawCharacters.push({ character: node.textContent[offset], node, offset });
        }
      }
      const normalized = [];
      const positions = [];
      let pendingSpace = null;
      rawCharacters.forEach((entry) => {
        if (/\s/.test(entry.character)) {
          if (normalized.length && !pendingSpace) pendingSpace = entry;
          return;
        }
        if (pendingSpace) {
          normalized.push(" ");
          positions.push(pendingSpace);
          pendingSpace = null;
        }
        normalized.push(entry.character);
        positions.push(entry);
      });
      const content = normalized.join("");
      const start = content.indexOf(target);
      if (start < 0) continue;
      const first = positions[start];
      const last = positions[start + target.length - 1];
      const range = document.createRange();
      range.setStart(first.node, first.offset);
      range.setEnd(last.node, last.offset + 1);
      const mark = document.createElement("mark");
      mark.className = className;
      mark.append(range.extractContents());
      range.insertNode(mark);
      return;
    }
  }

  function applySpeechHighlight(text) {
    if (text === currentSpeechHighlight) return;
    clearSpeechHighlight();
    currentSpeechHighlight = text;
    if (text) highlightText(text, "speech-highlight");
  }

  function updateReaderProgress() {
    if (!currentBook) return;
    const maxScroll = Math.max(0, readingPageWrap.scrollHeight - readingPageWrap.clientHeight);
    const progress = maxScroll ? readingPageWrap.scrollTop / maxScroll : 0;
    const totalPages = Math.max(1, Math.ceil(readingPageWrap.scrollHeight / Math.max(1, readingPageWrap.clientHeight)));
    const page = Math.min(totalPages, Math.floor(readingPageWrap.scrollTop / Math.max(1, readingPageWrap.clientHeight)) + 1);
    const percent = Math.round(progress * 100);
    $("#pageCount").textContent = `${page} / ${totalPages}`;
    $("#readerPercent").textContent = `${percent}%`;
    $("#readerProgressBar").style.width = `${percent}%`;
    $("#readerStatus").textContent = currentSections[Math.max(0, page - 1)] || currentBook.title;
    clearTimeout(progressTimer);
    const bookHash = currentBook.hash;
    progressTimer = window.setTimeout(async () => {
      try {
        const saved = await invoke("saveProgress", bookHash, progress);
        if (!saved) throw new Error("Unable to save reading progress.");
        const item = bookByHash.get(bookHash);
        if (item) {
          item.progress = progress;
          item.status = progress >= 0.995 ? "finished" : progress > 0 ? "reading" : "unread";
        }
        if (currentBook && currentBook.hash === bookHash) currentBook.progress = progress;
        filterBooks();
      } catch (error) {
        reportError(error);
      }
    }, 500);
  }

  async function openBook(bookHash) {
    try {
      const response = await invokeJson("openBook", bookHash);
      currentBook = response.book;
      currentSections = response.sections || [];
      currentAnnotations = response.annotations || [];
      $("#readerTitle").textContent = currentBook.title;
      $("#readerSubtitle").textContent = `${currentBook.author || t("unknown_author")} · ${currentBook.format}`;
      $("#readerChapterKicker").textContent = currentSections[0] || "";
      const readerCover = $(".reader-mini-cover");
      readerCover.style.backgroundImage = "";
      if (currentBook.hasCover) {
        const cover = await invoke("bookCover", currentBook.hash);
        if (cover) readerCover.style.backgroundImage = `url("${cover}")`;
      }
      readingPage.innerHTML = sanitizeBookHtml(response.html);
      readingPage.style.fontSize = `${fontSize}px`;
      setReaderWidth(readerWidth);
      readingPage.className = `reading-page ${settings.readerTheme === "warm" ? "" : settings.readerTheme}`;
      readingPage.dir = response.language === "ar" ? "rtl" : "auto";
      currentAnnotations
        .filter((annotation) => annotation.kind === "highlight")
        .forEach((annotation) => highlightText(annotation.text, "stored-highlight"));
      const scrollMax = Math.max(0, readingPageWrap.scrollHeight - readingPageWrap.clientHeight);
      readingPageWrap.scrollTop = scrollMax * currentBook.progress;
      renderContents();
      renderAnnotations();
      readerOverlay.classList.add("open");
      document.body.style.overflow = "hidden";
      updateReaderProgress();
    } catch (error) {
      reportError(error);
    }
  }

  function renderContents() {
    const list = $("#contentsList");
    list.replaceChildren();
    currentSections.forEach((title, index) => {
      const item = document.createElement("div");
      item.className = "toc-item";
      const label = document.createElement("span");
      label.textContent = `${String(index + 1).padStart(2, "0")} · ${title}`;
      const number = document.createElement("span");
      number.textContent = "";
      item.append(label, number);
      item.addEventListener("click", () => {
        const anchor = $(`#section-${index}`, readingPage);
        if (anchor) anchor.scrollIntoView({ behavior: "smooth", block: "start" });
        else readingPageWrap.scrollTo({ top: readingPageWrap.scrollHeight * index / Math.max(currentSections.length, 1), behavior: "smooth" });
      });
      list.append(item);
    });
  }

  function renderAnnotationList(target, annotations) {
    target.replaceChildren();
    annotations.forEach((annotation) => {
      const card = document.createElement("div");
      card.className = "annotation-card";
      const text = document.createElement("p");
      text.textContent = annotation.text;
      const date = document.createElement("small");
      date.textContent = annotation.kind;
      card.append(text, date);
      target.append(card);
    });
  }

  function renderAnnotations() {
    renderAnnotationList($("#annotationsList"), currentAnnotations.filter((item) => item.kind !== "note"));
    renderAnnotationList($("#savedNotes"), currentAnnotations.filter((item) => item.kind === "note"));
  }

  async function refreshAnnotations() {
    if (!currentBook) return;
    const response = await invokeJson("openBook", currentBook.hash);
    currentAnnotations = response.annotations || [];
    renderAnnotations();
    await loadLibrary();
  }

  function closeReader() {
    if (currentBook) updateReaderProgress();
    if (bridge) bridge.stopSpeech();
    applySpeechHighlight("");
    currentBook = null;
    readerOverlay.classList.remove("open");
    document.body.style.overflow = "";
  }

  function openSettings() {
    invokeJson("settingsData").then((value) => {
      settings = value;
      $("#languageSelect").value = settings.language;
      $("#defaultTheme").value = settings.readerTheme;
      $("#readerWidth").value = settings.readerWidth;
      $("#speechBackendSelect").value = settings.speechBackend;
      $("#speechLanguageSelect").value = settings.speechLanguage;
      $("#speechRate").value = settings.speechRate;
      $("#piperModelPath").value = settings.piperModel;
      const voiceSelect = $("#speechVoice");
      voiceSelect.replaceChildren();
      const noVoice = document.createElement("option");
      noVoice.value = "";
      noVoice.textContent = t("no_voices");
      voiceSelect.append(noVoice);
      settings.voices
        .filter((voice) => settings.speechLanguage === "auto" ||
          voice.data.split("|")[0].toLowerCase().startsWith(settings.speechLanguage))
        .forEach((voice) => {
        const option = document.createElement("option");
        option.value = voice.data;
        option.textContent = voice.name;
        voiceSelect.append(option);
      });
      voiceSelect.value = settings.nativeVoice || "";
      openDialog("settingsDialog");
    }).catch(reportError);
  }

  function showBookDetails(book) {
    const collectionSelect = $("#editCollection");
    collectionSelect.replaceChildren();
    const unsorted = document.createElement("option");
    unsorted.value = "";
    unsorted.textContent = "Unsorted";
    collectionSelect.append(unsorted);
    library.collections.forEach((collection) => {
      const option = document.createElement("option");
      option.value = collection.name;
      option.textContent = collection.name;
      collectionSelect.append(option);
    });
    $("#editTitle").value = book.title;
    $("#editAuthor").value = book.author;
    collectionSelect.value = book.collections[0] || "";
    $("#bookDialog").dataset.bookHash = book.hash;
    openDialog("bookDialog");
  }

  function addFilterChip(chip) {
    if (!chip || !chip.matches(".filter-chip")) return;
    activeFilter = chip.dataset.filter;
    activeCollection = "";
    $$(".filter-chip").forEach((item) => item.classList.toggle("active", item === chip));
    filterBooks();
  }

  function setupInteractions() {
    searchInput.addEventListener("input", filterBooks);
    sortSelect.addEventListener("change", filterBooks);
    $("#filterRow").addEventListener("click", (event) => {
      const chip = event.target.closest(".filter-chip");
      if (!chip) return;
      event.preventDefault();
      event.stopImmediatePropagation();
      addFilterChip(chip);
    }, true);
    $(".side-collection").addEventListener("click", (event) => {
      const button = event.target.closest(".collection-link");
      if (!button) return;
      activeCollection = button.dataset.collection;
      activeFilter = "all";
      activeView = "collections";
      $("#overviewHero").style.display = "none";
      $("#pageTitle").textContent = button.dataset.collection;
      $("#libraryHeading").textContent = button.dataset.collection;
      $$(".collection-link").forEach((item) => item.style.color = item === button ? "var(--accent)" : "");
      $$(".filter-chip").forEach((chip) => chip.classList.toggle("active", chip.dataset.filter === "all"));
      filterBooks();
    });
    $(".nav-group").addEventListener("click", (event) => {
      const item = event.target.closest(".nav-item");
      if (!item) return;
      event.preventDefault();
      event.stopImmediatePropagation();
      selectView(item.dataset.view);
    }, true);
    bookGrid.addEventListener("click", (event) => {
      const card = event.target.closest(".book-card");
      if (!card) return;
      event.preventDefault();
      event.stopImmediatePropagation();
      const book = bookByHash.get(card.dataset.id);
      if (!book) return;
      if (event.target.closest(".card-menu")) showBookDetails(book);
      else void openBook(book.hash);
    }, true);
    bookGrid.addEventListener("keydown", (event) => {
      const card = event.target.closest(".book-card");
      if (!card || (event.key !== "Enter" && event.key !== " ")) return;
      event.preventDefault();
      const book = bookByHash.get(card.dataset.id);
      if (book) void openBook(book.hash);
    });
    continueButton.addEventListener("click", () => {
      if (library.continueHash) void openBook(library.continueHash);
    });
    confirmImportButton.addEventListener("click", () => void importBooks());
    $("#chooseBooks").addEventListener("click", () => void importBooks());
    $("#importButton").addEventListener("click", () => {
      $("#importTitle").textContent = t("import_books");
      openDialog("importDialog");
    });
    document.addEventListener("click", (event) => {
      const closeButton = event.target.closest("[data-close-dialog]");
      if (closeButton) {
        closeDialog(closeButton.dataset.closeDialog);
        return;
      }
      const backdrop = event.target.closest(".dialog-backdrop");
      if (backdrop && event.target === backdrop) backdrop.classList.remove("open");
    });
    $("#gridView").addEventListener("click", () => {
      bookGrid.classList.remove("list-view");
      $("#gridView").classList.add("active");
      $("#listView").classList.remove("active");
    });
    $("#listView").addEventListener("click", () => {
      bookGrid.classList.add("list-view");
      $("#listView").classList.add("active");
      $("#gridView").classList.remove("active");
    });
    $("#fullscreenButton").addEventListener("click", () => bridge.toggleFullscreen());
    $("#languageButton").addEventListener("click", openSettings);
    $$("[data-open-settings]").forEach((button) => button.addEventListener("click", openSettings));
    $("#readerSettingsButton").addEventListener("click", openSettings);
    $("#noteShortcut").addEventListener("click", () => {
      $$(".side-tab").forEach((tab) => tab.classList.toggle("active", tab.dataset.sideTab === "notes"));
      $$(".side-panel").forEach((panel) => panel.classList.toggle("active", panel.id === "panel-notes"));
      $("#noteText").focus();
    });
    $("#notificationButton").addEventListener("click", () => toast("Your library is stored on this device."));
    $("#createCollectionButton").addEventListener("click", () => {
      $("#newCollectionName").value = "";
      openDialog("collectionDialog");
      $("#newCollectionName").focus();
    });
    $("#saveCollectionButton").addEventListener("click", async () => {
      const name = $("#newCollectionName").value.trim();
      if (!name) {
        toast(t("create_collection_error"));
        return;
      }
      const response = await invokeJson("createCollection", name);
      library = response;
      await loadLibrary();
      closeDialog("collectionDialog");
    });
    closeReaderButton.addEventListener("click", closeReader);
    readerOverlay.addEventListener("click", (event) => {
      if (event.target === readerOverlay) {
        event.stopImmediatePropagation();
        closeReader();
      }
    }, true);
    nextPageButton.addEventListener("click", () => {
      readingPageWrap.scrollBy({ top: readingPageWrap.clientHeight, behavior: "smooth" });
    });
    previousPageButton.addEventListener("click", () => {
      readingPageWrap.scrollBy({ top: -readingPageWrap.clientHeight, behavior: "smooth" });
    });
    modeButton.addEventListener("click", () => {
      readerMode = readerMode === "page" ? "scroll" : "page";
      readingPageWrap.style.scrollSnapType = readerMode === "page" ? "y mandatory" : "none";
      $("#modeButton span").textContent = t(readerMode === "page" ? "page_view" : "scroll_view");
      bridge.saveReaderDisplay(fontSize, readerMode === "page");
      if (currentBook) updateReaderProgress();
    });
    readingPageWrap.addEventListener("scroll", updateReaderProgress, { passive: true });
    $("#increaseFont").addEventListener("click", () => {
      fontSize = Math.min(24, fontSize + 1);
      readingPage.style.fontSize = `${fontSize}px`;
      bridge.saveReaderDisplay(fontSize, readerMode === "page");
    });
    $("#decreaseFont").addEventListener("click", () => {
      fontSize = Math.max(12, fontSize - 1);
      readingPage.style.fontSize = `${fontSize}px`;
      bridge.saveReaderDisplay(fontSize, readerMode === "page");
    });
    $("#readingThemeButton").addEventListener("click", () => {
      const index = (["warm", "soft", "night"].indexOf(settings.readerTheme || "warm") + 1) % 3;
      settings.readerTheme = ["warm", "soft", "night"][index];
      readingPage.className = `reading-page ${settings.readerTheme === "warm" ? "" : settings.readerTheme}`;
      $("#readingThemeButton span").textContent = t(`reader_theme_${settings.readerTheme}`);
      bridge.setReaderTheme(settings.readerTheme);
    });
    $("#bookmarkButton").addEventListener("click", () => {
      if (currentBook) void addAnnotation("bookmark", `${t("bookmark")} · ${$("#readerPercent").textContent}`);
    }, true);
    $("#highlightButton").addEventListener("click", () => {
      const selection = window.getSelection()?.toString().trim() || "";
      if (!selection) {
        toast(t("select_text_message"));
        return;
      }
      void addAnnotation("highlight", selection);
      window.getSelection()?.removeAllRanges();
    }, true);
    $("#noteForm").addEventListener("submit", (event) => {
      event.preventDefault();
      event.stopImmediatePropagation();
      const text = $("#noteText").value.trim();
      if (!text) return;
      void addAnnotation("note", text).then(() => $("#noteText").value = "");
    }, true);
    $$(".side-tab").forEach((tab) => tab.addEventListener("click", () => {
      $$(".side-tab").forEach((item) => item.classList.toggle("active", item === tab));
      $$(".side-panel").forEach((panel) => panel.classList.toggle("active", panel.id === `panel-${tab.dataset.sideTab}`));
    }));
    saveBookButton.addEventListener("click", async () => {
      const hash = $("#bookDialog").dataset.bookHash;
      const result = await invokeJson(
        "saveBookDetails",
        hash,
        $("#editTitle").value,
        $("#editAuthor").value,
        $("#editCollection").value,
      );
      library = result;
      await loadLibrary();
      closeDialog("bookDialog");
    });
    $("#removeBookButton").addEventListener("click", async () => {
      const hash = $("#bookDialog").dataset.bookHash;
      if (!window.confirm("Remove this book from the library? The original file is kept.")) return;
      library = await invokeJson("removeBook", hash);
      await loadLibrary();
      closeDialog("bookDialog");
    });
    $("#piperModelButton").addEventListener("click", async () => {
      const path = await invoke("choosePiperModel");
      if (path) $("#piperModelPath").value = path;
    });
    saveSettingsButton.addEventListener("click", async () => {
      const response = await invokeJson(
        "saveSettings",
        $("#languageSelect").value,
        $("#defaultTheme").value,
        $("#readerWidth").value,
        $("#speechBackendSelect").value,
        $("#speechLanguageSelect").value,
        Number($("#speechRate").value),
        $("#piperModelPath").value,
        $("#speechVoice").value,
      );
      settings = response;
      setReaderWidth(settings.readerWidth);
      await applyTranslations();
      closeDialog("settingsDialog");
    });
    $("#speechLanguageSelect").addEventListener("change", async () => {
      const current = $("#speechLanguageSelect").value;
      const currentSettings = await invokeJson("settingsData");
      $("#speechVoice").replaceChildren();
      currentSettings.voices
        .filter((voice) => current === "auto" || voice.data.split("|")[0].toLowerCase().startsWith(current))
        .forEach((voice) => {
          const option = document.createElement("option");
          option.value = voice.data;
          option.textContent = voice.name;
          $("#speechVoice").append(option);
        });
    });
    const speechButton = $("#readAloudButton");
    if (speechButton) {
      speechButton.addEventListener("click", (event) => {
        event.preventDefault();
        event.stopImmediatePropagation();
        if (!currentBook) {
          toast(t("tts_no_book"));
          return;
        }
        bridge.toggleSpeech();
      }, true);
    }
    document.addEventListener("keydown", (event) => {
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === "k") {
        event.preventDefault();
        searchInput.focus();
      }
      if (event.key === "Escape") {
        if (readerOverlay.classList.contains("open")) closeReader();
        $$(".dialog-backdrop.open").forEach((dialog) => dialog.classList.remove("open"));
      }
    });
  }

  async function addAnnotation(kind, text) {
    if (!currentBook) return;
    await invokeJson("addAnnotation", currentBook.hash, kind, text, currentBook.progress);
    await refreshAnnotations();
    toast(t(kind === "bookmark" ? "bookmark_saved" : kind === "highlight" ? "highlight_saved" : "note_saved"));
  }

  async function importBooks() {
    try {
      library = await invokeJson("importBooks");
      closeDialog("importDialog");
      await loadLibrary();
    } catch (error) {
      reportError(error);
    }
  }

  async function pollSpeech() {
    if (!bridge) return;
    try {
      const state = await invokeJson("speechState");
      applySpeechHighlight(state.active && !state.paused ? state.segment : "");
      const button = $("#readAloudButton");
      if (button) {
        button.title = state.active && !state.paused ? t("pause") : t("listen");
        button.setAttribute("aria-label", button.title);
        button.style.color = state.active ? "var(--accent)" : "";
      }
      $("#readerStatus").textContent = state.status || $("#readerStatus").textContent;
    } catch (error) {
      reportError(error);
    }
  }

  function openDialog(id) {
    $(`#${id}`).classList.add("open");
  }
  function closeDialog(id) {
    $(`#${id}`).classList.remove("open");
  }

  $("#searchInput").placeholder = t("search");
  setupInteractions();

  if (window.qt && qt.webChannelTransport) {
    new QWebChannel(qt.webChannelTransport, async (channel) => {
      bridge = channel.objects.backend;
      try {
        settings = await invokeJson("settingsData");
        translations = await invokeJson("translations");
        fontSize = Number(settings.fontSize) || 16;
        readerMode = settings.pageView ? "page" : "scroll";
        setReaderWidth(settings.readerWidth);
        await loadLibrary();
        localize();
        window.setInterval(pollSpeech, 450);
      } catch (error) {
        reportError(error);
      }
    });
  }
})();
