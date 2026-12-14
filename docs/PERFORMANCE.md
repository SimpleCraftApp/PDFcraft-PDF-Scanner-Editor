# Performance

Provisional targets, not measured claims: 15–30 MB base download; cold start ideally under one second on capable devices; smooth 60–120 Hz navigation where supported; low idle memory and battery use; efficient large-document rendering; bounded bitmap and thumbnail caches; offline-first core, no mandatory account and optional downloadable heavy engines.

Benchmark release builds on representative low-, mid- and high-tier devices and record OS, refresh rate, file corpus, warm/cold conditions and sample count. Track startup distributions, frame timing, peak and idle memory, battery, base download size, document throughput and output fidelity. Compare against recorded baselines on meaningful changes; investigate regressions and record results and limitations. Include large, malformed and encrypted documents and cancellation/low-memory scenarios.

## Stage 1B APK measurements

Local build on 2026-12-02 using Gradle 9.3.1, JDK 21 and Android SDK 36:

| Artifact | Raw size |
| --- | ---: |
| Stage 1A debug APK (requested comparison baseline) | 22,502,884 bytes |
| Stage 1B debug APK | 22,838,358 bytes |
| Stage 1B unsigned release APK with R8 and resource shrinking | 2,004,820 bytes |

The Stage 1B debug APK is 335,474 bytes larger than the requested baseline (+1.49%). These sizes are for local APK files. Installed size, Play Store download size, startup, memory and frame timing remain unmeasured.

## Stage 2A synthetic index benchmark

Run `python tools/benchmark_document_index.py` to exercise the production schema in host SQLite. The table shows one local run with SQLite 3.49.1 and in-memory synthetic rows. Read timings are medians across 25 iterations and include the count query.

| Documents | Index insertion in 128-row batches | First page | Final page sorted by size | Filename search |
| ---: | ---: | ---: | ---: | ---: |
| 100 | 0.70 ms | 0.37 ms | 0.41 ms | 0.05 ms |
| 1,000 | 6.16 ms | 0.36 ms | 0.81 ms | 0.18 ms |
| 10,000 | 56.05 ms | 0.31 ms | 6.48 ms | 1.29 ms |

These measurements exclude Android provider traversal, real disk writes, app startup and UI rendering. Discovery performance on SD, USB and cloud providers remains unmeasured.

The Stage 2A debug APK is 23,235,023 bytes, an increase of 396,665 bytes (+1.74%) over the measured Stage 1B debug APK of 22,838,358 bytes. The unsigned release APK with R8 and resource shrinking is 2,121,360 bytes. The increase accompanies the document UI, index and provider code. APK inspection and the unchanged dependency catalog confirm that the index uses the platform SQLite implementation. These are raw APK file sizes.

## Stage 2B synthetic index benchmark

The version 2 host benchmark uses the expanded search over names, folders, collections and tags. Medians use 25 iterations. Selection measures intersection with the visible page. Batch favourite changes up to 100 indexed rows in one transaction.

| Documents | Insert batches | First page | Last size-sorted page | Search and count | Visible selection | Batch favourite |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 100 | 0.43 ms | 0.34 ms | 0.38 ms | 0.17 ms | <0.01 ms | 0.09 ms |
| 1,000 | 4.82 ms | 0.33 ms | 0.77 ms | 1.31 ms | <0.01 ms | 0.09 ms |
| 10,000 | 55.05 ms | 0.78 ms | 5.60 ms | 9.65 ms | <0.01 ms | 0.14 ms |

This is an in-memory host test with synthetic rows. Android provider I/O, duplicate hashing throughput, UI frame timing and startup remain unmeasured.

The Stage 2B raw debug APK is 24,055,887 bytes, up 820,864 bytes (+3.53%) from Stage 2A. The unsigned R8/resource-shrunk release APK is 2,321,348 bytes, up 199,988 bytes. Stage 2B uses the existing runtime dependencies. The added document-management UI, provider operations and metadata logic account for the application code growth. These sizes do not represent installed size or Play download size.

## Stage 3A PDF engine measurements

The [benchmark report](PDF_ENGINE_BENCHMARKS.md) records Windows raster latency, process memory, correctness, controlled structural saves, and measured Android APK and ELF sizes. Production APK byte sizes match Stage 2B. Android device performance is pending.

## Stage 3B.1 reader footprint

