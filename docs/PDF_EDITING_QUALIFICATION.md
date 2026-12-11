# PDF editing qualification

Use the existing pinned QPDF lab and app build. The consolidated configuration uses `-PstructuralTools=true -PocrTools=true`. Use `-PstructuralAbi=arm64-v8a` for the ARM64 release-profile build. A default build leaves the content tool unavailable.

The Stage 9 fixture harness uses pypdf and Poppler to independently check extraction, font resources, shared image placements, decoded-image bytes and rendered pixels. The Android `content` instrumentation suite tests inspection, image import, saved edits, rendering, stale inputs, cancellation, signed-document protection and Unicode OCR corrections.

From the repository root, run the host lab with the locally built `structural_host.exe` on Windows:

```powershell
python tools/pdf-structural-evaluation/qualify_content.py app/src/androidTest/assets/content `
  --host tools/pdf-structural-evaluation/work/build/windows-x64/bridge/structural_host.exe `
  --output tools/pdf-structural-evaluation/work/stage9/host
```

The Python host uses the existing pypdf and Pillow verification environment and `pdftoppm` on PATH. To inspect the emulator's saved results with the same independent reader, pull the `-e retain yes` results as `device-29-edited.pdf`, `device-29-corrected.pdf`, `device-35-edited.pdf` and `device-35-corrected.pdf`, then pass their directory with `--output` and `--verify-devices`.

The acceptance scope is the verified subset described in the [content editor guide](PDF_CONTENT_EDITING.md). A physical ARM64 run, wider production corpus, assistive-technology and real-provider fault tests remain release gates. The Poco F6 pass should cover keyboard, touch selection, visual positioning, preview and save latency, memory, long sessions and thermal behaviour.

For a later security stage, reuse occurrence analysis and the isolated transaction as starting points. Qualify resource reachability, historical bytes, metadata and signature policy separately before security-sensitive output. [Known issues](KNOWN_ISSUES.md)
