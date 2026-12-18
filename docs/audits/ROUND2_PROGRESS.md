# Round 2 progress

Round 2 start commit: `8b956ec3717060d066624a42b9613d925eabc5dc` (Round 1 final). Original baseline: `21e230b47bb717d9dee2dfea92682cb828665f7c`. Branch `codex/android-audit-candidate`. Round 1 documents are unchanged except the appended Round 2 section of `FINDINGS.md`.

User drafts (`docs/ANDROID_FINDINGS_REGISTER.md`, `docs/ANDROID_RELEASE_CHECKLIST.md`, `docs/ANDROID_TEST_MATRIX.md`) unchanged since the start of Round 2 (SHA-256 identical before and after; values in ROUND2_HANDOFF.md). One of my own commands briefly committed them (`git add docs`); I reset that local commit before anything else and verified the hashes again.

| Phase | Status |
|---|---|
| 0 baseline | done (see handoff). A separate baseline worktree was not built: Round 1 recorded the 21e230b baseline results (610 web tests, 304 Android JVM) |
| 1 Playwright/web runtime | chromium + firefox done; webkit BLOCKED (host libs need root) |
| 2 Android | JVM, lint debug+release, debug assemble, API 37 instrumentation, backup-exclusion functional test done; signed release NOT RUN; API 31/35 images not run |
| 3 contracts | shared merge fixture on both clients; ADR written; web backup measured |
| 4 security | npm audit clean; KDF bounds tested; CSP evidence; secret scan (regex over history, no tool) done |
| 5 AI | mocked tests; eval infrastructure |
| 6 docs | version check, disclosure, demo design |
