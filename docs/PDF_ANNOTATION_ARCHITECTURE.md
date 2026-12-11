# PDF annotation architecture

The editor displays a bounded preview from the isolated platform renderer. Draft edits are typed records. The structural worker accepts at most 64 operations, 1,024 points per mark, 512 UTF-8 bytes for text and 24,000 integers per wire message. File descriptors are checked at the Binder and JNI boundaries. Native input uses duplicated read-only descriptors, and output must be a distinct empty regular file.

QPDF operates on the same document object graph, appends annotations and modifies supported form fields. It preserves stream encoding where possible. A native reopen checks every page's media box, crop box, rotation and content stream digest, and confirms the requested values and appearance streams. The independent Android renderer samples geometry before the shared transaction publishes a fingerprinted copy.
