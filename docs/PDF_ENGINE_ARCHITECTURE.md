# PDF engine architecture proposal

Stage 3A keeps the document repository, UI, and app dependency graph intact. The standalone comparison app demonstrates a small raster interface for two adapters. The contract below is a design for review.

## Integration options

| Option | Fit and trade-offs |
| --- | --- |
| A. Platform first | No engine bytes in the app, already offline, platform manages native patch delivery, and basic rasterisation reaches API 29. Renderer revisions and text, password, form and editing support vary across API and extensions. Device testing must prove visual fidelity and memory. Start here if the reader gate passes. |
| B. Unified native | PDFium gives a common raster/text API and supported object operations across Android versions, at the cost of an app-owned native parser, patch pipeline, background isolation and a measured ~7 MB ARM64 lab increase. It still leaves structural workflows, OCR, advanced text editing, redaction and conversion gaps. Consider if the platform misses reader requirements. |
| C. Workload-specific hybrid | A rendering backend and a separately qualified structural backend give independent capabilities and output checks. Multiple engines increase download, duplicate codecs, memory, parser exposure, licence and maintenance effort. Keep roles separate and add QPDF only for structural features with an evidence-backed need. |
| D. Optional engine distribution | Keeps larger engines, OCR models and uncommon utilities out of the base. Requires signed delivery, explicit connection and storage states, update/rollback coverage, licensing for delivered bytes, and an alternative when unavailable. Core reader and already installed features should work offline. Play split delivery and alternative channel behavior need separate review. |

The base Android release currently measures 2,321,348 bytes. The 15–30 MB download goal is provisional. Device targeting and Play compression require an AAB/APK-set estimate rather than treating a universal package as a device download. Compare options with equivalent, signed builds before choosing deployment. See [APK measurements](PDF_ENGINE_BENCHMARKS.md).

## Boundaries and first contract

- Storage resolves the existing Stage 2A/2B document identity and grant and acquires a read-only source. Document sessions own source leases, an engine instance, capability flags, passwords in volatile memory and typed errors. Rendering scheduling owns priority, cancellation and result lifetime. Compose consumes immutable dimensions, errors and rendered states.
- A technology-neutral `PdfSource` supplies a random-access handle and known size when possible. The Android adapter can own a `ParcelFileDescriptor`. A session exposes `pageCount`, `pageInfo(index)`, `render(index, viewport, pixels, cancel)` and `close()`. `open(source, password, cancel)` returns a session or a typed error. A thumbnail is a smaller render request. Document metadata, outlines, links, extraction and search can be explicit extensions after the feature is validated.
- `capabilities` reports engine, API and per-document support. Include crop/rotation semantics, coordinate origin, explicit availability of password opening and optional operations. Distinguish a wrong password, locked/unsupported encryption, grant revoked, media disconnected, invalid PDF, quota, cancellation and worker failure, and suppress sensitive details from logs.
- A separate `StructuralPdf` service consumes read-only sources and writes to a new destination with a transaction result. It owns its options and preservation checks instead of sharing native page handles or renderer state. Unsupported operations are visible to callers before user actions are offered.

## Sources and ownership

Use scoped content-URI descriptor opening on a worker. Treat local, SD, USB and cloud providers through the same provider contract. Test seekability and actual random reads. A filesystem path is never required from a URI. The framework takes fd ownership on a successful open. The native wrapper duplicates the fd with close-on-exec and bounds positional reads. The caller closes the original on schedule. Once an open fails, close any descriptor that never transferred. A failed or cancelled session must dispose of its renderer, descriptor and cache leases.

Cloud providers may report no size, return a pipe or expose slow random reads. For non-seekable content, stream once to a private per-session temporary file with checked length arithmetic, a byte limit, available storage headroom, cancellation between reads and consistent cleanup after close and on startup. For a seekable provider, copy only with concrete justification. Recheck revoked grants and detach/IO failures and present recovery actions. Do not assume durable permissions guarantee a still-connected provider. Return a typed limit if a source exceeds policy. The lab's 512 MiB input bound is an evaluation limit, and the production values should follow device tests.

Open page handles only for active work, bound active sessions, and close pages before the session renderer. Evict unreferenced bitmaps by bytes, preserve references while UI draws them, and shrink caches under trim-memory signals. Use app-private output, validate before publication, preserve originals and use atomic replace only when the destination supports it. See [existing storage architecture](ARCHITECTURE.md) and [document management](DOCUMENT_MANAGEMENT.md).

## Rendering and cancellation

