# PDF manipulation

The qualification build exposes Merge PDFs, Split PDF, Extract pages, Rotate pages, Delete pages, Duplicate pages and Organise pages. Build it with `-PstructuralTools=true` after preparing stable QPDF 12.4.3 and the notices. The default app identifies these tools as qualification-only and disables the structural service. The qualification build processes locally.

Use Tools to choose an operation. Merge is available in Home quick tools and Files multi-selection. Select one PDF in Files to extract pages or open the reader overflow to rotate the current PDF. The workflow accepts Android picker grants and indexed Files documents. Merge uses the displayed file order and retains each file's page order. Long-press and drag a file by one position, or use the Move up and Move down controls. Preview the first page of each selected document on demand.

| Tool | Configuration |
| --- | --- |
| Merge | Up to 16 source documents, subject to the job's aggregate limit |
| Split | Every page, explicit disjoint ranges, ordered boundaries, or fixed groups. Up to 32 outputs |
| Extract | Selected pages in source order |
| Rotate | Relative clockwise, counterclockwise or half-turn rotation on the selected pages |
| Delete | Selected pages are removed from the copy. Review the remaining count |
| Duplicate | One to five copies after each selected page, within the total page cap |

Page selection accepts examples such as `1–5, 8, 10–12`. Select all, clear, invert or use odd and even pages. The reusable grid uses the existing isolated Android renderer for visible thumbnails. Transient preview requests end when processing starts. Generated files appear in the app index after verification. Open, inspect, share or export each result individually. A single result can also be copied to an authorized folder automatically. The verified multi-file set is committed in PDFcraft before individual exports.

Use the file name or split prefix to review output names. Existing provider names are preserved, and a conflicting name receives a short unique suffix. Check the [preservation policy](PDF_PRESERVATION_POLICY.md) and [device tests](TESTING.md#stage-4a2-app-qualification) before approving activation. Third-party notices are available in Tools on qualification builds.

## Stage 4B organiser

The visual page organiser shares source selection and verified output with these tools. It adds group moves, drag reorder, PDF and image insertion, blank sheets, crop, resize and bounded undo and redo. It also exposes organise actions from the reader, Files and verified results. [Organiser workflows](PDF_PAGE_ORGANISER.md)
