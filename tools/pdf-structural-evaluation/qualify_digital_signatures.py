"""Host-only check of detached CMS signatures over synthetic PDF byte ranges."""
import argparse
import json
import re
import subprocess
import tempfile
from pathlib import Path

from qualify_editing import fixture

PLACEHOLDER = b"0" * 16_384
RANGES = b"/ByteRange [0 1111111111 2222222222 3333333333]"


def check(openssl, output):
    from pypdf import PdfReader

    output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="pdfcraft-signature-", dir=output) as folder:
        scratch = Path(folder)
        key, cert, cms, covered = (scratch / name for name in ("key.pem", "cert.pem", "signature.der", "covered.bin"))

        def run(*args, expected=True):
            result = subprocess.run([openssl, *map(str, args)], capture_output=True)
            if (result.returncode == 0) != expected:
                raise RuntimeError(result.stderr.decode(errors="replace"))
            return result

        run("req", "-x509", "-newkey", "rsa:2048", "-sha256", "-nodes", "-days", "1",
            "-subj", "/CN=PDFcraft synthetic test certificate", "-keyout", key, "-out", cert)
        # Generate the final-size PDF before hashing. The writer leaves the signature
        # delimiters and hex space outside the two signed ranges.
        pending = scratch / "pending.pdf"
        fixture(pending, signature=RANGES + b" /Contents <" + PLACEHOLDER + b">")
        data = pending.read_bytes()
        gap_start = data.index(b"<" + PLACEHOLDER)
        gap_end = gap_start + len(PLACEHOLDER) + 2
        intervals = (0, gap_start, gap_end, len(data) - gap_end)
        new_range = ("/ByteRange [0 %010d %010d %010d]" % intervals[1:]).encode()
        assert len(new_range) == len(RANGES)
        data = data.replace(RANGES, new_range, 1)
        covered.write_bytes(data[:gap_start] + data[gap_end:])
        run("cms", "-sign", "-binary", "-md", "sha256", "-nosmimecap", "-signer", cert, "-inkey", key,
            "-in", covered, "-outform", "DER", "-out", cms)
        der = cms.read_bytes()
        padded = der.hex().upper().encode().ljust(len(PLACEHOLDER), b"0")
        assert len(padded) == len(PLACEHOLDER)
        signed = data[:gap_start + 1] + padded + data[gap_end - 1:]
        signed_pdf = output / "synthetic-signed.pdf"
        signed_pdf.write_bytes(signed)

        def verify(document, expected, trusted):
            path, content = document
            sig = PdfReader(path).get_fields()["Signature sample"]["/V"]
            first, left_size, second, right_size = map(int, sig["/ByteRange"])
            assert first == 0 and first + left_size == gap_start and second == gap_end
            assert bytes(sig["/Contents"])[:len(der)] == der
            covered.write_bytes(content[:left_size] + content[second:second + right_size])
            trust = ["-CAfile", cert] if trusted else ["-no-CAfile"]
            run("cms", "-verify", "-verify_retcode", "-binary", "-inform", "DER", "-in", cms,
                "-content", covered, "-purpose", "any", "-no-CApath", "-no-CAstore", *trust,
                "-out", scratch / "verified.bin", expected=expected)

        verify((signed_pdf, signed), expected=True, trusted=True)
        verify((signed_pdf, signed), expected=False, trusted=False)
        tampered = signed.replace(b"Original rotated page", b"Modified rotated page", 1)
        assert len(tampered) == len(signed) and tampered != signed
        modified_pdf = output / "synthetic-tampered.pdf"
        modified_pdf.write_bytes(tampered)
        verify((modified_pdf, tampered), expected=False, trusted=True)

        previous = int(re.search(br"startxref\s+(\d+)", signed)[1])
        appended_object = b"17 0 obj\n<< /Producer (PDFcraft synthetic revision) >>\nendobj\n"
        next_xref = len(signed) + len(appended_object)
        appended = signed + appended_object + (
            f"xref\n17 1\n{len(signed):010d} 00000 n \ntrailer\n"
            f"<< /Size 18 /Root 1 0 R /Info 17 0 R /Prev {previous} >>\nstartxref\n{next_xref}\n%%EOF\n"
        ).encode()
        appended_pdf = output / "synthetic-appended-revision.pdf"
        appended_pdf.write_bytes(appended)
        verify((appended_pdf, appended), expected=True, trusted=True)
        assert intervals[2] + intervals[3] < len(appended)
        print(json.dumps({
            "algorithm": "RSA-2048 with SHA-256, detached CMS",
            "coveredOriginalBytes": intervals[1] + intervals[3],
            "signedFileBytes": len(signed),
            "trustedSyntheticAnchorAccepted": True,
            "untrustedCertificateRejected": True,
            "coveredByteChangeRejected": True,
            "signedRevisionStillVerifiesWithTrailingRevision": True,
            "trailingRevisionBytes": len(appended) - len(signed),
            "verifier": run("version").stdout.decode().strip(),
        }, indent=2))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("openssl")
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    check(args.openssl, args.output)
