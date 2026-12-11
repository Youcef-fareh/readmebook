from __future__ import annotations

from dataclasses import dataclass, field
from datetime import datetime
from enum import StrEnum


class ReadingStatus(StrEnum):
    UNREAD = "unread"
    READING = "reading"
    FINISHED = "finished"
    ABANDONED = "abandoned"


class AnnotationKind(StrEnum):
    BOOKMARK = "bookmark"
    HIGHLIGHT = "highlight"
    NOTE = "note"


@dataclass(slots=True)
class Book:
    hash: str
    format: str
    title: str
    author: str
    file_path: str
    cover_path: str | None = None
    tags: list[str] = field(default_factory=list)
    created_at: str = field(default_factory=lambda: datetime.now().isoformat())
    updated_at: str = field(default_factory=lambda: datetime.now().isoformat())
    progress: float = 0.0
    reading_status: ReadingStatus = ReadingStatus.UNREAD
    page_count: int = 0


@dataclass(slots=True)
class Annotation:
    id: str
    book_hash: str
    kind: AnnotationKind
    text: str
    location: str | None
    color: str | None
    created_at: str
