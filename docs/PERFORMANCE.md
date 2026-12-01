# Performance

Provisional targets, not measured claims: 15–30 MB base download; cold start ideally under one second on capable devices; smooth 60–120 Hz navigation where supported; low idle memory and battery use; efficient large-document rendering; bounded bitmap and thumbnail caches; offline-first core, no mandatory account and optional downloadable heavy engines.

Benchmark release builds on representative low-, mid- and high-tier devices and record OS, refresh rate, file corpus, warm/cold conditions and sample count. Track startup distributions, frame timing, peak and idle memory, battery, base download size, document throughput and output fidelity. Compare against recorded baselines on meaningful changes; investigate regressions and record results and limitations. Include large, malformed and encrypted documents and cancellation/low-memory scenarios.

## Foundation baseline

Debug APK size: not measured; the local Gradle wrapper was blocked by access denied to the Gradle cache. CI records the APK size after a successful build. No device performance has been measured.
