# Proposed architecture

Native Android, Kotlin, Jetpack Compose, Gradle Kotlin DSL, coroutines and minimum Android 10 (API 29). Start with a small app module and feature-oriented packages; add Gradle modules only when they provide clear value.

Separate presentation from document and storage contracts, with boundaries for reader, editor, scanner, OCR, conversion, security, background work and settings. Use Storage Access Framework content URIs and explicit access grants. Stream data and keep expensive work off the main thread with structured coroutines. Add C++/JNI only where justified, behind narrow audited interfaces with explicit memory ownership. Optional OCR and conversion engines should be downloadable, integrity-verified, removable and lazily loaded.

## Application shell

`MainActivity` owns the Android window and the Compose theme. The single-module shell in `ui/shell` selects Files, Recent, Saved or Tools and opens Settings from the toolbar using stable internal route IDs. Saveable state preserves the active route, folder stack and selected document across recreation. Back closes document details or search, moves up a folder, returns a primary destination to Files, then delegates to Android at Files. Gesture feedback observes both motion settings. Wider windows use a navigation rail. Standalone details hide primary navigation, which provides a model for future viewer and editor routes.

Recent uses the repository’s opened, added and modified dates. Saved queries favourites, reading_bookmarks membership and collections without schema changes. Files uses the same index for bounded list/grid pages and folder browsing. The document model can represent favourites, page count, thumbnail and security metadata. Stage 2A supplies only values available without a PDF engine or a document-organisation workflow.

`ToolRegistry` defines stable IDs, categories, labels, icons and capabilities. The Tools catalogue generates its sections from this registry. Planned entries expose their status without opening placeholder screens. Open PDF selects a file with Android’s picker and opens the reader.

Settings uses the existing private appearance store and displays the version generated from the Gradle build configuration. The appearance subpage and About section are live. New settings should join these sections or add a focused panel only when an implementation exists. The shared typography tokens provide the starting point for a future text setting. Save defaults, filename templates, viewer settings, scan and OCR preferences, and storage controls remain planned.

## Document access

`DocumentSession` links picker results and external intents to the repository through the activity’s ViewModel. The documents package separates Android providers, repository operations and the SQLite store behind testable interfaces. Discovery and metadata reads run off the main thread. Files, Recent and Saved observe repository revisions. The [document access guide](DOCUMENT_ACCESS.md) describes scoped storage, grants, provider limits and index reconciliation.

Stage 2B adds a versioned migration and a document-management service on the same repository. The SQLite index stores virtual organisation, hidden entries and fingerprints. Provider operations run off the main thread, coordinate with discovery during file mutations and publish refreshed index metadata. Physical operations are serial, with per-item outcomes. Duplicate checks are explicitly initiated and use bounded streams and result sets. See [document management](DOCUMENT_MANAGEMENT.md).

## Stage 3A PDF engine boundary

The [PDF engine architecture](PDF_ENGINE_ARCHITECTURE.md) proposes a replaceable reader session above the scoped storage layer. It defines descriptor ownership, non-seekable staging, bounded rendering, and a separate structure-editing contract. The evaluation builds are standalone and the app architecture is unchanged.

## Stage 3B.1 reader

An indexed PDF opens through the reader session. The existing provider layer validates and obtains a read-only asset before an isolated service parses and rasterises it. The shell consumes immutable reader states and a visible bitmap. The engine is independent of the UI and document index tables. See [PDF rendering](PDF_RENDERING.md).

## Stage 3B.2 reader

The reader separates UI modes and viewport geometry from the bounded rendering session. SQLite stores per-document reading checkpoints and private preferences store reader-wide settings. The document index, provider grants and isolated platform engine are reused. See [reader architecture](PDF_READER.md).

## Stage 4A.1 structural lab

The standalone lab shares the seekable descriptor staging code. It owns a separate job contract, renderer-independent service and output publisher. QPDF parses inside the lab's isolated service. The reader app continues to own its database, capabilities and data grants. [Structural engine](PDF_STRUCTURAL_ENGINE.md) · [Output transactions](PDF_OUTPUT_TRANSACTIONS.md)

## Stage 4A.2 manipulation workflows

The Compose tools share a page-range parser, lazy page picker, output configuration and results screen. The document ViewModel retains active jobs. A gated build wires the structural worker into the app while the qualification lab keeps the same native and AIDL source. [Architecture and recovery](PDF_PROCESSING_JOBS.md)

## Stage 4B visual editing

The organiser belongs to the existing document ViewModel, with a stable logical-page model, a virtualized grid and the shared isolated thumbnail renderer. Editors store rotation, crop, resize and selection in memory and only compile the typed structural plan on Save or Extract. The reader can stay open when the organiser is opened from its menu. Existing verified result and provider publication components serve the new workspace. [Assembly architecture](PDF_DOCUMENT_ASSEMBLY.md)

## Stage 5 scanner

Camera2 supplies matched preview, analysis and high-resolution capture streams. The document ViewModel owns scanner jobs and recoverable private originals. Platform decoding, a bounded luminance detector and projective geometry compose with the shared PDF image writer. The existing isolated renderer validates scanner output. [Camera architecture](CAMERA_ARCHITECTURE.md) · [Scanner sessions](SCAN_SESSIONS.md)

## PDF compression qualification

The qualification-only Compose screen uses the shared structural job and publication architecture. The isolated QPDF worker owns image transforms. Android's renderer independently checks the source and output samples through the same isolated service. [PDF compression](PDF_COMPRESSION.md)

## Stage 6B offline conversion

Typed conversion routes compose the existing isolated reader, structural worker, image writer and output-transaction code. [Conversion architecture](CONVERSION_ARCHITECTURE.md)

## Stage 6C

Office conversion extends managed typed conversion and retains the existing isolated PDF reader. Separate high-fidelity Office engines require their own isolation assessment. [Engine evaluation](OFFICE_ENGINE_EVALUATION.md)

## PDF review and signing

The qualification editor combines the existing isolated renderer with bounded annotation and form writes in the existing structural worker. [Editing architecture](PDF_ANNOTATION_ARCHITECTURE.md)

## OCR qualification profile

The optional pinned OCR engine runs in a non-exported process, outside the isolated PDF parsing workload. [OCR architecture](OCR_ARCHITECTURE.md)

## Stage 9 editing

The qualification-only workspace binds page-object commands to immutable source fingerprints and delegates native processing to the structural worker. [Editing architecture](PDF_EDITING_ARCHITECTURE.md)

## Stage 10 qualification

The structural worker handles passwords. The isolated renderer supplies raster rebuilds and vault preview.

[Security qualification](DOCUMENT_SECURITY_QUALIFICATION.md)
