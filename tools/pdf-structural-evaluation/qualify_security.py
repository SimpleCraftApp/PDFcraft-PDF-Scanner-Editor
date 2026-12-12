"""Run the Windows security worker against synthetic credentials and independent readers."""
import hashlib
import json
import secrets
import subprocess
import tempfile
import time
from pathlib import Path
from pypdf import PdfReader

lab = Path(__file__).resolve().parent
host = lab / "work/build/windows-x64/bridge/structural_host.exe"
assets = lab.parents[1] / "app/src/androidTest/assets"
source = assets / "content/content.pdf"
original = hashlib.sha256(source.read_bytes()).digest()
samples = []


def operate(path, target, action, credentials, success=True):
    start = time.perf_counter()
    result = subprocess.run([host, "10", target, "0", f"{action},3", path],
                            input="\x1f".join(credentials) + "\n", text=True, capture_output=True, check=True)
    report = json.loads(result.stdout)
    assert (report["code"] == 0) == success and target.exists() == success, report
    samples.append(dict(action=action, code=report["code"], elapsedMs=round((time.perf_counter()-start)*1000, 2),
                        peakBytes=report["peak_working_set_bytes"]))


with tempfile.TemporaryDirectory(dir=lab / "work") as directory:
    folder = Path(directory)
    encrypted, revised, plain, rejected = [folder / name for name in ("one.pdf", "two.pdf", "plain.pdf", "reject.pdf")]
    user, owner, user2, owner2 = [secrets.token_urlsafe(18) for _ in range(4)]
    operate(source, encrypted, 0, ["", user, owner])
    operate(encrypted, rejected, 2, [user, "", ""], False)
    operate(encrypted, rejected, 2, [owner2, "", ""], False)
    operate(assets / "editing/protected.pdf", rejected, 0, ["", user, owner], False)
    operate(encrypted, revised, 1, [owner, user2, owner2])
    operate(revised, plain, 2, [owner2, "", ""])
    for path, opening, admin, wrong in [(encrypted, user, owner, user2), (revised, user2, owner2, user)]:
        reader = PdfReader(path)
        settings = reader.trailer["/Encrypt"]
        assert settings["/R"] == 6 and settings["/Length"] == 256
        assert settings["/CF"]["/StdCF"]["/CFM"] == "/AESV3"
        assert settings["/P"] & 20 == 20 and settings["/P"] & 8 == 0
        assert reader.decrypt(wrong) == 0 and reader.decrypt("") == 0
        assert reader.decrypt(opening) == 1 and reader.decrypt(admin) == 2
        assert "Original title" in reader.pages[0].extract_text()
    assert not PdfReader(plain).is_encrypted
    assert hashlib.sha256(source.read_bytes()).digest() == original
    for a, b in zip(PdfReader(source).pages, PdfReader(plain).pages, strict=True):
        assert a.get_contents().get_data() == b.get_contents().get_data()
    print(json.dumps(samples, indent=2))
