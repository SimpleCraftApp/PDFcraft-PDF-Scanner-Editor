# OCR architecture

Enable the consolidated Stage 8 qualification build with both structuralTools and ocrTools. The default APK contains no OCR engine or model. Tools, the reader's current-page menu and scanner PDF results enter the same OCR workspace.

Authorised source descriptors are fingerprinted. PDF pages render in the isolated renderer. Images use the existing bounded decoder. One processed raster at a time reaches the private OCR process through a read-only descriptor. The pinned Tesseract Standard runtime is reused within a worker run. Results are bounded typed word boxes with line and confidence. Editing, word-box preview, search and offline read-aloud consume those results in the UI. Search results remain in the active screen session.

The job serialises up to four inputs and 16 total selected pages. A single selection applies to each PDF. PDF overlays use the existing isolated QPDF worker and verified publication, with renderer text readback on supported versions. Other formats reuse Office generators and the verified folder publisher.

## Corrections in saved PDFs

Stage 9 can update eligible PDFcraft invisible word mappings while keeping the scan and supplied geometry unchanged. [OCR text correction](PDF_TEXT_EDITING.md)
