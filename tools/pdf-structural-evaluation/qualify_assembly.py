"""Verify representative Stage 4B vector assemblies with a separately maintained renderer."""

import hashlib
import json
import re
import subprocess
import tempfile
from pathlib import Path
from pypdf import PdfReader

LAB = Path(__file__).resolve().parent
HOST = LAB / "work/build/windows-x64/bridge/structural_host.exe"


def vector_pdf(path: Path, width: int, height: int) -> None:
    stream = b"1 0 0 rg 30 35 50 20 re f\n0 g BT /F1 12 Tf 110 105 Td (VECTOR CHECK) Tj ET\n"
    objects = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        (f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 {width} {height}] "
         "/Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>").encode(),
        b"<< /Length %d >>\nstream\n" % len(stream) + stream + b"endstream",
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
    ]
    output = b"%PDF-1.4\n"
    offsets = []
    for index, obj in enumerate(objects, 1):
        offsets.append(len(output))
        output += b"%d 0 obj\n" % index + obj + b"\nendobj\n"
    xref = len(output)
    output += b"xref\n0 6\n0000000000 65535 f \n"
    output += b"".join(b"%010d 00000 n \n" % offset for offset in offsets)
    output += b"trailer\n<< /Root 1 0 R /Size 6 >>\nstartxref\n%d\n%%%%EOF\n" % xref
    path.write_bytes(output)


def sample(path: Path, page: int, work: Path):
    prefix = work / f"raster-{page}"
    subprocess.run(
        ["pdftoppm", "-f", str(page), "-l", str(page), "-r", "72", "-cropbox", "-singlefile", str(path), str(prefix)],
        check=True, capture_output=True,
    )
    ppm = prefix.with_suffix(".ppm").read_bytes()
    header = re.match(rb"P6\s+(\d+)\s+(\d+)\s+255\s", ppm)
    assert header is not None
    width, height = map(int, header.groups())
    pixels = memoryview(ppm)[header.end():]
    assert len(pixels) == width * height * 3
    red = [i // 3 for i in range(0, len(pixels), 3) if pixels[i] > 210 and pixels[i + 1] < 35 and pixels[i + 2] < 35]
    mark = [min(i % width for i in red), min(i // width for i in red),
            max(i % width for i in red) + 1, max(i // width for i in red) + 1] if red else None
    return {"visible_size_points": [width, height], "red_mark_bounds": mark}


def digest(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def assembly(work: Path) -> dict:
    first, second, output = [work / name for name in ("first.pdf", "second.pdf", "assembly.pdf")]
    vector_pdf(first, 300, 200)
    vector_pdf(second, 230, 180)
    originals = [digest(first), digest(second)]
    rows = [
        [0, 0, 90, 10, 20, 30, 40, 0, 0, 0, 0],
        [1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0],
        [0, 0, 0, 0, 0, 0, 0, 400, 300, 20, 1],
        [0, 0, 0, 0, 0, 0, 0, 200, 160, 10, 2],
        [-1, 0, 0, 0, 0, 0, 0, 120, 180, 0, 0],
    ]
    wire = ",".join(str(value) for row in rows for value in row)
    result = json.loads(subprocess.check_output([HOST, "3", output, "0", wire, first, second], input=b"\n"))
    assert result["code"] == 0 and result["pages"] == len(rows), result
    info = subprocess.check_output(["pdfinfo", "-box", "-f", "1", "-l", str(len(rows)), output], text=True)
    measured = [sample(output, page, work) for page in range(1, len(rows) + 1)]
    assert [item["visible_size_points"] for item in measured] == [[160, 240], [230, 180], [400, 300], [200, 160], [120, 180]], measured
    expected = [[25, 10, 45, 60], [30, 125, 80, 145], [80, 195, 130, 215], [28, 107, 58, 119], None]
    for actual, mark in zip(measured, expected):
        bounds = actual["red_mark_bounds"]
        assert (bounds is None if mark is None else
                bounds is not None and all(abs(a - b) <= 1 for a, b in zip(bounds, mark))), measured
    reader = PdfReader(output)
    assert len(reader.pages) == len(rows)
    assert all("VECTOR CHECK" in reader.pages[index].extract_text() for index in (2, 3))
    assert [digest(first), digest(second)] == originals
    assert re.search(r"Page\s+1 rot:\s+90\b", info)
    for mode in ("1", "2"):
        assert re.search(rf"Page\s+{int(mode) + 2} rot:\s+0\b", info)
    return {"engine": "QPDF 12.4.3", "validation": "independent Poppler pdfinfo and pdftoppm, and pypdf text extraction",
            "operation_result": result, "pages": measured, "unchanged_source_sha256": originals,
            "output_bytes": output.stat().st_size, "resized_pages_with_extractable_text": 2}


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="page-assembly-", dir=LAB / "work") as directory:
        print(json.dumps(assembly(Path(directory)), indent=2))
