import sqlite3

import pytest

from readest_python.models import Book, ReadingStatus
from readest_python.models import AnnotationKind
from readest_python.storage import LibraryStore


def test_library_round_trip(tmp_path):
    store = LibraryStore(tmp_path / "library.sqlite3")
    book = Book(
        hash="abc123",
        format="EPUB",
        title="Example",
        author="Ada",
        file_path=str(tmp_path / "example.epub"),
        tags=["classic"],
    )

    store.upsert_book(book)
    loaded = store.get_book("abc123")

    assert loaded is not None
    assert loaded.title == "Example"
    assert loaded.author == "Ada"
    assert loaded.tags == ["classic"]

    store.set_progress("abc123", 1.0)
    loaded = store.get_book("abc123")
    assert loaded is not None
    assert loaded.progress == 1.0
    assert loaded.reading_status == ReadingStatus.FINISHED
    store.close()


def test_search_sort_metadata_and_collection_filters(tmp_path):
    store = LibraryStore(tmp_path / "library.sqlite3")
    store.upsert_book(
        Book(hash="one", format="EPUB", title="Zebra", author="Zed", file_path="one.epub")
    )
    store.upsert_book(
        Book(hash="two", format="PDF", title="Apple", author="Ada", file_path="two.pdf")
    )
    store.update_book_metadata("one", " Zebra ", " Zed ", ["classic", " classic", ""])
    collection_id = store.create_collection("Favorites")
    store.add_book_to_collection("one", collection_id)
    store.set_progress("two", 0.4)

    assert [book.hash for book in store.search("", sort_by="author")] == ["two", "one"]
    assert [book.hash for book in store.search("CLASS", collection_id=collection_id)] == ["one"]
    assert [
        book.hash
        for book in store.search("", status=ReadingStatus.READING)
    ] == ["two"]
    assert store.get_book("one").tags == ["classic"]
    store.close()


def test_annotations_and_collection_memberships_follow_book_lifecycle(tmp_path):
    store = LibraryStore(tmp_path / "library.sqlite3")
    store.upsert_book(
        Book(hash="book", format="TXT", title="Notes", author="", file_path="notes.txt")
    )
    first = store.create_collection("First")
    second = store.create_collection("Second")
    store.add_book_to_collection("book", first)
    store.add_book_to_collection("book", second)
    annotation_id = store.add_annotation(
        "book", AnnotationKind.HIGHLIGHT, "important passage", '{"progress":0.2}', "#facc15"
    )

    assert [item.id for item in store.list_annotations("book")] == [annotation_id]
    assert store.search("", collection_id=first)[0].hash == "book"
    assert store.search("", collection_id=second)[0].hash == "book"
    store.delete_book("book")
    assert store.list_annotations("book") == []
    assert store.search("", collection_id=first) == []
    store.close()


def test_empty_title_and_duplicate_collection_are_rejected(tmp_path):
    store = LibraryStore(tmp_path / "library.sqlite3")
    store.upsert_book(
        Book(hash="book", format="TXT", title="Notes", author="", file_path="notes.txt")
    )

    with pytest.raises(ValueError, match="title"):
        store.update_book_metadata("book", " ", "Author", [])

    store.create_collection("Reading")
    with pytest.raises(sqlite3.IntegrityError):
        store.create_collection("reading")
    store.close()


def test_duplicate_import_does_not_replace_saved_book_state(tmp_path):
    store = LibraryStore(tmp_path / "library.sqlite3")
    original = Book(
        hash="same-content",
        format="EPUB",
        title="My edited title",
        author="Author",
        file_path="saved.epub",
        tags=["favorites"],
        progress=0.6,
        reading_status=ReadingStatus.READING,
    )
    duplicate = Book(
        hash="same-content",
        format="EPUB",
        title="Imported metadata",
        author="Author",
        file_path="duplicate.epub",
    )

    assert store.upsert_book(original) is True
    assert store.upsert_book(duplicate) is False
    loaded = store.get_book(original.hash)
    assert loaded is not None
    assert loaded.title == "My edited title"
    assert loaded.file_path == "saved.epub"
    assert loaded.tags == ["favorites"]
    assert loaded.progress == 0.6
    assert loaded.reading_status == ReadingStatus.READING
    store.close()
