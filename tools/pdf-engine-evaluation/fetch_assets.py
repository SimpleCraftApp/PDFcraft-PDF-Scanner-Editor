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


def fetch_fonts():
    root = WORK / "fonts"
    root.mkdir(parents=True, exist_ok=True)
    for upstream, name, expected in FONT_FILES:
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
