# Known issues

The Stage 4B brief reports that some previous features may fail. It gives no affected feature or reproduction steps, so the report is tracked as unconfirmed. Release gates and intentional restrictions are listed alongside confirmed limitations to make their status clear.

| ID | Feature and description | Severity | Reproduction or verification | Status | Resolution stage |
| --- | --- | --- | --- | --- | --- |
| PDFC-001 | Prior functionality, unspecified user report | Untriaged | Awaiting affected feature, sample and steps | Report awaiting reproduction | Consolidated functional audit |
| PDFC-002 | Structural tools in default builds | Release gate | Install the default APK and open Tools | Intentionally disabled, qualification APK available | Release qualification and approval |
| PDFC-003 | Signed and encrypted structural output | Release gate | Open a signature-bearing PDF or a password-protected PDF in the organiser | Signed and encrypted assembly intentionally blocked | Operation-specific security qualification |
| PDFC-004 | Forms, annotations, links, bookmarks, page labels, tagged content, attachments, output intents and complex page geometry | High | Attempt assembly on a PDF with a form, annotation, complex catalog, or unqualified crop and resize geometry | Preservation restrictions, with an explanatory error | Operation-specific preservation qualification |
| PDFC-005 | Unsaved drafts after app process death | Medium | Edit and force-stop the app before saving | Activity recreation retains the draft, process-stop recovery applies to verified results | Consolidated audit or draft recovery work |
| PDFC-006 | Linked files and provider export | High | Revoke access or test export to a provider with non-seekable or unsupported sync and read-back | Some providers refuse writes or cleanup, private result remains available | Provider and recovery qualification |
| PDFC-007 | Reader text, links and read-aloud availability | Medium | Compare advanced reader functions across API levels and available offline voices | Android and provider capabilities determine availability | Reader and accessibility audit |
| PDFC-008 | Image page fidelity and device codecs | Medium | Try very large images or platform-unsupported HEIF variants | Bounded decode and downsampling, no JPEG passthrough, unsupported codecs report an error | Image fidelity and device audit |
| PDFC-009 | Physical ARM, TalkBack, drag and low-memory behavior | Release gate | Repeat scripted cases on ARM64 and ARMv7, with TalkBack and constrained memory | Emulator checks completed separately, physical and accessibility coverage pending | Release qualification |
| PDFC-010 | Structural cancellation and provider recovery under fault injection | High | Interrupt a live native write or SAF write, restart and retry | Automated controlled cancellation and retry, broader real-provider and interruption coverage pending | Release qualification |
| PDFC-011 | Reader semantics and scanned text | Medium | Inspect outlines, tagged documents, cross-page selection or image-only pages | Existing reader limitations, OCR outside Stage 4B | Reader audit and later OCR work |
| PDFC-012 | Page preview and drag polish | Low | Compare approximate crop and resize preview with the saved PDF or move a group across many rows | Basic functionality, visual and interaction fine-tuning deferred | Consolidated visual and performance audit |
| PDFC-013 | Android launcher lint warnings | Low | Run `:app:lintDebug` | Confirmed obsolete-resource and monochrome launcher-resource warnings | Consolidated visual audit |
| PDFC-014 | Native third-party distribution | Release gate | Review SBOM, notices and cryptography for intended distribution channels | Reused pin and notices, commercial crypto review pending | Release qualification and approval |
| PDFC-015 | Document discovery at restricted Android roots | Medium | Attempt a tree grant for Downloads root on Android 11 or newer | Platform restriction, individual file grants supported | Provider and document-access audit |
