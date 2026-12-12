# Document management

Stage 2B adds favourites, collections, tags, history management, duplicate checks and provider-backed operations to Files. Long-press a PDF to start selection. Selection and its size summary apply to the current page of up to 100 results. Searching, changing results and switching pages cannot carry hidden selections into an operation.

Files reuses the scoped document repository for All, Recent, Favourites, Folders, Collections, Recently added and Large PDFs. Search matches Unicode filenames, tags, collection names and indexed folder names. A debounced query issues bounded pages with stable IDs. File count and known total bytes describe the whole current result. Unknown sizes and dates remain unknown. List/grid and explicit sort settings are stored locally. Large PDFs uses known sizes of at least 10 MiB and defaults to largest first.

## Local metadata and migration

The version 1 to version 2 SQLite migration preserves documents, locations, last-opened dates and favourite state. It extends the existing index with virtual collections, membership, tags, content fingerprints and date-added metadata. Legacy date-added values are unknown. Search backfill is bounded to 128 rows at a time. Collection or tag membership never modifies a physical file. Deleting a collection removes only its membership records.

Removing a history entry clears its last-opened date. Removing an indexed record hides it and clears its history while preserving the file. An explicit PDF open restores the index entry. Removing authorised folder access releases the saved grant and marks its locations inaccessible. Other aliases may still be available.

## File operations and permissions

Use **Choose folder for edit access** in a folder’s actions to request an editable Storage Access Framework grant. Discovery and ordinary PDF selection continue to use read access. A grant alone does not guarantee a provider supports modification. Rename, move, delete and folder creation check the current grant, provider flags and folder membership where applicable. PDFcraft never translates provider URIs into filesystem paths.

| Operation | Behaviour and limits |
| --- | --- |
| Rename | Previews supported prefix, suffix, numbering and replacement changes for batches. Conflicts are skipped or resolved with a numbered name when the user selects Keep both. The provider’s returned identity updates the index and preserves metadata where it can be reconciled. |
| Copy | Streams to a provider-created, verifiably empty, new destination. Verifies byte length and SHA-256 by reading back the copy. Keeps the original. Can skip a conflict or keep both with a numbered name. |
| Move | Uses the same-provider native move operation when advertised and authorised. A conflicting name blocks the move. For another provider, use Copy. PDFcraft does not emulate a move by deleting the source. |
| Export | Uses Android’s create-document picker and a verified stream to a new, empty file. Providers must let PDFcraft verify the destination. |
| Create subfolder | Available through folder actions in providers that grant write access and advertise creation. Checks sibling names before creating. |
| Share and Open with | Uses Android’s chooser with read-only grants for validated PDF content URIs. Only accessible selections are shared. |
| Delete | Confirms the number of selected physical files. Permanent deletion requires provider support and checks that the document still matches the confirmed index record. No recovery is promised for permanent deletion. |
| Android trash | Uses Android’s system confirmation for eligible MediaStore item URIs on API 30 and later. Generic Storage Access Framework providers may only offer permanent deletion. Recovery is controlled by Android or the provider. |

Physical batches are serial and report progress and failures by filename. Cancellation stops between provider mutations or during cooperative streams. Completed operations are retained. A provider can refuse cleanup of an incomplete output, or be interrupted before cleanup completes. Copy and export cannot force an atomic publish across arbitrary providers. A disconnected, read-only or unsupported provider can prevent an operation. Provider-controlled compound changes and concurrent external modifications are not transactional with the local index. Refresh before retrying an ambiguous result.

## Duplicate checks

Duplicate checking runs on request. It groups accessible records by known file size, streams SHA-256 for the candidates and compares hash matches byte for byte before showing them. Cache reuse requires the same URI, provider modification time and byte size. Exact comparison still rereads the files. Files with missing sizes or lost access may be skipped. The scan checks up to 10,000 candidates, up to 256 per size and displays up to 500 matching records. It makes no changes to files. Provider identity aliasing and byte-for-byte duplicates are separate concepts.

## Remaining verification

Provider behaviour and physical-device results are recorded separately from host measurements. Reader rendering, PDF content search, thumbnails, editing and PDF processing remain outside Stage 2B. Stage 3A evaluates engines before any is integrated.

## Stage 10 qualification

Vault imports retain originals and use opaque IDs outside the ordinary library. Export creates a separate unsealed file.

[Security qualification](DOCUMENT_SECURITY_QUALIFICATION.md)
