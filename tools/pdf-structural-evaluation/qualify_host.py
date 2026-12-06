"""Exercise the pinned source build with synthetic PDFs and independent verification."""
import argparse
import hashlib
import json
import math
import statistics
import subprocess
import tempfile
import time
from pathlib import Path

from PIL import Image, ImageChops
from pypdf import PdfReader, PdfWriter
from pypdf.annotations import Link
from pypdf.generic import (
    ArrayObject, ByteStringObject, DictionaryObject, NameObject, NumberObject, TextStringObject,
)
from reportlab.pdfgen.canvas import Canvas

ROOT = Path(__file__).resolve().parent
WORK = ROOT / "work"
CORPUS = ROOT.parent / "pdf-engine-evaluation" / "work" / "corpus"
TOOL = WORK / "build" / "windows-x64" / "bridge" / "structural_host.exe"
PASSWORD = "stage3a-demo"


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def fixtures(root):
    root.mkdir(parents=True, exist_ok=True)
    dense = root / "dense-1000.pdf"
    canvas = Canvas(str(dense), pagesize=(480, 600), invariant=1, pageCompression=1)
    for page in range(1, 1001):
        canvas.setPageSize((480 + (page % 7) * 8, 600))
        for line in range(16):
            canvas.drawString(30, 560 - line * 24, f"Page {page} / paragraph {line + 1} — structural qualification")
        canvas.showPage()
    canvas.save()

    decorated = root / "features.pdf"
    writer = PdfWriter(clone_from=CORPUS / "forms-annotations.pdf")
    writer.add_outline_item("Chapter", 0)
    writer.add_outline_item("Next page", 1)
    writer.add_annotation(0, Link(rect=(40, 510, 150, 535), target_page_index=1))
    writer.pages[0].cropbox.lower_left = (12, 16)
    writer.pages[0].cropbox.upper_right = (580, 750)
    writer.set_page_label(0, 1, prefix="Demo-", start=1, style="/D")
    writer.add_attachment("readme.txt", b"PDFcraft synthetic attachment\n")
    writer.add_metadata({"/Title": "Synthetic structural features"})
    # A minimal tagged catalog marker exercises preservation policy, not conformance.
    structure = DictionaryObject({NameObject("/Type"): NameObject("/StructTreeRoot"), NameObject("/K"): ArrayObject()})
    writer.root_object[NameObject("/StructTreeRoot")] = writer._add_object(structure)
    writer.write(decorated)

    signed = root / "signed-indicator.pdf"
    writer = PdfWriter(clone_from=decorated)
    signature = DictionaryObject({
        NameObject("/Type"): NameObject("/Sig"),
        NameObject("/ByteRange"): ArrayObject([NumberObject(i) for i in (0, 10, 20, 10)]),
        NameObject("/Contents"): ByteStringObject(b"synthetic unsigned placeholder"),
    })
    field = DictionaryObject({
        NameObject("/FT"): NameObject("/Sig"), NameObject("/T"): TextStringObject("SyntheticSignature"),
        NameObject("/V"): writer._add_object(signature),
    })
    writer.root_object["/AcroForm"]["/Fields"].append(writer._add_object(field))
    writer.write(signed)
    return dense, decorated, signed


def invoke(mode, sources, output=None, pairs=(), degrees=0, password=""):
    mapping = ",".join(str(value) for pair in pairs for value in pair)
    started = time.perf_counter()
    call = subprocess.run([str(TOOL), str(mode), str(output or "-"), str(degrees), mapping, *map(str, sources)],
                          input=(password + "\n").encode(), capture_output=True, check=True, timeout=180)
    result = json.loads(call.stdout)
    result["wall_ms"] = (time.perf_counter() - started) * 1000
    return result


