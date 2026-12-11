"""Generate Stage 7 fixtures and verify saved copies with independent readers."""
import argparse
import json
import subprocess
from pathlib import Path


def fixture(path, signed=False, signature=None):
    signed = signed or signature is not None
    signature = signature or b"/ByteRange [0 35 80 999999] /Contents <DEADBEEF>"
    form = b"/Fields [8 0 R 10 0 R" + (b" 15 0 R" if signed else b"") + b"] /DR << /Font << /Helv 7 0 R >> >> /DA (/Helv 11 Tf 0 g)"
    annots = b"[8 0 R 10 0 R" + (b" 15 0 R" if signed else b"") + b"]"
    objects = [
        b"<< /Type /Catalog /Pages 2 0 R /AcroForm << " + form + b" >> >>",
        b"<< /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 400 600] /CropBox [20 25 380 550] /Rotate 90 /Resources << /Font << /Helv 7 0 R >> >> /Contents 5 0 R /Annots " + annots + b" >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 400 600] /Resources << /Font << /Helv 7 0 R >> >> /Contents 6 0 R >>",
        stream(b"BT /Helv 18 Tf 60 450 Td (Original rotated page) Tj ET"),
        stream(b"BT /Helv 18 Tf 60 450 Td (Unchanged second page) Tj ET"),
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>",
        b"<< /Type /Annot /Subtype /Widget /FT /Tx /T (Name) /V (Before) /Rect [40 60 190 86] /P 3 0 R /F 4 /AP << /N 9 0 R >> >>",
        stream(b"/Tx BMC q BT /Helv 11 Tf 3 6 Td (Before) Tj ET Q EMC", b"/Type /XObject /Subtype /Form /BBox [0 0 150 26] /Resources << /Font << /Helv 7 0 R >> >>"),
        b"<< /Type /Annot /Subtype /Widget /FT /Btn /T (Accepted) /V /Off /AS /Off /Rect [225 60 250 85] /P 3 0 R /F 4 /AP << /N << /Off 11 0 R /Yes 12 0 R >> >> >>",
        stream(b"0 0 25 25 re S", b"/Type /XObject /Subtype /Form /BBox [0 0 25 25]"),
        stream(b"0 0 25 25 re S 3 10 m 9 3 l 22 22 l S", b"/Type /XObject /Subtype /Form /BBox [0 0 25 25]"),
        b"null",
        b"null",
        b"<< /Type /Annot /Subtype /Widget /FT /Sig /T (Signature sample) /V 16 0 R /Rect [50 115 160 140] /P 3 0 R >>",
        b"<< /Type /Sig /SubFilter /adbe.pkcs7.detached " + signature + b" >>",
    ]
    if not signed:
        objects = objects[:12]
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


def stream(data, attributes=b""):
    return b"<< /Length " + str(len(data)).encode() + b" " + attributes + b" >>\nstream\n" + data + b"\nendstream"


def inspect(original, edited, target):
    from PIL import Image, ImageChops
    from pypdf import PdfReader

    before, after = PdfReader(original), PdfReader(edited)
    assert len(before.pages) == len(after.pages) == 2
    for a, b in zip(before.pages, after.pages):
        assert a.rotation == b.rotation
        assert a.cropbox == b.cropbox and a.mediabox == b.mediabox
        assert a.get_contents().get_data() == b.get_contents().get_data()
        assert a.extract_text() == b.extract_text()
    annotations = [item.get_object() for item in after.pages[0]["/Annots"]][2:]
    assert [str(item["/Subtype"]) for item in annotations] == [
        "/Highlight", "/Underline", "/StrikeOut", "/Squiggly", "/Ink", "/Square",
        "/Circle", "/Line", "/Text", "/FreeText", "/Ink", "/Stamp"]
    assert all(item["/AP"]["/N"].get_data() for item in annotations)
    fields = after.get_fields()
    assert fields["Name"]["/V"] == "Stage Seven"
    assert fields["Accepted"]["/V"] == "/Yes"
    assert after.pages[0]["/Annots"][1].get_object()["/AS"] == "/Yes"
    target.mkdir(parents=True, exist_ok=True)
    for label, path in (("before", original), ("after", edited)):
        subprocess.run(["pdftoppm", "-r", "96", "-png", "-cropbox", str(path), str(target / label)], check=True)
    with Image.open(target / "before-1.png") as a, Image.open(target / "after-1.png") as b:
        box = ImageChops.difference(a, b).getbbox()
        assert box and a.size == b.size
    with Image.open(target / "before-2.png") as a, Image.open(target / "after-2.png") as b:
        assert ImageChops.difference(a, b).getbbox() is None
    print(json.dumps({"pages": 2, "annotationAppearances": len(annotations), "fields": 2,
                      "changedPixelsBounds": box, "secondPagePixelIdentical": True}, indent=2))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--verify", type=Path)
    parser.add_argument("--render-directory", type=Path)
    args = parser.parse_args()
    if args.verify:
        inspect(args.directory / "forms.pdf", args.verify, args.render_directory)
    else:
        args.directory.mkdir(parents=True, exist_ok=True)
        fixture(args.directory / "forms.pdf")
        fixture(args.directory / "protected.pdf", signed=True)
