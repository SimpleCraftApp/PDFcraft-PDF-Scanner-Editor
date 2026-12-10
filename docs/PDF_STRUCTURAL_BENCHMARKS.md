
# PDF structural benchmarks

## Host results

The Windows x64 harness uses the pinned QPDF source, MSVC 19.44, RelWithDebInfo, synthetic fixture PDFs, independent pypdf structural checks and Poppler raster comparisons. Each row is five separate Windows process runs. Time includes launching the process and QPDF's open, transform, write and reopen for each requested output. The independent check column excludes the separately run Poppler sample. Nearest-rank p95 is the slowest of five samples. Working set is the native host process peak, without Python or Poppler. The machine-readable evidence retains native open/write/reopen breakdowns, exact hashes and output sizes. [Windows qualification evidence](../tools/pdf-structural-evaluation/evidence/windows-host-qualification.json)

| Windows workload | Median ms | p95 ms | Independent check median ms | Peak working set MiB |
| --- | ---: | ---: | ---: | ---: |
| Merge two mixed-format PDFs | 13.296 | 30.252 | 39.826 | 6.66 |
| Merge 10 one-page PDFs | 16.003 | 47.995 | 2.518 | 6.68 |
| Merge 100 one-page PDFs | 38.161 | 487.520 | 8.553 | 8.40 |
| Merge 217,689,904-byte and 32,192,359-byte scans | 154.024 | 157.694 | 104.491 | 19.75 |
| Extract three pages from 1,000 | 66.551 | 68.734 | 80.255 | 9.93 |
| Split 1,000 pages into four 250-page ranges | 341.729 | 353.497 | 407.869 | 12.02 |
| Split four mixed pages into four individual PDFs | 58.248 | 68.696 | 75.486 | 6.58 |
| Rotate 500 of 1,000 pages | 151.266 | 176.112 | 183.739 | 14.23 |
| Reverse 1,000 pages | 164.871 | 172.285 | 177.314 | 18.54 |
| Delete 500 pages | 108.099 | 129.918 | 136.845 | 14.23 |
| Duplicate and reorder mixed pages | 13.979 | 15.085 | 68.478 | 6.63 |
| Rotate a page with interactive and document features | 14.371 | 15.126 | 7.314 | 6.53 |
| Rotate the known-password encrypted fixture | 31.117 | 32.374 | 15.310 | 7.17 |

The scan merge staged 249,880,874 output bytes. The split staged four independently verified PDFs. The independent parser compared first, middle and last pages for content streams, extracted text, page and crop boxes, and rotation. The representative vector merge, extraction and duplication rasters matched pixel-for-pixel. On the annotated form, comparing the rotated output with a physically rotated raster gave a mean absolute RGB delta of 1.52836 on a 0–255 scale. The same fixture retained form values, associated widgets, internal and external links, annotations, outline destinations, page labels, attachment bytes, metadata and a tagged-catalog marker. The tag marker is a preservation probe and has no accessibility conformance claim. ICC profile preservation, real-world signed revisions, dense malformed streams and other complex document-level structures require further qualification.