def sample_indices(count):
    return sorted({0, count // 2, count - 1})


def check_pages(paths, resulting_file, pairs, rotation=(), password=""):
    output = PdfReader(resulting_file, strict=True, password=password or None)
    assert len(output.pages) == len(pairs)
    assert output.is_encrypted == bool(password)
    documents = {}
    for index in sample_indices(len(pairs)):
        document, source_index = pairs[index]
        source = documents.get(document)
        if source is None:
            source = PdfReader(paths[document], strict=True, password=password or None)
            documents[document] = source
        original, generated = source.pages[source_index], output.pages[index]
        assert tuple(original.mediabox) == tuple(generated.mediabox)
        assert tuple(original.cropbox) == tuple(generated.cropbox)
        assert generated.rotation == (original.rotation + (90 if index in rotation else 0)) % 360
        inside = original.get_contents()
        after = generated.get_contents()
        assert (inside.get_data() if inside else b"") == (after.get_data() if after else b"")
        assert original.extract_text() == generated.extract_text()
    return output


def check_catalog(original, output):
    before = PdfReader(original, strict=True)
    assert output.metadata.title == before.metadata.title
    assert output.page_labels == before.page_labels
    assert list(output.attachments) == list(before.attachments)
    assert output.attachments["readme.txt"] == before.attachments["readme.txt"]
    assert [outline.title for outline in output.outline] == [outline.title for outline in before.outline]
    assert [output.get_destination_page_number(entry) for entry in output.outline] == [0, 1]
    assert output.root_object["/StructTreeRoot"]["/Type"] == "/StructTreeRoot"
    assert {name: field.get("/V") for name, field in output.get_fields().items()} == \
           {name: field.get("/V") for name, field in before.get_fields().items()}
    for original_page, output_page in zip(before.pages, output.pages):
        annotations = [obj.get_object() for obj in output_page["/Annots"]]
        assert [entry["/Subtype"] for entry in annotations] == [
            entry.get_object()["/Subtype"] for entry in original_page["/Annots"]]
        assert any(entry["/A"]["/URI"] == "https://example.invalid/pdfcraft" for entry in annotations if "/A" in entry)
        assert all(entry.raw_get("/P") == output_page.indirect_reference
                   for entry in annotations if entry.get("/Subtype") == "/Widget")
    internal = [entry.get_object()["/Dest"] for entry in output.pages[0]["/Annots"]
                if "/Dest" in entry.get_object()]
    assert len(internal) == 1 and internal[0][0] == output.pages[1].indirect_reference


def compare_raster(tool, first, source_index, second, output_index, directory, rotate=False):
    def render(path, index, name):
        prefix = directory / name
        subprocess.run([tool, "-f", str(index + 1), "-l", str(index + 1), "-cropbox", "-scale-to", "512",
                        "-png", "-singlefile", str(path), str(prefix)], capture_output=True, check=True, timeout=60)
        with Image.open(prefix.with_suffix(".png")) as picture:
            return picture.convert("RGB")
    source = render(first, source_index, "source-raster")
    generated = render(second, output_index, "output-raster")
    if rotate:
        source = source.transpose(Image.Transpose.ROTATE_270)
    assert source.size == generated.size
    difference = ImageChops.difference(source, generated)
    histogram = difference.histogram()
    mean = sum((index % 256) * count for index, count in enumerate(histogram)) / (3 * source.width * source.height)
    # Independent renderer can round text/vector edges differently after the page rotation.
    assert mean <= (2.5 if rotate else 0)
    return {"dimensions": source.size, "mean_rgb_delta": round(mean, 5)}


def summary(results):
    timings = sorted(result["wall_ms"] for result in results)
    return {"samples": len(results), "median_ms": round(statistics.median(timings), 3),
            "p95_ms": round(timings[math.ceil(len(timings) * .95) - 1], 3),
            "peak_working_set_bytes": max(result["peak_working_set_bytes"] for result in results),
            "median_native_open_ms": statistics.median(result["open_ms"] for result in results),
            "median_native_write_ms": statistics.median(result["write_ms"] for result in results),
            "median_native_validate_ms": statistics.median(result["validate_ms"] for result in results)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--pdftoppm", default="pdftoppm")
    parser.add_argument("--samples", default=5, type=int, choices=range(1, 11))
    args = parser.parse_args()
    if not TOOL.is_file():
        parser.error("Build the Windows source harness first.")
    dense, decorated, signed = fixtures(WORK / "fixtures")
    vector, scan, large, encrypted = (CORPUS / name for name in
                                      ("vector-mixed.pdf", "images-scan.pdf", "large-images.pdf", "encrypted.pdf"))
    inputs = [dense, decorated, signed, vector, scan, large, encrypted, CORPUS / "truncated.pdf"]
    origins = {file.name: {"bytes": file.stat().st_size, "sha256": sha(file),
                            "origin": "PDFcraft synthetic qualification fixture"}
               for file in inputs}
    for path in inputs[:-1]:
        origins[path.name]["pages"] = len(PdfReader(path, password=PASSWORD if path == encrypted else None).pages)
    results = {}
    with tempfile.TemporaryDirectory(prefix="qualify-", dir=WORK) as directory:
        staging = Path(directory)
        copies = []
        for index in range(100):
            path = staging / f"short-{index}.pdf"
            writer = PdfWriter()
            page = writer.add_blank_page(342 + index, 481)
            page.rotation = 90 if index % 2 else 0
            writer.write(path)
            copies.append(path)

        def measure(name, sources, mappings, *, rotate=(), password="", visual=False):
            samples = []
            validation = []
            bytes_written = 0
            capture = None
            for run in range(args.samples):
                batch_start = time.perf_counter()
                reports = []
                outputs = []
                for output, pairs in enumerate(mappings):
                    target = staging / f"{name}-{run}-{output}.pdf"
                    mode = 2 if rotate else 1
                    result = invoke(mode, sources, target, [(0, page) for page in rotate] if rotate else pairs,
                                    90 if rotate else 0, password)
                    assert result["code"] == 0, (name, result)
                    reports.append(result)
                    outputs.append((target, pairs))
                batch_ms = (time.perf_counter() - batch_start) * 1000
                check_start = time.perf_counter()
                for target, pairs in outputs:
                    pdf = check_pages(sources, target, pairs, rotate, password)
                    if sources == [decorated]:
                        check_catalog(decorated, pdf)
                validation.append((time.perf_counter() - check_start) * 1000)
                if visual and run == 0:
                    target, pairs = outputs[0]
                    document, page = pairs[0]
                    capture = compare_raster(args.pdftoppm, sources[document], page, target, 0, staging, 0 in rotate)
                bytes_written = max(bytes_written, sum(target.stat().st_size for target, _ in outputs))
                for key in ("open_ms", "write_ms", "validate_ms"):
                    reports[0][key] = sum(result[key] for result in reports)
                reports[0]["wall_ms"] = batch_ms
                reports[0]["peak_working_set_bytes"] = max(report["peak_working_set_bytes"] for report in reports)
                samples.append(reports[0])
                for target, _ in outputs:
                    target.unlink()
            results[name] = summary(samples) | {"max_staged_output_bytes": bytes_written,
                "median_independent_check_ms": round(statistics.median(validation), 3), "raster": capture}

        measure("merge-two", [vector, copies[0]], [[(0, 3), (1, 0), (0, 1)]], visual=True)
        for count in (10, 100):
            measure(f"merge-{count}", copies[:count], [[(i, 0) for i in range(count)]])
        measure("merge-scans", [large, scan], [[*((0, page) for page in range(33)), *((1, page) for page in range(9))]])
        measure("extract", [dense], [[(0, page) for page in (999, 0, 499)]], visual=True)
        measure("split", [dense], [[(0, page) for page in range(start, min(start + 250, 1000))]
                                  for start in range(0, 1000, 250)])
        measure("split-single-pages", [vector], [[(0, page)] for page in range(4)])
        measure("rotate-500", [dense], [[(0, page) for page in range(1000)]], rotate=range(500))
        measure("reorder", [dense], [[(0, page) for page in reversed(range(1000))]])
        measure("delete", [dense], [[(0, page) for page in range(0, 1000, 2)]])
        measure("duplicate", [vector], [[(0, page) for page in (0, 0, 1, 3, 2)]], visual=True)
        measure("rotate-features", [decorated], [[(0, 0), (0, 1)]], rotate=(0,), visual=True)
        measure("rotate-encrypted", [encrypted], [[(0, 0)]], rotate=(0,), password=PASSWORD)

        rejected = {}
        for label, mode, doc, pairs, degrees, password, code in (
            ("signed", 2, signed, [(0, 0)], 90, "", 7),
            ("complex-mapping", 1, decorated, [(0, 0)], 0, "", 8),
            ("wrong-password", 0, encrypted, [], 0, "wrong", 5),
            ("encrypted-mapping", 1, encrypted, [(0, 0)], 0, PASSWORD, 6),
            ("invalid-page", 1, vector, [(0, 4)], 0, "", 1),
            ("duplicate-rotation", 2, vector, [(0, 0), (0, 0)], 90, "", 1),
            ("truncated", 0, CORPUS / "truncated.pdf", [], 0, "", 4),
        ):
            output = staging / (label + ".pdf") if mode else None
            result = invoke(mode, [doc], output, pairs, degrees, password)
            assert result["code"] == code, (label, result)
            assert output is None or not output.exists()
            rejected[label] = code
        collision = staging / "collision.pdf"
        collision.write_bytes(b"untouched")
        assert invoke(1, [vector], collision, [(0, 0)])["code"] == 10
        assert collision.read_bytes() == b"untouched"

    assert all(origins[path.name]["sha256"] == sha(path) for path in inputs)
    evidence = {"version": "12.4.3-dev snapshot", "revision": "534fa9a3c02378ea4725d9361dde16bf3d3d3d32",
                "host": "Windows x64, MSVC 19.44, RelWithDebInfo", "fixtures": origins, "results": results,
                "expected_rejections": rejected, "filename_conflict_preserved": True, "sources_unchanged": True}
    output = WORK / "host-qualification.json"
    output.write_text(json.dumps(evidence, indent=2) + "\n", encoding="utf-8")
    print(output)


if __name__ == "__main__":
    main()
