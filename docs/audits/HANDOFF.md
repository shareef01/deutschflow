# DEUTSCHFLOW ENGINEERING HANDOFF

**Original SHA** `21e230b47bb717d9dee2dfea92682cb828665f7c`. **Final SHA** see `git rev-parse HEAD` on branch `codex/android-audit-candidate` (local commits only, nothing pushed). **Remaining dirty:** the three pre-existing `docs/ANDROID_*` edits, not mine.

## Summary
Partial remediation. Source-level validation of DF-001–022 against the current checkout; one confirmed defect fixed (DF-004), one reference claim disproved (DF-012 filename), one claimed bug reclassified as a consistent, deliberate merge contract (DF-007). Dispositions are in `docs/audits/FINDINGS.md`.

## Dispositions (short)
Resolved: DF-004, DF-021 (comment), DF-012 (hardening only). Documented/pinned: DF-007, DF-010. No change, design or already documented: DF-001, 002, 003, 005, 006, 009, 014, 017, 020. Deferred: DF-008, 013, 015, 016, 018, 019, 022. DF-011 web side unmeasured.

## New findings
NF-001 stale local node_modules vs lockfile (fixed with `npm ci`). NF-002 npm audit advisories (prod: 1 moderate `semver` via `next → sharp`; dev: critical/high in `cross-spawn`/`minimatch`); not changed.

## Changes
Web: `vault.ts` (DF-004), `backup.ts` comment. Android: `data_extraction_rules.xml` sidecar excludes. Tests: `vault.test.ts`, `backup.test.ts`. Docs: `BACKUP_FORMAT.md` §3.1.5, `docs/audits/*`. Rejected alternative: changing blank-field merge semantics (would diverge from Android and needs a format marker).

## Testing (all executed here)
web typecheck 0; lint 0; Vitest 41 files / 612 tests pass; `next build` 0; `./gradlew --offline testDebugUnitTest` 0 with 304 tests, 0 failures, 0 skipped. Failing-before evidence exists for DF-004 only. Blocked: Playwright (no browsers), emulator/instrumentation.

## Security
Verified defect: DF-004 (availability of key creation under a concurrent-erase race; not a confidentiality issue). Accepted trade-offs: unsafe-inline CSP, same-origin vault boundary, shared password. Unverified: prompt injection, service-worker/logout races at runtime, dependency reachability, secret scan completeness, Auto Backup behavior on device. No penetration test or compliance claim.

## Data integrity
Executed through existing and new unit tests only: vault concurrency/recovery, backup merge contract, existing import/idempotence/atomicity suites (passing). Android-web-Android round trip beyond the existing `cross-platform-backup.test.ts` was not executed by me. No upgrade-path rehearsal run.

## AI / learning / performance
No evaluation corpus, metrics or live calls. Only measurement: Node PBKDF2-SHA256 210k = 28.5 ms, 600k = 81.2 ms (desktop). No other benchmarks.

## Remaining issues, by severity
1. (P1 public) No linguistic evaluation or injection testing. 2. (P1 public) No demo/onboarding path. 3. (P2) KDF default unbenchmarked on mobile. 4. (P2) npm advisories, no SBOM/Gradle dependency verification. 5. (P2) E2E/accessibility not re-run. 6. (P2) Clears and deletions do not propagate by design.

## Verdict
Android: INSUFFICIENT EVIDENCE from this session (JVM unit tests only; prior emulator/device evidence in docs is unverified by me). Web, private BYOK use: CONDITIONAL GO — unit/build checks pass, E2E not run. Neither verdict covers public multi-user deployment.

## Confidence / questions for the reviewer
Moderate for the listed changes, low for anything deferred. Should blank-field clears and deletions propagate via a versioned format? What KDF target time is acceptable on the slowest supported phone? Who supplies verified German ground truth?

### END OF HANDOFF
