# Conversion capability matrix

| Route | Runtime gate | Fidelity and limits |
|---|---|---|
| PDF → JPEG | Isolated Android renderer | Lossy raster, opaque background, page selection, checked resolution and quality |
| PDF → PNG | Isolated Android renderer | Lossless raster pixels, opaque background |
| PDF → WebP | Isolated Android renderer and platform WebP | Lossy or lossless raster, opaque background |
| PDF → TXT, Markdown, HTML | Enhanced reader API on API 35+ or the supported Android S extension path | Available text in renderer order, conservative formatting, no OCR |
| Embedded JPEG → original JPEG, PNG, WebP | Isolated QPDF worker and qualified standalone JPEG | Original bytes or transcode, page filters, duplicate control, dimensions verified |
| JPEG, PNG, WebP, BMP, GIF, HEIF/HEIC → PDF | Actual Android decoder | Supported orientation, first frame only for animations, HEIF/HEIC device dependent, opaque PDF background |
| TXT, Markdown, restricted HTML → PDF | Static Android text layout and PDF canvas | Searchable text, basic pagination and styling, no browser rendering or remote assets |
| TIFF input/output | Unavailable | No TIFF dependency or codec qualified |

Conversion blocks encrypted PDFs, including accessible encrypted files detected by QPDF. Read-only conversion of an otherwise eligible signed PDF produces a derivative with no original signature. Raster PDF conversion currently rejects nonstandard UserUnit values. Physical ARM, complex document fidelity, larger corpus coverage and storage-provider tests remain release gates.

## Stage 6C

See [Office conversion capabilities](OFFICE_CONVERSION_CAPABILITIES.md) for the qualified Word, spreadsheet, presentation, and CSV routes.

## Stage 8 OCR qualification

The OCR workspace supports TXT, Markdown, HTML, editable DOCX, aligned table CSV/XLSX and guarded searchable PDF. [OCR qualification](OCR_QUALIFICATION.md)
