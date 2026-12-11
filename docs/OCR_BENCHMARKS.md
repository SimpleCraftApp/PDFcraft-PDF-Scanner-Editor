# OCR benchmarks

The controlled corpus places known English, French and Devanagari lines on synthetic pages and includes a rotated page, mixed-script document and aligned table. The test suite measures character and whitespace-token word error rates, word box count and end-to-end latency. Error rates describe these fixtures and do not estimate field-wide accuracy. Independent verification reads Unicode text with pypdf and renders original and output using Poppler at 96 DPI.

Run the ocr instrumentation suite with the pinned optional test assets. The proof and APK size comparison are recorded in the Stage 8 Android evidence.

| Synthetic workload | Android 29, 4 KiB | Android 35, 16 KiB |
|---|---:|---:|
| English raster | 553 ms | 927 ms |
| Rotated English with automatic orientation | 714 ms | 627 ms |
| French raster | 211 ms | 182 ms |
| Hindi raster | 258 ms | 237 ms |
| Mixed Hindi and English | 292 ms | 273 ms |
| One scanned PDF page | 2,312 ms | 1,346 ms |
| Aligned table raster | 201 ms | 225 ms |
| Save and validate searchable copy | 672 ms | 820 ms |

All seven recognition workloads on both emulators recorded 0% CER and WER with 12–21 validated word boxes per fixture. The runs occurred concurrently on x86_64 emulators. Airplane mode was on and Wi-Fi was off. These timings include source acquisition, model checks, process setup and recognition for the respective workload. Physical ARM latency and Android peak PSS remain unmeasured.

Independent readers reopened both searchable outputs, extracted the expected text and found unchanged original content streams. Poppler's 96 DPI before and after renders were pixel-identical. Independent spreadsheet inspection recovered all 12 cells including the header and the literal 021.

The signed universal APK launched on both emulators. On Android 35, the signed app opened OCR from the reader and reported 21 recognised words on the synthetic scan.

Both Gradle profiles passed 81 unit tests and lint with zero errors and three existing warnings. Signed ARM64 measured 15,323,872 bytes and the signed ARM64/x86_64 universal measured 25,486,493 bytes. These are increases of 9,724,718 and 16,446,355 bytes from Stage 7, respectively. The default release measured 3,235,940 bytes with no Tesseract runtime or model. ARM64 OCR native dependencies measured 7,514,368 bytes. The English model occupies 4,113,088 bytes after installation. The signed APKs match the Stage 7 development certificate, passed 16 KiB ZIP and ELF checks, and add zero permissions. [Stage 8 evidence](../tools/ocr-qualification/evidence/stage-8-android.json)
