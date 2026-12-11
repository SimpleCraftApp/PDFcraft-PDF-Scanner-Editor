"""Independently check original JPEG extraction through the Windows QPDF worker."""
import hashlib
import io
import json
import struct
import tempfile
from pathlib import Path

from PIL import Image
from pypdf import PdfReader, PdfWriter
from pypdf.generic import ArrayObject, DecodedStreamObject, EncodedStreamObject, NameObject, NumberObject

from qualify_compression import ROOT, dictionary, invoke


def jpeg_fixture(path):
    pdf = PdfWriter()
    image = Image.new("RGB", (180, 120))
    image.putdata([(x % 251, y % 253, (x * y) % 255) for y in range(120) for x in range(180)])
    buffer = io.BytesIO()
    image.save(buffer, "JPEG", quality=90)
    stream = EncodedStreamObject()
    stream._data = buffer.getvalue()
    stream.update(dictionary(Type=NameObject("/XObject"), Subtype=NameObject("/Image"), Width=NumberObject(180),
        Height=NumberObject(120), BitsPerComponent=NumberObject(8), ColorSpace=NameObject("/DeviceRGB"),
        Filter=NameObject("/DCTDecode")))
    jpeg = pdf._add_object(stream)
    form = DecodedStreamObject()
    form.update(dictionary(Type=NameObject("/XObject"), Subtype=NameObject("/Form"),
        BBox=ArrayObject([NumberObject(n) for n in (0, 0, 180, 120)]), Resources=dictionary(XObject=dictionary(Im=jpeg))))
    form.set_data(b"q 180 0 0 120 0 0 cm /Im Do Q")
    nested = pdf._add_object(form)
    for index in range(2):
        page = pdf.add_blank_page(230, 170)
        page[NameObject("/Resources")] = dictionary(XObject=dictionary(Img=jpeg if index == 0 else nested))
        content = DecodedStreamObject()
        content.set_data(b"q 180 0 0 120 20 20 cm /Img Do Q" if index == 0 else b"q 1 0 0 1 20 20 cm /Img Do Q")
        page[NameObject("/Contents")] = pdf._add_object(content)
    pdf.write(path)
    return buffer.getvalue()


def read_bundle(path):
    with path.open("rb") as stream:
        assert stream.read(4) == b"PDCI"
        while True:
            size, = struct.unpack(">I", stream.read(4))
            if size == 0:
                assert stream.read() == b""
                return
            page, width, height = struct.unpack(">III", stream.read(12))
            payload = stream.read(size)
            assert len(payload) == size
            yield page, width, height, payload


def run(directory):
    source = directory / "embedded.pdf"
    original = jpeg_fixture(source)
    before = hashlib.sha256(source.read_bytes()).hexdigest()
    assert PdfReader(source).pages[0]["/Resources"]["/XObject"]["/Img"]._data == original
    cases = {}
    for name, wire, expected in (("unique", "1,1,1,0,0,0", [1]), ("occurrences", "1,0,1,0,0,0", [1, 0]),
                                  ("minimum-dimensions", "121,0,0,0", [])):
        output = directory / (name + ".bin")
        result = invoke(6, source, output, wire)
        assert result["code"] == 0, result
        entries = list(read_bundle(output))
        assert result["images"] == len(entries) and [entry[0] for entry in entries] == expected
        for _, width, height, payload in entries:
            assert payload == original and Image.open(io.BytesIO(payload)).size == (width, height) == (180, 120)
            Image.open(io.BytesIO(payload)).load()
        cases[name] = {**result, "ordered_zero_based_pages": expected, "output_bytes": output.stat().st_size}
    damaged = directory / "truncated.pdf"
    damaged.write_bytes(source.read_bytes()[:40])
    output = directory / "failed.bin"
    rejection = invoke(6, damaged, output, "1,1,0,0")
    assert rejection["code"] == 4 and not output.exists()
    assert hashlib.sha256(source.read_bytes()).hexdigest() == before
    return {"fixture": "Generated baseline JPEG, direct and nested Form XObject uses", "source_sha256": before,
            "source_pdf_bytes": source.stat().st_size, "jpeg_bytes": len(original), "cases": cases,
            "truncated_input": rejection}


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(dir=ROOT / "work", prefix="conversion-") as workspace:
        print(json.dumps(run(Path(workspace)), indent=2))
