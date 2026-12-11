from __future__ import annotations

import base64
import hashlib
import html
import importlib
import logging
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
from PySide6.QtCore import QSize, Qt
from PySide6.QtGui import QImage
from PySide6.QtPdf import QPdfDocument
from pypdf import PdfReader
from pypdf.errors import PdfReadError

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

_EPUB_CONTAINER_NS = "urn:oasis:names:tc:opendocument:xmlns:container"
_EPUB_PACKAGE_NS = "http://www.idpf.org/2007/opf"
_EPUB_DC_NS = "http://purl.org/dc/elements/1.1/"
_logger = logging.getLogger(__name__)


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


def _epub_package(path: Path) -> tuple[
    str,
    str,
    dict[str, tuple[str, str, str]],
    list[str],
    str | None,
]:
    with zipfile.ZipFile(path) as archive:
        container = ElementTree.fromstring(archive.read("META-INF/container.xml"))
        rootfile = container.find(f".//{{{_EPUB_CONTAINER_NS}}}rootfile")
        if rootfile is None or not rootfile.get("full-path"):
            raise ValueError("EPUB package does not identify its OPF file.")
        package_path = posixpath.normpath(unquote(rootfile.attrib["full-path"]))
        package_dir = posixpath.dirname(package_path)
        package = ElementTree.fromstring(archive.read(package_path))
        metadata = package.find(f"{{{_EPUB_PACKAGE_NS}}}metadata")
        manifest = package.find(f"{{{_EPUB_PACKAGE_NS}}}manifest")
        spine = package.find(f"{{{_EPUB_PACKAGE_NS}}}spine")
        if manifest is None or spine is None:
            raise ValueError("EPUB package is missing its manifest or reading order.")

        items: dict[str, tuple[str, str, str]] = {}
        for item in manifest.findall(f"{{{_EPUB_PACKAGE_NS}}}item"):
            item_id = item.get("id")
            href = item.get("href")
            if not item_id or not href:
                continue
            member_path = _epub_member_path(package_dir, href)
            if member_path is not None:
                items[item_id] = (
                    member_path,
                    item.get("media-type", ""),
                    item.get("properties", ""),
                )

        def metadata_value(tag_name: str) -> str | None:
            if metadata is None:
                return None
            tag = f"{{{_EPUB_DC_NS}}}{tag_name}"
            element = metadata.find(tag)
            return element.text.strip() if element is not None and element.text else None

        cover_id = None
        if metadata is not None:
            cover_id = next(
                (
                    element.get("content")
                    for element in metadata.findall(f"{{{_EPUB_PACKAGE_NS}}}meta")
                    if element.get("name") == "cover" and element.get("content")
                ),
                None,
            )
        cover_item = next(
            (
                item_id
                for item_id, (_member, _media_type, properties) in items.items()
                if "cover-image" in properties.split()
            ),
            cover_id,
        )
        if cover_item is None:
            cover_item = next(
                (
                    item_id
                    for item_id, (member, media_type, _properties) in items.items()
                    if media_type.startswith("image/")
                    and "cover" in f"{item_id} {posixpath.basename(member)}".casefold()
                ),
                None,
            )
        cover_path = items.get(cover_item, (None, "", ""))[0] if cover_item else None

        document_items = {
            item_id: member_path
            for item_id, (member_path, media_type, properties) in items.items()
            if media_type in {"application/xhtml+xml", "text/html"}
            and "nav" not in properties.split()
        }
        ordered_paths = [
            document_items[itemref.get("idref", "")]
            for itemref in spine.findall(f"{{{_EPUB_PACKAGE_NS}}}itemref")
            if itemref.get("idref") in document_items
        ]
        if not ordered_paths:
            ordered_paths = list(document_items.values())
        if not ordered_paths:
            raise ValueError("EPUB package contains no readable chapters.")

        return (
            metadata_value("title") or path.stem,
            metadata_value("creator") or "Unknown",
            items,
            ordered_paths,
            cover_path,
        )


def _epub_member_path(base_dir: str, href: str) -> str | None:
    parsed = urlsplit(href)
    if parsed.scheme or parsed.netloc:
        return None
    member_path = posixpath.normpath(
        posixpath.join(base_dir, unquote(parsed.path))
    )
    if member_path in {"", ".", ".."} or member_path.startswith("../"):
        return None
    return member_path


def epub_metadata(path: Path) -> tuple[str, str, str | None]:
    title, author, _items, _ordered_paths, _cover_path = _epub_package(path)
    return title, author, None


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
    _title, _author, items, ordered_paths, _cover_path = _epub_package(path)
    sections: list[tuple[str, str]] = []
    with zipfile.ZipFile(path) as archive:
        for index, item_path in enumerate(ordered_paths, start=1):
            source = archive.read(item_path).decode("utf-8", "replace")
            soup = BeautifulSoup(source, "html.parser")
            base_dir = posixpath.dirname(item_path)
            for tag in soup.find_all(["img", "image"]):
                for attribute in ("src", "href", "xlink:href"):
                    source_url = urlsplit(tag.get(attribute, ""))
                    if not source_url.path or source_url.scheme or source_url.netloc:
                        continue
                    resource_path = _epub_member_path(base_dir, tag[attribute])
                    if resource_path is None:
                        continue
                    try:
                        content = archive.read(resource_path)
                    except KeyError:
                        continue
                    media_type = next(
                        (
                            item_media_type
                            for item_path, item_media_type, _properties in items.values()
                            if item_path == resource_path
                        ),
                        "",
                    )
                    mime_type = media_type or mimetypes.guess_type(resource_path)[0]
                    if mime_type and mime_type.startswith("image/"):
                        encoded = base64.b64encode(content).decode("ascii")
                        tag[attribute] = f"data:{mime_type};base64,{encoded}"
            content = str(soup.body) if soup.body else str(soup)
            sections.append(
                (_document_title(content, f"Section {index}"), content)
            )
    return sections


