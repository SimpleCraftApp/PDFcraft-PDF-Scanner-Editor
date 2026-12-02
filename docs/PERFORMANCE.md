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
