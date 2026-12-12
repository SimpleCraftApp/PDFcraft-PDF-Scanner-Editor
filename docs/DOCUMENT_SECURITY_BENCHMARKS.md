# Document Security Benchmarks

A single synthetic two-page Windows host run took 53.68 ms for protection, 59.85 ms for rotation and 26.96 ms for removal. Peak observed worker working set was 7,475,200 bytes. API 35 x86_64 with 16 KiB pages took 1862 ms for the password sequence, 1508 ms for masked reconstruction and 399 ms for a test-key vault sequence including rejection checks. These measurements do not predict physical device performance.

| APK | Stage 9 bytes | Stage 10 bytes |
| --- | ---: | ---: |
| Default unsigned release | 3235940 | 3235940 |
| Signed ARM64 | 15454944 | 15536865 |
| Signed universal | 25699485 | 25797790 |
| Qualification debug | 50661398 | 50956310 |
| Instrumentation | 2353293 | 2559109 |

Uncompressed native libraries total 9,570,064 bytes for ARM64 and 19,771,360 bytes for both ABIs. The stage work folder held 167,211,307 bytes before archive. Free space changed from 42.28 to 40.79 GiB across builds and emulator use on the shared drive.