The harness also rejected a signed indicator, complex remapping, a wrong password, encrypted remapping, invalid page indices, duplicate rotation indices and a truncated input. An existing output filename remained unchanged after conflict. Whole-source SHA-256 checks matched before and after the benchmark. Synthetic test assets carry no third-party document content and stay outside Git and APKs. Stage 3A and Stage 3B.3 generators also provide 100-page, 1,000-page and optional large scans. [Existing fixture corpus](PDF_ENGINE_BENCHMARKS.md#synthetic-corpus)

## Android cross-build results

| ABI | Unstripped JNI library bytes | APK entry bytes, stored | Bridge object bytes before linking | Debug symbol bytes |
| --- | ---: | ---: | ---: | ---: |
| arm64-v8a | 34,121,304 | 1,691,624 | 168,736 | 32,388,872 |
| armeabi-v7a | 28,018,392 | 1,118,632 | 120,436 | 26,862,736 |
| x86_64 | 32,446,856 | 1,860,136 | 164,768 | 30,586,368 |

The bridge object is an unstripped build intermediate. QPDF, zlib, JPEG and the C++ runtime are incorporated into the final SO with no duplicate packaged libraries. For ARM64 the unstripped input archives measured 121,351,138 bytes for QPDF, 567,054 for zlib and 5,280,592 for JPEG. Their source archives and compiler output remain outside the APK. The release SO contains only referenced sections. Comparing LTO with the current build is deferred until runtime data can inform the trade-off. APK entries are stored and ZIP aligned for direct loading. Deflating only the ARM64 SO locally gave 684,887 bytes, an estimate for that payload alone. Device APK-set and installed sizes and Google Play delivery were not measured. The standalone ARM64 bundle contains only the ARM64 library. [APK footprint](PERFORMANCE.md#stage-4a1-apk-sizes)

## Reproduce

Use the existing tools, existing Gradle cache and a fresh source work directory for independent provenance checks. The native script downloads only pinned, checked archives. Run the Windows target in an x64 Visual Studio developer shell.

```powershell
$lab = '.\tools\pdf-structural-evaluation'
$env:GRADLE_USER_HOME = 'C:\Users\ADMIN\PDFcraft-gradle-cache'
& "$lab\build-native.ps1"
& "$lab\build-native.ps1" -Target windows-x64
& $python '.\tools\pdf-engine-evaluation\make_corpus.py' --medium --large
& $python "$lab\qualify_host.py"
& "$lab\build-lab.ps1"
```

Build-lab outputs are staged under `tools/pdf-structural-evaluation/work/artifacts`. Windows host outputs and manifests remain in the ignored lab work directory. The production app, lab APKs, ELF LOAD alignment and static release ZIP alignment were checked locally. The [Android test procedure](TESTING.md#stage-4a1-structural-lab) describes the outstanding timing, worker recovery, provider and runtime release gates.

## Stage 4A.2 stable candidate

The Windows suite reran 13 workloads with five samples per workload on stable QPDF 12.4.3. The scan merge produced 249,880,874 bytes with a 176.192 ms median and 187.346 ms p95. The 1,000-page split took 348.477 ms median and 354.284 ms p95. Reversing 1,000 pages took 158.332 ms median. Independent pypdf checks and selected Poppler raster comparisons passed. The JSON records open, write, reopen, independent inspection, process working set, staged bytes and qualified inputs. Desktop timings include process launch and exclude Android provider publication. [Stable Windows evidence](../tools/pdf-structural-evaluation/evidence/stage-4a2-windows.json)

The x86_64 Android 35 emulator reported 16,384-byte pages. A debug suite exercised all six operations through genuine Binder/JNI, private save and native and platform checks. A single final invocation took 3.489 seconds including instrumentation launch and assertions. A separately debug-signed optimized release copy processed a four-page mixed-size PDF via the Android picker, published a SAF export and recovered the completed result after force-stop. The exported file measured 39,240 bytes and retained the exact content streams and boxes with the requested relative rotation on all four pages. No per-phase Android latency distribution, worker PSS, cancellation timing or concurrent memory result is claimed. [Device procedure](TESTING.md#stage-4a2-app-qualification)

## Stage 4B independent geometry qualification

Build the Windows target, then run `python tools/pdf-structural-evaluation/qualify_assembly.py` using the existing runtime with pypdf, pdfinfo, and pdftoppm. Poppler verified a rotated CropBox, moved vector marks at the expected coordinates in both resizing modes, independently checked mixed page dimensions, and found no mark on the blank page. pypdf extracted the source text from both resized pages. SHA-256 confirmed both source PDFs stayed unchanged. This controlled fixture measures correctness cases. Larger Android assemblies still need time and memory profiling. [Stage 4B Windows evidence](../tools/pdf-structural-evaluation/evidence/stage-4b-windows.json)
