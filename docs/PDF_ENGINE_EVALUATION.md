# PDF engine evaluation

Stage 3A evaluates engines without adding a processing dependency or a reader to PDFcraft. The provisional approach is to prove the Android platform path first on API 29 and a recent Android device, retain a replaceable renderer boundary, and introduce a native engine only where measured gaps justify it. QPDF is the leading candidate for a separate structural workload. Final engine selection and Stage 3B require user approval.

## Candidates and scope

| Candidate | Evaluated version and interface | Decision status |
| --- | --- | --- |
| Android framework | API 21 classic renderer, API 35 expanded `PdfRenderer`, `PdfRendererPreV` extensions and API 36.1 additions, referenced against the current SDK docs. PDFcraft currently supports API 29+. | Compile-proven platform lab. Device measurements pending. |
| AndroidX PDF | `1.0.0-beta01`, published 26 August 2026. Viewer and document APIs wrap framework support and backport viewer functionality to API 28+. Individual features still have SDK or extension gates. | Research only. Defer a beta dependency and viewer coupling until the standalone device tests establish a need. |
| PDFium | Chromium 160.0.8193.0 from the auditable community release `chromium/8193`. The native core is maintained on a Chromium rolling branch. | Desktop benchmark and Android build completed. Device parity, redistribution audit and patch ownership remain gates. |
| QPDF | 12.4.2 official Windows release, desktop structural prototype on generated fixtures. | Shortlisted for later structural tasks. A patched build is required for further qualification. Android cross-build and sizes are pending. |
| MuPDF | Artifex MuPDF Core 1.28.7 source and 1.28.6 API reference, with AGPL and commercial terms. | Commercial approval, pricing, and a selected SDK build are prerequisites to a prototype. |
| Apache PDFBox | Desktop 3.0.8, maintained 2.x line at 2.0.37. Third-party Android port last tagged 2.0.27.0. | Desktop functionality only in the matrix. Android compatibility and patch cadence exclude the port from the shortlist. |

API 29 has classic page rasterisation, dimensions and count. API 35 direct APIs add password-based opening, text/search/selection, links, and form filling and write operations. On API 30–34, consult `PdfRendererPreV` and check each required SDK extension at runtime. The documented APIs include S Extensions 13 and, for supported newer annotation and object operations, S Extensions 18 or API 36.1. AndroidX's lower viewer floor does not imply uniform feature parity. See [Android PDF guide](https://developer.android.com/develop/ui/views/layout/pdf/pdf-viewer), [PdfRenderer.Page](https://developer.android.com/reference/android/graphics/pdf/PdfRenderer.Page), [PdfRendererPreV.Page](https://developer.android.com/reference/android/graphics/pdf/PdfRendererPreV.Page), and [AndroidX PDF release notes](https://developer.android.com/jetpack/androidx/releases/pdf).

## Capability matrix

**D** directly supported in published APIs or tools, **M** observed on the Stage 3A Windows fixtures, **P** partial or subject to material restrictions, **I** requires custom implementation with available primitives, **E** requires a separate capable subsystem or engine, **—** no suitable supported path in the evaluated interface, **?** unverified. **M** describes the specific operation exercised, not general document fidelity. **Enhanced** describes the platform union of API 35, feature-appropriate SDK extensions and the indicated API 36.1 features. **PDFBox** describes the desktop package, with Preflight as a separate artifact. AndroidX results cover its published APIs and beta viewer. On Android API 29 the classic column remains the compatibility floor.

### Reading and rendering

| Capability | Classic | Enhanced | AndroidX | PDFium | QPDF | MuPDF | PDFBox |
| --- | :-: | :-: | :-: | :-: | :-: | :-: | :-: |
| High-quality raster rendering | D | D | D | M | — | D | D |
| Tiles and regions | D | D | D | M | — | D | I |
| Large files and page counts | P | P | P | M | P | P | P |
| Password-protected open | — | D | D | M | M | D | D |
| Embedded fonts | D | D | D | M | — | D | D |
| Complex vectors | D | D | D | M | — | D | D |
| Transparency | D | D | D | M | — | D | D |
| Embedded image rendering | D | D | D | M | — | D | D |
| Annotation appearance | P | P | P | P | — | D | D |
| Interactive forms | — | D | P | D | — | D | I |
| Outlines | — | — | ? | D | P | D | D |
| Hyperlinks and destinations | — | D | D | D | P | D | D |
| Page labels | — | — | ? | D | D | D | D |
| Text extraction | — | D | D | M | — | D | D |
| Text search | — | D | D | M | — | D | I |
| Text selection geometry | — | D | D | M | — | D | D |

