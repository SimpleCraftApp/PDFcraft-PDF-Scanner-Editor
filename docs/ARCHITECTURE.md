# Proposed architecture

Native Android, Kotlin, Jetpack Compose, Gradle Kotlin DSL, coroutines and minimum Android 10 (API 29). Start with a small app module and feature-oriented packages; add Gradle modules only when they provide clear value.

Separate presentation from document and storage contracts, with boundaries for reader, editor, scanner, OCR, conversion, security, background work and settings. Use Storage Access Framework content URIs and explicit access grants; do not assume paths. Stream data and keep expensive work off the main thread with structured coroutines. Add C++/JNI only where justified, behind narrow audited interfaces with explicit memory ownership. Optional OCR and conversion engines should be downloadable, integrity-verified, removable and lazily loaded. Nothing here is implemented.
