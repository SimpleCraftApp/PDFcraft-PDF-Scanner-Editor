# PDF engine benchmarks

## Scope and controls

Stage 3A ran PDFium 160.0.8193.0 (x64 release) and QPDF 12.4.2 (MSVC x64 release) on Windows x64, NT build 26300, AMD Ryzen 7 9700X. Use the pinned QPDF build with the generated fixtures only. Further qualification requires the upstream fixes documented in the [security assessment](PDF_ENGINE_SECURITY.md#production-requirements). The existing Poppler 26.11.0 command supplies an independent raster reference. The run uses Python 3 with ReportLab 4.4.9, pypdf 6.21.4 and Pillow 13.0.0. Outputs include [the machine-readable host results](../tools/pdf-engine-evaluation/evidence/windows-host.json) and [fixture manifest](../tools/pdf-engine-evaluation/evidence/corpus.json).

Measure with a monotonic wall clock. Page raster uses white opaque 32-bit output at an aspect-fit 1,024-pixel long edge, 192-pixel thumbnails and 2,048-pixel high-resolution output. A normal 791 × 1,024 page needs 3,239,936 bytes at 4 bytes per pixel before temporary buffers. A 512 × 512 tile uses 1,048,576 bytes. Raster timings include bitmap allocation, clear and teardown. Repeated samples hold a page open. Random and sequential samples include page open/raster/close against a single open document. Input I/O cache was not flushed. A new process sample measures DLL loading and initialisation with warm OS caching possible. A first-seen fixture row is one open plus initial render in the benchmark process. Nearest-rank p95 conveys tail behavior in this sample, and for n ≤ 12 it is the maximum. Android and desktop timing series require separate interpretation.

## Synthetic corpus

Generated for PDFcraft using synthetic content and embedded fonts as documented in the [licensing review](PDF_ENGINE_LICENSING.md). Physical inputs are ignored locally. Data varies only where libraries or encrypted output generation introduce version/randomness differences. The recorded run hashes the input set before and after processing.

| File | Bytes | Pages | Coverage |
| --- | ---: | ---: | --- |
| text-small.pdf | 22,924 | 1 | Embedded Vera, outline, Latin search anchor and ligature |
| text-long.pdf | 846,051 | 1,000 | Two columns, repeated anchors and an outline |
| multilingual.pdf | 42,916 | 1 | Embedded CJK and Hebrew, logical character order, Latin and combining marks |
| vector-mixed.pdf | 39,365 | 4 | Vectors, clipping, transparency, varied geometry and rotation |
| forms-annotations.pdf | 6,245 | 2 | Form fields, sticky notes and a static link |
| images-scan.pdf | 32,192,359 | 9 | Synthetic scans with 1,800 × 2,400 JPEGs |
| large-images.pdf | 217,689,904 | 33 | Synthetic scans with 2,200 × 3,000 JPEGs |
| oversize-page.pdf | 1,602 | 1 | 9,000 × 12,000 pt media box, bounded output |
| encrypted.pdf | 24,039 | 1 | AES-256, correct and wrong passwords |
| truncated.pdf | 7,641 | — | Ordinary truncation of generated content |

## Host rendering results

| PDFium workload | n | Min ms | p50 ms | p95 ms | Max ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| New process DLL load | 7 | 1.077 | 1.207 | 1.668 | 1.668 |
| New process initialisation | 7 | 1.240 | 1.385 | 1.732 | 1.732 |
| First text open + render | 1 | 9.93 | 9.93 | 9.93 | 9.93 |
| First scan open + render | 1 | 34.05 | 34.05 | 34.05 | 34.05 |
| First 217 MB open + render | 1 | 47.12 | 47.12 | 47.12 | 47.12 |
| Reopen 1,000-page document | 12 | 0.55 | 0.58 | 0.73 | 0.73 |
| Reopen encrypted document | 12 | 3.81 | 3.89 | 4.15 | 4.15 |
| Same text page | 20 | 0.38 | 0.42 | 0.46 | 0.75 |
| Same scan page | 20 | 8.37 | 8.59 | 8.84 | 28.38 |
| Same vector page | 20 | 3.04 | 3.08 | 3.16 | 3.25 |
| Scan thumbnail | 20 | 3.03 | 3.04 | 3.09 | 3.13 |
| High-resolution scan | 20 | 14.91 | 15.04 | 15.20 | 15.49 |
| Vector tile | 20 | 1.60 | 1.62 | 1.67 | 1.74 |
| Long document random page | 24 | 0.97 | 1.00 | 3.17 | 4.53 |
| Long document sequential page | 40 | 0.94 | 0.97 | 1.01 | 1.02 |
| 217 MB file random page | 24 | 43.59 | 44.80 | 45.79 | 45.97 |
| 217 MB file sequential page | 33 | 43.74 | 44.71 | 45.86 | 46.69 |
| Synthetic rapid viewport, latest request only | 24 | 0.95 | 0.99 | 1.09 | 1.11 |

Measured sequential throughput was 1,028.45 text pages/s and 22.35 large scanned pages/s. Latest-only dispatch skipped 72 of 96 queued requests. This simulates scheduling policy without actual scrolling. The PDFium progressive callback yielded once and the lab closed/discarded the work. Clipped tile raster matched the full-page crop exactly for the small text and scan samples, with pixel differences for long text and vectors. Inspect tile seams, antialiasing and rotation on Android before shipping.

## Host memory and lifetime

| Process checkpoint | RSS MiB | Private MiB |
| --- | ---: | ---: |
| Benchmark Python and initialised engine | 35.6 | 24.3 |
| After opening the 1,000-page document | 41.3 | 28.8 |
| 1,000-page document after render workload | 43.5 | 30.9 |
| After opening the 217 MB file | 42.2 | 29.2 |
| 217 MB file after render workload | 49.6 | 36.7 |
| Before repeated close stress | 46.2 | 30.5 |
| After 100 repeated opens/renders/closes | 46.3 | 30.6 |
| After engine close | 45.6 | 29.5 |

Median fresh-worker initialise delta was 1.14 MiB RSS and 0.32 MiB private. Peak benchmark process RSS was 279.3 MiB over the full run, which includes the host Python runtime and source hashing, reference/image work and output checks. It cannot be assigned to the renderer alone. The harness retains no page bitmap cache, destroys page and document handles after use, and records five checkpoints in the 100-close stress sequence. Results showed stable post-close samples without establishing general leak freedom. Simultaneous document sessions, low-memory handling, Android PSS/native/Java heap and true provider/cache behavior still require device validation.

## Visual accuracy and text

Seven PNG pairs were inspected at common dimensions against Poppler. Mean absolute RGB-channel delta is on a 0–255 scale. The fraction counts pixels with any channel difference above 16. These diagnostics help locate differences and are not pass/fail thresholds. Poppler timings include process launch, PDF open and PNG encoding and are not comparable to the PDFium raster timings.

| Sample | Mean delta | Pixels over threshold |
| --- | ---: | ---: |
| Embedded Latin text | 0.948 | 0.973% |
| Multilingual | 0.905 | 0.957% |
| Vectors, clipping and transparency | 1.903 | 4.344% |
| Rotated vector page | 1.430 | 3.557% |
| Scan | 13.799 | 34.822% |
| Form and annotation | 0.634 | 0.654% |
| Password-protected text | 0.948 | 0.973% |

The sample showed comparable positioning, clipping, rotated content and alpha overlaps, with thin-stroke antialiasing and scan resampling differences. The raster lab omitted PDFium's form-fill environment, so the widget outline rendered but its value was absent when compared with Poppler. Sticky-note glyphs also differed. This rules out claiming interactive form fidelity from this test. No profile-rich CMYK, spot-colour, aggressive font substitution, XFA or full scripted accessibility corpus was executed.

The synthetic Latin anchor was found once and produced a PDF-point rectangle (40.11, 650.39, 100.68, 639.82). PDFium extracted CJK and the logical Hebrew sample correctly in this file. The combining accent disappeared from its intentionally decomposed sample. The encoded fi ligature was returned as `fi`. More complex Unicode, shaping, bidirectional text, ligature mapping and reading-order correctness remain open. The 1,000-page all-page search walked text handles and found 70,000 matches in 427.404 ms. That measures search, not full-document export or layout reconstruction. Multi-column order, text selection with nested transforms, and cancellation during an individual engine text call still need validation. The recommended search iterator cancels between pages and bounds excerpts and match geometry. Selection, highlighting, accessibility/TTS, annotation anchoring and redaction need different fidelity checks.

## Structural saves

- QPDF merged sample pages from different inputs, split four one-page PDFs, extracted pages 1/500/1000, reordered a two-page form and rotated a fixture by 90°. The reordered output retained three annotations per page, both expected field values, and widgets linked to the new page order. All checked outputs passed `qpdf --check` and independent pypdf structure assertions. Known-password removal succeeded. A follow-up QPDF AES-256 save used the generated text fixture. QPDF reported AESv3, and pypdf independently checked 256-bit encryption, known-password access and preserved extracted text. Wrong password and the truncated file returned exit 2. Lossless stream compression and generated object streams reduced the synthetic 1,000-page file from 846,051 to 490,310 bytes (42.05%). The 12-run median for checking the three-page subset was 12.421 ms, with 12.148–13.024 ms range and p95 13.024 ms, including process startup.
- PDFium separately inserted a path, moved a pre-existing path and removed a pre-existing path, then saved copies. The lab reopened the copies, checked both form fields and three first-page annotations, and checked the separate source hashes. An independent pypdf inspection counted two rectangle path operations in the source, three after insertion, two after movement and one after removal. This shows limited page-object editing. Overlay creation, annotation mutation and existing text editing have separate semantics. Incremental save preservation, signed revisions, embedded-font and image fidelity after arbitrary rewrites, nested content and damaged-but-recoverable documents remain unverified.
- Verified source hashes stayed unchanged. A syntax pass and retained object counts are limited integrity evidence. Before production writes, independent visual, text, form, metadata and signature baselines must test only the declared changes and report any lost document semantics.

## Android builds and size

AGP 9.1.1, Gradle 9.3.1, SDK 36, NDK r28c (28.2.13676358) and CMake 3.22.1. The standalone lab has its own package, no launcher activity, no runtime app dependencies and no production module reference. The unsigned lab release enables R8 in all variants and contains no authored Android resources to shrink. The production release uses R8 with resource shrinking. Debug APKs include evaluation machinery. The project release APK already has four `libandroidx.graphics.path.so` entries. No PDF engine or permission was added. The production APK's only declared permission is its AndroidX-generated non-exported receiver permission.

| Artifact | Bytes | Release increase vs platform lab |
| --- | ---: | ---: |
| PDFcraft production debug | 24,055,887 | — |
| PDFcraft production optimised unsigned release | 2,321,348 | — |
| Platform lab debug | 2,459,270 | — |
| Platform lab unsigned release | 28,998 | — |
| PDFium lab three-ABI debug | 21,720,109 | — |
| PDFium lab three-ABI unsigned release | 18,985,665 | 18,956,667 |
| PDFium lab ARM64 unsigned release | 7,025,165 | 6,996,167 |

| Android ABI | PDFium ELF bytes | JNI bridge bytes | ELF LOAD segment alignment, engine / bridge |
| --- | ---: | ---: | --- |
| ARM64 | 6,778,920 | 211,184 | 16 KB / 16 KB |
| ARMv7 | 4,485,488 | 123,512 | 4 KB / 16 KB |
| x86_64 | 7,120,176 | 211,064 | 16 KB / 16 KB |

The release zip stores ELFs uncompressed and uses aligned entries. The 16 KB `zipalign -c -P 16 -v 4` check passed for all three lab release builds. No standalone `libc++_shared.so` is packaged. The imported PDFium is an optimised vendor release. The bridge uses hidden visibility, a release optimisation/debug-info CMake build and release APK symbol stripping, with separately generated symbol tables. Platform adds no engine library or font. No lab fixture, font asset or transitive Java package is in an Android lab APK. QPDF's Windows EXE (19,456 bytes) and core DLL (7,448,064 bytes) are Windows-only numbers, and the official ZIP includes adjacent MSVC runtime files. Android QPDF binary size, installed size and compressed Play download remain unmeasured. Test signing, AAB ABI delivery, device-specific size and LTO/selective build opportunities after engine qualification. [Android 16 KB guidance](https://developer.android.com/guide/practices/page-sizes).

### Runtime validation pending

ADB ran successfully and listed no device. The local SDK has no emulator installation. API 29 execution, API 35 password adapters, extension gates, ARMv7 loader behavior, 16 KB runtime and all Android timing/memory/fidelity remain pending. An SDK metadata warning and Gradle deprecation notice in the standalone build did not prevent compilation. Production validation passed 26 unit tests, lint reported 0 errors and 9 existing warnings, and both APKs matched the merged Stage 2B baseline.

## Reproduce

Run from the repo root with an existing SDK/JDK/Gradle cache and Python 3.11+ with the packages above plus cryptography. Windows host methodology requires the external `pdftoppm` reference available on PATH, or supply it with `--poppler`. Set `$python` to the appropriate executable, and set `GRADLE_USER_HOME` to the established cache before building. Fetching artifacts requires connectivity. Subsequent generation and benchmarks are local.

```powershell
$lab = '.\tools\pdf-engine-evaluation'
& $python "$lab\fetch_assets.py"
& $python "$lab\make_corpus.py" --large
& $python "$lab\host_bench.py"
& "$lab\build_lab.ps1"
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease --offline
```

On a known Android test device with USB debugging, obtain the serial from `adb devices -l`. The commands install and replace the dedicated lab package. Store per-device results before running another device, because the script uses fixed output names. In the device run, hold brightness, power mode, thermal state, APK build, corpus and output parameters consistent. A forced process restart gives process-cold samples, with disk cache unspecified.

```powershell
& $python "$lab\device_bench.py" --serial $deviceSerial --engine platform --include-large --capture
& $python "$lab\device_bench.py" --serial $deviceSerial --engine pdfium --include-large --capture
```

Omit `--include-large` on constrained devices. Use `--fixture text-small --quick` for a smoke run. JSON/PNGs go to `tools/pdf-engine-evaluation/work/results/android`. Inspect `page_size_bytes`, SDK, build, timing and memory output. The harness captures native and Dalvik PSS and sampled allocated heaps. A full Android round should also add frame timing, independent tile images, storage disconnection and app-private cleanup verification. See [architecture gates](PDF_ENGINE_ARCHITECTURE.md).

## Stage 3B.1 production path

The existing benchmark driver adds `--engine foundation`. It installs the debug and test APKs on the selected test device, verifies the same corpus hashes, stages synthetic fixtures in app-private storage and runs PDFcraft through its isolated service. Compare platform and PDFium lab variants on the same device using the same corpus and output resolution.

```powershell
& $python "$lab\device_bench.py" --serial $deviceSerial --engine foundation --fixture text-small --quick --capture
& $python "$lab\device_bench.py" --serial $deviceSerial --engine foundation --include-large --capture
```

JSON records SDK, fingerprint, ABI, page size, engine path, sample count, median, p95 and range. It measures binding plus open, first/repeated raster, random and sequential access, thumbnail, high-resolution and tile renders, close latency and app-process heap and PSS. Capture files can be compared against Poppler. For encrypted fixtures, unsuccessful password attempts precede the measured successful open. Other inputs are tested in a process-fresh run, with OS file cache unspecified.

Production timings include IPC. Worker startup, parser time and transport are not observed in isolation. Use `adb shell dumpsys meminfo` on the isolated process during interactive testing for worker memory. The [device checks](TESTING.md#stage-3b1-reader-foundation) cover lifecycle, cancellation and worker recovery separately from the benchmark.

**Android runtime evidence remains pending.** Local ADB listed no device and no emulator was installed. Stage 3A Windows PDFium results are not Android platform results. See [APK measurements](PERFORMANCE.md#stage-3b1-reader-footprint).

## Stage 3B.2 viewport workloads

Generate the 100-page workload along with the existing synthetic corpus, including the optional 217 MB scan. The Windows and standalone lab observations above remain historical evidence.

```powershell
& $python "$lab\make_corpus.py" --medium --large
& $python "$lab\device_bench.py" --serial $deviceSerial --engine foundation --fixture text-medium --capture
& $python "$lab\device_bench.py" --serial $deviceSerial --engine foundation --include-large --capture
```

The instrumented engine workload measures raster and transport end to end. Use a test build and ADB to validate behavior, then profile frame timing separately on a locally signed release-equivalent build. Collect `adb shell dumpsys gfxinfo com.simplecraft.pdfcraft reset` before each set and `adb shell dumpsys gfxinfo com.simplecraft.pdfcraft framestats` after. Use Android Studio System Trace for UI, Binder and worker time where available. Repeat a fixed scroll, zoom, thumbnail jump and close sequence for the 100-page, 1,000-page, scan and mixed geometry fixtures. Record display refresh rate, device, Android version, build, engine, sample count and warm-up. Capture app and isolated-worker memory before opening, during a zoomed scan and after close. Compare tile composites with independent full-page references at equivalent scale.

The local generator produced the 102,357-byte `text-medium.pdf`, and pypdf independently verified its 100 pages. No Android frame timing, latency, cache hit rate, peak memory or visual screenshot measurements are available for Stage 3B.2. The device matrix remains open.

## Stage 3B.3 text and navigation

The pinned PDFium 160.0.8193.0 Windows x64 lab ran synthetic embedded-font fixtures with pypdf as a second extraction reference. These samples test Unicode mapping and simple reading order. They are insufficient to qualify text shaping or bidirectional layout across real PDFs. [Machine-readable results](../tools/pdf-engine-evaluation/evidence/stage-3b3-text-fidelity-windows.json)

| Controlled probe | Windows PDFium result |
| --- | --- |
| English, Hindi/Devanagari, Bengali, Meitei Mayek, Chinese, Japanese and Korean | Each simple sample returned the intended Unicode and one exact native search hit. |
| Arabic and Hebrew fixture in logical drawing order | PDFium and pypdf returned reversed runs and the intended native query had zero matches. The Stage 3A Hebrew fixture with explicitly positioned glyphs extracted in logical order. |
| Decomposed acute, precomposed accent and embedded ligature | Vera lacks U+0301 and pypdf reports a null for that glyph, while PDFium emits only e. The embedded Noto control preserves e + U+0301 and both engines preserve precomposed é. PDFium changes the embedded ﬃ to ffi, and the original ligature query had no native hit. |
| Mixed font sizes, columns, table, RTL and superscript/subscript | Text returns with reordered columns, interleaved table cells, RTL reordering and separated superscript. Layout and semantics cannot be reconstructed from these results alone. |
| Rotated content in a cropped page with Rotate 90 | PDFium's own projection maps the match to display rectangle (330, 640, 462, 662) in a 1,024 × 775 raster. The rectangle contains 865 dark pixels. Platform/PDFium alignment remains unverified. |
| Outline and links | Native outline API returned root page 1 and child page 15. The fixture's internal link targets page 15 and the external link returns its HTTPS URI. Both were inspected without launching them. |
| AcroForm | The existing fixture's value Field-1 is absent in page text. With a minimal form context and its dedicated drawing pass, 235 raster pixels change. Forms without appearance data, scripting and XFA remain unqualified. |

One Windows process ran each dense-text workload once. Times include combined PDFium page loading, extraction and search, excluding document open and app IPC. The fixtures repeat the same query and contain no user documents.

| Pages | PDFium confirmed matches | Time to first match | Combined extraction and search |
| ---: | ---: | ---: | ---: |
| 100 | 7,000 | 1.297 ms | 49.368 ms |
| 1,000 | 70,000 | 1.193 ms | 491.591 ms |
| 5,000 | 350,000 | 1.246 ms | 2,408.490 ms |

```powershell
& $python "$lab\make_corpus.py" --medium --large --extended-text
& $python "$lab\text_fidelity.py" --scale
& $python "$lab\device_bench.py" --serial $deviceSerial --engine foundation --fixture advanced-text --advanced-text --quick --capture
& $python "$lab\device_bench.py" --serial $deviceSerial --engine foundation --fixture text-long --advanced-text
& $python "$lab\device_bench.py" --serial $deviceSerial --engine foundation --fixture text-extended --advanced-text --quick --runs 1
```

The device driver records first chunk, first match, full scan and chunked extraction times where the first page has usable text. Use the other Stage 3B.2 fixtures for scans or sparse and mixed pages. The Windows fixture evidence does not measure Android scheduling, cache consumption or renderer recovery. Android search navigation, selection responsiveness, TTS startup, cancellation, first visible page, frame pacing and peak app/worker memory require the device exercise. [Device checks](TESTING.md#stage-3b3-advanced-reading)