def _epub_cover(path: Path) -> bytes | None:
    _title, _author, _items, _ordered_paths, cover_path = _epub_package(path)
    if cover_path is None:
        return None
    try:
        with zipfile.ZipFile(path) as archive:
            return archive.read(cover_path)
    except KeyError:
        return None


def _write_cover_thumbnail(image: QImage, path: Path) -> str | None:
    if image.isNull():
        return None
    image = image.scaled(
        QSize(360, 540),
        Qt.AspectRatioMode.KeepAspectRatio,
        Qt.TransformationMode.SmoothTransformation,
    )
    path.parent.mkdir(parents=True, exist_ok=True)
    if not image.save(str(path), "JPEG", 88):
        raise OSError(f"Could not save cover thumbnail: {path}")
    return str(path)


def extract_cover(source: Path, library_root: Path, book_hash: str) -> str | None:
    cover_path = library_root / "Covers" / f"{book_hash}.jpg"
    try:
        suffix = source.suffix.lower()
        if suffix == ".epub":
            image = QImage()
            content = _epub_cover(source)
            if content is None or not image.loadFromData(content):
                return None
            return _write_cover_thumbnail(image, cover_path)
        if suffix == ".pdf":
            document = QPdfDocument()
            try:
                if document.load(str(source)) != QPdfDocument.Error.None_:
                    return None
                if document.pageCount() < 1:
                    return None
                page_size = document.pagePointSize(0)
                scale = min(360 / page_size.width(), 540 / page_size.height())
                size = QSize(
                    max(1, round(page_size.width() * scale)),
                    max(1, round(page_size.height() * scale)),
                )
                return _write_cover_thumbnail(document.render(0, size), cover_path)
            finally:
                document.close()
    except (OSError, RuntimeError, ValueError, zipfile.BadZipFile) as exc:
        _logger.warning("Unable to extract cover from %s: %s", source, exc)
    return None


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


def _render_pdf_page(
    document: QPdfDocument,
    page_index: int,
    cache_dir: Path,
    max_size: QSize = QSize(900, 1200),
) -> str:
    page_size = document.pagePointSize(page_index)
    if page_size.isEmpty():
        raise ValueError(f"PDF page {page_index + 1} has invalid dimensions.")
    scale = min(
        max_size.width() / page_size.width(),
        max_size.height() / page_size.height(),
    )
    render_size = QSize(
        max(1, round(page_size.width() * scale)),
        max(1, round(page_size.height() * scale)),
    )
    cache_dir.mkdir(parents=True, exist_ok=True)
    target = cache_dir / f"page-{page_index + 1:05}.jpg"
    if not target.is_file():
        image = document.render(page_index, render_size)
        if image.isNull() or not image.save(str(target), "JPEG", 82):
            raise OSError(f"Could not render PDF page {page_index + 1}.")
    return target.as_uri()


def _pdf_sections(path: Path) -> list[tuple[str, str]]:
    reader = PdfReader(str(path), strict=False)
    extracted_pages: list[str] = []
    for index, page in enumerate(reader.pages, start=1):
        try:
            extracted_pages.append(page.extract_text() or "")
        except (
            KeyError,
            PdfReadError,
            TypeError,
            ValueError,
            NotImplementedError,
        ) as exc:
            _logger.warning(
                "Could not extract text from PDF page %s in %s: %s",
                index,
                path,
                exc,
            )
            extracted_pages.append("")

    image_urls: dict[int, str] = {}
    if any(not text.strip() for text in extracted_pages):
        cache_dir = (
            Path(tempfile.gettempdir()) / "readest-pdf" / file_hash(path)
        )
        document = QPdfDocument()
        try:
            if document.load(str(path)) != QPdfDocument.Error.None_:
                _logger.warning("Qt could not render PDF pages from %s.", path)
            else:
                for index, text in enumerate(extracted_pages):
                    if text.strip():
                        continue
                    try:
                        image_urls[index] = _render_pdf_page(
                            document, index, cache_dir
                        )
                    except (OSError, ValueError) as exc:
                        _logger.warning(
                            "Could not render PDF page %s in %s: %s",
                            index + 1,
                            path,
                            exc,
                        )
        finally:
            document.close()

    sections = []
    for index, text in enumerate(extracted_pages):
        content = f"<section><h2>Page {index + 1}</h2>"
        if index in image_urls:
            content += (
                f'<img src="{html.escape(image_urls[index], quote=True)}" '
                f'alt="PDF page {index + 1}" style="display:block;max-width:100%;height:auto">'
            )
        if text.strip():
            content += f"<p>{html.escape(text)}</p>"
        content += "</section>"
        sections.append((f"Page {index + 1}", content))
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
            return _pdf_sections(extracted_path)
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
        return _pdf_sections(path)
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

    target.parent.mkdir(parents=True, exist_ok=True)
    if not target.exists():
        shutil.copy2(source, target)

    cover_path = extract_cover(source, library_root, book_hash)
    book = Book(
        hash=book_hash,
        format=format_for(source),
        title=title,
        author=author,
        file_path=str(target),
        cover_path=cover_path,
        page_count=page_count,
    )
    return book, target == source
