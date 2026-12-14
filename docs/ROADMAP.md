# Roadmap

Stage 2B adds virtual organisation, advanced browsing, duplicate checks and provider-backed file management on the Stage 2A document index. The remaining capabilities below are sequenced by feasibility, quality, security and licensing review.

1. **Foundation:** Native Android build and accessible shell. Acceptance: clean build, launch, supported-device smoke test. Dependency: toolchain decisions.
2. **Document access and reader:** Stage 2A adds Storage Access Framework selection, folder discovery and metadata. Stage 2B adds favourites, collections, tags and batch workflows. Stage 3A evaluates engines. Stage 3B.1 adds isolated platform rendering. Stage 3B.2 adds tiled reading and saved positions. Stage 3B.3 adds personal bookmarks and capability-gated search, selection, links, export and offline read aloud. Acceptance still requires Android device testing for fidelity, accessibility and resource limits. [Advanced reader](PDF_ADVANCED_READER.md)
3. **Page tools and markup:** merge, split, extract, reorder, rotate, crop and resize; annotations, interactive forms and handwritten signatures. Acceptance: output renders correctly in independent readers and originals remain unchanged. Depends on reader and vetted PDF engine.
4. **Scanner and OCR:** intelligent capture, enhancement, offline multilingual recognition and searchable PDF generation. Acceptance: representative scans and languages are measured for accuracy, output is searchable, optional models work offline after installation. Depends on camera and model evaluations.
5. **Conversion and compression:** images and Office formats, lossless and lossy compression, batch operations and background processing. Acceptance: fidelity, size, cancellation and failure recovery measured across representative inputs; lossy choices explicit. Depends on page tools and engine licensing.
6. **Advanced editing:** true text, image and object editing, comparison, repair, validation and PDF/A support. Acceptance: changes and conformance independently verified, unsupported documents reported clearly. Depends on capable, audited engines and fidelity evaluation.
7. **Security and workflows:** encryption/password protection, permanent redaction and sanitisation, encrypted vault, certificate-based signatures, custom automation and version history. Acceptance: independent security review, underlying redacted content cannot be recovered in tested output, signature verification and failure recovery tested. Depends on storage, crypto and compatible engines.
8. **Polish throughout:** premium appearance, accessibility, phone/tablet layouts and multilingual localisation. Acceptance: accessibility and layout tests and translation review for supported languages.

No phase promises particular engine capabilities before evaluation.

The [proposed Stage 3B sequence](PDF_ENGINE_ARCHITECTURE.md#proposed-stage-3b-plan) starts with benchmark parity and scoped rendering. Structural, advanced editing, signing and Office conversion each have independent feasibility gates.

The [rendering foundation](PDF_RENDERING.md) describes the implemented reader and the device qualification needed before the next phase.

Stage 4A.1 qualifies a pinned QPDF candidate in a standalone lab. Before Stage 4A.2, complete device and provider checks, review native dependency servicing and approve deployment explicitly. After that approval, begin with separate output files and preserve or clearly reject unsupported document structures in each proposed operation. Reader device qualification remains open. [QPDF qualification](QPDF_QUALIFICATION.md) · [Device test gates](TESTING.md#stage-4a1-structural-lab)

Stage 4A.2 adds gated merge, split, extract, rotate, delete and duplicate tools. After qualification and approval, Stage 4B can reuse the page-range model, isolated thumbnails, output manifests and preservation checks for visual organisation. Keep form, annotation, link and signed-document remapping behind operation-specific evidence. [Manipulation tools](PDF_MANIPULATION.md)

## Functional development priority

Prioritise completing major app capabilities and maintaining the consolidated signed qualification APK. Continue unit tests, lint, emulator regression and critical security, integrity and stability fixes in each phase. Record non-blocking issues and defer broad manual, visual and accessibility refinement to the consolidated audit. Existing production release gates still apply. [Known issues](KNOWN_ISSUES.md)

Stage 4B adds gated page organisation and assembly. A later Stage 5 brief can define acquisition and scanning scope. Reuse the authorised source model, image-to-page generation, verified outputs, emulator test harness and issue register. Keep scanner image acquisition separate from structural editing and qualify scanner-specific work in its own phase.

## Stage 5 and follow-on reuse

Stage 5 implements offline camera capture, image processing, recoverable drafts and verified PDF and image export. Stage 6 can reuse the bounded image pipeline, encoding policies and verified publication for conversion and compression. Stage 8 can consume the corrected scan coordinates and pixel input for OCR, with separate language-model licence, quality and privacy qualification. [Scanner architecture](DOCUMENT_SCANNER.md)

## Stage 6A

Offline PDF compression extends the existing structural qualification build. A future Stage 6B can reuse the verified publication transaction and qualified image codec paths where its scope permits. Qualify any new document representations and formats independently. [Known issues](KNOWN_ISSUES.md)

## Stage 6B handoff

Stage 6C can reuse the capability registry, typed requests, source staging and verified publication. Office codecs need independent licensing, offline safety, fidelity and resource qualification. Stage 8 can reuse qualified raster input for OCR while keeping recognised text provenance distinct. [Conversion architecture](CONVERSION_ARCHITECTURE.md)

## Stage 6C follow-up

Stage 7 can reuse isolated coordinate transport and verified output, subject to operation-specific annotation and signature rules. Stage 8 can supply OCR provenance to the existing table review. Stage 9 should qualify writable PDF objects separately, and Stage 12 can reuse typed jobs with durable permission and recovery policies. [Office capability matrix](OFFICE_CONVERSION_CAPABILITIES.md)

## Stage 7 handoff

Reuse display-to-page coordinate transforms and the preserved-content save transaction for Stage 8. Independently qualify searchable text overlays and any mapping from OCR tokens to standard page-space markup. [Stage 7 coordinate system](PDF_COORDINATE_SYSTEM.md)

## Stage 8 handoff

Stage 9 can reuse page transforms, source binding, review and verified output. OCR text represents recognised content. Original text and image edits require separate content-object handling. [OCR qualification](OCR_QUALIFICATION.md)

## Stage 9 handoff

The qualified editor supplies reusable occurrence identification, bounded stream inspection and verified write transactions. Evaluate resource reachability, annotations, signatures, metadata and historical bytes under the separate Stage 10 security brief. [Editing qualification](PDF_EDITING_QUALIFICATION.md)

## Stage 10.5 and Stage 13 handoff

[Herbarium](HERBARIUM.md) integrates Stage 10 on PR 21. Await device review and approval.

- 13A covers real library previews, page-level Saved navigation and additional supported settings.
- 13B covers frame timing, thumbnail memory and release size comparisons.
- 13C covers typography at large scales, icon consistency and transition tuning after native review.
- 13D covers camera hardware, accessibility, signing, encrypted isolation, lock transitions and regression qualification on devices.

## Stage 10 qualification

Security remains under qualification. Resolve the blockers in KNOWN_ISSUES before production exposure.

[Security qualification](DOCUMENT_SECURITY_QUALIFICATION.md)
