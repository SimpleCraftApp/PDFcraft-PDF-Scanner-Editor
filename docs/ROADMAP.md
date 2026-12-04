# Roadmap

Stage 2B adds virtual organisation, advanced browsing, duplicate checks and provider-backed file management on the Stage 2A document index. The remaining capabilities below are sequenced by feasibility, quality, security and licensing review.

1. **Foundation:** Native Android build and accessible shell. Acceptance: clean build, launch, supported-device smoke test. Dependency: toolchain decisions.
2. **Document access and reader:** Stage 2A adds Storage Access Framework selection, folder discovery and metadata. Stage 2B adds favourites, collections, tags and batch workflows. [Stage 3A evaluates PDF engines independently](PDF_ENGINE_EVALUATION.md). Stage 3B.1 adds a platform-first reader and isolation. Stage 3B.2 adds tiled reading modes and saved positions. Android device qualification is pending. Acceptance: large and malformed samples behave safely, accessible controls, original documents remain intact.
3. **Page tools and markup:** merge, split, extract, reorder, rotate, crop and resize; annotations, interactive forms and handwritten signatures. Acceptance: output renders correctly in independent readers and originals remain unchanged. Depends on reader and vetted PDF engine.
4. **Scanner and OCR:** intelligent capture, enhancement, offline multilingual recognition and searchable PDF generation. Acceptance: representative scans and languages are measured for accuracy, output is searchable, optional models work offline after installation. Depends on camera and model evaluations.
5. **Conversion and compression:** images and Office formats, lossless and lossy compression, batch operations and background processing. Acceptance: fidelity, size, cancellation and failure recovery measured across representative inputs; lossy choices explicit. Depends on page tools and engine licensing.
6. **Advanced editing:** true text, image and object editing, comparison, repair, validation and PDF/A support. Acceptance: changes and conformance independently verified, unsupported documents reported clearly. Depends on capable, audited engines and fidelity evaluation.
7. **Security and workflows:** encryption/password protection, permanent redaction and sanitisation, encrypted vault, certificate-based signatures, custom automation and version history. Acceptance: independent security review, underlying redacted content cannot be recovered in tested output, signature verification and failure recovery tested. Depends on storage, crypto and compatible engines.
8. **Polish throughout:** premium appearance, accessibility, phone/tablet layouts and multilingual localisation. Acceptance: accessibility and layout tests and translation review for supported languages.

No phase promises particular engine capabilities before evaluation.

The [proposed Stage 3B sequence](PDF_ENGINE_ARCHITECTURE.md#proposed-stage-3b-plan) starts with benchmark parity and scoped rendering. Structural, advanced editing, signing and Office conversion each have independent feasibility gates.

The [rendering foundation](PDF_RENDERING.md) describes the implemented reader and the device qualification needed before the next phase.

Stage 3B.2 adds the [tiled PDF reader](PDF_READER.md). Device qualification and performance evidence precede Stage 3B.3 work on text, outlines and accessible document navigation.
