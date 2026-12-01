# PDFcraft

PDFcraft is SimpleCraft’s planned premium, lightweight, offline-first Android PDF scanner, reader, editor and document manager. Our goal is powerful, approachable document work with privacy and no mandatory account.

**Status: Phase 0B foundation.** A minimal Android launch screen is implemented; all document features remain planned.

Planned capabilities include reading, true text and image editing, scanning, multilingual OCR and searchable PDFs, page organisation, compression, image and Office conversion, annotation, forms and signatures, encryption, redaction, comparison, repair, validation, PDF/A, document management, vault, batch processing, automated workflows, version history, accessibility, localisation and appearance customisation.

The proposed stack is native Android, Kotlin, Jetpack Compose, coroutines, Gradle Kotlin DSL and Android 10 minimum, with Storage Access Framework. Optional engines and native code require evaluation. Preserve originals and audit security and licensing.

Performance targets, including a 15–30 MB base download and ideally sub-second cold startup on capable devices, are provisional and unmeasured.

Read the [roadmap](docs/ROADMAP.md), [architecture](docs/ARCHITECTURE.md), [performance](docs/PERFORMANCE.md), [security](docs/SECURITY.md), [dependencies](docs/DEPENDENCIES.md), [testing](docs/TESTING.md) and [design direction](docs/DESIGN_SYSTEM.md).

Build with JDK 17, Android SDK 36 and `./gradlew :app:assembleDebug` (Windows: `gradlew.bat :app:assembleDebug`). CI runs unit tests, lint and debug assembly. The Windows local validation attempt was blocked by access denied to the Gradle wrapper cache; CI and device launch are pending. APK size is not yet measured. No project licence has been selected.

Made by **SimpleCraft**.
