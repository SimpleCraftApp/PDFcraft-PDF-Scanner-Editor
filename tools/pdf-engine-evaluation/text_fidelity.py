"""Synthetic Stage 3B.3 extraction and PDFium probes for the Windows lab only."""
import argparse
import ctypes as c
import hashlib
import json
import time
import unicodedata
from pathlib import Path

import reportlab
from PIL import Image, ImageChops
from pypdf import PdfReader, PdfWriter
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont

from fetch_assets import ADVANCED_FONTS, FONT_FILES, fetch_fonts
from make_corpus import canvas
from pdfium_host import ANNOTATIONS, DOUBLE, HANDLE, INT, Pdfium, WORK

SAMPLES = (
    ("english", "latin", "English text anchor"),
    ("hindi", "devanagari", "हिन्दी पाठ नमूना"),
    ("bengali", "bengali", "বাংলা পাঠ নমুনা"),
    ("meetei_mayek", "meetei", "ꯃꯤꯇꯩ ꯂꯣꯟ"),
    ("chinese", "cjk", "中文渲染測試"),
    ("japanese", "cjk", "日本語のテキスト"),
    ("korean", "korean", "한국어 문서"),
    ("arabic", "arabic", "العربية نص اختبار"),
    ("hebrew", "hebrew", "שלום עולם"),
    ("combining_vera", "latin", "e\u0301"),
    ("combining_embedded", "cjk", "e\u0301"),
    ("precomposed", "latin", "é"),
    ("ligature_embedded", "cjk", "oﬃce"),
)


def make_fixture(path):
    fonts = {name: WORK / "fonts" / f"{name}.ttf" for _, name, _ in SAMPLES}
    fonts["latin"] = Path(reportlab.__file__).parent / "fonts" / "Vera.ttf"
    for name, file in fonts.items():
        pdfmetrics.registerFont(TTFont(name, str(file)))
    document = canvas(path)
    document.bookmarkPage("start")
    document.addOutlineEntry("Text samples", "start")
    document.setFont("latin", 12)
    document.drawString(40, 750, "Text samples")
    document.linkRect("Outline destination", "layout", (39, 746, 150, 766))
    document.linkURL("https://example.org/reading", (39, 712, 150, 732))
    document.drawString(40, 718, "External link")
    document.showPage()
    coverage = {}
    for label, font, sample in SAMPLES:
        document.setFont(font, 24)
        document.drawString(60, 550, sample)
        glyphs = pdfmetrics.getFont(font).face.charToGlyph
        coverage[label] = all(glyphs.get(ord(char), 0) for char in sample)
        document.showPage()
    document.bookmarkPage("layout")
    document.addOutlineEntry("Layout", "layout", level=1)
    document.setFont("latin", 20)
    for x, label in ((315, "Right"), (50, "Left")):
        for y, row in ((715, "One"), (680, "Two")):
            document.drawString(x, y, f"{label} {row}")
    for row, y in ((1, 570), (2, 535)):
        document.drawString(50, y, f"Row {row}")
        document.drawString(230, y, f"Value {row}")
    document.setFont("latin", 22)
    document.drawString(70, 450, "H  O  x")
    document.setFont("latin", 9)
    document.drawString(89, 444, "2")
    document.drawString(154, 464, "2")
    document.setFont("latin", 15)
    document.drawString(50, 380, "English")
    document.setFont("hebrew", 15)
    document.drawString(122, 380, "שלום")
    document.saveState()
    document.translate(490, 270)
    document.rotate(90)
    document.setFont("latin", 20)
    document.drawString(0, 0, "ROTATED")
    document.restoreState()
    document.showPage()
    document.save()
    writer = PdfWriter(clone_from=path)
    last = writer.pages[-1]
    last.cropbox.lower_left = (25, 40)
    last.cropbox.upper_right = (570, 760)
    last.rotate(90)
    writer.write(path)
    return coverage


