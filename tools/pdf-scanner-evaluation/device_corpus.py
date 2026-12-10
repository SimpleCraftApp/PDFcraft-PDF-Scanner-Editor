"""Send the generated fixtures to a debuggable test app and collect scanner metrics."""

import argparse
import base64
import hashlib
import json
import re
import subprocess
from pathlib import Path

from make_corpus import ROOT

PACKAGE = "com.simplecraft.pdfcraft"
RUNNER = f"{PACKAGE}.test/{PACKAGE}.documents.DocumentAccessInstrumentation"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    args = parser.parse_args()
    adb = [args.adb, "-s", args.serial]
    test_dir = "cache/stage5-corpus"
    subprocess.run(adb + ["shell", "run-as", PACKAGE, "mkdir", "-p", test_dir], check=True)
    files = sorted(ROOT.glob("*.jpg")) + [ROOT / "manifest.json"]
    for file in files:
        if not re.fullmatch(r"[a-z-]+\.(jpg|json)", file.name):
            raise RuntimeError(f"Unexpected generated fixture name {file.name}")
        contents = file.read_bytes()
        command = f"run-as {PACKAGE} sh -c 'base64 -d > {test_dir}/{file.name}'"
        subprocess.run(adb + ["shell", "-T", command], input=base64.b64encode(contents), check=True)
        digest = subprocess.check_output(adb + ["shell", "run-as", PACKAGE, "sha256sum", f"{test_dir}/{file.name}"],
                                         text=True).split()[0]
        if digest != hashlib.sha256(contents).hexdigest():
            raise RuntimeError(f"Device fixture checksum differs for {file.name}")
    output = subprocess.check_output(adb + ["shell", "am", "instrument", "-w", "-r", "-e", "suite",
                                           "scanner-corpus", RUNNER], text=True)
    marker = "PDFCRAFT_SCANNER_CORPUS "
    data = next((line[len(marker):] for line in output.splitlines() if line.startswith(marker)), None)
    if data is None or "INSTRUMENTATION_CODE: -1" not in output:
        raise RuntimeError(output)
    result = json.loads(data)
    result["sdk"] = int(subprocess.check_output(adb + ["shell", "getprop", "ro.build.version.sdk"], text=True))
    result["pageSizeBytes"] = int(subprocess.check_output(adb + ["shell", "getconf", "PAGE_SIZE"], text=True))
    result["abi"] = subprocess.check_output(adb + ["shell", "getprop", "ro.product.cpu.abi"], text=True).strip()
    destination = ROOT.parent / f"android-{result['sdk']}-corpus.json"
    destination.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    print(destination)


if __name__ == "__main__":
    main()
