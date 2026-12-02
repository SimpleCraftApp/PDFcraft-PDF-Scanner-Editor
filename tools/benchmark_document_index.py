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
ALTERATIONS = re.findall(r'db.execSQL\("(ALTER TABLE[^"]+)"\)', STORE)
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
    condition = " WHERE d.hidden = 0"
    if search:
        condition += """ AND (
            d.search_name LIKE ? ESCAPE '\\' OR
            EXISTS (SELECT 1 FROM tags t WHERE t.doc = d.id AND t.search_name LIKE ? ESCAPE '\\') OR
            EXISTS (SELECT 1 FROM collection_docs c JOIN collections k ON k.id = c.collection
                WHERE c.doc = d.id AND k.search_name LIKE ? ESCAPE '\\') OR
            EXISTS (SELECT 1 FROM locations x JOIN folders f ON f.id = x.parent
                WHERE x.doc = d.id AND f.search_name LIKE ? ESCAPE '\\')
        )"""
    args = (search,) * 4 if search else ()
    sort = "d.bytes IS NULL, d.bytes DESC, d.id" if by_size else "d.search_name ASC, d.id"
    total = db.execute(f"SELECT count(*), total(bytes), count(bytes) FROM documents d{condition}", args).fetchone()[0]
    rows = db.execute(f"""
        {SELECT} WHERE d.id IN (
            SELECT d.id FROM documents d{condition} ORDER BY {sort} LIMIT ? OFFSET ?
        ) ORDER BY {sort}
    """, (*args, PAGE, offset)).fetchall()
    assert len(rows) == max(0, min(PAGE, total - offset))


def benchmark(count):
    with sqlite3.connect(":memory:") as db:
        db.execute("PRAGMA foreign_keys = ON")
        for sql in TABLES + ALTERATIONS + INDEXES:
            db.execute(sql)
        start = perf_counter()
        seed(db, count)
        indexing = (perf_counter() - start) * 1000
        listing = measure(lambda: query(db))
        sorting = measure(lambda: query(db, by_size=True, offset=max(0, count - PAGE)))
        search = measure(lambda: query(db, "%42%"))
        visible = [row[0] for row in db.execute("SELECT id FROM documents ORDER BY search_name LIMIT 100")]
        selected = set(visible[::2])
        selection = measure(lambda: selected.intersection(visible))
        def batch_favourite():
            with db:
                db.executemany("UPDATE documents SET favourite = 1 - favourite WHERE id = ?", ((id_,) for id_ in visible))
        batch = measure(batch_favourite)
    return indexing, listing, sorting, search, selection, batch


if __name__ == "__main__":
    print(f"SQLite {sqlite3.sqlite_version}, in-memory synthetic rows")
    print("Documents | Insert ms | First page ms | Last size-sorted page ms | Search ms | Visible selection ms | Batch favourite ms")
    for size in (100, 1_000, 10_000):
        print(f"{size:>9,} | " + " | ".join(f"{value:.2f}" for value in benchmark(size)))