- Schedule bounded work ordered by visible tiles, neighboring viewport tiles, then thumbnails. Cancel queued requests immediately. Every request carries document identity, document revision, viewport generation, rotation, tile bounds, zoom and render mode. Reject stale results before publication.
- Use checked integer and floating-point dimensions, rotation-normalized geometry, white opaque reader output by default and the same color assumptions across backends. Start with 512-pixel tiles as a benchmark setting. Bound native allocation, simultaneous tiles and byte-weighted bitmap caches. Consider a single-threaded per-document scheduler first, with independent documents admitted only under a global memory budget.
- Classic platform opens one page per renderer. Treat a synchronous render as non-preemptible and reject stale output when it finishes. PDFium public headers advise serialising calls unless externally synchronised, so the lab uses one global native lock. Progressive pause/continue can reduce stale work. Closing and eviction must follow the same execution order as open/render. Kill a deliberately isolated, stalled worker only after deadline and handle-loss recovery policy is in place.
- Render comparison must cover mixed page sizes, rotation, forms, fonts, print/display flags and clipping. A transparent overlay does not modify existing content. Annotation edits change PDF annotation dictionaries. Page object edits change supported objects or transforms. True text editing must manage existing stream operands, encoded glyphs, line layout, resource ownership and font licensing, with preservation tests on save.

## Native release controls

Use SDK/NDK/CMake pinned builds. The lab uses NDK r28c Clang and CMake 3.22.1 with a small imported shared PDFium library and a hidden JNI wrapper. Java loads it exclusively in the lab variant. The vendor PDFium build sets Android min SDK 23, and the APK targets min SDK 29. Verify loader compatibility and runtime functions on device. Prioritise ARM64. Retain x86_64 for an emulator and ARMv7 only if supported devices justify its tooling and QA. Validate all ELFs, imported runtimes, ZIP alignment and runtime operation on 16 KB Android. QPDF's C++20, zlib/JPEG and crypto configuration need a fresh Android toolchain trial.

Keep JNI signatures narrow and errors typed. Prevent C++ exceptions crossing JNI. Use Release optimisation and section garbage collection where supported, but qualify quality and verify symbols for each build. Native debug symbols belong in controlled artifacts indexed by build ID. Keep crash collection local and privacy-preserving during evaluation. Rebuild a selected engine on upstream fixes with locked sources, versions, compiler, configuration and dependency provenance plus signed or independently verified artifacts. See [security controls](PDF_ENGINE_SECURITY.md) and [licensing gates](PDF_ENGINE_LICENSING.md).

## Proposed Stage 3B plan

1. After approval, run the identical corpus on API 29 and at least one current ARM64 device. Add a real 16 KB environment and an API 30–34 extension case. Compare platform and PDFium with same viewport, build and bitmap budget. Record cold and warm latency, memory, cancellation, form appearance and accuracy. Verify whether platform meets the initial reader requirements before committing to a bundled renderer.
2. Add only storage/session/renderer and queue contracts needed by the approved backend. Prove descriptor success/failure, non-seekable staging, typed password/unsupported errors, memory-pressure behavior, visible tile scheduling and cancellation. Keep source files immutable.
3. Verify accessibility, rendering at zoom, incidental actions policy, recovery after app/process restarts and compatibility on the agreed device matrix. Set device-specific latency and memory budgets from measurements.
4. Scope structural operations and separately test a patched QPDF build on Android once those features are approved. Schedule text editing, permanent redaction, digital signatures, PDF/A and high-fidelity Office conversion as separate capability and security gates, backed by dedicated pipelines and potentially optional licensed components.

## Stage 3B.1 implementation

The platform-first path now has an implementation in PDFcraft. The PDF engine and document contracts are independent of Compose. The worker owns the framework renderer, and the main process owns reader state, indexed source access, shared-memory allocation and UI frames. One active reader owns an isolated binding. See [the implementation and its open gates](PDF_RENDERING.md).

## Stage 3B.2 scheduling

The Compose viewport publishes bounded demand by document revision and viewport generation. A single session prioritises visible previews, tiles, nearby and thumbnail requests against the existing remote engine. Reader settings and SQLite position checkpoints are independent of the parser and source lease. See [viewport architecture](PDF_READER.md#viewport-and-storage).

## Stage 3B.3 text transport

The document exposes an optional text-access contract. API 35 and S extension 13 adapters implement it inside the isolated worker. AIDL carries primitive page text chunks, selected spans, rectangles and links through the same serial session gate as rendering. Visible raster work takes priority over background text. Direct selection is issued without waiting for the background queue, and queued calls yield per page or chunk. A native call already in progress finishes or reaches the worker deadline before another can proceed. Generation and revision checks discard stale results. A capped page cache in the worker lets text and search reuse extraction. [Capability matrix and response caps](PDF_TEXT_INTERACTION.md)

## Stage 4A.1 structural processing

The standalone lab adds a replaceable engine contract and a single-job transaction. Its isolated worker borrows descriptors per call and hands the native layer only typed flags and bounded page maps. Native verification, independent checks and a separate publication step precede completion. The production reader has its own process and service lifetime. [Structural engine](PDF_STRUCTURAL_ENGINE.md)

## Stage 4A.2 production architecture

The gated app shares the structural AIDL interface and managed worker with the standalone lab. Independent rendering and preflight still use the existing descriptor I/O and process boundaries. One ViewModel job owns a verified output set and its publication. [Structural job architecture](PDF_PROCESSING_JOBS.md)

## Writable content

Stage 9 uses the structural worker for content mutations and the reader worker for independent draft rendering. [Editing architecture](PDF_EDITING_ARCHITECTURE.md)
