from pathlib import Path
import re


def test_prototype_library_starts_without_seeded_books():
    prototype = (
        Path(__file__).parents[1] / "ReadmeBook_UI_Prototype.html"
    ).read_text(encoding="utf-8")

    assert re.search(r'<article\b[^>]*class=["\'][^"\']*\bbook-card\b', prototype) is None
    assert 'id="emptyState"' in prototype
    assert "Your library is empty" in prototype
    assert 'id="emptyImportButton"' in prototype
