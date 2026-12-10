# Scanner qualification measurements

Generate the 17-case fixture set using `tools/pdf-scanner-evaluation/make_corpus.py`. Fixtures are synthetic drawings and labels created by the project. They contain no real documents or personal information. Source media and font files are not packaged or redistributed. The set covers printed text, colour, receipts, ID layout, handwriting-like marks, diagrams, synthetic photo content, books, whiteboards, rotated and perspective geometry, lighting, contrast, shadow, glare, partial visibility and multilingual printed text.

On each x86_64 emulator, install the matching qualification debug and instrumentation APKs. Run `tools/pdf-scanner-evaluation/device_corpus.py --adb <path> --serial <serial>` to transfer the fixtures with checksum validation and run the detector against their corner labels. Median times cover 16 detection attempts including the partial fixture and excluding Photo mode. Each fixture is measured once per emulator. The first case includes cold startup effects.

| Measurement | Android 10, 4 KiB | Android 15, 16 KiB |
| --- | ---: | ---: |
| Fully visible detector-enabled fixtures with a result | 15 of 15 | 15 of 15 |
| Largest mean corner error among fully visible detected cases, normalised to frame dimensions | 0.00731 | 0.00731 |
| Median detector invocation | 0.572 ms | 0.771 ms |
| Slowest invocation, including cold start | 23.100 ms | 37.173 ms |
| Controlled crop and enhanced preview | 37 ms | 212 ms |
| Three-page PDF generation and verified private save | 445 ms | 423 ms |
| Three-page PDF size | 47,091 bytes | 47,061 bytes |

Photo mode skips edge detection. The partial fixture produced a boundary, so the detector and automatic-capture visibility gate must be interpreted separately. The measurements are from controlled synthetic inputs and give no physical-camera accuracy or frame-rate estimate. A baseline JPEG fixture was independently checked for identical byte embedding on both emulators.

The Android 15 simulated camera test covered permission denial and retry, live preview, manual high-resolution capture, verified PDF save, and a verified local SAF PNG export. Independent Windows pypdf inspection confirmed one 632 × 842 point page in the 46,337-byte PDF. Pillow verified the 1,350 × 1,800 RGB PNG at 76,354 bytes with zero EXIF tags. The optimized signed package recovered the verified PDF after a force-stop. Physical startup, capture time, focus, glare, shadow, long-session peak heap and thermal behaviour remain unmeasured.

[Android 10 corpus](../tools/pdf-scanner-evaluation/evidence/android-29-corpus.json) · [Android 15 corpus](../tools/pdf-scanner-evaluation/evidence/android-35-corpus.json) · [Build and device evidence](../tools/pdf-scanner-evaluation/evidence/stage-5-validation.json)
