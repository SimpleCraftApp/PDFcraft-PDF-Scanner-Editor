"""Generate synthetic Stage 9 fixtures and independently verify saved content."""
import argparse
import hashlib
import json
import subprocess
import time
from pathlib import Path

from qualify_editing import stream


IMAGE = b"/Type /XObject /Subtype /Image /ColorSpace /DeviceRGB /BitsPerComponent 8 /Width 2 /Height 2"
ORIGINAL = bytes.fromhex("FF0000 00FF00 0000FF FFFF00")
REPLACEMENT = bytes.fromhex("20A2B8 80CE35 9972C9 191919")
TEXT = b"q BT /F1 18 Tf 0 0 0 rg 1 0 0 1 60 650 Tm (Original title) Tj ET Q"
REMOVE = b"q BT /F1 10 Tf 60 405 Td (Remove me) Tj ET Q"
SECOND_IMAGE = b"q 100 0 0 90 275 460 cm /Img Do Q"


def write_pdf(path, objects):
    raw = b"%PDF-1.7\n%\xe2\xe3\xcf\xd3\n"
    positions = []
    for i, value in enumerate(objects, 1):
        positions.append(len(raw))
        raw += f"{i} 0 obj\n".encode() + value + b"\nendobj\n"
    xref = len(raw)
    size = len(positions) + 1
    raw += f"xref\n0 {size}\n0000000000 65535 f \n".encode()
    raw += b"".join(f"{pos:010d} 00000 n \n".encode() for pos in positions)
    raw += f"trailer\n<< /Size {size} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode()
    path.write_bytes(raw)


def fixtures(folder):
    folder.mkdir(parents=True, exist_ok=True)
    root = b"<< /Type /Catalog /Pages 2 0 R >>"
    write_pdf(folder / "content.pdf", [
        root, b"<< /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 /Resources 7 0 R >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 500 700] /Contents 5 0 R >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 500 700] /Contents 6 0 R >>",
        stream(b"\n".join((TEXT, b"q 90 0 0 70 55 440 cm /Img Do Q", SECOND_IMAGE,
                           b"q .2 .3 .4 rg 40 580 100 20 re f Q", REMOVE)) + b"\n"),
        stream(b"q BT /F1 18 Tf 60 650 Td (Untouched page) Tj ET Q\n" + SECOND_IMAGE + b"\n"),
        b"<< /Font << /F1 << /Type /Font /Subtype /Type1 /BaseFont /Helvetica >> >> /XObject << /Img 8 0 R >> >>",
        stream(ORIGINAL, IMAGE),
    ])
    donor = [
        root, b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 500 700] /Contents 4 0 R /Resources << /XObject << /Img 5 0 R >> >> >>",
        stream(b"q 280 0 0 280 55 300 cm /Img Do Q\n"),
        stream(REPLACEMENT, IMAGE),
    ]
    write_pdf(folder / "raster.pdf", donor)
    from PIL import Image

    Image.frombytes("RGB", (2, 2), REPLACEMENT).save(folder / "replacement.png")


def command(action, object_id=-1, x=0, y=0, w=0, h=0, angle=0, rgb=0, style=0, text=""):
    return [action, 0, object_id, -1, x, y, w, h, angle, rgb, style, len(text), *map(ord, text)]


def run(host, mode, output, wire, sources, success=True):
    if output.exists():
        output.unlink()
    start = time.perf_counter()
    p = subprocess.run([str(host), str(mode), str(output), "0", ",".join(map(str, wire)), *map(str, sources)],
                       input="", capture_output=True, text=True, check=True)
    result = json.loads(p.stdout)
    result["elapsed_ms"] = round((time.perf_counter() - start) * 1000, 2)
    if success:
        assert result["code"] == 0 and output.is_file(), result
    else:
        assert result["code"] != 0 and not output.exists(), result
    return result


def render(path, base):
    subprocess.run(["pdftoppm", "-r", "96", "-png", "-cropbox", str(path), str(base)], check=True)


