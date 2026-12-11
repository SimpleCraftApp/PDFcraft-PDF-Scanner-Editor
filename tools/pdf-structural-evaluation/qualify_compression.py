"""Independent compression and preservation measurements on generated PDFs."""
import hashlib
import json
import math
import random
import subprocess
import tempfile
import time
from pathlib import Path

from PIL import Image, ImageChops, ImageCms, ImageDraw, ImageStat
from pypdf import PdfReader, PdfWriter
from pypdf.generic import (
    ArrayObject, DecodedStreamObject, DictionaryObject, NameObject, NumberObject, TextStringObject,
)

ROOT = Path(__file__).resolve().parent
HOST = ROOT / "work/build/windows-x64/bridge/structural_host.exe"
EXISTING_CORPUS = ROOT.parent / "pdf-engine-evaluation/work/corpus"
POLICY = {"lossless": "0,0,0,7", "high": "300,92,0,7", "balanced": "200,82,0,7",
          "maximum": "120,62,0,7", "gray": "150,75,1,7", "binary": "150,75,2,7", "reflate": "0,0,0,15"}


def dictionary(**values):
    return DictionaryObject({NameObject("/" + key): value for key, value in values.items()})


def add_image(writer, size, pixels, colors, mask=None, flate=True):
    image = DecodedStreamObject()
    image.update(dictionary(Type=NameObject("/XObject"), Subtype=NameObject("/Image"),
                            Width=NumberObject(size[0]), Height=NumberObject(size[1]),
                            BitsPerComponent=NumberObject(8), ColorSpace=NameObject("/" + colors)))
    if mask is not None:
        image[NameObject("/SMask")] = mask
    image.set_data(pixels)
    return writer._add_object(image.flate_encode(level=1) if flate else image)


