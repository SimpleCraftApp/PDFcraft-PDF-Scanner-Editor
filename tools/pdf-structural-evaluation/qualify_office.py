"""Generate synthetic Office fixtures and independently validate Stage 6C Android output."""
import argparse
import csv
import hashlib
import io
import json
import math
import os
from pathlib import Path
import subprocess
import tempfile
import time

from docx import Document
from openpyxl import Workbook, load_workbook
from PIL import Image, ImageChops, ImageStat
from pptx import Presentation
from pptx.util import Inches
from pypdf import PdfReader
from reportlab.pdfgen.canvas import Canvas


def create_fixtures(folder):
    folder.mkdir(parents=True, exist_ok=True)
    document = Document()
    document.add_heading("Office sample", 1)
    document.add_paragraph("Résumé and editable words")
    table = document.add_table(rows=2, cols=2)
    for index, value in enumerate(["City", "Count", "Pune", "21"]):
        table.cell(index // 2, index % 2).text = value
    document.save(folder / "notes.docx")

    workbook = Workbook()
    sheet = workbook.active
    sheet.title = "Data"
    for row in [["City", "Count", "Note"], ["Pune", 21, "Résumé"], ["Kolkata", -7, "+literal"], ["Total", "=SUM(B2:B3)", None]]:
        sheet.append(row)
    sheet["C3"].data_type = "s"
    workbook.create_sheet("Hidden").sheet_state = "hidden"
    workbook.save(folder / "totals.xlsx")

    deck = Presentation()
    for index in (1, 2):
        slide = deck.slides.add_slide(deck.slide_layouts[6])
        box = slide.shapes.add_textbox(Inches(1), Inches(1), Inches(5), Inches(1))
        box.text = f"Slide text {index}"
    deck.save(folder / "deck.pptx")

    (folder / "values.csv").write_bytes('City,Count,Note\r\nPune,021,"Quoted, value"\r\nKolkata,7,"Résumé"\r\n'.encode())
    pdf = Canvas(str(folder / "table.pdf"), pagesize=(612, 792), invariant=True)
    for row, values in enumerate([("City", "Quantity", "Label"), ("Pune", "21", "Alpha"),
                                  ("Kolkata", "7", "Beta"), ("Mumbai", "18", "Gamma")]):
        for x, value in zip((60, 230, 410), values):
            pdf.drawString(x, 720 - row * 24, value)
    pdf.showPage()
    pdf.drawString(60, 720, "Editable Office qualification")
    pdf.showPage()
    pdf.save()


def pull(adb, serial, directory):
    directory.mkdir(parents=True, exist_ok=True)
    filenames = ["word.pdf", "sheet.pdf", "deck.pdf", "csv.pdf", "csv.xlsx", "sheet.csv", "visual.pptx",
                 "editable.docx", "table.xlsx", "table.csv", "reviewed.xlsx"]
    for name in filenames:
        remote = f"cache/office-independent/{name}"
        device = [adb, "-s", serial]
        size = subprocess.run(device + ["shell", "run-as", "com.simplecraft.pdfcraft", "stat", "-c", "%s", remote],
                              capture_output=True, text=True)
        if not size.stdout.strip().isdigit() and name in {"editable.docx", "table.xlsx", "table.csv", "reviewed.xlsx"}:
            (directory / name).unlink(missing_ok=True)
            continue
        size.check_returncode()
        result = subprocess.run(device + ["exec-out", "run-as", "com.simplecraft.pdfcraft", "cat", remote], capture_output=True, check=True)
        assert len(result.stdout) == int(size.stdout.strip()), name
        (directory / name).write_bytes(result.stdout)


def verify(directory, poppler=None):
    started = time.perf_counter()
    result = {}

    def output(name):
        path = directory / name
        with path.open("rb") as stream:
            result[name] = {"bytes": path.stat().st_size, "sha256": hashlib.file_digest(stream, "sha256").hexdigest()}
        return path

    for name, words in {
        "word.pdf": ["Office sample", "Résumé and editable words", "Pune"],
        "sheet.pdf": ["Pune", "21", "Kolkata", "-7", "Résumé"],
        "deck.pdf": ["Slide text 1", "Slide text 2"],
        "csv.pdf": ["Pune", "021", "Quoted, value", "Résumé"],
    }.items():
        pdf = PdfReader(output(name))
        text = "\n".join(page.extract_text() for page in pdf.pages)
        assert all(word in text for word in words), (name, text)
        result[name]["pages"] = len(pdf.pages)
        result[name]["matched_expected_samples"] = len(words)

    book = load_workbook(output("csv.xlsx"), read_only=True, data_only=False)
    rows = list(book.active.values)
    assert rows == [("City", "Count", "Note"), ("Pune", "021", "Quoted, value"), ("Kolkata", "7", "Résumé")], rows
    result["csv.xlsx"]["exact_cells"] = len(rows) * 3
    book.close()
    with output("sheet.csv").open(encoding="utf-8", newline="") as stream:
        rows = list(csv.reader(stream))
        assert rows[1] == ["Pune", "21", "Résumé"] and rows[2] == ["Kolkata", "-7", "'+literal"], rows
        assert rows[3][1] == ""
        result["sheet.csv"]["formula_cells_evaluated"] = 0
    presentation = Presentation(output("visual.pptx"))
    assert len(presentation.slides) == 2
    raster_metrics = []
    for index, slide in enumerate(presentation.slides, 1):
        assert len(slide.shapes) == 1 and slide.shapes[0].image.ext == "jpg"
        shape = slide.shapes[0]
        assert abs(shape.left * 2 + shape.width - presentation.slide_width) <= 1
        assert abs(shape.top * 2 + shape.height - presentation.slide_height) <= 1
        assert abs(shape.width / shape.height - 612 / 792) < .0001
        image = Image.open(io.BytesIO(shape.image.blob))
        assert image.size == (612, 792)
        image.load()
        if poppler:
            with tempfile.TemporaryDirectory(dir=directory) as temp:
                prefix = str(Path(temp) / "page")
                fixture = Path(__file__).resolve().parents[2] / "app/src/androidTest/assets/office/table.pdf"
                subprocess.run([poppler, "-f", str(index), "-l", str(index), "-r", "72", "-singlefile",
                                str(fixture), prefix], check=True, capture_output=True)
                with Image.open(prefix + ".ppm") as reference:
                    error = ImageStat.Stat(ImageChops.difference(reference.convert("RGB"), image.convert("RGB")))
                mse = sum(value * value for value in error.rms) / 3
                raster_metrics.append({"page": index, "pixel_size": image.size, "mean_absolute_rgb_error": round(sum(error.mean) / 3, 5),
                                       "psnr_db": round(10 * math.log10(255 ** 2 / mse), 3) if mse else None})
    result["visual.pptx"]["decoded_visual_slides"] = len(presentation.slides)
    if raster_metrics:
        result["visual.pptx"]["poppler_72_dpi_comparison"] = raster_metrics
    if (directory / "editable.docx").exists():
        document = Document(output("editable.docx"))
        assert "Editable Office qualification" in "\n".join(p.text for p in document.paragraphs)
        result["editable.docx"]["editable_paragraphs"] = len(document.paragraphs)
        expected = [("City", "Quantity", "Label"), ("Pune", "21", "Alpha"), ("Kolkata", "7", "Beta"), ("Mumbai", "18", "Gamma")]
        workbook = load_workbook(output("table.xlsx"), read_only=True)
        assert list(workbook.active.values) == expected
        workbook.close()
        with output("table.csv").open(encoding="utf-8", newline="") as stream:
            assert [tuple(row) for row in csv.reader(stream)] == expected
        result["table.xlsx"]["exact_cells"] = result["table.csv"]["exact_cells"] = 12
        reviewed = load_workbook(output("reviewed.xlsx"), read_only=True)
        edited = list(reviewed.active.values)
        assert edited == [expected[0], ("Pune reviewed", "21", "Alpha"), expected[2]], edited
        reviewed.close()
        result["reviewed.xlsx"]["edited_values_verified"] = 9
    return {"files": result, "independent_validation_ms": round((time.perf_counter() - started) * 1000, 2)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fixtures", type=Path)
    parser.add_argument("--directory", type=Path)
    parser.add_argument("--adb")
    parser.add_argument("--serial")
    parser.add_argument("--adb-port", default="17431")
    parser.add_argument("--poppler", help="Path to pdftoppm for independent PDF-to-slide raster comparison")
    args = parser.parse_args()
    if args.fixtures:
        create_fixtures(args.fixtures)
    if args.directory:
        if args.adb:
            os.environ["ADB_SERVER_SOCKET"] = "tcp:localhost:" + args.adb_port
            pull(args.adb, args.serial, args.directory)
        print(json.dumps(verify(args.directory, args.poppler), indent=2))


if __name__ == "__main__":
    main()
