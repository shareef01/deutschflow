# DF-001 – DF-022 findings validation

Baseline commit `21e230b` (branch `codex/android-audit-candidate`). Evidence level is stated per entry:
**executed** (test or command run), **source-read** (file inspected, nothing run), **not examined**.
The reference audit's items are hypotheses; severities below are against the intended private, local-first, BYOK deployment, with public multi-user implications noted.

| ID | Classification | Sev | Evidence | Disposition |
|---|---|---|---|---|
| DF-001 | Intentional design trade-off | P3 private / P1 public | source-read: `web/src/lib/db/erase.ts:1-12` documents the shared-password model and provides "log out and erase this device" | No change. Public multi-user use needs per-learner profiles (product decision). |
| DF-002 | Confirmed configuration, documented rationale | P2 | source-read: `web/next.config.ts:26,54` (`'unsafe-inline'` in script-src, comment explains Next bootstrap) | Deferred. Hash/SRI-based CSP not attempted without an offline-boot test bed (Playwright browsers not installed here). |
| DF-003 | Confirmed threat-model boundary, already accurately documented | P3 | source-read: header of `web/src/lib/db/vault.ts` | No change; claims already limited to profile-copy protection. |
| DF-004 | **Confirmed bug** | P1 | **executed**: new test in `web/tests/vault.test.ts` hung (race 1.5 s) before fix, rejects after | **Resolved** in `61e271f`: the ConstraintError recovery branch now rejects when the winner key is gone. Memoized promise is cleared so a later call retries. |
| DF-005 | Design trade-off | P2 | source-read only | Not changed; offline vs online session lifetime remains a documented decision to make for shared devices. |
| DF-006 | Positive | – | source-read: `throttle.ts:59,288,382` has an explicit `fail-closed` policy; `session.test.ts`, `throttle.test.ts`, `login-concurrency.test.ts` pass | No change. Not a penetration test. |
| DF-007 | Partially confirmed; behavior is consistent on both clients and deliberate | P2 | **executed**: new contract test; source-read: web `backup.ts:~800`, Android `VocabularyEntity.kt:136-158` both use "non-blank wins" | No behavior change. Archives always write blanks, so "cleared" and "never set" are indistinguishable. Contract now documented in `docs/BACKUP_FORMAT.md` §3.1.5 and pinned by a test. Propagating clears is a product decision requiring a format change on both clients. |
| DF-008 | Confirmed parameter (210,000) | P2 | **executed**: Node benchmark PBKDF2-SHA256 210k = 28.5 ms, 600k = 81.2 ms (desktop Node 24, not mobile). Both clients accept 50k–1M and read the count from the archive | Deferred. Raising the default is compatible with old readers' limits, but needs low-end Android and mobile-browser timing that is unavailable here. |
| DF-009 | Confirmed limitation | P3 | source-read | No change. |
| DF-010 | Design limitation | P2 | source-read; documented | No tombstones. Now stated explicitly: import is merge, not mirror (`BACKUP_FORMAT.md` §3.1.5). |
| DF-011 | Android: addressed on this branch; web: not measured | P2 | docs/ANDROID_TEST_MATRIX.md records emulator runs (not re-run by me); `web/tests/backup-scalability.test.ts` exists and passes | Web peak-memory benchmark not done. |
| DF-012 | **False positive for the runtime filename**; sidecar gap hardened | P3 | source-read: `AppDatabase.NAME = "deutschflow_database"`, DataStore `name = "settings"` → `datastore/settings.preferences_pb`; both match `data_extraction_rules.xml`. minSdk 31 so the legacy `fullBackupContent` attribute is not needed | Added explicit excludes for `-wal`, `-shm`, `-journal` in both sections (harmless if absent). Whether Auto Backup would have included sidecars was not tested on a device. |
| DF-013 | Partially confirmed | P2 | source-read: all workflow `uses:` are SHA-pinned, `permissions: contents: read`; no SBOM/attestation step found; `ANDROID_RELEASE_CHECKLIST.md:41` leaves SBOM/dependency verification open | Open. Gradle wrapper has `distributionSha256Sum`; dependency verification metadata not present. |
| DF-014 | Design trade-off | P3 | source-read: configurable failure policy in `throttle.ts` | No change. |
| DF-015 | Valid gap, not implemented | P1 (public) | no evaluation corpus exists in the repo | **Deferred.** A corpus needs independently verified German ground truth; I did not generate unverified model-derived data. |
| DF-016 | Not verified | P1 (public) | not examined beyond file listing (`web/src/lib/ai/groq.ts`, `tests/groq*.test.ts`) | Open. |
| DF-017 | Modest coupling | P3 | source-read: provider code in `lib/ai/groq.ts` | No change. |
| DF-018 | Confirmed product limitation | P1 (public) | login gate + BYOK | Deferred: product scope. |
| DF-019 | Partially addressed | P2 | `web/src/app/privacy/page.tsx` exists; point-of-collection prompts not examined | Open. |
| DF-020 | Design boundary | P3 | source-read | No change. |
| DF-021 | Confirmed (one item) | P3 | stale comment in `web/src/lib/db/backup.ts` header said Android had no manual export | **Resolved.** Other drift (case-study schema versions, package versions) not checked. |
| DF-022 | Confirmed limitation | P3 | not re-examined | Open. |

## New findings

| ID | Sev | Finding | Disposition |
|---|---|---|---|
| NF-001 | P3 (environment) | Local `web/node_modules` was stale versus the lockfile (`typescript-eslint` 8.72.2 vs 8.74.0, `vitest` 5.1.0 vs 5.1.1). The lockfile is correct. | `npm ci` run; results below use locked versions. |
| NF-002 | P2 | `npm audit`: with dev tools, 3 advisories (critical `cross-spawn` Windows-only, high `minimatch`, moderate `semver`). Production-only audit: 1 moderate `semver` ReDoS in range parsing, reached via `next → sharp`. `npm audit fix --dry-run` did not clear them. | Not changed; reachability from user input is not shown. Needs a decision on overrides. |
