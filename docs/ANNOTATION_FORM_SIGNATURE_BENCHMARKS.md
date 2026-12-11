# Annotation, form and signature benchmarks

The reference baseline is Stage 6C PR #17, merged at 81948086b6f6ea4799d9876977d190cfd2e090bc. Its default and qualification builds each passed 75 unit tests. Signed ARM64 and universal qualification APKs measured 5,406,642 and 8,614,154 bytes. The ARM64, ARMv7 and x86-64 structural libraries measured 1,787,776, 1,189,344 and 1,962,616 bytes respectively.

The synthetic Stage 7 fixture contains a rotated, cropped page with text and checkbox widgets followed by an unmodified page. Instrumentation applies all 12 annotation tool variants and updates both fields in one verified transaction. A second fixture exercises signed-document refusal and malformed byte-range reporting. The host verifier uses pypdf for native-format structure and Poppler for independent raster comparison.

Physical ARM measurements, peak memory and extended thermal tests are pending. The corpus covers basic interoperability and provides limited evidence for complex documents.

| Test | Android 29, 4 KiB | Android 35, 16 KiB |
|---|---:|---:|
| Twelve appearances and two form values through verified publication | 206 ms | 208 ms |
| Reopen, page geometry and source preservation | Passed | Passed |
| Signed-input refusal and cancellation before publication | Passed | Passed |

Independent pypdf inspection confirmed twelve standard annotation appearances, the updated text and checkbox, identical source content streams, and unchanged page rotation and crop. Poppler rendered the unedited page pixel-identically at 96 DPI. The host native run took 7 ms to open, 1 ms to write, and 2 ms to reopen, with a 7,405,568-byte process peak working set. These measurements describe the synthetic fixture. Android peak memory remains unmeasured.

The signed universal APK launched on both emulator versions. On Android 35, the signed app opened the editor from the reader, accepted a highlight on the rotated page, and saved it via the Android folder picker. Independent readback checked the highlight appearance, the original file hash and both page content streams.

Both Android profiles passed 78 unit tests and lint with zero errors and three existing launcher warnings. The signed ARM64 APK measured 5,599,154 bytes, an increase of 192,512 bytes. The signed universal APK measured 9,040,138 bytes, an increase of 425,984 bytes. The default release APK measured 3,104,820 bytes. The existing development certificate and 16 KiB ZIP and ELF alignment were verified. No runtime dependencies or Android permissions were added. [Android and host evidence](../tools/pdf-structural-evaluation/evidence/stage-7-android.json)
