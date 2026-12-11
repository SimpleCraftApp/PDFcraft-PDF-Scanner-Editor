# PDF editing benchmarks

Use the Windows fixture harness for timed fresh-process saves, native writer and reopen times, and peak working-set size. Use the Android content instrumentation for source and draft rendering, edit and correction save latency, and writer and reopen timings. Android measurements are emulator observations and include the shared transaction and worker overhead.

The host reports the generated PDF bytes, hashes, independent extraction, geometry, decoded image sharing and pixel comparisons. These are controlled synthetic runs. Large and heterogeneous workloads, device peak PSS, thermal behaviour and physical ARM responsiveness still require targeted qualification.

| Workload | Elapsed time | Peak working set |
| --- | ---: | ---: |
| Windows two-page save, seven-run median | 12.18 ms | 7,151,616 bytes, maximum of seven |
| Windows 128-page local edit, seven-run median | 35.26 ms | 8,368,128 bytes, maximum of seven |
| Android 10 x86_64 save, paired previews, OCR correction | 290 ms, 833 ms, 213 ms | Unmeasured |
| Android 15 x86_64, 16 KiB, same workloads | 175 ms, 584 ms, 180 ms | Unmeasured |

[Stage 9 benchmark evidence](../tools/pdf-structural-evaluation/evidence/stage-9-android.json)
