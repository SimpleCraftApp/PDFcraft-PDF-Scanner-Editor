# Recoverable scan sessions

The document ViewModel owns one active private scan draft. Each ordered logical page records a stable ID, an original image reference, detected and chosen corners, rotation, enhancement settings and optional paper override. Duplicates share the original. The draft records session creation, quality settings and an optional save ID for restart recovery.

Imports stream authorised data into bounded private files. A pending manifest entry precedes an atomic rename of the completed and validated original. The final atomic manifest commits the ordering and edits. On restart, a pending move is reconciled and any available originals remain in order. A draft whose metadata cannot be read is kept with a visible recovery notice. Discard removes the draft and unreferenced originals. Verified PDFs survive discard.

The app permits up to 48 pages, 192 MiB of retained originals and 32 MiB per input. It processes pages sequentially, keeps an 8 MiB preview cache, and reduces the final decode budget on low-memory devices. Abandoned write stages are removed on restart. Interrupted camera files and old shared image files are eligible for age-based cleanup. App backups exclude scanner data and the raw draft directory is outside FileProvider paths.

PDF output records a save ID before generating pages. The isolated platform renderer checks the reopened page count, all dimensions and representative renders. The existing private transaction verifies hashes and commits the result. Interrupted exports report a provider inspection notice. A PDF or individually exported image uses the same new-file, sync and read-back checks. For multi-image export each completed file is retained. [Output transaction details](PDF_OUTPUT_TRANSACTIONS.md)
