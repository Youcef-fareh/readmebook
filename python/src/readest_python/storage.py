from __future__ import annotations

import json
import sqlite3
import uuid
from pathlib import Path

from .models import Annotation, AnnotationKind, Book, ReadingStatus


class LibraryStore:
    _SORT_ORDERS = {
        "title": "title COLLATE NOCASE",
        "author": "author COLLATE NOCASE, title COLLATE NOCASE",
        "recent": "datetime(updated_at) DESC, title COLLATE NOCASE",
        "progress": "progress DESC, title COLLATE NOCASE",
    }

    def __init__(self, database_path: Path) -> None:
        self.database_path = database_path
        self.database_path.parent.mkdir(parents=True, exist_ok=True)
        self.connection = sqlite3.connect(self.database_path)
        self.connection.row_factory = sqlite3.Row
        self.connection.execute("PRAGMA foreign_keys=ON")
        self._migrate()

    def close(self) -> None:
        self.connection.close()

    def _migrate(self) -> None:
        self.connection.executescript(
            """
            PRAGMA journal_mode=WAL;
            CREATE TABLE IF NOT EXISTS books (
                hash TEXT PRIMARY KEY,
                format TEXT NOT NULL,
                title TEXT NOT NULL,
                author TEXT NOT NULL DEFAULT '',
                file_path TEXT NOT NULL,
                cover_path TEXT,
                tags TEXT NOT NULL DEFAULT '[]',
                created_at TEXT NOT NULL,
                updated_at TEXT NOT NULL,
                progress REAL NOT NULL DEFAULT 0,
                reading_status TEXT NOT NULL DEFAULT 'unread',
                page_count INTEGER NOT NULL DEFAULT 0
            );
            CREATE TABLE IF NOT EXISTS annotations (
                id TEXT PRIMARY KEY,
                book_hash TEXT NOT NULL,
                kind TEXT NOT NULL,
                text TEXT NOT NULL,
                location TEXT,
                color TEXT,
                created_at TEXT NOT NULL,
                FOREIGN KEY(book_hash) REFERENCES books(hash) ON DELETE CASCADE
            );
            CREATE INDEX IF NOT EXISTS idx_annotations_book ON annotations(book_hash);
            CREATE TABLE IF NOT EXISTS collections (
                id INTEGER PRIMARY KEY,
                name TEXT NOT NULL COLLATE NOCASE UNIQUE
            );
            CREATE TABLE IF NOT EXISTS collection_books (
                collection_id INTEGER NOT NULL,
                book_hash TEXT NOT NULL,
                PRIMARY KEY (collection_id, book_hash),
                FOREIGN KEY(collection_id) REFERENCES collections(id) ON DELETE CASCADE,
                FOREIGN KEY(book_hash) REFERENCES books(hash) ON DELETE CASCADE
            );
            """
        )
        self.connection.commit()

    def upsert_book(self, book: Book) -> bool:
        cursor = self.connection.execute(
            """
            INSERT INTO books (
                hash, format, title, author, file_path, cover_path, tags,
                created_at, updated_at, progress, reading_status, page_count
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(hash) DO NOTHING
            """,
            (
                book.hash,
                book.format,
                book.title,
                book.author,
                book.file_path,
                book.cover_path,
                json.dumps(book.tags, ensure_ascii=False),
                book.created_at,
                book.updated_at,
                book.progress,
                book.reading_status.value,
                book.page_count,
            ),
        )
        self.connection.commit()
        return cursor.rowcount > 0

    def get_book(self, book_hash: str) -> Book | None:
        row = self.connection.execute(
            "SELECT * FROM books WHERE hash = ?", (book_hash,)
        ).fetchone()
        return self._row_to_book(row) if row else None

    def list_books(
        self,
        include_deleted: bool = False,
        *,
        sort_by: str = "title",
        status: ReadingStatus | None = None,
        collection_id: int | None = None,
    ) -> list[Book]:
        del include_deleted
        return self.search(
            "",
            sort_by=sort_by,
            status=status,
            collection_id=collection_id,
        )

    def delete_book(self, book_hash: str) -> None:
        self.connection.execute("DELETE FROM books WHERE hash = ?", (book_hash,))
        self.connection.commit()

    def set_book_cover(self, book_hash: str, cover_path: str) -> None:
        self.connection.execute(
            "UPDATE books SET cover_path=? WHERE hash=?",
            (cover_path, book_hash),
        )
        self.connection.commit()

    def search(
        self,
        query: str,
        *,
        sort_by: str = "title",
        status: ReadingStatus | None = None,
        collection_id: int | None = None,
    ) -> list[Book]:
        order_by = self._SORT_ORDERS.get(sort_by)
        if order_by is None:
            raise ValueError(f"Unsupported sort order: {sort_by}")

        conditions: list[str] = []
        parameters: list[object] = []
        normalized_query = query.strip()
        if normalized_query:
            needle = f"%{normalized_query}%"
            conditions.append(
                "(title LIKE ? COLLATE NOCASE OR author LIKE ? COLLATE NOCASE "
                "OR tags LIKE ? COLLATE NOCASE)"
            )
            parameters.extend((needle, needle, needle))
        if status is not None:
            conditions.append("reading_status = ?")
            parameters.append(status.value)
        if collection_id is not None:
            conditions.append(
                "EXISTS (SELECT 1 FROM collection_books cb "
                "WHERE cb.book_hash=books.hash AND cb.collection_id=?)"
            )
            parameters.append(collection_id)

        where_clause = f"WHERE {' AND '.join(conditions)}" if conditions else ""
        rows = self.connection.execute(
            f"SELECT * FROM books {where_clause} ORDER BY {order_by}",
            parameters,
        ).fetchall()
        return [self._row_to_book(row) for row in rows]

    def update_book_metadata(
        self, book_hash: str, title: str, author: str, tags: list[str]
    ) -> None:
        normalized_title = title.strip()
        if not normalized_title:
            raise ValueError("Book title cannot be empty")
        normalized_tags = list(dict.fromkeys(tag.strip() for tag in tags if tag.strip()))
        self.connection.execute(
            """
            UPDATE books
            SET title=?, author=?, tags=?, updated_at=datetime('now')
            WHERE hash=?
            """,
            (
                normalized_title,
                author.strip(),
                json.dumps(normalized_tags, ensure_ascii=False),
                book_hash,
            ),
        )
        self.connection.commit()

    def create_collection(self, name: str) -> int:
        normalized_name = name.strip()
        if not normalized_name:
            raise ValueError("Collection name cannot be empty")
        cursor = self.connection.execute(
            "INSERT INTO collections (name) VALUES (?)", (normalized_name,)
        )
        self.connection.commit()
        return int(cursor.lastrowid)

    def list_collections(self) -> list[tuple[int, str]]:
        rows = self.connection.execute(
            "SELECT id, name FROM collections ORDER BY name COLLATE NOCASE"
        ).fetchall()
        return [(row["id"], row["name"]) for row in rows]

    def set_book_collection(self, book_hash: str, collection_id: int | None) -> None:
        self.connection.execute(
            "DELETE FROM collection_books WHERE book_hash=?", (book_hash,)
        )
        if collection_id is not None:
            self.connection.execute(
                "INSERT INTO collection_books (collection_id, book_hash) VALUES (?, ?)",
                (collection_id, book_hash),
            )
        self.connection.commit()

    def add_book_to_collection(self, book_hash: str, collection_id: int) -> None:
        self.connection.execute(
            "INSERT OR IGNORE INTO collection_books (collection_id, book_hash) VALUES (?, ?)",
            (collection_id, book_hash),
        )
        self.connection.commit()

    def remove_book_from_collection(self, book_hash: str, collection_id: int) -> None:
        self.connection.execute(
            "DELETE FROM collection_books WHERE book_hash=? AND collection_id=?",
            (book_hash, collection_id),
        )
        self.connection.commit()

    def add_annotation(
        self,
        book_hash: str,
        kind: AnnotationKind,
        text: str,
        location: str | None,
        color: str | None = None,
    ) -> str:
        annotation_id = str(uuid.uuid4())
        self.connection.execute(
            """
            INSERT INTO annotations
                (id, book_hash, kind, text, location, color, created_at)
            VALUES (?, ?, ?, ?, ?, ?, datetime('now'))
            """,
            (annotation_id, book_hash, kind.value, text, location, color),
        )
        self.connection.commit()
        return annotation_id

    def list_annotations(self, book_hash: str) -> list[Annotation]:
        rows = self.connection.execute(
            "SELECT * FROM annotations WHERE book_hash=? ORDER BY created_at, id",
            (book_hash,),
        ).fetchall()
        return [
            Annotation(
                id=row["id"],
                book_hash=row["book_hash"],
                kind=AnnotationKind(row["kind"]),
                text=row["text"],
                location=row["location"],
                color=row["color"],
                created_at=row["created_at"],
            )
            for row in rows
        ]

    def delete_annotation(self, annotation_id: str) -> None:
        self.connection.execute("DELETE FROM annotations WHERE id=?", (annotation_id,))
        self.connection.commit()

    def set_progress(self, book_hash: str, progress: float) -> None:
        progress = max(0.0, min(1.0, progress))
        status = ReadingStatus.FINISHED if progress >= 0.995 else ReadingStatus.READING
        self.connection.execute(
            """
            UPDATE books
            SET progress=?, reading_status=?, updated_at=datetime('now')
            WHERE hash=?
            """,
            (progress, status.value, book_hash),
        )
        self.connection.commit()

    @staticmethod
    def _row_to_book(row: sqlite3.Row) -> Book:
        return Book(
            hash=row["hash"],
            format=row["format"],
            title=row["title"],
            author=row["author"],
            file_path=row["file_path"],
            cover_path=row["cover_path"],
            tags=json.loads(row["tags"]),
            created_at=row["created_at"],
            updated_at=row["updated_at"],
            progress=row["progress"],
            reading_status=ReadingStatus(row["reading_status"]),
            page_count=row["page_count"],
        )
