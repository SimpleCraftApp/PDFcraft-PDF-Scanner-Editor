# Dependency evaluation

Stage 2B retains framework SQLite, Android’s document and media contracts, and the existing Compose, AndroidX and coroutines dependencies. The version catalog and runtime dependency graph require no additions. The document-management stage introduces no PDF engine or processing dependency.

Stage 2A uses framework SQLite and the Storage Access Framework with the existing AndroidX Core and Compose stack. Room would add a runtime and annotation-processing toolchain for an index with a small, explicit schema. Reassess when the document domain grows. No new production or testing dependencies were added.

The foundation uses AGP 9.1.1, Kotlin Compose plugin 2.2.10, Compose BOM 2024.09.00, Activity Compose 1.10.1, coroutines 1.10.2, AndroidX splashscreen 1.0.1 and JUnit 4.13.2; Gradle 9.3.1 and JDK 17 build the app. Review transitive licensing before distribution. Evaluate PDFium (viewing and PDF operations), QPDF (structural operations), CameraX (camera), OpenCV (image processing), ML Kit and PaddleOCR (recognition) against actual Android capabilities, offline availability, supported languages, size, quality, maintenance, security, privacy, licence and commercial redistribution terms. Verify each feature independently; listing a candidate does not assert support. Audit transitive dependencies, native binaries, models and notices before integration. No project software licence has been selected.

## Stage 3A engine candidates

No production dependency was added. The standalone lab verifies pinned PDFium and QPDF release assets and local fixture fonts. The [licensing decision record](PDF_ENGINE_LICENSING.md) lists transitive notice, asset and proprietary distribution gates. See the [candidate matrix](PDF_ENGINE_EVALUATION.md) for compatibility and selection criteria.

## Stage 3B.1 platform reader

No new runtime dependency or PDF binary is packaged. AIDL generates access to a private service. Android's framework PDF parser and SharedMemory supply the decoding and transport. See [engine compatibility](PDF_RENDERING.md#engine-and-compatibility).

## Stage 3B.2

The reader uses existing Compose foundation, the platform renderer and the existing SQLite index. No new library, native reader binary or permission is required.

## Stage 3B.3

The reader uses the installed Android PDF and speech APIs, existing AndroidX libraries and the SQLite index. There are no new production dependencies, packaged corpus files, bundled fonts or speech models. API-visible speech-engine discovery declares a single TTS service query without adding a permission. The external Windows lab stages pinned SIL Open Font License Noto fonts and their notices separately. PDFium remains research-only. [Engine licensing](PDF_ENGINE_LICENSING.md) · [Fallback assessment](PDF_ENGINE_EVALUATION.md#stage-3b3-fallback-assessment)

## Stage 4A.1

QPDF, zlib, libjpeg-turbo and the NDK C++ runtime are statically linked in the standalone lab. The existing app dependency graph is unchanged, and both builds reuse the same reader source-staging code. [Source pins and notices](QPDF_QUALIFICATION.md) · [Lab SBOM](../tools/pdf-structural-evaluation/evidence/android-lab.cdx.json)

## Stage 4A.2

Stable QPDF 12.4.3 and its pinned native dependencies are included only in the structural qualification configuration. The app's managed dependency declarations are unchanged. The shared sources are compiled by both the standalone lab and the app. [Native dependency inventory](../tools/pdf-structural-evaluation/evidence/stage-4a2-structural.cdx.json)

## Stage 4B

The organiser uses existing Compose, Android image decoding, platform rendering, QPDF 12.4.3 and the pinned native dependency stack. It adds no external library, manifest permission or service. Optimized builds retain R8 and resource shrinking. The gate continues to exclude native structural code from default APKs. [Structural inventory](../tools/pdf-structural-evaluation/evidence/stage-4a2-structural.cdx.json)

## Stage 5 scanner

The scanner uses platform Camera2, ImageDecoder, Matrix, bitmap encoding and the established AndroidX activity picker. It adds no dependency, model or native library. CameraX was evaluated for convenience and device workarounds. Platform Camera2 keeps capture within the existing application inventory. The pinned QPDF, zlib, libjpeg-turbo and NDK notices continue to cover the qualification build. [Existing native SBOM](../tools/pdf-structural-evaluation/evidence/stage-4a2-structural.cdx.json)

## Stage 6A compression

Stage 6A adds no runtime dependency or permission. The qualification worker reuses the pinned QPDF 12.4.3, libjpeg-turbo 3.2.1 and zlib 1.4 with the existing distribution notices. Pillow, pypdf and Poppler run only in the host qualification harness. [QPDF qualification](QPDF_QUALIFICATION.md)

## Stage 6B conversion

Conversion adds no runtime dependencies or permissions. The toolkit uses Android graphics and text APIs and the existing pinned QPDF, zlib and libjpeg-turbo. A second PDF engine, an embedded browser and a TIFF codec were deferred. [Conversion capability matrix](CONVERSION_CAPABILITIES.md)

## Stage 6C

Office routes use platform ZIP, XML and graphics APIs and existing PDF components. The independent development verifier uses Office and PDF inspection packages on Windows. The application adds no runtime package, permission, font or native Office engine. [Engine evaluation](OFFICE_ENGINE_EVALUATION.md)

## Stage 7 dependencies

Stage 7 adds zero APK dependencies. It uses the existing QPDF runtime and Android renderer. The separate host lab uses pypdf and OpenSSL for independent verification, with Poppler for rendering. [Digital signature qualification](DIGITAL_SIGNATURE_QUALIFICATION.md)

## OCR qualification inputs

Only the OCR qualification build adds Tesseract4Android 4.9.0 Standard and one bundled tessdata_fast model. The wrapper, runtime and model use Apache 2.0. JPEG, PNG and Leptonica retain their own notices. [Engine evaluation](OCR_ENGINE_EVALUATION.md)

## Stage 9 dependencies

Content editing reuses QPDF 12.4.3, existing Android rendering and image decoding, and standard PDF fonts. There are no new runtime libraries or models. [Engine and licence assessment](PDF_EDITING_ENGINE_EVALUATION.md)

## Stage 10 qualification

Stage 10 reuses Apache-2.0 QPDF and platform crypto. No additional packaged dependency or licence was introduced. Python verification stays on the host.

[Security qualification](DOCUMENT_SECURITY_QUALIFICATION.md)
