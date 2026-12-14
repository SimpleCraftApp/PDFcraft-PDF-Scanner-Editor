# Security requirements

Stage 2B requests a scoped write grant only through an explicit editable folder action. Mutations check active URI access, provider capabilities and applicable folder identity. File destinations are checked for conflicts and verified before reporting copy or export success. Permanent deletion requires confirmation. Android trash uses the platform prompt for supported items. Virtual organisation and index/history removal do not modify file contents. See [document management](DOCUMENT_MANAGEMENT.md) for provider and interruption limits.

Stage 2A accepts eligible PDF content URIs and checks the Android read grant before external intake. It never forwards an incoming intent or interprets a provider URI as a filesystem path. The only app-owned provider is an unexported FileProvider with its path limited to the private documents directory. Discovery reads metadata only. Explicit intake reads a bounded prefix. Untrusted names and metadata are bounded, and errors omit paths, URIs and provider exception details. The app requests no storage or network permission and keeps the index outside backup storage. See [document access](DOCUMENT_ACCESS.md) for limits.

Planned requirements, not implemented protections: treat PDFs and all imported files as untrusted; impose resource limits, safely handle parser errors and evaluate isolation and fuzzing. Review native memory safety and JNI ownership. Use app-private temporary files and clean up on success, failure and cancellation; do not promise secure erasure on flash. Protect vault keys with Android Keystore and authenticated encryption; review backup and recovery. Permanent redaction and sanitisation must remove underlying content and relevant metadata, and be independently verified. Preserve originals by default, use non-destructive edits and atomic replacement where supported. Avoid sensitive content, credentials and paths in logs. Audit dependencies and commercial licences before distribution.

## Stage 3A parser boundary

The [PDF engine security assessment](PDF_ENGINE_SECURITY.md) covers parser advisories and update ownership, descriptor and bitmap validation, resource budgets, isolation, and output integrity requirements. The prototype uses generated fixtures with narrowly scoped access. Android runtime security checks are pending.

## Stage 3B.1 reader isolation

The parser runs inside a non-exported isolated process. Provider grants are checked in the app. The worker receives read-only descriptors and bounded shared-memory outputs. The reader does not persist or log passwords or document contents. Device validation of isolation, recovery and API behavior is pending. See [PDF engine security](PDF_ENGINE_SECURITY.md#stage-3b1-worker).

## Stage 3B.2 reading state

The app stores minimal page and fit position information in the existing index. Clearing history deletes it, and password handling remains ephemeral. Night reading is a display filter. Sharing passes the original read-only content URI through Android's chooser. See [reader storage and security](PDF_READER.md#viewport-and-storage).

## Stage 3B.3 text and navigation

Queries, selection and extracted text remain ephemeral unless the user copies, shares or saves them. The reader marks clip data sensitive, requests explicit destinations for text export and stages temporary exports in app-private storage. Bookmarks persist separately from history and users can delete them from the bookmark panel. Only installed speech voices that report offline operation are offered. Confirmed web links delegate to a separate Android handler. The app adds neither network access nor automatic document actions. [Advanced reader](PDF_ADVANCED_READER.md) · [Text interaction](PDF_TEXT_INTERACTION.md)

## Stage 4A.1 lab safeguards

Structural jobs pass restricted descriptors to a non-exported isolated service and produce new files. The lab rejects document and page-level structures that could be silently lost during mapping and blocks transformations when it detects signature fields. It checks staged outputs and source hashes before publication. Private publication uses an atomic move of a verified set. Provider publication is limited to a new document, with read-back and best-effort cleanup on failure. [Output transactions](PDF_OUTPUT_TRANSACTIONS.md) · [QPDF security and licence review](QPDF_QUALIFICATION.md)

## Stage 4A.2 source and destination safety

The app rechecks grants and source hashes before committing a new verified set. Provider publication uses a separate created file, rejects source and existing destination aliases, and verifies the destination by read-back. Interrupted provider exports retain a private marker for review. Signature and encryption limitations are enforced before publication. [Preservation policy](PDF_PRESERVATION_POLICY.md) · [Recovery](PDF_PROCESSING_JOBS.md)

## Stage 4B assembly boundary

The app shares only read-only source descriptors and a bounded typed plan with the isolated structural worker. An image is decoded on a bounded temporary snapshot and converted into a single page with a controlled image stream. Stage 4B leaves signatures, encrypted output, complex interactive and semantic structures, and ordinary-user structural processing gated. The local optimized APK uses the existing debug identity for authorised testing. [Assembly safeguards](PDF_DOCUMENT_ASSEMBLY.md)

## Stage 5 camera and images

Foreground camera access is the only new permission. Image Picker, SAF and the share target use scoped read grants and validate actual content. Originals and drafts live in private no-backup storage outside share paths. Generated JPEG and PNG files are encoded from pixels. Direct JPEG passthrough admits a narrow, metadata-free baseline JFIF profile. Output verification still uses an isolated renderer and separate files. [Scanner safeguards](SCAN_SESSIONS.md)

## Compression security

Compression uses read-only source descriptors and a bounded, isolated native worker. Verification and publication hash the source and result. Detected signatures and encryption block the operation. The build flag limits compression to qualification packages. [Compression preservation policy](COMPRESSION_PRESERVATION_POLICY.md)

## Stage 6B conversion

Source descriptors stay read-only and outputs are verified before publication. HTML input passes through an inert tag allowlist with attributes removed and no browser runtime. Exports contain no active PDF actions. [Conversion architecture](CONVERSION_ARCHITECTURE.md)

## Stage 6C

Office inspection rejects unsupported active inputs and constrains archive and XML data before layout. Formulas are treated as stored values, and CSV output protects suspected formula-like cells. [Office conversion security](OFFICE_CONVERSION_SECURITY.md)

## Editing and signatures

Signed and encrypted documents are protected against Stage 7 writes. The app's digital signature screen reports declarations without assigning trust. Visual signatures remain local. [Digital signature inspection](PDF_DIGITAL_SIGNATURES.md)

## OCR trust boundaries

Model data comes from the pinned catalogue. Compressed user images go through Android's decoder before OCR, and the engine receives a bounded bitmap. [OCR safety](OCR_PRIVACY_AND_SECURITY.md)

## Stage 9 content edits

Content processing uses bounded commands and isolated input handling. Signed and encrypted files are blocked. Secure redaction requires a separate reachability and historical-content policy. [Editing preservation policy](PDF_EDITING_PRESERVATION_POLICY.md)

## Stage 10 qualification

Device authentication and private storage remain qualification-only. Keep independent originals.

[Security qualification](DOCUMENT_SECURITY_QUALIFICATION.md)

## Stage 10.5.1

The structural build switch no longer controls capture. The activity starts protected. Pausing, opting into full protection or any active sensitive composition requires FLAG_SECURE. Disposal schedules a two-frame delay before clearing, cancelled on any new protection request. Android password dialogs and vault deletion use SecureOn explicitly. The reader carries successful password challenges into Ready state. All security tools conservatively request protection, including redaction review. Ordinary processing, Files, search, Tools and Settings allow screenshots by default.

Do not treat this mechanism as a guarantee against cameras, a modified OS or credential theft. Verify Android task snapshots and device-specific transition timing on real hardware. Keep new credential prompts protected independently of parent-window inheritance.
