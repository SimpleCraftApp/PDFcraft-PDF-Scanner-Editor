"""Fetch pinned release binaries for the local Windows lab only."""
import hashlib
import shutil
import tarfile
import urllib.request
import zipfile
from pathlib import Path

WORK = Path(__file__).resolve().parent / "work"
PDFIUM = "https://github.com/bblanchon/pdfium-binaries/releases/download/chromium/8193/"
QPDF = "https://github.com/qpdf/qpdf/releases/download/v12.4.2/"
ASSETS = (
    (PDFIUM, "pdfium-win-x64.tgz", "7af887b8d1644395b5b2f536c67e58c8901e6cd5d3ae78b6d1aa94e6cb92017f", "pdfium-win-x64"),
    (PDFIUM, "pdfium-android-arm64.tgz", "669a927863bb2b2d827ed928dee7badef7c3ee2d42693a3d6b19d7e170e78768", "arm64-v8a"),
    (PDFIUM, "pdfium-android-arm.tgz", "4212a157e52d0a436db4d70b6f67120a3f915013d73305bb50ee08032982b877", "armeabi-v7a"),
    (PDFIUM, "pdfium-android-x64.tgz", "a3e1089adbd6a2bf7ad2cd33335eb00699bd66ce39568515d1eba037b4c3cfcc", "x86_64"),
    (QPDF, "qpdf-12.4.2-msvc64.zip", "db87077e683630c1217e0e8f9a20a9749d952ab676e881c3689187763a5de25d", "qpdf"),
)
FONT_REVISION = "659809eda7ec80537c26fcc286990c183a71dab0"
FONT_FILES = (
    ("notosanshebrew/NotoSansHebrew%5Bwdth%2Cwght%5D.ttf", "hebrew.ttf", "7ef36a2c3593758cdb622e1bdef4f84523e92fbc3ccc667438dd80ff54c2de88"),
    ("notosanshebrew/OFL.txt", "hebrew-OFL.txt", "9b9fe028b5ba74d231659a1bbaf0ed09b11e759d1ca6a070999e16d151616b47"),
    ("notosanssc/NotoSansSC%5Bwght%5D.ttf", "cjk.ttf", "a3041811a78c361b1de50f953c805e0244951c21c5bd412f7232ef0d899af0da"),
    ("notosanssc/OFL.txt", "cjk-OFL.txt", "1c05c68c34f9708415aada51f17e1b0092d2cea709bf4a94cd38114f9e73d7d9"),
)
ADVANCED_FONTS = (
    ("notosansdevanagari/NotoSansDevanagari%5Bwdth%2Cwght%5D.ttf", "devanagari.ttf", "14ec4af41f27482216d1c2229f417ff9b1425e1babb014e57d1d40d03229853e"),
    ("notosansdevanagari/OFL.txt", "devanagari-OFL.txt", "a216f6f8d85c7228093e0ee5e258d9d377e6671f68acb4db1930b29583d0f331"),
    ("notosansbengali/NotoSansBengali%5Bwdth%2Cwght%5D.ttf", "bengali.ttf", "dcd42978094e584a849c84a51450eeac40c8826057d566ea6d4b9627a403a05a"),
    ("notosansbengali/OFL.txt", "bengali-OFL.txt", "754f0e221aa7d5a915489f3bf1f20fe53ddc35ab2834a4d91656d78f9622de70"),
    ("notosansmeeteimayek/NotoSansMeeteiMayek%5Bwght%5D.ttf", "meetei.ttf", "d56eb6d54ad8aad3570b7ee07f64866832a04f29bce6e5f183918c9eaf008fac"),
    ("notosansmeeteimayek/OFL.txt", "meetei-OFL.txt", "5dbbaac416c9c5021f3409d1157419c0bfe5089ef39a373c49a632eefdc639d8"),
    ("notosansarabic/NotoSansArabic%5Bwdth%2Cwght%5D.ttf", "arabic.ttf", "63111b5b2e074dd48cc67692e0a2726d86ee94c1c37fe8598257b7b4e87e869e"),
    ("notosansarabic/OFL.txt", "arabic-OFL.txt", "07fc70bfeb985cc1a87a8587d0a0c80bab11c86c9dc3fd95b6f0cb332f983e96"),
    ("notosanskr/NotoSansKR%5Bwght%5D.ttf", "korean.ttf", "194018e6b2b293a7964f037b25c0249ce1418bc9ab3c971060a03aa57861e252"),
    ("notosanskr/OFL.txt", "korean-OFL.txt", "1c05c68c34f9708415aada51f17e1b0092d2cea709bf4a94cd38114f9e73d7d9"),
)


