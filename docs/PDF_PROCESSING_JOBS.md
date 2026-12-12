# PDF processing jobs

A document ViewModel owns the job across Compose navigation and Activity recreation. The caller sees preparation, processing, validation, saving and verification phases. Native calls have no percentage counter. One job owns the isolated structural worker. Cancelling a pending request cancels the calling coroutine and signals that worker. The dedicated process and its size-scaled watchdog provide a bounded failure path. Android can stop the process in the background. The app neither queues durable jobs nor guarantees completion once the process is gone.

The app opens authorized sources through its descriptor staging code, probes page and document attributes in QPDF, and limits a job to 512 MiB input, 10,000 input or output pages, and 32 output files. A low-memory device admits at most four documents and requires known total size at or below 128 MiB. Output storage is bounded and written with a free-space reserve. Source identity, permissions, metadata and full hashes are rechecked before private publication.

QPDF closes, reopens and validates each file, then the isolated Android renderer independently samples page dimensions. The app fingerprints every output. Private publication fills a temporary directory, syncs and rereads the files, writes a compact manifest, then atomically renames the complete directory. The manifest stores file names, lengths and SHA-256 digests. It supports verification and indexing after a process interruption. On restore, the latest unacknowledged set is checked against its manifest. Abandoned private staging and pending directories are removed by UUID ownership. Cancellation after a verified private commit preserves that result.

A folder export creates one new provider document at a time from the verified set. The app snapshots existing child identities, requires a new empty regular descriptor, checks aliases, streams and syncs, and reopens the destination to verify bytes. The app records a private recovery marker before the first write. It only attempts deletion after establishing ownership. If provider deletion fails or the process stops, the marker prompts the user to inspect the destination. The app never automatically deletes a provider file at startup. Some providers do not expose seekable read and write descriptors, syncing or read-back. Their export can fail while the private verified result remains available. Arbitrary provider writes have no batch atomicity.

[Foundation transaction details](PDF_OUTPUT_TRANSACTIONS.md) · [Manipulation workflows](PDF_MANIPULATION.md)

## Stage 4B drafts and generated inputs

The document ViewModel retains logical edits and 20 history entries. Ordinary Activity recreation can reuse the draft. Closing with unsaved edits prompts the user. Save and Extract compile a bounded plan only when requested. Image input snapshots are checked against their opening fingerprints and generated as plain one-page PDF sources for the same isolated worker. Process restart can recover a verified result from its manifest. Unsaved draft recovery remains open. [Assembly architecture](PDF_DOCUMENT_ASSEMBLY.md)

## Compression jobs

Compression runs one isolated document job at a time. The application reports the current document and preparation, processing, validation and publication transitions. A target request allows at most four attempts. It keeps at most the current attempt and the smallest verified result. [Compression workflow](PDF_COMPRESSION.md)

## Stage 6B conversion jobs

Conversion reports preparation, rendering or extraction, layout and verification from actual job stages. One document is processed at a time. A cancelled batch leaves previously verified results available. [Conversion architecture](CONVERSION_ARCHITECTURE.md)

## Stage 6C

Office jobs show source inspection, layout, reconstruction, rendering and output verification as work proceeds. The single-PDF table review can pause generation before processing the selected corrections. [PDF table review](PDF_TABLE_EXTRACTION.md)

## Editing operations

Edits use the shared exclusive execution slot, worker deadline and cancellation. Drafts are held in editor memory. [Annotation architecture](PDF_ANNOTATION_ARCHITECTURE.md)

## OCR job limits

Bound the batch to four inputs and 16 pages. Process one raster at a time, and stop the private worker when cancelled or timed out. [OCR architecture](OCR_ARCHITECTURE.md)

## Content editing jobs

Visible content and OCR corrections run as typed structural jobs. Generated draft previews use private staging and the independent Android reader. [Editing architecture](PDF_EDITING_ARCHITECTURE.md)

## Stage 10 qualification

Protection batches commit one file at a time. Cancellation leaves completed outputs intact.

[Security qualification](DOCUMENT_SECURITY_QUALIFICATION.md)