def native(engine, name, returns, *args):
    fn = getattr(engine.library, name)
    fn.restype, fn.argtypes = returns, args
    return fn


def form_probe(engine, path):
    # Version 1, through m_pJsPlatform in the pinned fpdf_formfill.h. The optional
    # callbacks are null. This draws appearances without running actions or scripts.
    class FormInfo(c.Structure):
        _fields_ = [("version", INT), ("callbacks_and_js_platform", HANDLE * 16)]

    init = native(engine, "FPDFDOC_InitFormFillEnvironment", HANDLE, HANDLE, c.POINTER(FormInfo))
    close = native(engine, "FPDFDOC_ExitFormFillEnvironment", None, HANDLE)
    loaded = native(engine, "FORM_OnAfterLoadPage", None, HANDLE, HANDLE)
    unloading = native(engine, "FORM_OnBeforeClosePage", None, HANDLE, HANDLE)
    draw = native(engine, "FPDF_FFLDraw", None, HANDLE, HANDLE, HANDLE, *([INT] * 6))
    with engine.document(path) as document:
        info = FormInfo(version=1)
        form = init(document, c.byref(info))
        if not form:
            raise RuntimeError("PDFium could not initialize the AcroForm probe")
        try:
            with engine.page(document, 0) as page:
                loaded(page, form)
                try:
                    width, height = engine.dimensions(page, 792)
                    with engine.bitmap(width, height) as bitmap:
                        engine.FPDF_RenderPageBitmap(bitmap, page, 0, 0, width, height, 0, ANNOTATIONS)
                        def rgb():
                            stride = engine.FPDFBitmap_GetStride(bitmap)
                            pixels = c.string_at(engine.FPDFBitmap_GetBuffer(bitmap), stride * height)
                            return Image.frombytes("RGB", (width, height), pixels, "raw", "BGRX", stride)
                        before = rgb()
                        draw(form, bitmap, page, 0, 0, width, height, 0, ANNOTATIONS)
                        after = rgb()
                        return {
                            "widget_value_in_pdf": PdfReader(path).get_fields()["field_1"]["/V"],
                            "widget_value_in_page_text": "Field-1" in engine.text(page)["text"],
                            "pixels_changed_by_form_draw": ImageChops.difference(before, after)
                                .convert("L").point(lambda pixel: int(pixel != 0), "L").histogram()[1],
                        }
                finally:
                    unloading(page, form)
        finally:
            close(form)


def geometry_probe(engine, page, bounds):
    if not bounds:
        return None
    project = native(engine, "FPDF_PageToDevice", INT, HANDLE, *([INT] * 5), DOUBLE, DOUBLE,
                     c.POINTER(INT), c.POINTER(INT))
    width, height = engine.dimensions(page, 1024)
    left, top, right, bottom = bounds
    corners = []
    for x, y in ((left, top), (right, top), (left, bottom), (right, bottom)):
        dx, dy = INT(), INT()
        if not project(page, 0, 0, width, height, 0, x, y, c.byref(dx), c.byref(dy)):
            raise RuntimeError("Could not project a PDFium text rectangle")
        corners.append((dx.value, dy.value))
    xs, ys = zip(*corners)
    rect = (min(xs), min(ys), max(xs), max(ys))
    image = engine.render(page, capture=True)
    ink = sum(image.crop(rect).convert("L").histogram()[:100])
    return {"native_rect": bounds, "display_rect": rect, "raster_size": (width, height), "dark_pixels": ink}


def link_probe(engine, document, page_index):
    at = native(engine, "FPDFLink_GetLinkAtPoint", HANDLE, HANDLE, DOUBLE, DOUBLE)
    dest = native(engine, "FPDFLink_GetDest", HANDLE, HANDLE, HANDLE)
    action = native(engine, "FPDFLink_GetAction", HANDLE, HANDLE)
    uri = native(engine, "FPDFAction_GetURIPath", c.c_ulong, HANDLE, HANDLE, HANDLE, c.c_ulong)
    with engine.page(document, 0) as page:
        internal = dest(document, at(page, 100, 753))
        external = action(at(page, 100, 720))
        size = uri(document, external, None, 0)
        if not internal or not 1 < size <= 2048:
            raise RuntimeError("Synthetic links could not be recovered")
        buffer = c.create_string_buffer(size)
        uri(document, external, buffer, size)
        return {"internal_page": page_index(document, internal), "external_url": buffer.value.decode("ascii")}


