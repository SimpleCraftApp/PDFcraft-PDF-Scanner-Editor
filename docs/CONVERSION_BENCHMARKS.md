# Conversion benchmarks

Stage 6B starts from Stage 6A merge `01bf74bcabc12347d000e81447a6d23ac237e17b`. The baseline default and qualification builds each passed 68 unit tests. The baseline optimised signed APKs were 5,205,938 bytes for ARM64 and 8,397,066 bytes for universal. Its packaged QPDF libraries measured 1,783,920 bytes for ARM64, 1,186,928 for ARMv7, and 1,958,696 for x86_64.

`tools/pdf-structural-evaluation/qualify_conversion.py` generates a PDF with a baseline JPEG used directly and inside a nested Form XObject. The Windows harness checks selection order, duplicate handling, minimum dimensions and ordinary truncated input. pypdf independently reads the PDF and Pillow decodes the extracted JPEG. The extraction result must match the original encoded bytes. [Windows evidence](../tools/pdf-structural-evaluation/evidence/stage-6b-windows.json)

Android instrumentation runs the conversion pipeline using local synthetic images, text documents and the same embedded JPEG fixture, with an independent reopen and source fingerprint verification. The reported route timings are end to end on the emulator, including verification. The app-specific temporary-disk high-water mark and peak Android PSS are pending.

| End-to-end workload | API 29, 4 KiB | API 35, 16 KiB |
|---|---:|---:|
| Two images into one PDF | 295 ms | 308 ms |
| Two-page PDF to PNG | 381 ms | 355 ms |
| Baseline embedded JPEG extraction | 370 ms | 301 ms |
| Short plain text to PDF | 261 ms | 188 ms |
| PDF to UTF-8 text | Unavailable | 332 ms |

The default and qualification builds each passed 72 unit tests. Lint reported zero errors and three existing launcher warnings. Both emulators passed conversion, compression, document access, reader, structural manipulation, organiser, scanner, the 17-fixture scanner corpus, and the standalone structural lab. The final signed universal and ARM64 APKs measured 8,515,850 and 5,308,338 bytes respectively, up 118,784 and 102,400 bytes from Stage 6A. Both match the established signing certificate and pass 16 KiB package and native alignment checks. [Android evidence](../tools/pdf-structural-evaluation/evidence/stage-6b-android.json)
