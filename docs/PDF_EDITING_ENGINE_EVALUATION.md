# PDF editing engine evaluation

| Engine | Fit for Stage 9 | Decision |
| --- | --- | --- |
| QPDF 12.4.3 | Existing descriptor-only Android worker, token offsets, stream and resource copying, preserved serialization and output reopen. PDFcraft must qualify exact text and graphics operations. | Reuse the existing runtime and notices. |
| PDFium | Exposes page-object construction, transforms and removal, text and image interfaces, and page regeneration. A separate writable PDFium runtime would require binary, interoperability, security and third-party notice qualification. | Keep as an engine-evaluation candidate for wider writable object coverage. [PDFium editing API](https://pdfium.googlesource.com/pdfium/+/refs/heads/main/public/fpdf_edit.h) |
| Android PDF | Reuse the installed renderer for independent preview at the Android 10 baseline. Page-object APIs are gated by API level or SDK extensions. | Keep rendering separate from mutation. [PdfRenderer.Page](https://developer.android.com/reference/android/graphics/pdf/PdfRenderer.Page.html) |
| MuPDF and commercial SDKs | Evaluate wider writer and font capabilities against redistribution, SDK size and licence obligations. Artifex offers MuPDF under AGPL or a commercial licence. | No integration or cost assumptions in this stage. [Artifex licensing](https://artifex.com/blog/pymupdf-acquired-by-artifex) |

The focused Windows and Android labs exercise QPDF against saved files. Independent extraction and pixel comparisons establish the current operation scope. Stage 9 adds no runtime dependency, codec, permission or model. The existing Apache-2.0 QPDF licence and transitive notices remain part of qualification packaging. [Dependency inventory](DEPENDENCIES.md)
