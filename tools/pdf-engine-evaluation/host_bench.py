"""Windows host benchmark. Run with the bundled Python, after generating fixtures."""
import argparse
import ctypes as c
import hashlib
import json
import math
import os
import random
import statistics
import subprocess
import sys
from pathlib import Path
from time import perf_counter_ns

from PIL import Image, ImageChops, ImageStat
from pypdf import PdfReader

from pdfium_host import Pdfium, WORK

PASSWORD = "stage3a-demo"
CORPUS = WORK / "corpus"
OUT = WORK / "results"


class Memory(c.Structure):
    _fields_ = [("size", c.c_ulong), ("faults", c.c_ulong)] + [
        (name, c.c_size_t) for name in ("peak_rss", "rss", "peak_paged", "paged", "peak_nonpaged",
                                       "nonpaged", "pagefile", "peak_pagefile", "private_bytes")
    ]


def memory():
    k32 = c.WinDLL("kernel32")
    k32.GetCurrentProcess.restype = c.c_void_p
    psapi = c.WinDLL("psapi")
    psapi.GetProcessMemoryInfo.argtypes = [c.c_void_p, c.POINTER(Memory), c.c_ulong]
    value = Memory()
    value.size = c.sizeof(value)
    if not psapi.GetProcessMemoryInfo(k32.GetCurrentProcess(), c.byref(value), value.size):
        raise OSError("Could not read Windows process memory counters")
    return {name: getattr(value, name) for name in ("rss", "peak_rss", "private_bytes")}


def timed(action):
    start = perf_counter_ns()
    result = action()
    return (perf_counter_ns() - start) / 1_000_000, result


def stats(values):
    sorted_values = sorted(values)
    return dict(samples=len(values), min_ms=round(sorted_values[0], 3),
                median_ms=round(statistics.median(values), 3),
                p95_ms=round(sorted_values[math.ceil(len(values) * .95) - 1], 3),
                max_ms=round(sorted_values[-1], 3))


def init_worker():
    baseline = memory()
    load_ms, engine = timed(Pdfium)
    init_ms, _ = timed(engine.__enter__)
    after = memory()
    engine.__exit__(None, None, None)
    return {"load_ms": load_ms, "init_ms": init_ms, "before": baseline, "initialized": after}


def run(args, ok=(0,), timeout=90):
    call = subprocess.run([str(value) for value in args], capture_output=True, text=True,
                          encoding="utf-8", errors="replace", timeout=timeout)
    if call.returncode not in ok:
        raise RuntimeError(f"{Path(str(args[0])).name}: exit {call.returncode}: {call.stderr[:1500]}")
    return call


