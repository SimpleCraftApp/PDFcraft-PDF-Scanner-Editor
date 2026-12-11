# PDF table extraction

The isolated reader returns bounded positioned words. The managed extractor groups words by vertical position, separates cells using visible horizontal gaps, and accepts a candidate only when at least three nearby rows repeat the same number of columns and consistent column starts. More than one plausible group on the same page is ambiguous. An image-only page, missing word coordinates, small unsupported layouts and irregular tables produce a specific error or no candidate. The tool handles up to 16 selected pages.

For one PDF, the review lists candidate pages. Choose which tables to include, make limited cell corrections or remove rows, and select XLSX or CSV. CSV uses one table. Saving checks the original PDF fingerprint again, then verifies that the generated workbook or CSV contains the reviewed values. Batch conversion makes one verified result set per source for review before folder export. Complex merged cells, rotated tables, general reading-order reconstruction and OCR are unavailable.

## OCR-assisted tables

Upright OCR word boxes can feed the same aligned-text detector. [OCR table recognition](OCR_TABLE_RECOGNITION.md)