def qualify(host, folder, output):
    from PIL import Image, ImageChops
    from pypdf import PdfReader, PdfWriter
    from pypdf.annotations import Text

    output.mkdir(parents=True, exist_ok=True)
    source, donor = folder / "content.pdf", folder / "raster.pdf"
    initial_hash = hashlib.sha256(source.read_bytes()).hexdigest()
    edits = [
        command(1, 0, 1200, 1000, 20, rgb=0x172c58, style=1, text="Revised title"),
        command(6, 1, 950, 3900, 1800, 1300, angle=90, style=1),
        command(7, 3, 800, 1750, 2000, 300, rgb=0xad2539),
        command(0, 4),
        command(4, x=1200, y=7700, w=15, style=3, text="Inserted text"),
        command(3, 2, 5600, 5800, 1900, 1000, angle=180),
        command(5, x=7600, y=6600, w=1400, h=900),
    ]
    edited = output / "edited.pdf"
    wire = [len(edits), *(value for row in edits for value in row)]
    timings = [run(host, 9, edited, wire, [source, donor]) for _ in range(7)]
    before, after = PdfReader(source), PdfReader(edited)
    assert len(before.pages) == len(after.pages) == 2
    page = after.pages[0]
    assert "Revised title" in page.extract_text() and "Inserted text" in page.extract_text()
    assert "Original title" not in page.extract_text() and "Remove me" not in page.extract_text()
    assert SECOND_IMAGE in page.get_contents().get_data()
    xobjects = page["/Resources"]["/XObject"]
    assert xobjects["/Img"].get_data() == ORIGINAL
    assert xobjects["/PDFcraftImage1"].get_data() == REPLACEMENT
    assert xobjects["/PDFcraftImage2"].get_data() == REPLACEMENT
    assert after.pages[1]["/Resources"]["/XObject"]["/Img"].indirect_reference == xobjects["/Img"].indirect_reference
    assert [str(operands[0]) for operands, op in page.get_contents().operations if op == b"Do"] == [
        "/PDFcraftImage1", "/Img", "/Img", "/PDFcraftImage2"]
    matrices = [list(map(float, args)) for args, op in page.get_contents().operations if op == b"cm"]
    assert matrices[0] == [0, -91, -90, 0, 137.5, 427]
    assert matrices[1] == [100, 0, 0, 90, 275, 460]
    fonts = page["/Resources"]["/Font"]
    assert fonts["/PDFcraftText1"]["/BaseFont"] == "/Helvetica-Bold"
    assert fonts["/PDFcraftText2"]["/BaseFont"] == "/Courier"
    for original, saved in zip(before.pages, after.pages, strict=True):
        assert original.cropbox == saved.cropbox and original.mediabox == saved.mediabox
    assert before.pages[1].get_contents().get_data() == after.pages[1].get_contents().get_data()
    assert before.pages[1].extract_text() == after.pages[1].extract_text()
    for label, path in (("before", source), ("after", edited)):
        render(path, output / label)
    with Image.open(output / "before-1.png") as a, Image.open(output / "after-1.png") as b:
        bbox = ImageChops.difference(a, b).getbbox()
        assert bbox and a.size == b.size
        assert ImageChops.difference(a.crop((360, 200, 510, 320)), b.crop((360, 200, 510, 320))).getbbox() is None
    with Image.open(output / "before-2.png") as a, Image.open(output / "after-2.png") as b:
        assert ImageChops.difference(a, b).getbbox() is None
    assert hashlib.sha256(source.read_bytes()).hexdigest() == initial_hash
    invalid = output / "invalid.pdf"
    overflow = run(host, 9, invalid, [1, *command(4, x=9800, y=1600, w=15, text="Overflow")], [source], False)
    duplicate = run(host, 9, invalid, [2, *command(0, 1), *command(0, 1)], [source], False)
    image_transform = output / "moved-and-deleted.pdf"
    run(host, 9, image_transform, [2, *command(2, 1, 600, 3600, 2000, 1700), *command(0, 2)], [source])
    moved = PdfReader(image_transform).pages[0]
    assert [list(map(float, ops)) for ops, operator in moved.get_contents().operations if operator == b"cm"] == [
        [100, 0, 0, 119, 30, 329]]
    assert moved["/Resources"]["/XObject"]["/Img"].get_data() == ORIGINAL
    moved_rectangle = output / "rectangle-moved.pdf"
    run(host, 9, moved_rectangle, [1, *command(7, 3, 800, 1950, 2000, 300, rgb=0x334D66)], [source])
    assert b".2 .3 .4 rg" in PdfReader(moved_rectangle).pages[0].get_contents().get_data()
    reordered = output / "reordered.pdf"
    run(host, 9, reordered, [2, *command(10, 3), *command(10, 1, style=1)], [source])
    operations = [operator for _, operator in PdfReader(reordered).pages[0].get_contents().operations]
    assert operations.index(b"re") < operations.index(b"BT") and operations[-2:] == [b"Do", b"Q"]
    overlap, overlap_after = output / "overlap.pdf", output / "overlap-reordered.pdf"
    overlay = command(9, x=1100, y=2700, w=1800, h=1000, rgb=0x000000)
    run(host, 9, overlap, [1, *overlay], [source])
    run(host, 9, overlap_after, [1, *command(10, 5)], [overlap])
    for label, path in (("overlap-before", overlap), ("overlap-after", overlap_after)):
        render(path, output / label)
    with Image.open(output / "overlap-before-1.png") as a, Image.open(output / "overlap-after-1.png") as b:
        assert a.getpixel((100, 280)) == (0, 0, 0)
        assert b.getpixel((100, 280)) == (255, 0, 0)

    forms = folder.parent / "editing" / "forms.pdf"
    signature = folder.parent / "editing" / "protected.pdf"
    restrictions = {
        "form": run(host, 9, invalid, [1, *command(0, 0)], [forms], False)["code"],
        "signature": run(host, 9, invalid, [1, *command(0, 0)], [signature], False)["code"],
    }
    encrypted = output / "encrypted-fixture.pdf"
    encrypted_writer = PdfWriter(clone_from=source)
    encrypted_writer.encrypt("synthetic-fixture")
    encrypted_writer.write(encrypted)
    restrictions["encrypted"] = run(host, 9, invalid, [1, *command(0, 0)], [encrypted], False)["code"]

    annotated = output / "annotated-fixture.pdf"
    annotation_result = output / "annotation-preserved.pdf"
    writer = PdfWriter(clone_from=source)
    writer.add_annotation(1, Text(rect=(115, 100, 165, 130), text="Unrelated note"))
    writer.write(annotated)
    run(host, 9, annotation_result, [1, *command(0, 0)], [annotated])
    assert PdfReader(annotation_result).pages[1]["/Annots"][0].get_object()["/Contents"] == "Unrelated note"
    on_annotated_page = command(0, 0)
    on_annotated_page[1] = 1
    restrictions["target_annotation"] = run(host, 9, invalid, [1, *on_annotated_page], [annotated], False)["code"]

    blank = output / "blank-fixture.pdf"
    blank_result = output / "blank-edited.pdf"
    writer = PdfWriter()
    writer.add_blank_page(500, 700)
    writer.write(blank)
    new_text = command(4, x=1200, y=7700, w=15, style=3, text="Text on a blank page")
    shape = command(9, x=1200, y=3000, w=1800, h=2000, rgb=0x172c58)
    run(host, 9, blank_result, [3, *new_text, *shape, *command(5, x=5000, y=3000, w=1600, h=1800)], [blank, donor])
    blank_after = PdfReader(blank_result).pages[0]
    assert "Text on a blank page" in blank_after.extract_text()
    assert any(operator == b"re" for _, operator in blank_after.get_contents().operations)
    assert blank_after["/Resources"]["/XObject"]["/PDFcraftImage1"].get_data() == REPLACEMENT

    longer = output / "longer-fixture.pdf"
    long_result = output / "longer-edited.pdf"
    writer = PdfWriter()
    for i in range(128):
        writer.add_page(before.pages[i % 2])
    writer.write(longer)
    long_cmd = command(1, 0, 1200, 1000, 20, text="First page change")
    long_times = [run(host, 9, long_result, [1, *long_cmd], [longer]) for _ in range(7)]
    long_before, long_after = PdfReader(longer), PdfReader(long_result)
    assert len(long_after.pages) == 128 and "First page change" in long_after.pages[0].extract_text()
    assert all(a.get_contents().get_data() == b.get_contents().get_data()
               for a, b in zip(long_before.pages[1:], long_after.pages[1:], strict=True))
    raster_layer, corrected = output / "searchable.pdf", output / "corrected.pdf"
    words = [
        [1400, 2500, 4400, 3000, 5, *map(ord, "Helo!")],
        [4500, 2500, 6100, 3000, 5, *map(ord, "World")],
    ]
    run(host, 8, raster_layer, [1, 0, 0, len(words), *(value for row in words for value in row)], [donor])
    ocr = run(host, 9, corrected, [1, *command(8, 0, text="caf\u00e9 \u0939\u093f")], [raster_layer])
    original_scan, saved_scan = PdfReader(raster_layer).pages[0], PdfReader(corrected).pages[0]
    assert "Helo!" in original_scan.extract_text() and "World" in original_scan.extract_text()
    assert "caf\u00e9 \u0939\u093f" in saved_scan.extract_text() and "World" in saved_scan.extract_text()
    assert "Helo!" not in saved_scan.extract_text()
    assert original_scan.get_contents().get_data() == saved_scan.get_contents().get_data()
    for label, path in (("ocr-before", raster_layer), ("ocr-after", corrected)):
        render(path, output / label)
    with Image.open(output / "ocr-before-1.png") as a, Image.open(output / "ocr-after-1.png") as b:
        assert ImageChops.difference(a, b).getbbox() is None
    return {"independent_text": True, "independent_images": True, "untouched_page_pixel_identical": True,
            "original_sha256": initial_hash, "edit_pixel_bounds": bbox, "fixture_bytes": source.stat().st_size,
            "output_bytes": edited.stat().st_size, "overflow_code": overflow["code"],
            "duplicate_code": duplicate["code"], "windows_samples": timings,
            "ocr_unicode_extraction": True, "ocr_scan_pixel_identical": True, "ocr_windows_sample": ocr,
            "image_move_delete": True, "rectangle_color_preserved": True, "blank_page_insertion": True,
            "unrelated_annotation_preserved": True, "qualified_layer_order": True,
            "restrictions": restrictions, "long_fixture_bytes": longer.stat().st_size, "long_windows_samples": long_times}


