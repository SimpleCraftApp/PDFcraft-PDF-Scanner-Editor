# Testing strategy

Stage 1B unit tests cover internal route restoration, back behavior, debug-only routing, layout breakpoints, tool availability, genuine empty document views, appearance preference recovery, motion settings and custom accent contrast. The manifest smoke test checks that the launcher remains exported and the app requests no permissions.

Local tests, lint, debug assembly and unsigned release assembly passed on 2026-12-02. The debug suite passed all 14 tests. Debug lint reported zero errors and 11 existing warnings concerning dependencies, data extraction, preference API style and launcher resource qualifiers. Both packaged APKs contain the existing AndroidX signature-level receiver permission. No dependencies or permissions were added.

Device acceptance remains open for Stage 1B. Check tab and scroll restoration after rotation and recreation, predictive back and cancellation, Files search with the keyboard, PDF picker cancellation and viewer handoff, default and large text, screen-reader traversal, keyboard focus, RTL, light/dark/AMOLED contrast, and tablet and landscape navigation.

Maintain representative, legally usable corpora for future document engines, including large, malformed, encrypted and varied-language documents. Verify output integrity and fidelity with independent readers or validators. Test cancellation, interruptions, low storage and memory, and preservation of originals. Benchmark release builds as described in PERFORMANCE.md.
