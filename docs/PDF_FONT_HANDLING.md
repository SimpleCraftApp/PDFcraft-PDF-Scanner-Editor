# PDF font handling

Existing visible-text edits preserve a supported standard Type 1 resource when the user keeps the original face. New resources use standard Helvetica, Helvetica Bold, Helvetica Oblique, Courier or Times Roman and WinAnsi encoding. No font binary is added to the app. The engine rejects custom widths, embedded descriptors, subset fonts, modified encodings and unsupported glyphs for visible rewriting.

The PDFcraft OCR layer uses a Type 3 font with empty painting programs and a Unicode map. Corrections clone that font and change only the selected code's mapping. Both the app and the worker validate UTF-16 length and surrogate pairing. Font rendering and search extraction are independently checked on the synthetic corpus. [Text editing](PDF_TEXT_EDITING.md)
