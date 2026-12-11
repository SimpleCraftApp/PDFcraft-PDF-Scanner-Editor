# Offline Office conversion

The structural qualification build adds **Convert Office documents** and **Convert PDF to Office** in Tools. The Word, spreadsheet, presentation and CSV routes run offline. Select authorised files, choose the route and paper or export settings, then run the conversion. **Inspect source** shows the detected format, file size and supported content, plus limitations found during preflight. PDF inputs use the existing page selection from Files, the reader or the conversion screen.

The basic Word route flows searchable paragraphs and simple table text onto configured PDF pages. Spreadsheet routes produce paginated PDF cell grids or export one visible sheet to CSV. Presentation input produces a searchable slide text handout. Visual PDF-to-PPTX produces image-based slides. Editable PDF-to-DOCX and the PDF table routes require Android's enhanced reader. Review and correct the table cells before saving single-PDF table results. Multi-file conversions run sequentially and allow individual results to be reviewed before external export.

The app verifies its copies before making them available. It can open, share, export or delete private Office results. Generated PDFs also appear in Files and can use the reader, organiser or compressor. Signed PDF originals are preserved read-only. Detected encrypted PDFs and signed or encrypted Office packages are excluded. See the [capability matrix](OFFICE_CONVERSION_CAPABILITIES.md) and the [security notes](OFFICE_CONVERSION_SECURITY.md).

## OCR exports

Reviewed OCR text and conservatively detected tables use the existing editable output writers. [OCR architecture](OCR_ARCHITECTURE.md)