def measure_scaling(engine, root):
    results = {}
    for name in ("text-medium", "text-long", "text-extended"):
        with engine.document(root / f"{name}.pdf") as document:
            pages = engine.FPDF_GetPageCount(document)
            start = time.perf_counter()
            matches = characters = 0
            first = None
            for index in range(pages):
                with engine.page(document, index) as page:
                    text = engine.text(page, "ANCHOR")
                matches += text["matches"]
                characters += len(text["text"])
                if first is None and matches:
                    first = round((time.perf_counter() - start) * 1_000, 3)
            results[name] = {"pages": pages, "matches": matches, "characters": characters,
                             "first_match_ms": first, "combined_extraction_search_ms":
                             round((time.perf_counter() - start) * 1_000, 3)}
    return results


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fixture-only", action="store_true")
    parser.add_argument("--scale", action="store_true", help="also measure the 100, 1000 and 5000-page host workloads")
    args = parser.parse_args()
    fetch_fonts(FONT_FILES + ADVANCED_FONTS)
    fixture = WORK / "corpus" / "advanced-text.pdf"
    fixture.parent.mkdir(parents=True, exist_ok=True)
    coverage = make_fixture(fixture)
    with fixture.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()
    fixture.with_suffix(".json").write_text(json.dumps({"file": fixture.name, "pages": len(SAMPLES) + 2,
        "sha256": digest, "bytes": fixture.stat().st_size}) + "\n", encoding="utf-8")
    if args.fixture_only:
        print(fixture)
        return
    reference = PdfReader(fixture)
    with Pdfium() as engine, engine.document(fixture) as document:
        samples = {}
        for index, (label, _, expected) in enumerate(SAMPLES, 1):
            with engine.page(document, index) as page:
                hit = engine.text(page, expected)
                extracted = hit["text"].strip()
                samples[label] = {
                    "font_covers_input": coverage[label],
                    "expected": expected,
                    "pypdf": reference.pages[index].extract_text().strip(),
                    "pdfium": extracted,
                    "exact": extracted == expected,
                    "nfc_exact": unicodedata.normalize("NFC", extracted) == unicodedata.normalize("NFC", expected),
                    "native_search_hits": hit["matches"],
                }
        with engine.page(document, len(SAMPLES) + 1) as page:
            hit = engine.text(page, "ROTATED")
            rotated = geometry_probe(engine, page, hit["first_match_rect"])
        bookmark = native(engine, "FPDFBookmark_GetFirstChild", HANDLE, HANDLE, HANDLE)
        destination = native(engine, "FPDFBookmark_GetDest", HANDLE, HANDLE, HANDLE)
        page_index = native(engine, "FPDFDest_GetDestPageIndex", INT, HANDLE, HANDLE)
        root = bookmark(document, None)
        child = bookmark(document, root)
        outline_pages = [page_index(document, destination(document, item)) for item in (root, child) if item]
        links = link_probe(engine, document, page_index)
        layout = hit["text"]
        scaling = measure_scaling(engine, fixture.parent) if args.scale else {}
    forms = form_probe_with_engine()
    output = WORK / "results" / "advanced-text-host.json"
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps({"samples": samples, "layout": layout,
                                  "rotated": rotated, "outline_pages": outline_pages, "links": links,
                                  "forms": forms, "scaling": scaling},
                                 ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(output)


def form_probe_with_engine():
    with Pdfium() as engine:
        return form_probe(engine, WORK / "corpus" / "forms-annotations.pdf")


if __name__ == "__main__":
    main()