def fetch_fonts(files=FONT_FILES):
    root = WORK / "fonts"
    root.mkdir(parents=True, exist_ok=True)
    for upstream, name, expected in files:
        path = root / name
        if path.exists():
            data = path.read_bytes()
        else:
            request = urllib.request.Request(
                f"https://raw.githubusercontent.com/google/fonts/{FONT_REVISION}/ofl/{upstream}",
                headers={"User-Agent": "PDFcraft-host-evaluation"},
            )
            with urllib.request.urlopen(request, timeout=90) as response:
                data = response.read(20_000_001)
        actual = hashlib.sha256(data).hexdigest()
        if actual != expected:
            raise ValueError(f"font SHA-256 mismatch: {name}")
        if not path.exists():
            path.write_bytes(data)
        print(f"{name}: verified SHA-256 {actual}", flush=True)


def safe_path(destination, name):
    path = (destination / name).resolve()
    if not path.is_relative_to(destination) or ":" in name:
        raise ValueError(f"unexpected archive member: {name}")
    return path


def main():
    downloads = WORK / "downloads"
    downloads.mkdir(parents=True, exist_ok=True)
    for base, name, expected, directory in ASSETS:
        archive = downloads / name
        if not archive.exists():
            request = urllib.request.Request(base + name, headers={"User-Agent": "PDFcraft-host-evaluation"})
            partial = archive.with_suffix(archive.suffix + ".part")
            with urllib.request.urlopen(request, timeout=90) as response, partial.open("wb") as stream:
                shutil.copyfileobj(response, stream, 1024 * 1024)
            with partial.open("rb") as stream:
                actual = hashlib.file_digest(stream, "sha256").hexdigest()
            if actual != expected:
                raise ValueError(f"checksum mismatch: {name}")
            partial.replace(archive)
        with archive.open("rb") as stream:
            actual = hashlib.file_digest(stream, "sha256").hexdigest()
        if actual != expected:
            raise ValueError(f"checksum mismatch: {name}")
        destination = (WORK / "engines" / directory).resolve()
        destination.mkdir(parents=True, exist_ok=True)
        if name.endswith(".zip"):
            with zipfile.ZipFile(archive) as source:
                for member in source.infolist():
                    path = safe_path(destination, member.filename)
                    if member.is_dir():
                        path.mkdir(parents=True, exist_ok=True)
                    else:
                        path.parent.mkdir(parents=True, exist_ok=True)
                        with source.open(member) as reader, path.open("wb") as writer:
                            shutil.copyfileobj(reader, writer)
        else:
            with tarfile.open(archive) as source:
                for member in source.getmembers():
                    path = safe_path(destination, member.name)
                    if member.isdir():
                        path.mkdir(parents=True, exist_ok=True)
                    elif member.isfile():
                        path.parent.mkdir(parents=True, exist_ok=True)
                        with source.extractfile(member) as reader, path.open("wb") as writer:
                            shutil.copyfileobj(reader, writer)
                    else:
                        raise ValueError(f"unsupported tar entry: {member.name}")
        print(f"{name}: verified sha256 {actual}, {archive.stat().st_size} bytes", flush=True)


if __name__ == "__main__":
    main()
    fetch_fonts()
