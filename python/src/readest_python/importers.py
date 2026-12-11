from __future__ import annotations

import hashlib
import html
import base64
import importlib
import mimetypes
import posixpath
import re
import shutil
import tempfile
import zipfile
from pathlib import Path
from urllib.parse import unquote, urlsplit
from xml.etree import ElementTree

import markdown
from bs4 import BeautifulSoup
from ebooklib import ITEM_DOCUMENT, epub
from pypdf import PdfReader

from .models import Book


SUPPORTED_FORMATS = {
    ".epub",
    ".pdf",
    ".txt",
    ".html",
    ".htm",
    ".md",
    ".cbz",
    ".fb2",
    ".mobi",
    ".azw3",
}


def file_hash(path: Path, block_size: int = 1024 * 1024) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        while chunk := source.read(block_size):
            digest.update(chunk)
    return digest.hexdigest()


def partial_hash(path: Path, block_size: int = 1024 * 1024) -> str:
    return file_hash(path, block_size)


def format_for(path: Path) -> str:
    return {
        ".epub": "EPUB",
        ".pdf": "PDF",
        ".txt": "TXT",
        ".html": "HTML",
        ".htm": "HTML",
        ".md": "MD",
        ".cbz": "CBZ",
        ".fb2": "FB2",
        ".mobi": "MOBI",
        ".azw3": "AZW3",
    }[path.suffix.lower()]


def epub_metadata(path: Path) -> tuple[str, str, str | None]:
    book = epub.read_epub(str(path), options={"ignore_ncx": True})
    title = book.get_metadata("DC", "title")
    authors = book.get_metadata("DC", "creator")
    return (
        title[0][0] if title else path.stem,
        authors[0][0] if authors else "Unknown",
        None,
    )


def pdf_metadata(path: Path) -> tuple[str, str, int]:
    reader = PdfReader(str(path), strict=False)
    metadata = reader.metadata
    title = getattr(metadata, "title", None) or path.stem
    author = getattr(metadata, "author", None) or "Unknown"
    return str(title), str(author), len(reader.pages)


def fb2_metadata(path: Path) -> tuple[str, str]:
    root = ElementTree.parse(path).getroot()
    ns = {"fb": "http://www.gribuser.ru/xml/fictionbook/2.0"}
    title = root.find(".//fb:book-title", ns)
    first = root.find(".//fb:first-name", ns)
    last = root.find(".//fb:last-name", ns)
    author = " ".join(part.text for part in (first, last) if part is not None and part.text)
    return (title.text if title is not None and title.text else path.stem, author or "Unknown")


def _document_title(content: str, fallback: str) -> str:
    soup = BeautifulSoup(content, "html.parser")
    heading = soup.find(["h1", "h2", "h3"])
    return heading.get_text(" ", strip=True) if heading else fallback


def _epub_sections(path: Path) -> list[tuple[str, str]]:
    book = epub.read_epub(str(path), options={"ignore_ncx": True})
    documents = {
        item.get_id(): item
        for item in book.get_items()
        if item.get_type() == ITEM_DOCUMENT and not isinstance(item, epub.EpubNav)
    }
    ordered_items = []
    for spine_entry in book.spine:
        item = documents.get(spine_entry[0])
        if item is not None:
            ordered_items.append(item)
    if not ordered_items:
        ordered_items = list(documents.values())

    resources = {
        item.get_name(): item
        for item in book.get_items()
        if item.get_type() != ITEM_DOCUMENT
    }
    sections: list[tuple[str, str]] = []
    for index, item in enumerate(ordered_items, start=1):
        source = item.get_content().decode("utf-8", "replace")
        soup = BeautifulSoup(source, "html.parser")
        base_dir = posixpath.dirname(item.get_name())
        for tag in soup.find_all(["img", "image"], src=True):
            source_url = urlsplit(tag["src"])
            if source_url.scheme or source_url.netloc:
                continue
            resource_path = posixpath.normpath(
                posixpath.join(base_dir, unquote(source_url.path))
            )
            resource = resources.get(resource_path)
            if resource is None:
                continue
            mime_type = resource.media_type or mimetypes.guess_type(resource_path)[0]
            if mime_type:
                encoded = base64.b64encode(resource.get_content()).decode("ascii")
                tag["src"] = f"data:{mime_type};base64,{encoded}"
        content = str(soup.body) if soup.body else str(soup)
        sections.append(
            (_document_title(content, f"Section {index}"), content)
        )
    return sections


def _cbz_sections(path: Path) -> list[tuple[str, str]]:
    image_suffixes = {".jpg", ".jpeg", ".png", ".webp", ".gif"}
    cache_dir = Path(tempfile.gettempdir()) / "readest-cbz" / file_hash(path)
    sections: list[tuple[str, str]] = []
    with zipfile.ZipFile(path) as archive:
        names = [
            name
            for name in archive.namelist()
            if Path(name).suffix.lower() in image_suffixes
        ]
        names.sort(
            key=lambda name: [
                int(part) if part.isdigit() else part.casefold()
                for part in re.split(r"(\d+)", name)
            ]
        )
        cache_dir.mkdir(parents=True, exist_ok=True)
        for index, name in enumerate(names, start=1):
            suffix = Path(name).suffix.lower()
            target = cache_dir / f"image-{index:05d}{suffix}"
            if not target.exists():
                target.write_bytes(archive.read(name))
            sections.append(
                (
                    Path(name).name,
                    f'<div style="text-align:center"><img src="{target.as_uri()}" '
                    'style="max-width:100%; max-height:95vh"></div>',
                )
            )
    return sections


