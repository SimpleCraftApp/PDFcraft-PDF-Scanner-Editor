# Editable PDF reconstruction

**PDF to DOCX · Editable text** requests bounded text chunks from the isolated Android renderer and writes actual Word paragraphs. Optional separators produce blank paragraphs between selected pages. Exported content remains selectable and editable in an Office application. Renderer order is retained. The app checks the generated package by reading its paragraphs back. Fonts, line breaks, tables, diagrams and original page placement can differ. Image-only files need OCR.

**PDF to PPTX · Visual slides** renders the selected pages to independently verified JPEG images and places one per slide, preserving aspect ratio. The checked package keeps slide ordering, image hashes and dimensions. Visual slides preserve the page as a picture. Individual PDF text and graphics are flattened into that picture.

## OCR-assisted DOCX

Export reviewed OCR paragraphs as editable DOCX through the existing Office writer. [OCR layout](OCR_DOCUMENT_LAYOUT.md)