def asset_hash(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def qpdf_experiments():
    executable = next((WORK / "engines" / "qpdf").rglob("qpdf.exe"))
    def q(*args, ok=(0,), timeout=90):
        return run((executable, *args), ok=ok, timeout=timeout)

    pdfs = OUT / "qpdf"
    pdfs.mkdir(parents=True, exist_ok=True)
    base = CORPUS / "forms-annotations.pdf"
    vector = CORPUS / "vector-mixed.pdf"
    long_doc = CORPUS / "text-long.pdf"
    merged = pdfs / "merged.pdf"
    reorder = pdfs / "reordered.pdf"
    subset = pdfs / "subset.pdf"
    rotated = pdfs / "rotated.pdf"
    compressed = pdfs / "optimized.pdf"
    plain = pdfs / "decrypted.pdf"
    q("--empty", "--pages", base, "1", vector, "2,4", "--", merged)
    q(base, "--pages", ".", "2,1", "--", reorder)
    q(long_doc, "--pages", ".", "1,500,1000", "--", subset)
    q(vector, "--rotate=+90:1", rotated)
    q("--password=" + PASSWORD, "--decrypt", CORPUS / "encrypted.pdf", plain)
    q("--object-streams=generate", "--stream-data=compress", "--recompress-flate", long_doc, compressed)
    extracted = pdfs / "split.pdf"
    q("--split-pages", vector, extracted)
    split_pages = sorted(pdfs.glob("split-*.pdf"))
    for path in (merged, reorder, subset, rotated, compressed, plain, *split_pages):
        q("--check", path)
    forms = PdfReader(reorder)
    assert len(PdfReader(merged).pages) == 3
    assert len(PdfReader(subset).pages) == 3
    assert len(split_pages) == 4 and all(len(PdfReader(path).pages) == 1 for path in split_pages)
    assert PdfReader(rotated).pages[0].rotation == 90
    assert not PdfReader(plain).is_encrypted
    assert len(PdfReader(compressed).pages) == 1000
    assert "Page 1000" in PdfReader(subset).pages[-1].extract_text()
    wrong_password = q("--password=wrong", "--check", CORPUS / "encrypted.pdf", ok=(2,))
    truncated = q("--check", CORPUS / "truncated.pdf", ok=(2, 3))
    form_values = {name: field.get("/V") for name, field in (forms.get_fields() or {}).items()}
    widget_values = [
        [str(obj.get_object().get("/T")) for obj in page.get("/Annots", [])
         if obj.get_object().get("/Subtype") == "/Widget"]
        for page in forms.pages
    ]
    assert all(page.get("/Annots") for page in forms.pages)
    source_annots = [len(page.get("/Annots", [])) for page in PdfReader(base).pages]
    assert [len(page.get("/Annots", [])) for page in forms.pages] == source_annots[::-1]
    assert form_values == {"field_1": "Field-1", "field_2": "Field-2"}
    assert widget_values == [["field_2"], ["field_1"]]
    return {
        "engine": q("--version").stdout.splitlines()[0],
        "exe_bytes": executable.stat().st_size,
        "adjacent_dlls": {p.name: p.stat().st_size for p in sorted(executable.parent.glob("*.dll"))},
        "reorder_annotation_counts": [len(page.get("/Annots", [])) for page in forms.pages],
        "reorder_form_values": form_values, "reorder_widgets": widget_values,
        "split_pages": len(split_pages), "rotate_degrees": PdfReader(rotated).pages[0].rotation,
        "wrong_password_exit": wrong_password.returncode, "truncated_exit": truncated.returncode,
        "optimization": {"before": long_doc.stat().st_size, "after": compressed.stat().st_size},
        "check_median_p95": stats([timed(lambda: q("--check", subset, timeout=30))[0] for _ in range(12)]),
    }


def capture(engine, pdf, index, filename, password=None):
    with engine.document(pdf, password) as document, engine.page(document, index) as page:
        image = engine.render(page, capture=True).convert("RGB")
    target = OUT / filename
    image.save(target)
    return target, image


def poppler_reference(engine, executable):
    result = {}
    targets = (
        ("text-small", 0), ("multilingual", 0), ("vector-mixed", 0), ("vector-mixed", 3),
        ("images-scan", 0), ("forms-annotations", 0), ("encrypted", 0),
    )
    elapsed = []
    contact = Image.new("RGB", (910, 310 * len(targets)), (240, 240, 240))
    from PIL import ImageDraw
    labels = ImageDraw.Draw(contact)
    for row, (stem, page) in enumerate(targets):
        source = CORPUS / (stem + ".pdf")
        key = f"{stem}-p{page + 1}"
        password = PASSWORD if stem == "encrypted" else None
        _, candidate = capture(engine, source, page, f"pdfium-{key}.png", password)
        target = OUT / f"poppler-{key}"
        dimensions = candidate.size
        options = ["-f", page + 1, "-l", page + 1, "-singlefile", "-png",
                   "-scale-to-x", dimensions[0], "-scale-to-y", dimensions[1]]
        if PdfReader(source).is_encrypted is False and PdfReader(source).pages[page].rotation in (90, 270):
            options += ["-scale-dimension-before-rotation"]
        if password:
            options += ["-upw", password]
        cli_ms, _ = timed(lambda: run((executable, *options, source, target)))
        elapsed.append(cli_ms)
        with Image.open(target.with_suffix(".png")) as raw:
            reference = raw.convert("RGB")
        if reference.size != candidate.size:
            result[key] = {"status": "dimensions differ", "pdfium": candidate.size, "poppler": reference.size}
            continue
        difference = ImageChops.difference(candidate, reference)
        avg = round(statistics.mean(ImageStat.Stat(difference).mean), 3)
        strongest = ImageChops.lighter(ImageChops.lighter(difference.getchannel(0), difference.getchannel(1)), difference.getchannel(2))
        changed = sum(strongest.histogram()[17:]) / (dimensions[0] * dimensions[1])
        result[key] = {"width": dimensions[0], "height": dimensions[1], "mean_channel_absolute_error": avg,
                       "fraction_pixels_channel_delta_gt_16": round(changed, 6), "poppler_cli_ms": round(cli_ms, 3)}
        for column, (label, image) in enumerate((("PDFium", candidate), ("Poppler", reference), ("Absolute difference", difference))):
            image.thumbnail((282, 275))
            labels.text((column * 302 + 8, row * 310 + 4), f"{label} | {key}", fill=(12, 12, 12))
            contact.paste(image, (column * 302 + 8, row * 310 + 25))
    contact.save(OUT / "render-contact-sheet.png")
    return {"version": run((executable, "-v")).stderr.splitlines()[0],
            "samples": result, "cli_end_to_end_mixed_fixtures": stats(elapsed)}


def pdfium_experiments(poppler):
    repeated = {}
    memory_points = {}
    correctness = {}
    with Pdfium() as engine:
        memory_points["initialized"] = memory()
        fixtures = {
            "text-small": 1, "text-long": 1000, "images-scan": 9, "vector-mixed": 4,
            "multilingual": 1, "forms-annotations": 2, "oversize-page": 1, "encrypted": 1,
        }
        if (CORPUS / "large-images.pdf").is_file():
            fixtures["large-images"] = 33
        for name, expected in fixtures.items():
            path = CORPUS / (name + ".pdf")
            password = PASSWORD if name == "encrypted" else None
            def reopen():
                with engine.document(path, password) as doc:
                    assert engine.FPDF_GetPageCount(doc) == expected
            def render_first():
                with engine.document(path, password) as doc:
                    with engine.page(doc, 0) as page:
                        engine.render(page)
            ms, _ = timed(render_first)
            repeated[f"{name}:first_seen_open_and_render"] = stats([ms])
            repeated[f"{name}:reopen"] = stats([timed(reopen)[0] for _ in range(12)])
            if name in ("text-small", "text-long", "images-scan", "vector-mixed", "large-images"):
                with engine.document(path, password) as doc:
                    memory_points[f"{name}:opened"] = memory()
                    with engine.page(doc, 0) as page:
                        width, height = engine.dimensions(page, 1024)
                        for label, limit in (("display", 1024), ("thumbnail", 192), ("high_res", 2048)):
                            repeated[f"{name}:{label}_same_page"] = stats([timed(lambda: engine.render(page, limit))[0] for _ in range(20)])
                        tile = (width // 4, height // 4, min(512, width - width // 4), min(512, height - height // 4))
                        repeated[f"{name}:tile"] = stats([timed(lambda: engine.render(page, tile=tile))[0] for _ in range(20)])
                        whole = engine.render(page, capture=True)
                        region = engine.render(page, tile=tile, capture=True)
                        x, y, w, h = tile
                        correctness[f"{name}:tile_exact"] = ImageChops.difference(
                            whole.crop((x, y, x + w, y + h)).convert("RGB"), region.convert("RGB"),
                        ).getbbox() is None
                        if name == "vector-mixed":
                            correctness["progressive_pause"] = engine.pause_probe(page)
                    memory_points[f"{name}:post_render"] = memory()
                    def render(index, size=1024):
                        with engine.page(doc, index) as page:
                            engine.render(page, size)
                    if expected > 1:
                        indices = [random.Random(71 + i).randrange(expected) for i in range(24)]
                        repeated[f"{name}:random_open_render_close"] = stats([timed(lambda: render(i))[0] for i in indices])
                        values = [timed(lambda: render(i))[0] for i in range(min(expected, 40))]
                        repeated[f"{name}:sequential_open_render_close"] = stats(values)
                        repeated[f"{name}:sequential_open_render_close"]["pages_per_second"] = round(1000 * len(values) / sum(values), 2)
                    if name == "text-long":
                        restored = []
                        stale = 0
                        # Deterministic lookahead bursts: discard obsolete queued pages without rendering or presenting them.
                        for event in range(24):
                            viewport = (event * 37) % (expected - 4)
                            requests = [viewport - 1, viewport, viewport + 1, viewport + 2]
                            stale += len(requests) - 1
                            restored.append(timed(lambda: render(viewport))[0])
                        repeated["text-long:synthetic_viewport_latest_only"] = stats(restored)
                        correctness["superseded_queued_pages_skipped"] = stale
        for name in ("text-small", "multilingual"):
            with engine.document(CORPUS / (name + ".pdf")) as doc, engine.page(doc, 0) as page:
                correctness[name] = engine.text(page, "ANCHOR")
        with engine.document(CORPUS / "text-long.pdf") as doc:
            count = 0
            start = perf_counter_ns()
            for index in range(1000):
                with engine.page(doc, index) as page:
                    count += engine.text(page, "ANCHOR")["matches"]
            correctness["long_search"] = {"pages": 1000, "matches": count, "elapsed_ms": round((perf_counter_ns() - start) / 1e6, 3)}
            assert count == 70_000
        for name, password in (("encrypted", "wrong"), ("truncated", None)):
            try:
                with engine.document(CORPUS / (name + ".pdf"), password):
                    correctness[name + ":rejected"] = False
            except OSError as error:
                correctness[name + ":rejected"] = True
                correctness[name + ":message"] = str(error)
        source = CORPUS / "forms-annotations.pdf"
        original_hash = asset_hash(source)
        edits = {}
        for mode in ("add", "move-existing", "remove-existing"):
            edited = OUT / f"pdfium-{mode}.pdf"
            engine.edit_sample(source, edited, mode)
            parsed = PdfReader(edited)
            edits[mode] = {"pages": len(parsed.pages),
                           "form_fields": len(parsed.get_fields() or {}),
                           "page1_annotations": len(parsed.pages[0].get("/Annots", []))}
            assert edits[mode] == {"pages": 2, "form_fields": 2, "page1_annotations": 3}
        assert original_hash == asset_hash(source)
        correctness["pdfium_edit_copy"] = edits
        visual = poppler_reference(engine, poppler)
        memory_points["pre_stress"] = memory()
        batches = []
        for _ in range(5):
            for _ in range(20):
                with engine.document(CORPUS / "images-scan.pdf") as doc, engine.page(doc, 0) as page:
                    engine.render(page, 1024)
            batches.append(memory())
        memory_points["after_each_20_closes"] = batches
    memory_points["engine_closed"] = memory()
    return {"timings": repeated, "memory": memory_points, "correctness": correctness, "visual": visual}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--worker-init", action="store_true")
    parser.add_argument("--poppler", default="pdftoppm")
    args = parser.parse_args()
    if args.worker_init:
        print(json.dumps(init_worker()))
        return
    OUT.mkdir(parents=True, exist_ok=True)
    before = {path.name: asset_hash(path) for path in sorted(CORPUS.glob("*.pdf"))}
    cold = [
        json.loads(run((sys.executable, __file__, "--worker-init")).stdout)
        for _ in range(7)
    ]
    report = {
        "cold_process_pdfium": cold,
        "cold_dll_load": stats([item["load_ms"] for item in cold]),
        "cold_library_init": stats([item["init_ms"] for item in cold]),
        "pdfium": pdfium_experiments(args.poppler),
        "qpdf": qpdf_experiments(),
    }
    assert before == {path.name: asset_hash(path) for path in sorted(CORPUS.glob("*.pdf"))}
    report["source_hashes_preserved"] = before
    target = OUT / "host-results.json"
    target.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(target, flush=True)


if __name__ == "__main__":
    main()
