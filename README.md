# PDFcraft

PDFcraft is SimpleCraft’s planned premium, lightweight, offline-first Android PDF scanner, reader, editor and document manager. Our goal is powerful, approachable document work with privacy and no mandatory account.

**Stage 5 qualification.** PDFcraft scans documents with the camera or authorised images, applies offline corrections, and saves a verified PDF. Files organises the index and the reader offers tiled zoom, bookmarks and supported text tools. Signed qualification builds also include the structural tools and page organiser. [Document scanner](docs/DOCUMENT_SCANNER.md) · [Document management](docs/DOCUMENT_MANAGEMENT.md) · [Page organiser](docs/PDF_PAGE_ORGANISER.md)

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

## Stage 6A qualification

The structural qualification build adds offline PDF compression, a target-size search, before-and-after previews and sequential batch processing. Each verified result is saved separately. See the [compression workflow](docs/PDF_COMPRESSION.md) and [measured results](docs/COMPRESSION_BENCHMARKS.md).

## Stage 6B qualification

The structural qualification build adds offline PDF-to-image and PDF-to-text exports, embedded JPEG extraction, images and contact sheets to PDF, and supported text, Markdown and static HTML to PDF. [Conversion guide](docs/PDF_CONVERSION.md) · [Available routes](docs/CONVERSION_CAPABILITIES.md)

## Stage 6C qualification

PDFcraft provides offline basic Office-to-PDF, editable PDF-to-DOCX, conservative text table extraction, CSV conversion and image-based PowerPoint output in the structural qualification build. [Office conversion](docs/OFFICE_CONVERSION.md) · [Capability matrix](docs/OFFICE_CONVERSION_CAPABILITIES.md)

## Stage 7 editing in the qualification build

Use Review and sign or open the current reader page in the editor. The app saves editable annotation appearances, supported AcroForm values and visual signatures to a verified copy. Digital signature inspection reports structural information. [Stage 7 editing](docs/PDF_ANNOTATIONS.md)

## Stage 8 offline OCR

The consolidated qualification build enables OCR with -PstructuralTools=true and -PocrTools=true after preparing pinned inputs. Recognise English, French or Hindi from PDF pages or images. Review words and export a searchable PDF copy, editable text or a conservatively detected table. [OCR guide](docs/OCR_QUALIFICATION.md)

## Stage 9 content editing

The structural qualification build can edit supported PDF text, image occurrences and rectangles, and correct words in PDFcraft searchable scans. Open the editor from Tools or the reader menu and save a verified copy. [Content editing guide](docs/PDF_CONTENT_EDITING.md)

## Stage 10 qualification

The local Stage 10 qualification build includes document protection, image-only removal and encrypted PDF storage.

[Security qualification](docs/DOCUMENT_SECURITY_QUALIFICATION.md)
