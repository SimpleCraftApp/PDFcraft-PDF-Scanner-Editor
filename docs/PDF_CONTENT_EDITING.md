# PDF content editing

Open **Edit text and images** from Tools or **Edit page content** from the reader menu in a structural qualification build. Choose a local PDF, pick an eligible object from the page preview or object list, enter the change, and queue it. **Render draft** saves a private verified copy and reopens it in the Android renderer. **Save PDF copy** publishes to an authorised folder.

| Object | Qualified editing |
| --- | --- |
| Simple visible text | Replace, move, delete, insert, change supported font, size and colour, and find and replace on the current page |
| Rectangular image occurrence | Move, resize, rotate by right angles, reflect, replace, duplicate, insert and delete |
| Simple rectangle | Insert, move, resize, recolour and delete |
| PDFcraft searchable word | Correct a word's Unicode text without changing scan pixels |

Visible editing covers an intentionally narrow PDF operator subset. Existing objects can move to the front or back when every page operation belongs to an independently editable group. New insertions paint above existing objects. Review the rendered draft before saving. Session undo and redo use the original object identities. Queued edits and the current page survive Activity recreation while the app process lives. Selecting a different PDF or discarding the draft clears that working history. Force-stopping the app discards pending edits.

See the [editing qualification](PDF_EDITING_QUALIFICATION.md) and [preservation policy](PDF_EDITING_PRESERVATION_POLICY.md).
