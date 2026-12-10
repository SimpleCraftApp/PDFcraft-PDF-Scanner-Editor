"""Generate synthetic, non-personal scanner fixtures and normalised corner labels."""

import json
import os
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parent / "work" / "corpus"
SIZE = (640, 480)
STANDARD = [(126, 75), (519, 58), (549, 400), (106, 423)]


def font(size):
    try:
        return ImageFont.truetype(str(Path(os.environ.get("WINDIR", r"C:\Windows")) / "Fonts" / "arial.ttf"), size)
    except OSError:
        return ImageFont.load_default()


def coefficients(quad, original):
    """Solve the eight inverse projective coefficients for Pillow."""
    w, h = original
    rows = []
    for (x, y), (u, v) in zip(quad, [(0, 0), (w, 0), (w, h), (0, h)]):
        rows.extend([[x, y, 1, 0, 0, 0, -u*x, -u*y, u],
                     [0, 0, 0, x, y, 1, -v*x, -v*y, v]])
    for column in range(8):
        pivot = max(range(column, 8), key=lambda row: abs(rows[row][column]))
        rows[column], rows[pivot] = rows[pivot], rows[column]
        scale = rows[column][column]
        rows[column] = [x / scale for x in rows[column]]
        for row in range(8):
            if row == column:
                continue
            factor = rows[row][column]
            rows[row] = [a - factor*b for a, b in zip(rows[row], rows[column])]
    return [row[-1] for row in rows]


def page(kind, paper, ink):
    canvas = Image.new("RGBA", (240 if kind == "receipt" else 420, 320), paper + (255,))
    draw = ImageDraw.Draw(canvas)
    w, h = canvas.size
    label = "SYNTHETIC FIXTURE" if kind != "multilingual" else "TEST · ТЕСТ · ΔΟΚΙΜΗ"
    draw.text((18, 24), label, font=font(19), fill=ink)
    for i in range(8):
        y = 65 + i * 26
        if kind == "handwriting":
            draw.line([(18 + x*13, y + ((x*31 + i*9) % 13) - 6) for x in range(15)], fill=ink, width=3)
        else:
            draw.text((18, y), f"{i+1:02}  Sample line {i*21+2:03}  TEST", font=font(14), fill=ink)
    if kind in {"colour", "card", "whiteboard", "diagram"}:
        draw.rectangle((w*2//3, h//2, w - 22, h - 28), outline=(174, 32, 69), width=5)
        draw.line((w*2//3, h-28, w-22, h//2), fill=(37, 83, 162), width=5)
    if kind == "book":
        draw.line((w // 2, 12, w // 2, h - 12), fill=(95, 76, 56), width=6)
    if kind == "photo":
        draw.rectangle((20, 52, w - 20, h - 20), fill=(139, 176, 203))
        draw.ellipse((290, 78, 347, 135), fill=(250, 198, 86))
        draw.polygon([(20, 300), (180, 123), (270, 270), (317, 181), (400, 300)], fill=(62, 110, 89))
    return canvas


def fixture(kind, quad, effect):
    paper = (157, 154, 151) if effect == "low" else (236, 228, 204)
    background = (119, 117, 115, 255) if effect == "low" else (41, 44, 48, 255)
    image = Image.new("RGBA", SIZE, background)
    original = page(kind, paper, (43, 47, 54))
    warped = original.transform(SIZE, Image.Transform.PERSPECTIVE, coefficients(quad, original.size),
                                resample=Image.Resampling.BICUBIC)
    image.alpha_composite(warped)
    if effect in {"shadow", "uneven", "glare"}:
        light = Image.new("RGBA", SIZE)
        draw = ImageDraw.Draw(light)
        if effect == "glare":
            draw.ellipse((260, 118, 500, 306), fill=(255, 255, 255, 172))
        else:
            draw.polygon([(0, 0), (304, 0), (410, 480), (0, 480)], fill=(20, 17, 14, 120 if effect == "shadow" else 48))
        image.alpha_composite(light.filter(ImageFilter.GaussianBlur(27)))
    return image.convert("RGB")


def main():
    ROOT.mkdir(parents=True, exist_ok=True)
    templates = [
        ("printed", "DOCUMENT", STANDARD, ""), ("colour", "DOCUMENT", STANDARD, ""),
        ("receipt", "RECEIPT", [(250, 37), (410, 61), (391, 440), (216, 424)], ""),
        ("card", "CARD", [(133, 119), (514, 100), (532, 358), (155, 377)], ""),
        ("handwriting", "DOCUMENT", STANDARD, ""), ("diagram", "DOCUMENT", STANDARD, ""),
        ("photo", "PHOTO", STANDARD, ""), ("book", "BOOK", STANDARD, ""),
        ("whiteboard", "BOARD", [(140, 92), (543, 114), (512, 379), (99, 386)], ""),
        ("rotated", "DOCUMENT", [(314, 31), (547, 221), (332, 448), (104, 263)], ""),
        ("perspective", "DOCUMENT", [(191, 63), (435, 52), (553, 414), (81, 424)], ""),
        ("illumination", "DOCUMENT", STANDARD, "uneven"), ("low-contrast", "DOCUMENT", STANDARD, "low"),
        ("shadow", "DOCUMENT", STANDARD, "shadow"), ("glare", "DOCUMENT", STANDARD, "glare"),
        ("partial", "DOCUMENT", [(-46, 67), (505, 65), (552, 438), (-27, 411)], ""),
        ("multilingual", "DOCUMENT", STANDARD, ""),
    ]
    manifest = []
    for kind, mode, quad, effect in templates:
        path = ROOT / (kind + ".jpg")
        fixture(kind, quad, effect).save(path, "JPEG", quality=93, progressive=False, optimize=False)
        manifest.append({"file": path.name, "mode": mode, "corners": [[x / SIZE[0], y / SIZE[1]] for x, y in quad],
                         "whole_document": kind != "partial"})
    (ROOT / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(f"Generated {len(manifest)} fixtures in {ROOT}")


if __name__ == "__main__":
    main()
