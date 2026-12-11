# Office conversion capability matrix

| Route | Output and limitations | Runtime |
|---|---|---|
| DOCX → PDF | Searchable flowing paragraphs, simple list and table text. Page setup uses the selected PDF settings. Original pagination, detailed typography, drawings and fields can differ or be omitted. | Qualification build |
| XLSX → PDF | Searchable paginated grids from visible worksheets. Stored values are retained where supported. Charts, complex styles and source print settings are omitted. | Qualification build |
| PPTX → PDF | Searchable text handout in slide order. Graphics, animations, slide placement and notes are omitted. | Qualification build |
| CSV → PDF | Searchable paginated grid with configurable separator, headers and print options. | Qualification build |
| CSV → XLSX | Editable string cells retain leading zeros and literal formula-like text. | Qualification build |
| XLSX → CSV | One visible worksheet, with cached formula values where present and CSV formula protection. | Qualification build |
| PDF → DOCX | Editable flowing paragraphs in renderer order. Advanced Word reconstruction and visual DOCX reproduction are unavailable. | Enhanced PDF text API |
| PDF tables → XLSX or CSV | Conservative aligned-text tables, with single-PDF review and cell changes before generation. XLSX supports multiple worksheets. | Enhanced PDF text API |
| PDF → PPTX | One JPEG page image per slide, fitted to the original page aspect ratio inside a 16:9 slide. Visual reproduction. | Isolated PDF raster worker |

OpenDocument, legacy Office binary formats, RTF, direct Office-to-Office conversion, editable PPTX reconstruction, OCR and high-fidelity vendor rendering remain outside the qualified routes. PDF text output requires Android API 35 or the existing compatible extension path. Physical ARM coverage and wider fonts and Office compatibility remain release gates.
