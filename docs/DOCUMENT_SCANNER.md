# Document scanner

Open Scan document from Home, Scan to PDF from Tools, or Scan documents or import images from Files. Start with a camera capture, pick photos, browse authorised files, or share images to PDFcraft. Image import works without camera access. Camera access is requested when first using the camera panel. After permanent denial, use the Android app settings link.

Manual capture stays available when detection cannot find a reliable outline. Automatic capture is optional and waits for stable, sharp, fully visible document geometry. Preview controls expose the lens, focus, zoom, torch, flash and exposure when available. The camera stops when the app leaves the foreground or the scanner camera panel closes.

| Mode | Behaviour |
| --- | --- |
| Document | Automatic boundaries, perspective correction and conservative readability enhancement |
| Receipt | Favours narrow boundaries and uses locally thresholded black and white |
| ID card | Favours card proportions. Capture the front and back separately or combine consecutive ID captures on one PDF page |
| Book | Grayscale by default, with a manual spread divider and independently adjustable page crops |
| Whiteboard | Perspective correction and higher contrast with local illumination correction |
| Photo | Full-frame manual capture, colour-preserving settings and optional manual crop |

Review scan pages to adjust corners, rotate, change enhancement, tune brightness and other settings, reorder, duplicate, retake or delete. Enhancements and adjustments can apply to the selected pages or whole draft. The editor offers an enlarged corrected preview and per-page paper settings, including automatic aspect, A4, A5, Letter, Legal, and custom sizes. Pages retain their image proportions.

Save a new PDF with Maximum, High, Balanced or Small file quality. Verified results appear in Files and can open in the reader or, in qualification builds, the organiser. Share or export the PDF or export processed JPEG and PNG images for selected or all pages. The scanner records how many files finished if a provider interrupts a multi-image export. [Session recovery](SCAN_SESSIONS.md) · [Known limitations](KNOWN_ISSUES.md)

## Recognise a completed scan

Choose Recognise text from a completed scanner PDF. The same OCR workspace can recognise selected pages and export a verified searchable copy. [OCR architecture](OCR_ARCHITECTURE.md)
