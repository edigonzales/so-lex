"""Check the exact public pilot selection through paginated MCP metadata."""
from pathlib import Path


def pilot_rows(metadata):
    first = metadata()
    assert first["total"] == 150 and first["page"] == 1 and len(first["results"]) == 10
    rows = first["results"] + [r for page in range(2, 16) for r in metadata(page=page)["results"]]
    expected = (Path(__file__).resolve().parents[1] / "rrb.txt").read_text().splitlines()
    actual = {r["rrb"] for r in rows}
    assert len(rows) == len(actual) == len(expected) == 150
    assert actual == set(expected), (set(expected) - actual, actual - set(expected))
    return rows
