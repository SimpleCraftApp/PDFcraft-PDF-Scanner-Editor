# Conversion architecture

The typed conversion request defines the input family, output format, relevant engine, page selection, raster or layout settings and naming. Batch processing runs sequentially. Each PDF or text input creates a separate verified result set. Image groups can share a PDF or publish a verified set of individual PDFs. The shell exposes the tools only in the consolidated qualification build.

Source descriptors are read-only and independently fingerprinted before conversion and again before private publication. Image and text inputs use bounded private snapshots. PDF preflight uses the existing isolated QPDF worker to check count, encryption and page units. PDF raster and text use the isolated Android reader. Native extraction accepts validated page numbers and descriptor-backed output only, with a bounded archive read by the managed layer. No data crosses the native interface as a filesystem path. There are no new runtime dependencies, permissions or network paths.

Staged output is reopened. Images must match their encoded MIME and dimensions and decode successfully. PDFs must match all expected page dimensions and render the selected sample pages. Text artifacts are reopened with a strict decoder. The existing private transaction verifies and atomically moves the complete set. External publication runs one output at a time through the existing folder grant and readback checks. A journal signals an interrupted export. Generated PDFs enter the PDF document index. Non-PDF files remain typed conversion results outside the PDF index.

Stage 6C can reuse source acquisition, typed requests, isolated processing boundaries, and verified publication. Office pagination, font handling, formulas, macros and licensing need format-specific decisions. Stage 8 can consume authorised raster input when a PDF has no text. Preserve the OCR confidence and reading-order information separately from reader-extracted text.

## Stage 6C Office routes

The existing typed request and verified transaction handle managed Office preflight, editable OOXML writers and visual slide packaging. PDF word geometry stays inside the existing isolated renderer until validated and transferred. [Office document model](OFFICE_DOCUMENT_MODEL.md)