def source_pdf(path, family="scan"):
    writer = PdfWriter()
    writer.add_metadata({"/Title": "Synthetic compression qualification"})
    font = writer._add_object(dictionary(Type=NameObject("/Font"), Subtype=NameObject("/Type1"),
                                        BaseFont=NameObject("/Helvetica")))
    side = (1872, 1404)
    image = Image.new("RGB", side, "white")
    draw = ImageDraw.Draw(image)
    for y in range(0, side[1], 3):
        draw.line((0, y, side[0], y), fill=(223 + y % 29, 214 + y % 35, 193 + y % 34), width=3)
    for y in range(100, 1250, 37):
        draw.text((130, y), f"{y} Printed table, 0123456789, technical details", fill=(20, 29, 43))
        draw.line((124, y + 18, 1580 - y // 4, y + 18), fill=(20, 29, 43), width=2)
    draw.rectangle((700, 80, 1640, 400), outline=(175, 28, 75), width=12)
    pixels = image.tobytes()
    if family == "photo":
        noise = random.Random(61).randbytes(len(pixels))
        pixels = bytes(max(0, value - (roughness % 54)) for value, roughness in zip(pixels, noise))
    main = None
    repeat = None
    if family not in {"text", "interactive"}:
        if family == "mask":
            alpha = add_image(writer, side, Image.new("L", side, 160).tobytes(), "DeviceGray")
            main = add_image(writer, side, pixels, "DeviceRGB", alpha)
        elif family == "cmyk":
            main = add_image(writer, side, image.convert("CMYK").tobytes(), "DeviceCMYK")
        elif family == "icc":
            profile = DecodedStreamObject()
            profile.update(dictionary(N=NumberObject(3)))
            profile.set_data(ImageCms.ImageCmsProfile(ImageCms.createProfile("sRGB")).tobytes())
            main = add_image(writer, side, pixels, "DeviceRGB")
            main.get_object()[NameObject("/ColorSpace")] = ArrayObject([NameObject("/ICCBased"), writer._add_object(profile)])
        else:
            main = add_image(writer, side, pixels, "DeviceRGB", flate=family != "photo")
            repeat = add_image(writer, side, pixels, "DeviceRGB", flate=family != "photo")
    for index in range(24 if family == "text" else 3):
        page = writer.add_blank_page(612, 792)
        resources = dictionary(Font=dictionary(F1=font))
        content = b"0.3 0.2 0.8 RG 22 43 130 80 re S\nBT /F1 10 Tf 32 740 Td (Searchable synthetic text) Tj ET\n"
        if family in {"text", "interactive"}:
            content += b"q 1 0 0 1 0 0 cm /Span BMC EMC Q\n" * 1000
        else:
            xobjects = dictionary(Im=main)
            if repeat is not None and index == 1:
                xobjects[NameObject("/Im")] = repeat
            if family in {"scan", "photo"} and index == 2:
                if family == "photo":
                    del xobjects[NameObject("/Im")]
                form = DecodedStreamObject()
                form.update(dictionary(Type=NameObject("/XObject"), Subtype=NameObject("/Form"),
                                       BBox=ArrayObject([NumberObject(n) for n in (0, 0, 1, 1)]),
                                       Resources=dictionary(XObject=dictionary(Im=main))))
                form.set_data(b"/Im Do")
                xobjects[NameObject("/Form")] = writer._add_object(form)
                content += b"q 550 0 0 449 20 101 cm /Form Do Q\n"
            else:
                content += b"q 460 0 0 360 34 101 cm /Im Do Q\n"
            resources[NameObject("/XObject")] = xobjects
        page[NameObject("/Resources")] = resources
        stream = DecodedStreamObject()
        stream.set_data(content)
        page[NameObject("/Contents")] = writer._add_object(stream)
    if family == "interactive":
        first, second = writer.pages[0], writer.pages[1]
        second.rotate(90)
        writer.add_outline_item("Second synthetic page", 1)
        rectangle = ArrayObject([NumberObject(n) for n in (12, 12, 180, 30)])
        field = writer._add_object(dictionary(Type=NameObject("/Annot"), Subtype=NameObject("/Widget"),
            FT=NameObject("/Tx"), T=TextStringObject("Checked field"), V=TextStringObject("Field value"),
            Rect=rectangle, P=first.indirect_reference))
        link = writer._add_object(dictionary(Type=NameObject("/Annot"), Subtype=NameObject("/Link"), Rect=rectangle,
            A=dictionary(S=NameObject("/URI"), URI=TextStringObject("https://example.com/qualification"))))
        first[NameObject("/Annots")] = ArrayObject([field])
        second[NameObject("/Annots")] = ArrayObject([link])
        writer._root_object[NameObject("/AcroForm")] = dictionary(Fields=ArrayObject([field]))
    if family == "signed":
        writer._root_object[NameObject("/Perms")] = dictionary(DocMDP=NumberObject(1))
    if family == "encrypted":
        writer.encrypt("fixture-password")
    writer.write(path)


def invoke(mode, source, output, wire=""):
    start = time.perf_counter()
    raw = subprocess.check_output([str(HOST), str(mode), str(output), "0", wire, str(source)], input=b"\n")
    result = json.loads(raw)
    result["host_wall_ms"] = round((time.perf_counter() - start) * 1000, 2)
    return result


def rasters(source, output, directory, page):
    images = []
    for index, path in enumerate((source, output)):
        raster = directory / f"raster-{index}"
        subprocess.run(["pdftoppm", "-f", str(page), "-l", str(page), "-r", "100", "-singlefile", str(path), str(raster)],
                       check=True, capture_output=True)
        images.append(Image.open(raster.with_suffix(".ppm")).copy())
    diff = ImageChops.difference(*images)
    stat = ImageStat.Stat(diff)
    rms = math.sqrt(sum(value * value for value in stat.rms) / 3)
    return {"page": page, "mean_absolute_rgb_error": round(sum(stat.mean) / 3, 4),
            "psnr_db": round(20 * math.log10(255 / rms), 3) if rms else None, "exact_raster": rms == 0}


def images(pdf):
    inventory = {}
    def walk(resources):
        for reference in resources.get("/XObject", {}).values():
            obj = reference.get_object()
            if obj.get("/Subtype") == "/Image":
                inventory[reference.idnum] = obj
            if obj.get("/Subtype") == "/Form":
                walk(obj.get("/Resources", {}))
    for page in pdf.pages:
        walk(page["/Resources"])
    return inventory


def verify(source, output, preset, result, temporary):
    original, candidate = PdfReader(source), PdfReader(output)
    assert original.metadata.title == candidate.metadata.title
    assert len(original.pages) == len(candidate.pages) == result["pages"]
    for left, right in zip(original.pages, candidate.pages):
        assert left.get_contents().get_data() == right.get_contents().get_data()
        assert left.extract_text() == right.extract_text()
        assert list(left.mediabox) == list(right.mediabox) and left.rotation == right.rotation
    a, b = images(original), images(candidate)
    def dimensions(objects):
        result = []
        for image in objects.values():
            space = image["/ColorSpace"]
            result.append((int(image["/Width"]), int(image["/Height"]), int(image["/BitsPerComponent"]),
                           str(space[0] if isinstance(space, ArrayObject) else space)))
        return sorted(result)
    a_dims, b_dims = dimensions(a), dimensions(b)
    sampled = sorted({1, len(original.pages) // 2 + 1, len(original.pages)})
    measurements = [rasters(source, output, temporary, page) for page in sampled]
    metric = {"mean_absolute_rgb_error": max(m["mean_absolute_rgb_error"] for m in measurements),
              "psnr_db": min((m["psnr_db"] for m in measurements if m["psnr_db"] is not None), default=None),
              "exact_raster": all(m["exact_raster"] for m in measurements), "samples": measurements}
    if preset in {"lossless", "reflate"}:
        assert metric["exact_raster"], metric
        left = set(hashlib.sha256(item.get_data()).hexdigest() for item in a.values())
        right = set(hashlib.sha256(item.get_data()).hexdigest() for item in b.values())
        assert left == right
    if preset == "binary":
        assert any(item[2] == 1 for item in b_dims), result
    if preset == "gray":
        assert any(item[3] == "/DeviceGray" for item in b_dims), result
    if source.stem == "photo" and preset in {"balanced", "maximum"}:
        dpi = 200 if preset == "balanced" else 120
        assert len(b_dims) == 1 and result["optimized"] == 1, (result, b_dims)
        assert b_dims[0][0] == math.ceil(dpi * max(550, 449 * 1872 / 1404) / 72), b_dims
    if source.stem == "mask":
        assert [bool(item.get("/SMask")) for item in a.values()] == [bool(item.get("/SMask")) for item in b.values()]
        assert metric["exact_raster"]
    if source.stem in {"cmyk", "icc"}:
        assert a_dims == b_dims and metric["exact_raster"]
    if source.stem == "icc":
        assert [image["/ColorSpace"][1].get_object().get_data() for image in a.values()] == [
            image["/ColorSpace"][1].get_object().get_data() for image in b.values()]
    if source.stem == "interactive":
        assert original.get_fields()["Checked field"]["/V"] == candidate.get_fields()["Checked field"]["/V"]
        assert candidate.get_destination_page_number(candidate.outline[0]) == 1
        assert original.outline[0].title == candidate.outline[0].title
        assert original.pages[1]["/Annots"][0].get_object()["/A"]["/URI"] == candidate.pages[1]["/Annots"][0].get_object()["/A"]["/URI"]
    original_size, final_size = source.stat().st_size, output.stat().st_size
    return {**result, "source_bytes": original_size, "output_bytes": final_size,
            "reduction_percent": round((1-final_size/original_size)*100, 2), "source_images": a_dims,
            "output_images": b_dims, **metric}


def main(temporary):
    cases = {}
    proofs = {}
    for family in ("scan", "photo", "text", "interactive", "mask", "cmyk", "icc", "signed", "encrypted"):
        source = temporary / f"{family}.pdf"
        source_pdf(source, family)
        before = hashlib.sha256(source.read_bytes()).hexdigest()
        selection = {
            "scan": ("lossless", "high", "balanced", "maximum", "gray", "binary", "reflate"),
            "photo": ("lossless", "high", "balanced", "maximum"),
            "text": ("lossless", "reflate"),
            "interactive": ("lossless", "balanced"),
        }.get(family, ("balanced",))
        proofs[family] = {"source_sha256": before, "bytes": source.stat().st_size,
                          "inventory": invoke(5, source, "-")}
        for preset in selection:
            output = temporary / f"{family}-{preset}.pdf"
            result = invoke(4, source, output, POLICY[preset])
            if family in {"signed", "encrypted"}:
                assert result["code"] == (7 if family == "signed" else 5) and not output.exists(), result
                proofs[family]["rejection"] = result["code"]
                continue
            if family == "interactive" and preset == "balanced":
                assert result["code"] == 8 and not output.exists(), result
                proofs[family]["lossy_rejection"] = result["code"]
                continue
            assert result["code"] == 0, (family, preset, result)
            cases[f"{family}-{preset}"] = verify(source, output, preset, result, temporary)
        assert hashlib.sha256(source.read_bytes()).hexdigest() == before
    reused = reuse_engine_corpus(temporary)
    return {"host": "Windows x64", "engine": "QPDF 12.4.3", "workloads": cases,
            "fixture_provenance": proofs, "reused_engine_corpus": reused}


def reuse_engine_corpus(temporary):
    reused = {}
    for name, presets in {
        "text-small": ("lossless",), "text-long": ("lossless",), "multilingual": ("lossless",),
        "vector-mixed": ("lossless",), "images-scan": ("lossless", "high"),
        "large-images": ("lossless", "balanced"), "truncated": ("lossless",),
    }.items():
        source = EXISTING_CORPUS / f"{name}.pdf"
        if not source.is_file():
            reused[name] = {"status": "fixture unavailable"}
            continue
        with source.open("rb") as original:
            digest = hashlib.file_digest(original, "sha256").hexdigest()
        found = reused[name] = {"bytes": source.stat().st_size, "source_sha256": digest, "presets": {}}
        for preset in presets:
            output = temporary / f"reused-{name}-{preset}.pdf"
            result = found["presets"][preset] = invoke(4, source, output, POLICY[preset])
            if name == "truncated":
                assert result["code"] in {4, 9} and not output.exists(), result
                continue
            assert result["code"] == 0, (name, preset, result)
            original, candidate = PdfReader(source), PdfReader(output)
            assert len(original.pages) == len(candidate.pages)
            assert original.metadata == candidate.metadata
            for a, b in zip(original.pages, candidate.pages):
                assert a.extract_text() == b.extract_text() and a.get_contents().get_data() == b.get_contents().get_data()
                assert list(a.mediabox) == list(b.mediabox) and a.rotation == b.rotation
            pages = sorted({1, len(original.pages) // 2 + 1, len(original.pages)})
            result["samples"] = [rasters(source, output, temporary, page) for page in pages]
            if preset == "lossless":
                assert all(m["exact_raster"] for m in result["samples"]), (name, result["samples"])
            result["output_bytes"] = output.stat().st_size
            result["reduction_percent"] = round((1 - output.stat().st_size / found["bytes"]) * 100, 2)
            result["would_publish"] = output.stat().st_size < found["bytes"]
            output.unlink()
        with source.open("rb") as original:
            assert hashlib.file_digest(original, "sha256").hexdigest() == digest
    return reused


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(dir=ROOT / "work", prefix="compression-") as workspace:
        print(json.dumps(main(Path(workspace)), indent=2))