### Structural manipulation

| Capability | Classic | Enhanced | AndroidX | PDFium | QPDF | MuPDF | PDFBox |
| --- | :-: | :-: | :-: | :-: | :-: | :-: | :-: |
| Merge | — | — | — | D | M | D | D |
| Split | — | — | — | D | M | D | D |
| Page extraction to PDF | — | — | — | D | M | D | D |
| Reorder | — | — | — | D | M | D | D |
| Duplicate pages | — | — | — | D | D | D | D |
| Rotate page | — | I | ? | D | M | D | D |
| Crop page | — | I | ? | D | I | D | D |
| Resize page or its contents | — | I | ? | I | I | I | I |
| Insert page | — | — | — | D | D | D | D |
| Delete page | — | — | — | D | D | D | D |
| Metadata editing | — | — | ? | I | I | D | D |
| Attachment extraction | — | — | — | D | D | D | D |

### Professional editing

| Capability | Classic | Enhanced | AndroidX | PDFium | QPDF | MuPDF | PDFBox |
| --- | :-: | :-: | :-: | :-: | :-: | :-: | :-: |
| Edit existing text with preserved layout | — | I | E | I | E | I | I |
| Replace fonts and remap glyphs | — | I | E | I | E | I | I |
| Replace an image object | — | I | ? | D | I | D | I |
| Remove an image object | — | D | ? | D | I | D | I |
| Object movement | — | D | ? | M | E | I | I |
| Object insertion | — | D | ? | M | I | D | D |
| Content-stream authoring or rewriting | — | P | E | P | D | D | D |
| Watermarks | — | I | ? | I | D | D | I |
| Headers and footers | — | I | ? | I | I | I | I |
| Page numbering marks | — | I | ? | I | I | I | I |
| Link editing | — | ? | ? | P | I | D | D |
| Form creation | — | — | ? | P | I | D | D |
| Annotation creation and modification | — | D | P | D | I | D | D |
| Annotation flattening | — | ? | ? | D | D | D | I |

### Compression and conversion

| Capability | Classic | Enhanced | AndroidX | PDFium | QPDF | MuPDF | PDFBox |
| --- | :-: | :-: | :-: | :-: | :-: | :-: | :-: |
| Lossless optimisation | — | — | — | P | M | D | P |
| Image recompression | — | I | — | I | D | D | I |
| Image downsampling | — | I | — | I | I | D | I |
| Font optimisation and subsetting | — | I | — | P | — | P | P |
| Duplicate resource elimination | — | — | — | ? | P | D | I |
| Unused object removal | — | — | — | P | D | D | P |
| Object-stream compression | — | — | — | ? | M | D | ? |
| Image extraction | — | P | P | D | I | D | D |
| Image to PDF | E | E | E | D | I | D | D |
| PDF to image | D | D | P | M | E | D | D |
| Searchable PDF generation | E | E | E | E | E | P | E |

### Security and professional utilities

| Capability | Classic | Enhanced | AndroidX | PDFium | QPDF | MuPDF | PDFBox |
| --- | :-: | :-: | :-: | :-: | :-: | :-: | :-: |
| Password encryption | — | — | — | ? | D | D | D |
| AES-256 authoring | — | — | — | ? | M | D | D |
| Authorised password removal | — | D | P | ? | M | D | D |
| Permanent redaction | — | E | E | E | E | P | E |
| Document sanitisation | — | E | E | I | P | I | I |
| Digital signature verification | — | E | E | P | E | P | P |
| Certificate-based signing | — | E | E | E | E | P | P |
| PDF/A validation | — | E | E | E | E | E | P |
| PDF/A conversion | — | E | E | E | E | E | I |
| Document repair | — | ? | ? | P | P | P | P |
| Document comparison | I | I | I | I | I | I | I |
| Accessibility inspection | — | P | P | P | I | P | P |

### Important limits

