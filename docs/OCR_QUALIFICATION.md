# OCR qualification

Stage 8 is based on merged Stage 7 PR #18 at 4f6a49057ee6f16945263a50600a405aea527b5b. Its baseline passed 78 unit tests on each profile and measured 5,599,154 bytes for signed ARM64 and 9,040,138 bytes for signed universal. Stage 8's default APK retains the prior application routes. Only the consolidated qualification profile enables OCR.

OCR qualification targets arm64-v8a and x86_64. The pinned AAR's ARMv7 JPEG library did not meet the 16 KiB ELF alignment criterion. The OCR build leaves that ABI out. The existing structural profile without OCR retains ARMv7.

Remaining gates include physical ARM, peak Android PSS and thermal measurements, dense and low-light real documents, handwriting and additional scripts, integrated on-page OCR corrections, persistent opt-in indexing, direct scanner-draft OCR, highlight placement from unexported OCR results, accessibility coverage and more providers. Searchable output can be reopened in the established PDF reader and its Stage 7 area annotation tool. True editing of original PDF text and images needs a separate Stage 9 representation and integrity review.
