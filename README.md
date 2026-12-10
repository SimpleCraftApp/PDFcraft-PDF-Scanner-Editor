# PDFcraft

PDFcraft is SimpleCraft’s planned premium, lightweight, offline-first Android PDF scanner, reader, editor and document manager. Our goal is powerful, approachable document work with privacy and no mandatory account.

**Stage 4B qualification.** Select PDFs and folders with Android’s picker, then browse, search and organise the index with favourites, collections and tags. Files supports batch operations where a provider grants access. The reader offers tiled zoom and personal bookmarks, with text features on supported Android versions. The signed qualification build also includes structural tools and the visual page organiser. [Document management](docs/DOCUMENT_MANAGEMENT.md) · [Advanced reader](docs/PDF_ADVANCED_READER.md) · [Page organiser](docs/PDF_PAGE_ORGANISER.md)

Planned capabilities include reading, true text and image editing, scanning, multilingual OCR and searchable PDFs, page organisation, compression, image and Office conversion, annotation, forms and signatures, encryption, redaction, comparison, repair, validation, PDF/A, document management, vault, batch processing, automated workflows, version history, accessibility, localisation and appearance customisation.

The proposed stack is native Android, Kotlin, Jetpack Compose, coroutines, Gradle Kotlin DSL and Android 10 minimum, with Storage Access Framework. Optional engines and native code require evaluation. Preserve originals and audit security and licensing.

Performance targets, including a 15–30 MB base download and ideally sub-second cold startup on capable devices, are provisional and unmeasured.

Read the [document access guide](docs/DOCUMENT_ACCESS.md), [roadmap](docs/ROADMAP.md), [architecture](docs/ARCHITECTURE.md), [performance](docs/PERFORMANCE.md), [security](docs/SECURITY.md), [dependencies](docs/DEPENDENCIES.md), [testing](docs/TESTING.md) and [design direction](docs/DESIGN_SYSTEM.md).

Build locally with JDK 17 or later, Android SDK 36 and `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` (use `gradlew.bat` on Windows). See the [testing notes](docs/TESTING.md) for device checks. No project licence has been selected.

Made by **SimpleCraft**.

The Stage 3A engine evaluation documents the Windows and Android lab builds. Stage 3B.3 retains the Android system engine and records the latest PDFium fallback evidence separately. [Engine evaluation](docs/PDF_ENGINE_EVALUATION.md)

See the [PDF rendering foundation](docs/PDF_RENDERING.md) for reader capabilities, isolation, compatibility and device qualification.

The [PDF reader](docs/PDF_READER.md) provides continuous, horizontal and single-page reading, thumbnail navigation, progressive tiled zoom and saved positions. Android runtime qualification is pending.

Stage 4A.1 adds a standalone developer lab for QPDF structural processing. The pinned build ran the synthetic Windows corpus and cross-compiled for three Android ABIs. The shipping app still uses the Android reader and its existing dependency set. [QPDF qualification](docs/QPDF_QUALIFICATION.md) · [Output transactions](docs/PDF_OUTPUT_TRANSACTIONS.md)

Stage 4A.2 implements six structural tools in the explicitly gated app build. It uses stable QPDF 12.4.3 offline and keeps outputs separate from their sources. See [manipulation tools](docs/PDF_MANIPULATION.md), [job recovery](docs/PDF_PROCESSING_JOBS.md) and the [preservation policy](docs/PDF_PRESERVATION_POLICY.md).

Development prioritises functional capabilities and automated regression checks. Consolidated visual and functional audits follow the major implementation stages. [Known issues](docs/KNOWN_ISSUES.md)