- Framework image content is image geometry and alternate text where provided. It is not an embedded-image export API. `PdfDocument` can create an image-backed PDF but is a separate framework API. Classic rendering can rasterise static annotation appearances subject to the device renderer. Enhanced object and annotation operations cover supported types only. Persisting form edits and removing password protection via `write` need runtime and preservation tests.
- PDFium uses engine-owned page and text handles, provides display and print flags, and has separate form-fill APIs. The lab used static annotation rendering and did not instantiate the form-fill environment. Flattening, signature dictionary access and supported annotation mutation do not establish verified signing or reliable redaction. Page import and object editing APIs are drawn from the pinned headers and require version-by-version checks, especially for experimental symbols. PDFium provides matrix/clip and progressive surface APIs. Full-document indexing is custom.
- QPDF selects/reorders pages and manipulates dictionaries, stream encodings, attachments, encryption and overlays. Its JPEG recompression is optional and potentially lossy. No generic deduplication, image resampling, text shaping, layout or rendering guarantee follows from stream access. Page selection and flattening can interact with document-level forms, labels, outlines, tags or appearances. Validate each transformation and preserve originals. `--check` verifies structural properties and detects some syntax issues.
- MuPDF exposes structured text, display lists, page grafting, widget/annotation APIs, low-level PDF objects, redaction application and signature support. OCR availability depends on the selected build. Redaction still requires independent residual-content checks. Benchmark and licensing gate any future consideration.
- PDFBox exposes Java PDF object and stream access, text positions, rendering, interactive form fields, encryption and signing examples. CMS, trust stores, validation policy and key management are separate. Its desktop Preflight module is scoped to PDF/A-1b. On Android, AWT/ImageIO paths and the dated port require a maintained alternative before adopting any desktop functionality.
- Sources: [PDFium public headers](https://pdfium.googlesource.com/pdfium/+/refs/heads/main/public/), [pinned PDFium build](https://github.com/bblanchon/pdfium-binaries/releases/tag/chromium/8193), [QPDF CLI](https://qpdf.readthedocs.io/en/stable/cli.html), [QPDF library](https://qpdf.readthedocs.io/en/stable/library.html), [MuPDF source](https://github.com/ArtifexSoftware/mupdf), [MuPDF PDF APIs](https://mupdf.readthedocs.io/en/1.28.6/reference/javascript/types/PDFDocument.html), [PDFBox downloads and API versions](https://pdfbox.apache.org/download.html), [PDFBox features](https://pdfbox.apache.org/), [Android port releases](https://github.com/TomRoush/PdfBox-Android/releases).

## Weighted decision

Scale is 0–5, with 5 the strongest fit for the criterion. The matrix keeps the requested weights. **Pending** means comparable Android evidence is missing, and **N/A** means the criterion is outside a structural-only role. No aggregate is computed from incomplete or incompatible scores. Licensing, active security maintenance and API 29 compatibility are gates. Desktop observations inform the shortlist without producing Android scores.

| Criterion | Weight | Framework | AndroidX | PDFium | QPDF structural |
| --- | ---: | --- | --- | --- | --- |
| Rendering correctness | 20% | Pending device comparison | Pending | Pending. Desktop samples include a widget-appearance gap in this lab | N/A |
| Rendering performance | 15% | Pending | Pending | Pending. Windows evidence only | N/A |
| Memory efficiency | 15% | Pending | Pending | Pending. Host process counters only | Pending Android |
| APK size | 15% | 5, 0 packaged engine bytes | Pending resolved graph | 2, 7.0 MB single-ABI lab delta | Pending Android |
| Commercial licensing fit | 15% | 5, system API and no engine redistribution | 4, permissive with Maven notices | 4, BSD and component audits needed | 4, Apache and dependency notices |
| Advanced features | 10% | 2, activation varies by API and structures need other tools | 2, viewer-oriented | 4, native content/text coverage with significant gaps | 4 for verified structural role. No rendering or professional text editing |
| Security and maintenance | 10% | 4, system maintenance and fleet skew | 3, beta and framework dependency | 3, upstream maintenance with app-owned patch and isolation responsibilities | Pending patched build. The 12.4.2 lab binary fails the production security gate |

The size scores reward zero redistributed engine bytes and penalise a measured standalone package delta. The licensing scores account for notice burden and dependency evidence. The feature scores reflect the documented scope and lab operations rather than anticipated features. Maintenance scores reflect upstream activity and patch-delivery ownership, independent of parser safety. MuPDF is gated on commercial terms and PDFBox on a supported Android build. Neither receives speculative numeric scores.

## Recommendation for review

1. Start with the framework for basic reading and an API/extension capability map. Test API 29 and current ARM64 first. Older devices can still render basic PDFs, and unsupported password, search or annotation actions should be omitted or surfaced explicitly. Evaluate AndroidX for accessibility and interaction reuse if the standalone UI cost warrants it and the beta risk is acceptable.
2. Keep PDFium as the first rendering/text fallback candidate if measured cross-version gaps justify a bundled engine. Qualify font, clipping, forms, cancellation, memory ceilings, ABI and independent security updates before approving it.
3. Evaluate QPDF Android as an independent structural backend when merge, split, lossless rewriting or encryption enters scope. Gate on native package size, preserve document-level features, review warnings and compare output with an independent renderer. Add one engine per proven workload.
4. Treat existing-content text editing as its own project. Font subsetting and encoding, shaping, content stream operands, nested forms and resource sharing, tagged content and line reflow require robust fixtures and significant policy and implementation. Image replacement and object edits are narrower and can be offered separately after save verification.
5. Consider an optional, signed module for advanced licensed editing, OCR or high-fidelity Office conversion. Office documents need a dedicated layout engine with font and fidelity review. Searchable PDFs need OCR, script handling and an invisible text layer verified against source images. Signing needs a CMS/trust and secure key subsystem. PDF/A needs an independent validator plus a conformance pipeline for conversion. Redaction needs destructive rewrite and independent recovery checks. A downloadable module must explicitly disclose initial connectivity and retain offline behavior after installation.

The [architecture](PDF_ENGINE_ARCHITECTURE.md), [benchmarks](PDF_ENGINE_BENCHMARKS.md), [licensing record](PDF_ENGINE_LICENSING.md) and [security assessment](PDF_ENGINE_SECURITY.md) define prerequisites for a decision.

## Stage 3B.3 fallback assessment

| Option | Benefit | Constraints and decision |
| --- | --- | --- |
| Platform renderer and text APIs | Same source, geometry and security boundary. Uses OS-serviced PDF code and adds no native reader. | Selected. Text and links require the enhanced platform APIs. Outline trees, page labels and tagged semantics are unavailable. Classic devices still have personal bookmarks. |
| Platform raster with separate text backend | Could expand extraction and outlines on API 29. | Defer. Two parsers increase memory, security exposure and servicing. Cross-engine crop boxes, rotations, text offsets, glyph rectangles and permissions need measured agreement before overlays are safe. |
| Unified PDFium fallback | Public native APIs expose page text, match and segment rectangles, outlines and link destinations. One backend can generate both raster and text geometry. | Candidate if device evidence demonstrates an important gap. The Stage 3A ARM64 lab APK added 6,996,167 bytes. The pinned vendor Android build targets API 23+, but API 29 loading, 16 KB compatibility, Android memory, forms and multilingual behavior still need device qualification. |
| Optional downloadable engine | Could keep the base APK small for people who use only the platform renderer. | Defer. Download delivery needs approval, signed versioned artifacts, ABI and licence notices, an explicit installation path and ongoing security updates. The offline experience must work after installation. |

The Windows lab found the original Vera sample lacked the combining acute in its font coverage and wrote a null for the mark. PDFium omitted that null marker. When the same decomposed string was encoded with an embedded font that includes the mark, PDFium preserved both code points and found an exact native match. The glyph-backed ligature expanded to three letters. The Arabic, Hebrew and multi-column fixtures also show why native extraction needs reading-order qualification. [Fixture outcomes](PDF_ENGINE_BENCHMARKS.md#stage-3b3-text-and-navigation)

The pinned lab renders the controlled AcroForm widget with its dedicated form-drawing pass. Widget values are absent from the ordinary text layer. That probe left callbacks, JavaScript and XFA inactive. Unified PDFium remains the first fallback to qualify for static widget appearance, Unicode and same-engine overlays. Adopting the BSD-3-Clause vendor build would require a pinned rebuild and servicing path, third-party notices, advisory tracking, ABI and package validation, and independent review. [Licensing](PDF_ENGINE_LICENSING.md) · [Security servicing](PDF_ENGINE_SECURITY.md)

## Stage 4A.1 QPDF candidate

QPDF 12.4.3 development source includes the required upstream fixes and passed controlled Windows structural checks. Android ARM64, ARMv7 and x86_64 library and APK builds are available. Keep this candidate in the separate lab until Android runtime and broader preservation gates are met and activation receives approval. [Qualification and deployment](QPDF_QUALIFICATION.md) · [Measured results](PDF_STRUCTURAL_BENCHMARKS.md)
