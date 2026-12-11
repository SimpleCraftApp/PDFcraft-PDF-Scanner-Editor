# Office conversion benchmarks

Stage 6C is based on Stage 6B's merged commit `df71990997c40119d29d75ab51e3e371150e4cfc`. The Stage 6B default and qualification profiles each passed 72 unit tests. Signed optimised ARM64 and universal APKs measured 5,308,338 and 8,515,850 bytes. The packaged Stage 6B structural libraries measured 1,787,776 bytes for ARM64, 1,189,344 for ARMv7 and 1,962,616 for x86_64.

The `office` Android instrumentation suite exercises native-format sample inputs and synthetic PDF text tables. It records source and result integrity checks and end-to-end time for each route. The fixture generator and independent verifier are `tools/pdf-structural-evaluation/qualify_office.py`. It uses pypdf to check expected selectable PDF text, python-docx and openpyxl to reopen editable output, and python-pptx and Pillow to verify the visual slide images. CSV is checked with the standard CSV reader. The corpus is test-only. It gives reproducible basic content and position checks, with complex typography and full application compatibility reserved for broader qualification.

Physical-device memory, thermal behaviour, and a comprehensive visual reference corpus remain outside the recorded measurements.

| End-to-end workload | Android 29, 4 KiB | Android 35, 16 KiB |
|---|---:|---:|
| Basic DOCX to PDF | 534 ms | 367 ms |
| Spreadsheet to paginated PDF | 221 ms | 190 ms |
| CSV to editable XLSX | 22 ms | 33 ms |
| Two PDF pages to visual PPTX | 475 ms | 388 ms |
| PDF to editable DOCX | Unavailable | 339 ms |
| PDF table to XLSX | Unavailable | 354 ms |

The independent verifier recovered all 12 expected cells from each original PDF table output and all nine cells in the edited workbook. It confirmed that CSV text `021` remained literal in XLSX and that a formula without a cache remained empty in CSV. The two 612 × 792 JPEG slide images retained placement and aspect ratio. Compared with a separate 72 DPI Poppler raster, the visual slides measured 42.9 dB and 46.4 dB PSNR on both emulator profiles. These are synthetic qualification samples.

On Android 35, the signed universal APK reported the source CSV size and dimensions before conversion. Two consecutive folder exports produced byte-identical workbooks under distinct filenames. Independent readback verified all nine cell values and the original CSV hash was unchanged.

Each app profile passed 75 unit tests and lint with zero errors and three existing launcher warnings. Signed qualification builds measured 5,406,642 bytes for ARM64 and 8,614,154 bytes for universal, each 98,304 bytes above Stage 6B. The native library byte sizes and default release APK size remained unchanged. Both APKs matched the established development certificate and passed 16 KiB ZIP and ELF alignment. [Android measurements](../tools/pdf-structural-evaluation/evidence/stage-6c-android.json)