def verify_devices(folder, output):
    from pypdf import PdfReader

    source = PdfReader(folder / "content.pdf")
    results = {}
    for api in (29, 35):
        edited = PdfReader(output / f"device-{api}-edited.pdf")
        assert len(edited.pages) == 2
        text = edited.pages[0].extract_text()
        assert "Revised title" in text and "Inserted text" in text
        assert "Original title" not in text and "Remove me" not in text
        assert edited.pages[1].get_contents().get_data() == source.pages[1].get_contents().get_data()
        image_refs = edited.pages[0]["/Resources"]["/XObject"]
        assert image_refs["/Img"].get_data() == ORIGINAL
        assert image_refs["/PDFcraftImage1"].get_data() == REPLACEMENT
        corrected = PdfReader(output / f"device-{api}-corrected.pdf")
        assert "café हि" in corrected.pages[0].extract_text()
        assert "World" in corrected.pages[0].extract_text() and "Helo" not in corrected.pages[0].extract_text()
        results[api] = {"extraction": True, "untouched_stream": True, "image_bytes": True, "ocr_extraction": True}
    return results


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("fixtures", type=Path)
    parser.add_argument("--host", type=Path)
    parser.add_argument("--output", type=Path)
    parser.add_argument("--verify-devices", action="store_true")
    args = parser.parse_args()
    if args.verify_devices:
        print(json.dumps(verify_devices(args.fixtures, args.output), indent=2))
    elif args.host:
        print(json.dumps(qualify(args.host, args.fixtures, args.output), indent=2))
    else:
        fixtures(args.fixtures)
