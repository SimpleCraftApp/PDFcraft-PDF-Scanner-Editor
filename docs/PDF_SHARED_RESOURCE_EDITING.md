# PDF shared-resource editing

A page can inherit its resource dictionary and share streams and objects with other pages. The edit creates a new page stream when necessary. New fonts and external images get private resource names in a cloned page dictionary. The original image object and unrelated occurrences keep their references. Image movement, duplication and deletion change paint operations.

The OCR editor clones the target font and changes one occurrence-specific Unicode mapping after checking the source's font, invisible text program and occurrence ordering. Other page mappings and original scan data remain in place. Nested Form XObjects are left outside the writable subset. [Preservation policy](PDF_EDITING_PRESERVATION_POLICY.md)
