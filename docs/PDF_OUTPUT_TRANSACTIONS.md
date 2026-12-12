
# PDF output transactions

The qualification contract takes a typed operation, authorized inputs, output names, an optional password and a destination implementation. One job owns all source descriptors and intermediates. Completion follows destination verification.

1. Validate names and input count and reserve private storage. Open read-only SAF or local asset descriptors. Reuse reader staging to stream non-seekable input, bound unknown lengths and remove incomplete stages. Never infer a path from a content URI.
2. Read source size, timestamp and full SHA-256 before native processing for this lab. Record relevant grant authorization. The native parser only gets descriptors.
3. Create private, exclusively owned staging files. QPDF writes, flushes and reopens each output. A second engine samples dimensions. The transaction records a full output SHA-256 and holds every staged file until every output passes.
4. Recheck source authorization, metadata and full SHA-256 before publishing. A staged pipe or remote provider snapshot proves the bytes that were actually processed. The provider may change independently without exposing a detectable revision.
5. Publish through the authorized destination. On cancellation or any failure, drop staged files, wipe the password buffer and close descriptors. A failed job never resolves a conflict by touching a source.

## Private publication

The private destination rejects duplicate or invalid names. It copies verified stages into a same-parent pending directory under the app's files directory, flushes each candidate and verifies its length and hash by reopening it. A same-filesystem atomic directory move commits the complete set. The app never replaces a named user document. A cancelled call before reporting completion removes a private result it already moved. The next job removes abandoned private intermediates. A process death immediately after commit can leave a complete verified result in the private output area.

## Provider publication

The prototype accepts an authorized SAF document tree for one output. It requests a newly created document with a UUID-suffixed name, rejects source URI and descriptor aliases, and accepts only an empty seekable destination opened with read/write access. After streaming and syncing it reopens and compares size and SHA-256. Provider writes are not atomic. The provider may briefly expose a partial file, refuse sync or read-back, or deny cleanup. A failed verification reports a failed operation and attempts deletion only after establishing the created destination's identity. Abrupt process death during a provider write can leave a partial file. Provider-specific recovery and user-facing handling need device evidence before release. Multi-output publication through a provider is deferred. [Android DocumentsContract](https://developer.android.com/reference/android/provider/DocumentsContract)

The lab has no user-facing overwrite, export or password interface. Future operations need their own preservation policy and authorization before they call this pipeline. [Structural engine](PDF_STRUCTURAL_ENGINE.md)

## Stage 4A.2 publication and recovery

Verified sets are moved into the app's generated-document area with a SHA-256 manifest. A result can be independently rechecked and indexed on startup. The tree exporter compares provider identities before writing, preserves conflicting names and journals a write before streaming. Multi-file results are available as a private set for individual export. [Job lifecycle and recovery](PDF_PROCESSING_JOBS.md)

## Stage 4B assembly output

The organiser uses the existing approved descriptors, private destination, manifest, indexing and SAF export. The job checks each source fingerprint captured during selection and then rechecks the source before commit. Mixed-source output is staged and verified before a complete private copy becomes visible. Saving from the organiser and extracting its selection both create independent PDFs. [Assembly source model and limits](PDF_DOCUMENT_ASSEMBLY.md)

## Stage 5 scan publication

The scanner records a save ID and streams the processed images into a new PDF. An independent isolated renderer verifies its page count, geometry and sample rasters. The established private destination hashes and atomically commits it. The file enters the app index through the normal private-document adapter. The existing SAF destination also handles PNG and JPEG using the same new-file, identity, sync and read-back checks. [Scan sessions](SCAN_SESSIONS.md)

## Stage 6A compression

A compressed candidate must be smaller than its source and pass the independent render checks. Lossless candidates also require matching raster hashes on the sampled pages. Only the selected candidate enters the existing verified private publication and optional folder-export transaction. [Compression preservation policy](COMPRESSION_PRESERVATION_POLICY.md)

## Stage 6B output formats

Verified private publication accepts the typed format's extension and MIME. Conversion reuses private atomic publication, Android folder grants and external readback checks. [Conversion architecture](CONVERSION_ARCHITECTURE.md)

## Stage 6C

The same publication protocol accepts typed DOCX, XLSX, PPTX and CSV results. Office outputs are reopened and relevant contents checked before private commit and external readback. [Office security](OFFICE_CONVERSION_SECURITY.md)

## Edited PDFs

The shared transaction fingerprints the evidence source, opens private staging, independently checks geometry and only then publishes the edited PDF through the folder provider. [Annotation architecture](PDF_ANNOTATION_ARCHITECTURE.md)

## OCR publishing

The studio validates reviewed data and uses the existing verified publisher. Searchable PDF writing stays in the isolated structural service. [OCR architecture](OCR_ARCHITECTURE.md)

## Content editor publication

The shared verifier checks stream edits, page geometry and resource types before publishing. Original and external image fingerprints are rechecked. [Content preservation policy](PDF_EDITING_PRESERVATION_POLICY.md)

## Stage 10 qualification

Security jobs publish new copies. Password output uses native reopening and digest comparisons. Raster output adds a platform render pass.

[Security qualification](DOCUMENT_SECURITY_QUALIFICATION.md)
