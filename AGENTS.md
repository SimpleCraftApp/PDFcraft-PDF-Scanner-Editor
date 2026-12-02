# Agent instructions

- Prioritise performance, memory efficiency, stability, privacy and maintainability.
- Avoid unnecessary dependencies and duplicate functionality. Audit dependency licences before integration.
- Never disguise placeholders as working features or silently sacrifice accuracy or document integrity for speed.
- Preserve originals by default. Use non-destructive editing, atomic file operations where supported, bounded caches and streaming; avoid loading large documents entirely into memory.
- Handle malformed and untrusted documents safely. Keep heavy optional engines outside the base app where practical.
- Avoid unnecessary background services and network requests. Maintain accessibility and responsive layouts.
- Implement incrementally; do not proceed beyond the assigned phase or merge PRs without approval.
- Report test results and limitations accurately. Avoid repeated CI runs and unnecessary quota consumption.
- Reuse the local Android SDK, JDK and Gradle cache for validation. Check whether an emulator or device is available before reporting runtime results.