def _html_sections(
    path: Path, resource_root: Path | None = None
) -> list[tuple[str, str]]:
    soup = BeautifulSoup(path.read_text(encoding="utf-8", errors="replace"), "html.parser")
    allowed_root = (resource_root or path.parent).resolve()
    for image in soup.find_all("img", src=True):
        source_url = urlsplit(image["src"])
        if source_url.scheme or source_url.netloc:
            continue
        image_path = (path.parent / unquote(source_url.path)).resolve()
        if not image_path.is_relative_to(allowed_root) or not image_path.is_file():
            continue
        mime_type = mimetypes.guess_type(image_path.name)[0]
        if mime_type:
            encoded = base64.b64encode(image_path.read_bytes()).decode("ascii")
            image["src"] = f"data:{mime_type};base64,{encoded}"
    content = str(soup.body) if soup.body else str(soup)
    return [(_document_title(content, path.stem), content)]


def _kindle_sections(path: Path) -> list[tuple[str, str]]:
    try:
        mobi = importlib.import_module("mobi")
    except ImportError as exc:
        raise RuntimeError(
            "MOBI/AZW3 reading needs the optional Kindle support: "
            'install with `pip install -e ".[kindle]"`.'
        ) from exc

    temporary_directory, extracted_file = mobi.extract(str(path))
    temporary_path = Path(temporary_directory)
    extracted_path = Path(extracted_file)
    try:
        suffix = extracted_path.suffix.lower()
        if suffix == ".epub":
            return _epub_sections(extracted_path)
        if suffix == ".pdf":
            reader = PdfReader(str(extracted_path), strict=False)
            return [
                (
                    f"Page {index}",
                    f"<section><h2>Page {index}</h2><p>{html.escape(page.extract_text() or '')}</p></section>",
                )
                for index, page in enumerate(reader.pages, start=1)
            ]
        if suffix in {".html", ".htm"}:
            return _html_sections(extracted_path, resource_root=temporary_path)
        raise ValueError(f"Unsupported Kindle conversion output: {suffix or extracted_path}")
    finally:
        shutil.rmtree(temporary_path)


def extract_document_sections(path: Path) -> list[tuple[str, str]]:
    suffix = path.suffix.lower()
    if suffix == ".epub":
        return _epub_sections(path)
    if suffix == ".pdf":
        reader = PdfReader(str(path), strict=False)
        return [
            (
                f"Page {index}",
                f"<section><h2>Page {index}</h2><p>{html.escape(page.extract_text() or '')}</p></section>",
            )
            for index, page in enumerate(reader.pages, start=1)
        ]
    if suffix == ".md":
        content = markdown.markdown(path.read_text(encoding="utf-8", errors="replace"))
        return [(_document_title(content, path.stem), content)]
    if suffix in {".html", ".htm"}:
        return _html_sections(path)
    if suffix == ".txt":
        text = path.read_text(encoding="utf-8", errors="replace")
        content = "".join(f"<p>{html.escape(line)}</p>" for line in text.splitlines())
        return [(path.stem, content)]
    if suffix == ".fb2":
        root = ElementTree.parse(path).getroot()
        ns = {"fb": "http://www.gribuser.ru/xml/fictionbook/2.0"}
        body_sections = root.findall(".//fb:body/fb:section", ns)
        if body_sections:
            return [
                (
                    section.findtext(
                        "fb:title/fb:p",
                        default=f"Section {index}",
                        namespaces=ns,
                    ),
                    "".join(
                        f"<p>{html.escape(''.join(paragraph.itertext()))}</p>"
                        for paragraph in section.findall(".//fb:p", ns)
                    ),
                )
                for index, section in enumerate(body_sections, start=1)
            ]
        content = "".join(
            f"<p>{html.escape(''.join(paragraph.itertext()))}</p>"
            for paragraph in root.findall(".//fb:p", ns)
        )
        return [(path.stem, content)]
    if suffix == ".cbz":
        return _cbz_sections(path)
    if suffix in {".mobi", ".azw3"}:
        return _kindle_sections(path)
    raise ValueError(f"Unsupported format: {suffix}")


def render_document_sections(sections: list[tuple[str, str]]) -> str:
    rendered = [
        f'<a name="section-{index}"></a>{content}'
        for index, (_, content) in enumerate(sections)
    ]
    return "<html><body>" + "\n<hr>\n".join(rendered) + "</body></html>"


def extract_epub_html(path: Path) -> str:
    return render_document_sections(_epub_sections(path))


def extract_cbz_as_html(path: Path) -> str:
    return render_document_sections(_cbz_sections(path))


def extract_document_html(path: Path) -> str:
    return render_document_sections(extract_document_sections(path))


def import_book(source: Path, library_root: Path) -> tuple[Book, bool]:
    source = source.expanduser().resolve()
    if not source.is_file() or source.suffix.lower() not in SUPPORTED_FORMATS:
        raise ValueError(f"Unsupported or missing book: {source}")

    book_hash = file_hash(source)
    target = library_root / "Books" / book_hash[:2] / f"{book_hash}{source.suffix.lower()}"
    target.parent.mkdir(parents=True, exist_ok=True)
    if not target.exists():
        shutil.copy2(source, target)

    title = source.stem
    author = "Unknown"
    page_count = 0
    suffix = source.suffix.lower()
    if suffix == ".epub":
        title, author, _ = epub_metadata(source)
    elif suffix == ".pdf":
        title, author, page_count = pdf_metadata(source)
    elif suffix == ".fb2":
        title, author = fb2_metadata(source)

    book = Book(
        hash=book_hash,
        format=format_for(source),
        title=title,
        author=author,
        file_path=str(target),
        page_count=page_count,
    )
    return book, target == source