The reader uses SDK components and AIDL. A byte-weighted cache and bounded shared memory control app-owned raster memory. Native parser working memory and Android latency remain pending. See [architecture and budgets](PDF_RENDERING.md#render-priorities-tile-geometry-and-memory).

| Local APK | Stage 2B / 3A bytes | Stage 3B.1 bytes | Growth |
| --- | ---: | ---: | ---: |
| Debug | 24,055,887 | 24,060,481 | 4,594 bytes, 0.0191% |
| R8/resource-shrunk unsigned release | 2,321,348 | 2,403,360 | 82,012 bytes, 3.5329% |
| Debug instrumentation | 46,676 | 150,436 | 103,760 bytes, 222.2984% |

The release adds reader and IPC code. Its APK contains the same four AndroidX graphics-path native library entries and no benchmark PDFs. The debug and test APK signatures verify. The unsigned release passed static 16 KB ZIP alignment. These raw APK figures do not estimate installed size, Play download size or runtime support on a 16 KB system.

## Stage 3B.2 reader footprint

| Local APK | Stage 3B.1 bytes | Stage 3B.2 bytes | Growth |
| --- | ---: | ---: | ---: |
| Signed debug | 24,060,481 | 25,103,578 | 1,043,097 bytes, 4.3353% |
| Optimised unsigned release | 2,403,360 | 2,580,152 | 176,792 bytes, 7.3560% |
| Instrumentation | 150,436 | 157,700 | 7,264 bytes, 4.8286% |

The viewport, controls, gestures and saved reader state add Android code and one vector resource. Package inspection found the same four AndroidX graphics-path library entries, the same permission and isolated rendering service, and no packaged fixture PDFs. Release DEX is 2,344,308 bytes before ZIP compression. R8 and resource shrinking remain enabled. These are local APK sizes. Device-specific download size, memory and frame timing remain unmeasured.

## Stage 3B.3 APK sizes

| Local APK | Stage 3B.2 bytes | Stage 3B.3 bytes | Growth |
| --- | ---: | ---: | ---: |
| Signed debug | 25,103,578 | 25,607,958 | 504,380 bytes (2.0092%) |
| Optimised unsigned release | 2,580,152 | 2,727,688 | 147,536 bytes (5.7181%) |
| Signed instrumentation | 157,700 | 180,248 | 22,548 bytes (14.2980%) |

The release increase covers reader text interaction, bookmark navigation, speech, export and Binder contracts. The instrumentation increase adds engine, database and benchmark cases. R8 and resource shrinking remain enabled. The app retains the same four ABI entries for AndroidX graphics-path and the existing signature-level receiver permission. Its one manifest addition is a query for installed speech engines. Windows PDFium timings are documented separately. Android performance remains unmeasured. [Host lab and device procedures](PDF_ENGINE_BENCHMARKS.md#stage-3b3-text-and-navigation)

## Stage 4A.1 APK sizes

| Local artifact | Bytes | Difference from equivalent Stage 3B.3 production APK |
| --- | ---: | ---: |
| Production signed debug | 25,609,358 | +1,400 (0.0055%) |
| Production optimised unsigned release | 2,727,688 | 0 |
| Production instrumentation | 180,248 | 0 |
| Lab signed universal debug | 8,882,406 | Separate package |
| Lab optimised unsigned universal release | 4,878,533 | Separate package |
| Lab optimised unsigned ARM64 release | 1,875,420 | Separate package |
| Lab unsigned ARM64 AAB | 1,672,877 | Separate package |
| Lab instrumentation | 46,892 | Separate package |

The ARM64 release library stored in the lab APK accounts for 1,691,624 bytes. The universal lab holds 4,670,392 native bytes across three ABIs. The apparent difference between the two lab release APKs measures the additional ABI entries and alignment, while production receives no QPDF native library. Compare future optional delivery using per-device APK sets and actual installation, rather than comparing the standalone lab APK with the shipping app. [Library sizes and Windows timing](PDF_STRUCTURAL_BENCHMARKS.md)

## Stage 4A.2 APK sizes

| Artifact | Bytes |
| --- | ---: |
| Default signed debug | 25,311,754 |
| Default optimized unsigned release | 2,744,124 |
| Default instrumentation | 190,990 |
| Gated signed debug | 30,214,417 |
| Gated optimized unsigned universal release | 7,728,803 |
| Gated optimized unsigned ARM64 release | 4,692,539 |
| Gated AAB | 8,317,696 |
| Gated instrumentation | 193,506 |

The gated release includes 1,694,696 bytes of ARM64 JNI, 1,120,952 ARMv7 and 1,863,416 x86_64. The universal APK adds 5,001,115 bytes over the Stage 4A.1 release baseline. The ARM64-only APK is a different ABI set from that baseline. The default release adds 16,436 bytes and retains its four existing graphics libraries. The AAB is a local archive, not a measured download size. R8 and resource shrinking remain enabled. [Operational benchmarks](PDF_STRUCTURAL_BENCHMARKS.md#stage-4a2-stable-candidate)

## Stage 4B package sizes

| Artifact | Stage 4A.2 bytes | Stage 4B bytes |
| --- | ---: | ---: |
| Default signed debug | 25,311,754 | 25,852,426 |
| Default optimized unsigned release | 2,744,124 | 2,744,124 |
| Qualification signed debug | 30,214,417 | 31,904,104 |
| Qualification optimized unsigned universal | 7,728,803 | 7,941,795 |
| Qualification optimized unsigned ARM64 | 4,692,539 | 4,854,243 |
| Qualification instrumentation | 193,506 | 252,946 |
| Qualification optimized APK signed for local installation | 7,745,802 | 7,958,794 |
| Qualification bundle | 8,317,696 | 8,568,330 |

Stage 4B's optimized JNI libraries are 1,725,328 bytes on ARM64, 1,144,192 on ARMv7 and 1,896,184 on x86_64, up from 1,694,696, 1,120,952 and 1,863,416 bytes respectively. The default optimized package excludes the structural library. The organiser caps its thumbnail cache at 12 MiB, undo at 20 edits, and image decoding at about four million pixels. Android stress benchmarks and peak PSS across large mixed assemblies remain open. [Known issues](KNOWN_ISSUES.md)

## Stage 5 package sizes

| Artifact | Stage 4B bytes | Stage 5 bytes |
| --- | ---: | ---: |
| Default signed debug | 25,852,426 | 26,557,241 |
| Default optimized unsigned | 2,744,124 | 2,973,748 |
| Qualification signed debug | 31,904,104 | 32,190,683 |
| Qualification optimized universal unsigned | 7,941,795 | 8,138,647 |
| Qualification optimized ARM64 unsigned | 4,854,243 | 5,051,095 |
| Qualification optimized universal signed | 7,958,794 | 8,155,402 |
| Qualification optimized ARM64 signed | — | 5,066,674 |
| Qualification instrumentation | 252,946 | 341,076 |
| Qualification bundle | 8,568,330 | 8,825,118 |

The scanner adds managed camera, processing and session code and reuses the native structural package. The optimized qualification JNI payloads remain 1,725,328 bytes for ARM64, 1,144,192 for ARMv7 and 1,896,184 for x86_64. The default APK keeps structural processing disabled. [Scanner benchmarks](SCANNER_BENCHMARKS.md)

## Stage 6A compression budgets

The qualification path bounds image memory, retry count, concurrent staged copies, and sequential batch size. The host evidence reports per-workload time and native peak working set. [Compression benchmarks](COMPRESSION_BENCHMARKS.md)

## Stage 6B conversion budgets

PDF raster encoding limits the maximum live full-image buffer by pixel count and device memory class. Worker rendering stays tiled. The conversion suite records end-to-end emulator timings by route. [Conversion benchmarks](CONVERSION_BENCHMARKS.md)

## Stage 6C

Archive size, expansion, XML depth, cell counts, selected PDF pages and visual slide images have separate limits. Stage 6C records route timings on the Android 29 and 35 emulators. [Office benchmarks](OFFICE_CONVERSION_BENCHMARKS.md)

## Annotation and form workloads

The local editor holds one bounded preview and avoids rasterising the PDF for export. [Stage 7 benchmarks](ANNOTATION_FORM_SIGNATURE_BENCHMARKS.md)

## OCR measurements

OCR uses bounded rasters and sequential work. [OCR benchmarks](OCR_BENCHMARKS.md)

## Content editing measurements

Stage 9 reports independent Windows saves, peak working set and Android preview and save latency for controlled fixtures. [Editing benchmarks](PDF_EDITING_BENCHMARKS.md)

## Herbarium

Measure cold Files launch, rapid tab changes, grid scrolling and scan insertion on the same build profile and device. Compare frame timing and allocations with f7b92f7. Covers draw simple rules without opening documents. Recent groups only the current bounded page. Tool history holds four IDs and counts per registered tool. Verify future thumbnail work against the renderer cache budget.

The standard Cloud debug APK measured 28,630,718 bytes compared with 28,523,424 bytes for a fresh f7b92f7 build using the same SDK and debug signer. The difference was 107,294 bytes (0.38%). Neither build includes qualification engines. This comparison does not measure release size or runtime performance.

## Stage 10 qualification

See [Stage 10 timings and sizes](DOCUMENT_SECURITY_BENCHMARKS.md) for the two-page sample.

[Security qualification](DOCUMENT_SECURITY_QUALIFICATION.md)

## Herbarium local integration

Optimised combined universal APK, API 35 emulator with 16 KiB pages, cold activity launch 813 ms. After resetting gfxinfo, nine scripted destination taps produced 65 frames, 3 janky (4.62%), p50 16 ms, p90 17 ms, p95 24 ms and p99 77 ms. This short run includes first visits. Repeat with physical FrameTimeline traces before judging high-refresh performance. Signed ARM64 increased 62,616 bytes and universal increased 62,616 bytes over Stage 10.
