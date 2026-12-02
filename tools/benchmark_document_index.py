"""Synthetic host-side SQLite benchmark. Run from any directory with Python 3."""
from pathlib import Path
import re
import sqlite3
from statistics import median
from time import perf_counter

STORE = (
    Path(__file__).resolve().parents[1]
    / "app/src/main/java/com/simplecraft/pdfcraft/documents/SqliteDocumentStore.kt"
).read_text(encoding="utf-8")
TABLES = re.findall(r'db.execSQL\("""\s*(CREATE TABLE.*?)\s*"""', STORE, re.S)
INDEXES = re.findall(r'db.execSQL\("(CREATE INDEX[^"]+)"\)', STORE)
SELECT = re.search(r'const val select = """(.*?)"""', STORE, re.S).group(1)
PRIORITY = re.search(r'const val priority = """(.*?)"""', STORE, re.S).group(1)
SELECT = SELECT.replace("$priority", PRIORITY)
BATCH = 128
PAGE = 100


def measure(query, iterations=25):
    durations = []
    for _ in range(iterations):
        start = perf_counter()
        query()
        durations.append((perf_counter() - start) * 1000)
    return median(durations)


def seed(db, count):
    for base in range(0, count, BATCH):
        documents, locations = [], []
        for index in range(base, min(base + BATCH, count)):
            name = f"Report {index:06d}.pdf"
            key = f"{index:064x}"
            documents.append((key, name, name.lower(), "application/pdf", index * 24, index + 1))
            locations.append((key, f"content://fixture/tree/root/document/{index}", "Fixture"))
        with db:
            db.executemany("INSERT INTO documents (id,name,search_name,mime,bytes,modified) VALUES (?,?,?,?,?,?)", documents)
            db.executemany("""
                INSERT INTO locations VALUES (?,?,?,'FOLDER','PERSISTED','AVAILABLE','root','root','first')
            """, locations)


def query(db, search="", by_size=False, offset=0):
    condition = " WHERE d.search_name LIKE ? ESCAPE '\\'" if search else ""
    args = (search,) if search else ()
    sort = "d.bytes IS NULL, d.bytes DESC, d.id" if by_size else "d.search_name ASC, d.id"
    total = db.execute(f"SELECT count(*) FROM documents d{condition}", args).fetchone()[0]
    rows = db.execute(f"""
        {SELECT} WHERE d.id IN (
            SELECT d.id FROM documents d{condition} ORDER BY {sort} LIMIT ? OFFSET ?
        ) ORDER BY {sort}
    """, (*args, PAGE, offset)).fetchall()
    assert len(rows) == max(0, min(PAGE, total - offset))


def benchmark(count):
    with sqlite3.connect(":memory:") as db:
        db.execute("PRAGMA foreign_keys = ON")
        for sql in TABLES + INDEXES:
            db.execute(sql)
        start = perf_counter()
        seed(db, count)
        indexing = (perf_counter() - start) * 1000
        listing = measure(lambda: query(db))
        sorting = measure(lambda: query(db, by_size=True, offset=max(0, count - PAGE)))
        search = measure(lambda: query(db, "%42%"))
    return indexing, listing, sorting, search


if __name__ == "__main__":
    print(f"SQLite {sqlite3.sqlite_version}, in-memory synthetic rows")
    print("Documents | Batch insertion ms | First page ms | Final size-sorted page ms | Search + count ms")
    for size in (100, 1_000, 10_000):
        print(f"{size:>9,} | " + " | ".join(f"{value:.2f}" for value in benchmark(size)))
