# PDF editing architecture

The editor keeps a source URI and fingerprint, current page, optional image URI and fingerprint, and bounded command and undo history in the Activity's document ViewModel. It asks the isolated structural worker to enumerate objects and execute typed commands. The Android rendering worker reads either the original or the reopened verified draft.

A save uses the shared StructuralTransaction and the authorised folder destination. A separate app-owned PDF carries an imported image XObject when needed. Source leases and fingerprints are checked before output publication. Each preview or image carrier lives in temporary private storage and is removed when its job finishes. The editing route is enabled in structural qualification builds.

The draft remains local and in memory for the process lifetime. No PDF content is serialized into saved instance state, and the editor offers an explicit discard path. A changed source fingerprint blocks reuse of the queued operations after recreation. [Output transactions](PDF_OUTPUT_TRANSACTIONS.md)
