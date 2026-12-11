"""Create a text-free scan fixture, then verify the PDF's OCR output externally."""
import argparse
import json
import subprocess
import zipfile
import zlib
from pathlib import Path
from xml.etree import ElementTree

from PIL import Image, ImageChops, ImageDraw, ImageFont

LINE1 = "The quick brown fox jumps over the lazy dog."
LINE2 = "Offline recognition preserves your document."
LINE3 = "Invoice 1042 is due on 15 June."


def scan(path, font):
    image = Image.new("RGB", (1160, 760), "white")
    draw = ImageDraw.Draw(image)
    text = ImageFont.truetype(str(font), 41)
    for i, row in enumerate((LINE1, LINE2, LINE3)):
        draw.text((90, 95 + i * 81), row, font=text, fill="black")
    image.save(path / "english.png")
    image.rotate(90, expand=True).save(path / "rotated.png")
    french = Image.new("RGB", (1160, 640), "white")
    draw = ImageDraw.Draw(french)
    for i, row in enumerate(("Les élèves préparent le déjeuner.", "Le café coûte cinq euros.", "Bonjour à tous les voyageurs.")):
        draw.text((90, 98 + i * 81), row, font=text, fill="black")
    french.save(path / "french.png")
    table = Image.new("RGB", (1160, 760), "white")
    draw = ImageDraw.Draw(table)
    small = ImageFont.truetype(str(font), 34)
    rows = [("ITEM", "COUNT", "CODE"), ("PAPER", "018", "B30"), ("LABEL", "021", "C42"), ("TONER", "014", "D18")]
    for i, row in enumerate(rows):
        for x, value in zip((90, 470, 865), row):
            draw.text((x, 125 + i * 46), value, font=small, fill="black")
    table.save(path / "table.png")
    return image


def stream(data, header=b""):
    return b"<< /Length " + str(len(data)).encode() + b" " + header + b" >>\nstream\n" + data + b"\nendstream"


def scanned_pdf(path, image):
    pixels = zlib.compress(image.tobytes(), 9)
    header = (f"/Type /XObject /Subtype /Image /ColorSpace /DeviceRGB /BitsPerComponent 8 "
              f"/Width {image.width} /Height {image.height} /Filter /FlateDecode").encode()
    objects = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R 6 0 R] /Count 2 >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 580 380] /Resources << /XObject << /Scan 5 0 R >> >> /Contents 4 0 R >>",
        stream(b"q 580 0 0 380 0 0 cm /Scan Do Q"),
        stream(pixels, header),
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 580 380] /Resources << /Font << /Text 8 0 R >> >> /Contents 7 0 R >>",
        stream(b"BT /Text 16 Tf 45 300 Td (Original second page text) Tj ET"),
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
    ]
    data = bytearray(b"%PDF-1.7\n%\xe2\xe3\xcf\xd3\n")
    offsets = [0]
    for index, obj in enumerate(objects, 1):
        offsets.append(len(data))
        data.extend(f"{index} 0 obj\n".encode() + obj + b"\nendobj\n")
    xref = len(data)
    data.extend(f"xref\n0 {len(offsets)}\n0000000000 65535 f \n".encode())
    for offset in offsets[1:]:
        data.extend(f"{offset:010d} 00000 n \n".encode())
    data.extend(f"trailer\n<< /Size {len(offsets)} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode())
    path.write_bytes(data)


def verify(source, output, directory, workbook=None):
    from pypdf import PdfReader

    a, b = PdfReader(source), PdfReader(output)
    assert len(a.pages) == len(b.pages) == 2
    assert not a.pages[0].extract_text().strip()
    assert b.pages[1].extract_text().strip() == a.pages[1].extract_text().strip()
    assert all(x.mediabox == y.mediabox and x.cropbox == y.cropbox and x.rotation == y.rotation for x, y in zip(a.pages, b.pages))
    assert a.pages[0]["/Contents"].get_data() == b.pages[0]["/Contents"][0].get_object().get_data()
    assert a.pages[1]["/Contents"].get_data() == b.pages[1]["/Contents"].get_data()
    assert b.pages[0]["/Resources"]["/Font"]["/PDFcraftOCR1"]["/ToUnicode"].get_data()
    extracted = b.pages[0].extract_text()
    assert "quick brown fox" in " ".join(extracted.split()).lower(), repr(extracted)
    directory.mkdir(parents=True, exist_ok=True)
    for label, filename in (("before", source), ("after", output)):
        subprocess.run(["pdftoppm", "-r", "96", "-png", str(filename), str(directory / label)], check=True)
    for page in (1, 2):
        with Image.open(directory / f"before-{page}.png") as before, Image.open(directory / f"after-{page}.png") as after:
            assert ImageChops.difference(before, after).getbbox() is None
    result = {"pages": 2, "pixelIdenticalAt96Dpi": True, "originalContentStreamsIdentical": True,
              "pypdfText": extracted.strip()}
    if workbook:
        result["workbook"] = verify_table(workbook)
    print(json.dumps(result, indent=2))


def verify_table(workbook):
    namespace = "{http://schemas.openxmlformats.org/spreadsheetml/2006/main}"
    with zipfile.ZipFile(workbook) as package:
        sheet = ElementTree.fromstring(package.read("xl/worksheets/sheet1.xml"))
    rows = [[cell.find(namespace + "is").find(namespace + "t").text for cell in row]
            for row in sheet.find(namespace + "sheetData")]
    assert rows == [["ITEM", "COUNT", "CODE"], ["PAPER", "018", "B30"],
                    ["LABEL", "021", "C42"], ["TONER", "014", "D18"]], rows
    return {"cells": sum(map(len, rows)), "literalLeadingZeros": rows[2][1], "rows": rows}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--font", type=Path, default=Path("C:/Windows/Fonts/arial.ttf"))
    parser.add_argument("--verify", type=Path)
    parser.add_argument("--render-directory", type=Path)
    parser.add_argument("--workbook", type=Path)
    args = parser.parse_args()
    if args.verify:
        verify(args.directory / "scan.pdf", args.verify, args.render_directory, args.workbook)
    else:
        args.directory.mkdir(parents=True, exist_ok=True)
        image = scan(args.directory, args.font)
        scanned_pdf(args.directory / "scan.pdf", image)
