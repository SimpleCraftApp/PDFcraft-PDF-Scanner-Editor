# OCR table recognition

The workspace passes upright OCR words to the Stage 6C conservative aligned-text detector. A table requires at least three consistently aligned rows and separated columns. XLSX stores detected cells as editable strings, preserving leading zeros. CSV limits one table per export and uses the existing formula-injection guard. Correct words on the OCR review page before export. Geometry-dependent correction requires a one-to-one mapping.

Merged cells, rotated tables, grid-line interpretation, spanning headers and irregular or ambiguous column boundaries remain unqualified.
