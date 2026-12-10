
# QPDF qualification

The structural engine is a standalone lab with a separate Android package. PDFcraft still uses Android PdfRenderer for reading, including Stage 3B.3 text interaction. Commit of a lab change does not approve QPDF for user documents.

## Pinned sources and security

The latest tagged release on 2026-12-04 was QPDF 12.4.2. The lab uses the upstream 12.4.3 development source at GitHub-signature-verified commit **534fa9a3c02378ea4725d9361dde16bf3d3d3d32**. The source builds report 12.4.3. This commit also includes the upstream duplicate-dictionary-key preservation fix. The release notes and GitHub commit-parent comparisons establish the ancestry below. Public records for the first two advisory IDs were unavailable through the advisory endpoints, so the upstream release notes and exact fix commits are the evidence for those two fixes. [Upstream release](https://github.com/qpdf/qpdf/releases/tag/v12.4.2) · [Upstream release notes](https://github.com/qpdf/qpdf/blob/main/manual/release-notes.rst)

| Advisory | Fix in the pin |
| --- | --- |
| GHSA-248r-xqc3-9538 | 1894bd5a3e12aafe1624d92b5eff9ad1ca6024ee, bounds shared linearization hint counts |
| GHSA-xx67-gh88-599v | 42e2c965d7d66220ae9d81c79acff5475f57baf3, corrects a predictor row-size overflow |
| GHSA-32m2-2vwh-qvhw | 30284e6cbd9e7ae5d893c7e2cdac36741eded715, linearization cycle handling, first tagged fix 12.4.1 |

The QPDF repository's advisory endpoint showed one published advisory, GHSA-32m2-2vwh-qvhw. The zlib and libjpeg-turbo repository advisory endpoints returned no published entries during the same check. Repository lists provide one input into the ongoing review. Check upstream release notes, the global advisory database, downstream advisories, OSS-Fuzz and security mailing lists before promotion. The host harness used synthetic benign documents. Patch coverage was determined from commit ancestry and source review. [Upstream advisories](https://github.com/qpdf/qpdf/security/advisories)

| Source archive | SHA-256 |
| --- | --- |
| QPDF snapshot | 729e4c0129fe1a3ae624d10db162f619363990d67556ca94fbbfae3e4aadac62 |
| zlib 1.4 | 02dd159783677a749c04adbdd02b55b8a2bcc7e054f51b76b549199a916ad584 |
| libjpeg-turbo 3.2.1 | c27ad72a68da151177929aa969ae773a2da5ac2af9ce946079314fdac8cece7f |

The QPDF archive is pinned to the verified Git commit and its downloaded archive digest. The zlib and JPEG digests were also checked against the upstream release asset metadata. The checked build script and Android SBOM contain machine-readable pins. [Build script](../tools/pdf-structural-evaluation/build-native.ps1) · [SBOM](../tools/pdf-structural-evaluation/evidence/android-lab.cdx.json)

## Licences and build

QPDF's Apache-2.0 terms include attribution, notice preservation, changed-file notices where applicable and patent provisions. The same licence and notice review applies when using a dynamic library. The lab statically links QPDF, zlib under its zlib licence, and the libjpeg API under the IJG terms. The libjpeg-turbo licence file also includes BSD terms for relevant components, and the lab packages both notices. The QPDF native crypto provider includes the public-domain Rijndael implementation and MIT-licensed sphlib SHA-2 code documented in QPDF's notice. Android Clang's statically linked C++ support is covered by the installed NDK notices and LLVM exceptions. The managed package uses Kotlin 2.2.10 and coroutines 1.10.2. Platform runtime libraries are supplied by Android. The SBOM describes the standalone Android lab, including Maven runtime dependencies and embedded code. JUnit, CMake, the compiler, host Python and Poppler remain development tools. The lab packages source licences and both NDK notice files.

These terms are compatible with the proposed proprietary distribution model subject to fulfilling the exact notices and redistribution obligations. Before commercial shipment, obtain jurisdiction-specific review of cryptography export, distribution-channel disclosures and transitive notices. The lab uses QPDF's bundled native crypto provider and operating-system secure randomness. For production, compare the provider with a maintained external option and qualify password permissions and cipher policies before release. QPDF's documentation recommends an external crypto provider in most encrypted-document cases. [QPDF build and crypto selection](https://qpdf.readthedocs.io/en/stable/installation.html) · [libjpeg-turbo licence](https://github.com/libjpeg-turbo/libjpeg-turbo/blob/3.2.1/LICENSE.md)

Windows MSVC 19.44 and Android NDK r28c (28.2.13676358), Clang 19.0.1, CMake 3.22.1 and Ninja build the same pinned source. Android cross-compilation targets API 29 for ARM64, ARMv7 and x86_64. The build uses RelWithDebInfo, static dependencies, hidden visibility, section garbage collection and release stripping. The only dynamic export is the JNI entry point. The required ELF LOAD alignment is 16 KiB. Runtime compatibility still needs device testing. The linked platform libraries are libc, libm and libdl. The only native APK library per ABI is the JNI library with QPDF and dependencies incorporated. Preserve unstripped binaries, build IDs and debug files outside APKs for symbolication.

## Deployment decision and update policy

Defer ordinary-user activation. The lab compiles and the synthetic Windows tests pass. Android descriptor and provider behavior, low-memory limits, interruption, true 16 KiB loading and output preservation on broader corpora are still open. Bundling would be operationally simpler and available offline. Optional ABI-specific delivery could keep the base APK small, but would require a separate signed update path, storage, first-download behavior and a distribution strategy for non-Play installs. A standalone lab makes those choices reversible. [Measured package sizes](PDF_STRUCTURAL_BENCHMARKS.md)

For each candidate update, verify provenance and pinned archives, audit changed transitive components, build from a fresh ignored directory, rerun the synthetic and independent preservation tests, verify ABIs and static alignment, collect device runtime evidence and store matching native debug symbols. Update the SBOM and notices. Require separate approval before shipping or exposing native processing to ordinary users.

## Stage 4A.2 stable release

Stable [QPDF 12.4.3](https://github.com/qpdf/qpdf/releases/tag/v12.4.3) replaces the Stage 4A.1 snapshot in new builds. The tag resolves to `ef1d5e746fff340928cbc8ee4dffe82074abbbc7`. The verified upstream asset SHA-256 is `c65364f01a47bdbbe3347288fcb47974138192b780827ef815fc677429733563`. GitHub commit comparison placed the Stage 4A.1 snapshot and all three fix commits in the tag's ancestry. The published advisories name 12.4.3 as the fix for GHSA-248r-xqc3-9538 and GHSA-xx67-gh88-599v, and 12.4.1 as the fix for GHSA-32m2-2vwh-qvhw. Official zlib, libjpeg-turbo and NDK project advisory lists were checked on 2026-12-10 and returned no published repository entries. This is a scoped advisory check. [QPDF advisories](https://github.com/qpdf/qpdf/security/advisories)

The lab reuses zlib 1.4, libjpeg-turbo 3.2.1 and NDK r28c. Retain the source archives, notices and matching symbols. Before activating the tools, repeat provider and failure qualification on target devices and complete commercial crypto review. [Structural dependency SBOM](../tools/pdf-structural-evaluation/evidence/stage-4a2-structural.cdx.json)

## Stage 4B revalidation

The stable 12.4.3 pin and verified archive SHA-256 are unchanged. The 2026-12-10 upstream release and advisory check retained that pin. Stage 4B rebuilt all three Android ABIs and the Windows qualification driver using the existing archives. Independent assembly checks and existing manipulation regressions qualify this development build. Physical-device and production release gates remain open. [QPDF 12.4.3 release](https://github.com/qpdf/qpdf/releases/tag/v12.4.3) · [QPDF security advisories](https://github.com/qpdf/qpdf/security/advisories)
