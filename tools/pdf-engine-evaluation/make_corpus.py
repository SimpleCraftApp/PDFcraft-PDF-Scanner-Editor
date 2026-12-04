"""Create synthetic PDF fixtures. No personal files or committed PDF binaries."""
import argparse
import hashlib
import io
import json
import random
from pathlib import Path

import reportlab
from PIL import Image, ImageDraw
from pypdf import PdfReader, PdfWriter
from reportlab.lib.colors import Color, black, blue, lightgrey, white
from reportlab.lib.utils import ImageReader
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.cidfonts import UnicodeCIDFont
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.pdfgen.canvas import Canvas

WORK = Path(__file__).resolve().parent / "work"
LETTER = (612, 792)
PASSWORD = "stage3a-demo"


def canvas(path, size=LETTER):
    return Canvas(str(path), pagesize=size, pageCompression=1, invariant=1, pdfVersion=(1, 4))


def frame(page, title, width=612, height=792):
    page.setFillColor(Color(0.09, 0.16, 0.23))
    page.rect(24, height - 76, width - 48, 52, stroke=0, fill=1)
    page.setFillColor(white)
    page.setFont("Helvetica-Bold", 16)
    page.drawString(38, height - 56, title)
    page.setFillColor(black)


def dense_text(path, count):
    page = canvas(path)
    for number in range(1, count + 1):
        frame(page, f"Page {number:04d}")
        page.setFont("LabVera", 9)
        for column, label in enumerate(("LEFT", "RIGHT")):
            text = page.beginText(40 + 290 * column, 675)
            text.setLeading(13)
            text.setFont("LabVera", 9)
            for line in range(35):
                text.textLine(f"{label} {line + 1:02d} | ANCHOR | {number:04d} | café")
            page.drawText(text)
        if number % 100 == 1:
            page.bookmarkPage(f"p{number}")
            page.addOutlineEntry(f"Pages {number}–{number + 99}", f"p{number}")
        page.showPage()
    page.save()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--large", action="store_true", help="also generate a >100 MB image workload")
    parser.add_argument("--medium", action="store_true", help="also generate the 100-page reader workload")
    parser.add_argument("--extended-text", action="store_true", help="also generate a 5,000-page text workload")
    parser.add_argument("--hebrew-font", type=Path, default=WORK / "fonts" / "hebrew.ttf")
    parser.add_argument("--cjk-font", type=Path, default=WORK / "fonts" / "cjk.ttf")
    args = parser.parse_args()
    destination = WORK / "corpus"
    destination.mkdir(parents=True, exist_ok=True)
    vera = Path(reportlab.__file__).parent / "fonts" / "Vera.ttf"
    pdfmetrics.registerFont(TTFont("LabVera", str(vera)))
    pdfmetrics.registerFont(UnicodeCIDFont("HeiseiMin-W3"))
    if args.hebrew_font.is_file():
        pdfmetrics.registerFont(TTFont("LabHebrew", str(args.hebrew_font)))
    if args.cjk_font.is_file():
        pdfmetrics.registerFont(TTFont("LabCJK", str(args.cjk_font)))

    records = []

    def record(name, count, features):
        path = destination / name
        with path.open("rb") as source:
            digest = hashlib.file_digest(source, "sha256").hexdigest()
        records.append(dict(file=name, pages=count, bytes=path.stat().st_size, sha256=digest,
                            origin="Synthetic PDFcraft Stage 3A fixture", features=features))

    page = canvas(destination / "text-small.pdf")
    frame(page, "Small text reference")
    page.setFont("LabVera", 14)
    page.drawString(40, 667, "Portable document benchmark — café, Ångström, naïve.")
    page.drawString(40, 640, "ANCHOR PDFcraft benchmark")
    page.drawString(40, 610, "office affinity: Latin sequence / ffi / ﬁ")
    page.bookmarkPage("first")
    page.addOutlineEntry("Text sample", "first")
    page.showPage()
    page.save()
    record("text-small.pdf", 1, ["Latin text", "embedded Bitstream Vera subset", "outline", "search anchor"])

    dense_text(destination / "text-long.pdf", 1000)
    record("text-long.pdf", 1000, ["two text columns", "embedded Bitstream Vera", "outline", "repeated anchors"])
    if args.extended_text:
        dense_text(destination / "text-extended.pdf", 5000)
        record("text-extended.pdf", 5000, ["two text columns", "embedded Bitstream Vera", "outline", "repeated anchors"])
    if args.medium:
        sample = PdfWriter()
        sample.append(destination / "text-long.pdf", pages=(0, 100), import_outline=False)
        with (destination / "text-medium.pdf").open("wb") as output:
            sample.write(output)
        record("text-medium.pdf", 100, ["first 100 pages of text-long.pdf", "reader scrolling workload"])

    page = canvas(destination / "multilingual.pdf")
    frame(page, "Unicode and reading order")
    page.setFont("LabVera", 14)
    page.drawString(40, 660, "LATIN café Ångström | e\u0301 | office affinity")
    cjk = "LabCJK" if args.cjk_font.is_file() else "HeiseiMin-W3"
    page.setFont(cjk, 17)
    page.drawString(40, 600, "中文文本 渲染測試 日本語")
    page.setFont("Helvetica", 12)
    page.drawString(40, 550, "Hebrew below is stored in logical character order.")
    if args.hebrew_font.is_file():
        page.setFont("LabHebrew", 19)
        # Draw glyphs from right to left explicitly and retain logical operator order.
        x = 540
        for glyph in "שלום עולם":
            x -= pdfmetrics.stringWidth(glyph, "LabHebrew", 19)
            page.drawString(x, 510, glyph)
    page.showPage()
    page.save()
    record("multilingual.pdf", 1, ["Latin", "combining marks", "CJK",
        "embedded Noto CJK" if args.cjk_font.is_file() else "unembedded CJK CID font",
        "embedded Noto Hebrew, positioned RTL in logical order" if args.hebrew_font.is_file() else "Hebrew unavailable without optional font"])

    page = canvas(destination / "vector-mixed.pdf")
    randomizer = random.Random(330)
    for number, (width, height) in enumerate(((612, 792), (792, 612), (360, 480), (612, 792))):
        page.setPageSize((width, height))
        if number == 3:
            page.setPageRotation(90)
        frame(page, f"Vector plate {number + 1}", width, height)
        page.saveState()
        clip = page.beginPath()
        clip.rect(34, 80, width - 68, height - 180)
        page.clipPath(clip, stroke=0)
        for row in range(90, int(height - 60), 12):
            page.setStrokeColor(lightgrey)
            page.line(30, row, width - 30, row)
        for item in range(240):
            x, y = randomizer.uniform(36, width - 36), randomizer.uniform(85, height - 80)
            page.setStrokeColor(Color(item % 3 / 3, 0.27, 0.56))
            page.bezier(x - 30, y - 10, x + 20, y + 40, x - 10, y - 50, x + 35, y)
        page.setFillColor(Color(0, 0, 1, alpha=0.38))
        page.circle(width / 2, height / 2, 55, stroke=0, fill=1)
        page.setFillColor(Color(0.9, 0.3, 0.06, alpha=0.38))
        page.circle(width / 2 + 50, height / 2, 50, stroke=0, fill=1)
        page.restoreState()
        page.showPage()
    page.save()
    record("vector-mixed.pdf", 4, ["clipping", "transparency", "beziers", "mixed dimensions", "page rotation"])

    page = canvas(destination / "forms-annotations.pdf")
    for number in (1, 2):
        frame(page, f"Form and annotations {number}")
        page.setFont("Helvetica", 12)
        page.drawString(40, 665, "Form value and annotation appearance test")
        page.acroForm.textfield(name=f"field_{number}", value=f"Field-{number}", x=40, y=600,
                                width=220, height=30, borderWidth=1, forceBorder=True)
        page.textAnnotation("Synthetic sticky note", (280, 600, 310, 630))
        page.drawString(40, 570, "Inert link fixture")
        page.linkURL("https://example.invalid/pdfcraft", (40, 566, 160, 584), relative=0)
        page.showPage()
    page.save()
    record("forms-annotations.pdf", 2, ["AcroForm widgets and appearance", "sticky annotations", "URL fixture"])

    def raster_document(name, pages, width, height, quality):
        randomizer = random.Random(9343)
        page = canvas(destination / name)
        for number in range(1, pages + 1):
            rng = randomizer.randbytes(width * height)
            image = Image.frombytes("L", (width, height), rng)
            draw = ImageDraw.Draw(image)
            draw.rectangle((64, 64, width - 65, 440), fill=245)
            draw.text((90, 100), f"SYNTHETIC SCAN {number:03d}", fill=15)
            for y in range(170, 420, 20):
                draw.line((90, y, width - 90, y), fill=92, width=3)
            encoded = io.BytesIO()
            image.convert("RGB").save(encoded, format="JPEG", quality=quality)
            encoded.seek(0)
            page.drawImage(ImageReader(encoded), 20, 20, 572, 752)
            page.showPage()
        page.save()
        record(name, pages, [f"synthetic scan {width}x{height}", "embedded JPEG images", "no OCR layer"])

    raster_document("images-scan.pdf", 9, 1800, 2400, 89)
    if args.large:
        raster_document("large-images.pdf", 33, 2200, 3000, 93)

    page = canvas(destination / "oversize-page.pdf", (9000, 12000))
    frame(page, "Oversize page – bounded render only", 9000, 12000)
    page.setStrokeColor(blue)
    page.line(50, 50, 8800, 11500)
    page.showPage()
    page.save()
    record("oversize-page.pdf", 1, ["9000x12000 pt", "safe aspect-fit and bounded tiles"])

    writer = PdfWriter(clone_from=str(destination / "text-small.pdf"))
    writer.encrypt(PASSWORD, "stage3a-owner", algorithm="AES-256")
    with (destination / "encrypted.pdf").open("wb") as stream:
        writer.write(stream)
    record("encrypted.pdf", 1, ["AES-256", "known synthetic password; ciphertext varies per generation"])

    original = (destination / "text-small.pdf").read_bytes()
    (destination / "truncated.pdf").write_bytes(original[:len(original) // 3])
    record("truncated.pdf", None, ["ordinary truncation of the synthetic text sample"])
    for item in records:
        if item["pages"] is None:
            continue
        reader = PdfReader(destination / item["file"])
        if reader.is_encrypted:
            assert reader.decrypt(PASSWORD)
        assert len(reader.pages) == item["pages"], item["file"]
    payload = json.dumps(records, indent=2, ensure_ascii=False) + "\n"
    (destination / "manifest.json").write_text(payload, encoding="utf-8")
    for item in records:
        print(f"{item['file']:24} {str(item['pages']):>5} pages {item['bytes']:>13,} bytes")


if __name__ == "__main__":
    main()
