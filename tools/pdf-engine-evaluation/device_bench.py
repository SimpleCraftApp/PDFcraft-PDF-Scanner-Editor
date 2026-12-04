"""Run the Stage 3A lab or instrumented PDFcraft build on an Android test device."""
import argparse
import hashlib
import json
import os
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parent / "work"
LAB_PACKAGE = "com.simplecraft.pdfcraft.bench"
APP_PACKAGE = "com.simplecraft.pdfcraft"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="ADB serial for the test device")
    parser.add_argument("--engine", required=True, choices=("platform", "pdfium", "foundation"))
    parser.add_argument("--fixture", default="all")
    parser.add_argument("--runs", type=int, choices=range(1, 11), default=3)
    parser.add_argument("--quick", action="store_true")
    parser.add_argument("--capture", action="store_true")
    parser.add_argument("--advanced-text", action="store_true", help="measure isolated text APIs on the foundation build")
    parser.add_argument("--include-large", action="store_true", help="copy the optional >100 MB fixture")
    parser.add_argument("--adb", default=str(Path(os.environ.get("ANDROID_HOME", "")) / "platform-tools" / "adb")
                        if os.environ.get("ANDROID_HOME") else "adb")
    args = parser.parse_args()
    if args.advanced_text and args.engine != "foundation":
        parser.error("--advanced-text requires --engine foundation")

    def adb(*command, stdin=None, timeout=180):
        return subprocess.run((args.adb, "-s", args.serial, *command), stdin=stdin,
                              capture_output=True, timeout=timeout, check=True).stdout

    corpus = ROOT / "corpus"
    manifest = json.loads((corpus / "manifest.json").read_text(encoding="utf-8"))
    by_name = {entry["file"][:-4]: entry for entry in manifest}
    if args.engine != "foundation":
        by_name.pop("text-medium", None)
        by_name.pop("text-extended", None)
    elif args.advanced_text and (corpus / "advanced-text.json").is_file():
        by_name["advanced-text"] = json.loads((corpus / "advanced-text.json").read_text(encoding="utf-8"))
    names = list(by_name) if args.fixture == "all" else [args.fixture]
    if not set(names) <= set(by_name):
        parser.error("fixture must be present in the generated corpus")
    if not args.include_large:
        names = [name for name in names if name != "large-images"]
    if not names:
        parser.error("use --include-large to stage the large fixture")

    if args.engine == "foundation":
        package = APP_PACKAGE
        apk = ROOT.parents[2] / "app" / "build" / "outputs" / "apk"
        adb("install", "-r", str(apk / "debug" / "app-debug.apk"))
        adb("install", "-r", str(apk / "androidTest" / "debug" / "app-debug-androidTest.apk"))
        runner = (f"{package}.test/{package}.documents.DocumentAccessInstrumentation")
        mode = ("-e", "suite", "reader-benchmark", "-e", "advanced-text", str(args.advanced_text).lower())
        input_dir = "files/reader-test-corpus"
        output_dir = "files/reader-test-results"
    else:
        package = LAB_PACKAGE
        apk = ROOT / ("platform-debug.apk" if args.engine == "platform" else "pdfium-universal-debug.apk")
        adb("install", "-r", str(apk))
        runner = f"{package}/.Benchmark"
        mode = ("-e", "engine", args.engine)
        input_dir = "files/corpus"
        output_dir = "files/results"
    adb("shell", "run-as", package, "mkdir", "-p", input_dir)
    for name in names:
        if not name.replace("-", "").isalnum():
            raise ValueError("Unexpected fixture name")
        local = corpus / (name + ".pdf")
        with local.open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != by_name[name]["sha256"]:
                raise ValueError(f"Fixture has changed: {name}")
        with local.open("rb") as stream:
            adb("shell", "-T", f"run-as {package} tee {input_dir}/{name}.pdf >/dev/null", stdin=stream)

    results = ROOT / "results" / "android"
    results.mkdir(parents=True, exist_ok=True)
    samples = []
    for index in range(args.runs):
        adb("shell", "am", "force-stop", package)
        response = adb("shell", "am", "instrument", "-w", *mode, "-e", "fixture",
                       ",".join(names), "-e", "quick", str(args.quick).lower(), "-e", "capture",
                       str(args.capture).lower(), runner, timeout=600).decode("utf-8", "replace")
        prefix = "PDFCRAFT_LAB_JSON "
        line = next((line for line in response.splitlines() if line.startswith(prefix)), None)
        if line is None:
            raise RuntimeError(f"Run {index + 1} did not produce a benchmark result: {response}")
        samples.append(json.loads(line[len(prefix):]))
    suffix = "-text" if args.advanced_text else ""
    target = results / f"{args.engine}-{args.fixture}{suffix}.json"
    target.write_text(json.dumps({"fixture_manifest": [by_name[name] for name in names], "runs": samples}, indent=2) + "\n", encoding="utf-8")
    if args.capture:
        for name, result in samples[-1]["fixtures"].items():
            if "first_render_ms" not in result:
                continue
            captures = result.get("captures", [f"{args.engine}-{name}.png"])
            for leaf in captures:
                if leaf not in {f"{args.engine}-{name}.png", f"{args.engine}-{name}-p4.png"}:
                    raise ValueError("Unexpected capture filename")
                (results / leaf).write_bytes(adb("exec-out", "run-as", package, "cat", f"{output_dir}/{leaf}"))
    print(target)


if __name__ == "__main__":
    main()
