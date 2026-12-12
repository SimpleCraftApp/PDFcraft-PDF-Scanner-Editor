"""Independently compare the two synthetic SecurityChecks exports with pypdf and Pillow."""
from pathlib import Path
from pypdf import PdfReader
from PIL import ImageChops

folder = Path(__file__).resolve().parent / "work/stage10"


def images(name):
    path = folder / name
    reader = PdfReader(path, strict=True)
    assert len(reader.pages) == 2 and reader.metadata is None and not reader.is_encrypted
    assert set(reader.root_object) == {"/Type", "/Pages"} and "/Prev" not in reader.trailer
    assert b"Original title" not in path.read_bytes()
    for page in reader.pages:
        assert not page.extract_text() and "/Annots" not in page and "/AA" not in page
        assert len(page.images) == 1
        assert all(op in (b"q", b"rg", b"re", b"f", b"W", b"n", b"cm", b"Do", b"Q") for _, op in page.get_contents().operations)
        yield page.images[0].image.convert("RGB")


clean, last = images("clean.pdf")
masked, final = images("proof.pdf")
assert clean.size == masked.size and last.size == final.size
assert ImageChops.difference(last, final).getbbox() is None
edge = masked.height * 15 // 100
box = (0, 0, masked.width, edge)
assert clean.crop(box).getbbox() and not masked.crop(box).getbbox()
assert ImageChops.difference(clean, masked).getbbox()[3] <= edge + 3
print("Verified catalog, image-only pages, black band and retained pixels", masked.size, edge)
