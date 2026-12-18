# Progress

| Item | Status | Files | Evidence | Commit |
|---|---|---|---|---|
| DF-004 vault hang | resolved | `web/src/lib/db/vault.ts`, `web/tests/vault.test.ts` | test failed ("hung") before, passes after | 61e271f |
| DF-007 merge contract | resolved as documentation + test | `docs/BACKUP_FORMAT.md`, `web/tests/backup.test.ts` | backup.test.ts 36 pass | see git log |
| DF-012 sidecar excludes | resolved (hardening) | `app/src/main/res/xml/data_extraction_rules.xml` | unit tests + build pass; no device test | see git log |
| DF-021 stale comment | resolved | `web/src/lib/db/backup.ts` | typecheck/lint | see git log |
| DF-001..003, 005, 006, 009, 010, 014, 017, 020 | rejected/no change (design or already documented) | – | source-read | – |
| DF-008 KDF | deferred (needs mobile benchmark) | – | Node timing only | – |
| DF-013, 019, 022, NF-002 | deferred | – | – | – |
| DF-015, 016, 018 | deferred (corpus, injection testing, demo are large, need provenance/product decisions) | – | – | – |
| Playwright / instrumentation | blocked (no browsers/emulator) | – | – | – |

Next steps: install Playwright browsers and run E2E; benchmark PBKDF2 on a low-end Android device and a mobile browser, then version a higher default; build the linguistic corpus with human-verified ground truth; add SBOM and Gradle dependency verification; decide on explicit-clear propagation and tombstones.
