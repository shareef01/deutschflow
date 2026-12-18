# DEUTSCHFLOW ENGINEERING HANDOFF — ROUND 2

## 1. Revisions and state
- Original baseline: `21e230b47bb717d9dee2dfea92682cb828665f7c`
- Round 2 start (Round 1 final): `8b956ec3717060d066624a42b9613d925eabc5dc`
- Final code commit: `c9bcf3a932619b0e6c537022c4799224af278d6c`. One docs-only commit follows it (this file, progress, findings addendum and logs); its SHA is `git rev-parse HEAD` on branch `codex/android-audit-candidate` (a document cannot contain its own hash). Nothing was pushed.
- Dirty at end: only the three user drafts. SHA-256 at start of Round 2 and at the end are identical:
  - `docs/ANDROID_FINDINGS_REGISTER.md` `4148337bc48b1e4a8271e560d2896a7e1a317772d011aaf8bad16db4e8e91b06`
  - `docs/ANDROID_RELEASE_CHECKLIST.md` `0b27f783280aa16cd149dd9b0309efd6b4964b19e7f3b8001b40f4de296ec0df`
  - `docs/ANDROID_TEST_MATRIX.md` `4a3539b6e4d4954dd00d4085fcd517e338bd7e38388fef22abe1cdc94e6976fa`
- **Process error, disclosed:** a `git add docs` of mine staged and committed those three drafts. I caught it in the next command, reset that unpushed commit (`git reset --soft`, drafts unstaged) and recommitted only my files; no draft content changed (hashes above). A pre-existing git stash from the user (`codex/web-audit-followups`) was not touched.

Round 1 commits (historical): `61e271f05dd02a5cea2a14583eb4c56bf2323da4` DF-004 fix; `194dab959206be090fc57068778f3a1b93faf943` merge-contract test, sidecar excludes, stale comment; `8b956ec…` audit docs.

## 2. Commit register (Round 2, oldest first)
| SHA | Subject | Findings |
|---|---|---|
| c5aeb9f35eeec0c53e984b710292a93b8f79ac54 | Add vault failure-path and erase-vs-save race regression tests | DF-004 |
| e91d840fe4f6aed29dbe9a1817e0cebfcc1b8bdd | Add mocked AI untrusted-content, retry-bound and cancellation tests | DF-016, DF-009 |
| a91af43dabeddb631483827b257dbdbad0eec594 | Update patched in-range transitive dependencies; npm audit clean | NF-002 |
| 98bc76b3c7f8ab243eb89d3ac735e04965b83b50 | Add KDF work-factor bound and compatibility tests | DF-008 |
| 0abfa70f80b44e7c3499d2024b2bdd9662643b45 | Add provider-independent linguistic evaluation schema, runner and draft seed set | DF-015 |
| 3635566355871f23455c7c013a349bb9a955fe92 | Disclose AI text transfer to Groq next to the API key setting | DF-019 |
| 6d135b39fb7c9dcf1e0d46ffc78b5667f6864ab8 | Share vocabulary merge fixtures across web and Android; fix web import letting article 'none' overwrite a real article | DF-007, NF-003 |
| c989d43022e50cefff92fd31e22d7e6ee826c005 | Fix stale schema versions in case study; add version-claim check to audit_repo.py | DF-021, DF-022 |
| 56bd02a5e7d47c55711a9f85b79af35985437294 | Add Playwright runtime-failure specs | DF-016, DF-004 |
| c9bcf3a932619b0e6c537022c4799224af278d6c | Add ADR 0001 and credential-free demo design | DF-010, DF-018 |

## 3. Dispositions
Per-finding table with classification, resolution and evidence level: `docs/audits/FINDINGS.md`, section "Round 2 update". Summary:
- **New defect fixed (NF-003, P2):** web backup import let a newer imported article `"none"` overwrite a real article. Found by the new shared fixture; failed before the fix; Android already behaved correctly and passes the same fixture.
- **NF-002 resolved:** `npm audit` 3 → 0 (all and prod-only) via in-range lockfile updates of cross-spawn, minimatch, semver, brace-expansion. No overrides or `--force`.
- DF-004: no additional defect found by the new failure-path, retry and erase-vs-save tests.
- DF-012: functional backup test on a device; excluded files were not restored (details below).
- DF-015: infrastructure implemented, no authoritative corpus. DF-019: disclosure added. DF-021/022: partly resolved.
- Open: NF-004 (typed box cleared after a failed translation), NF-005 (one unexplained flaky a11y test), NF-006 (WebKit and visual snapshots environment).
- Unchanged by design: DF-007 contract (non-blank wins), DF-008 default 210,000, DF-002 CSP.

## 4. Commands, versions, results (all EXECUTED unless noted; logs in `docs/audits/round2-artifacts/`)
Environment: Linux 7.0, AMD Ryzen 7 4800H (16 threads), Node v24.22.3, npm 11.19.1, OpenJDK 21.0.13.1, Gradle 9.9.2, Playwright 1.65.1, Chromium 159.0.8154.6, Firefox 159.0, Android emulator `audit_api37` (API 37, x86_64, KVM, google_apis_playstore).

| Check | Command | Exit | Result |
|---|---|---|---|
| Locked install | `npm ci` | 0 | 205 packages |
| Web typecheck | `npm run typecheck` | 0 | clean |
| Web lint | `npm run lint` (`--max-warnings=0`) | 0 | clean |
| Web unit | `npm test` | 0 | 45 files, 645 tests pass, 0 fail, 0 skip |
| Web build | `npm run build` | 0 | succeeded |
| Dependency audit | `npm audit --json`, `--omit=dev --json` | 0 | 0 vulnerabilities (before: 3 / 1) |
| Playwright chromium + firefox-smoke | `CI=1 npx playwright test --project=chromium --project=firefox-smoke` | 0 | 137 passed, 0 failed, 0 flaky, 0 skipped (chromium 128, firefox 9) |
| Playwright without `CI=1` (chromium) | `npx playwright test --project=chromium` | 1 | 100 passed, 24 failed: all `visual-audit.spec.ts` "snapshot doesn't exist" (no baseline PNGs committed; environment, not app). Generated PNGs deleted |
| Playwright webkit-smoke | same, project `webkit-smoke` | 1 | BLOCKED: 5 tests cannot launch, host missing `libevent-2.1-7t64 libavif16 libmanette-0.2-0 gstreamer1.0-libav`; installing needs root, not done. Engine binary downloaded (`playwright install` exit 0) |
| Android JVM | `./gradlew --offline testDebugUnitTest` | 0 | 304 tests, 0 failures, 0 errors, 0 skipped |
| Android lint | `lintDebug lintRelease` | 0 | debug 0 errors / 8 warnings; release 0 errors / 9 warnings |
| Android assemble | `assembleDebug` (unsigned debug) | 0 | built |
| Android instrumentation | `connectedDebugAndroidTest` on API 37 emulator | 0 | 159 tests, 0 failures, 0 errors, 0 skipped (includes new `BackupMergeContractTest`) |
| Repo audit | `python3 tools/audit_repo.py` | 0 | all 5 checks pass |

NOT RUN: signed release/AAB (would use the local `keystore.properties`; left untouched), API 31/35/36 emulators, physical device, Android lint baseline comparison, a separate baseline-revision worktree rebuild (Round 1 recorded 21e230b results: 610 web tests, 304 JVM).
Observed flake: `accessibility.spec.ts` "Study tabs…" failed in 1 of 5 full chromium executions (8/8 isolated repeats and 3 later full runs passed). Cause unknown.

## 5. Runtime verification matrix
| Scenario | Status | Evidence |
|---|---|---|
| Unauthenticated redirect, forged cookie, login, HTTP 429 + Retry-After | PASS | Playwright smoke (chromium) |
| Cold offline reload after one online visit | PASS | chromium; firefox runs `compatibility`/`logout-flow`/`speech-fallback`/`runtime-failures` only, so offline boot on firefox NOT RUN |
| Logout: replay of copied session rejected; failed logout keeps caches; successful logout purges caches and ends all tabs | PASS | `logout-flow.spec.ts` chromium + firefox |
| Device erase racing a write from a second tab | PASS | `logout-flow.spec.ts` chromium + firefox |
| Erase with blocking IndexedDB connection, caches/localStorage failure reporting | PASS (unit) | `erase-device.test.ts` |
| Vault: concurrent creation, lost winner, open failure then retry, null on failure, erase-vs-save race | PASS (unit, fake-indexeddb) | `vault.test.ts`, `erase-device.test.ts` |
| Expired/revoked session then offline→online reconnect; service-worker version update; blocked cache write at the SW level | NOT RUN in a browser (cache write failure of the page-level `caches.open` PASS; SW logic covered by existing `sw.test.ts`, `sw-session-lifecycle.test.ts` unit tests) |
| Redis outage fail-closed | PASS (unit only) | `throttle.test.ts` |
| AI: 401, network failure + recovery, retries bounded, cancellation, malformed/oversized bodies, HTML-like output | PASS (mocked) | `ai-untrusted-content.test.ts`, `runtime-failures.spec.ts`, existing groq tests |
| Microphone permission denial / speech missing | PASS | existing `speech-fallback`, `lifecycle-regressions` specs |
| Translate → save → lookup → library | PASS | existing `learning-flows.spec.ts` |
| Review/grade persistence | PASS | existing `study-gate`/`useStudy` tests (not extended) |
| Export unencrypted → restore twice → one card | PASS | `runtime-failures.spec.ts` (chromium, firefox) |
| Encrypted export/import, wrong passphrase, KDF bounds | PASS (unit) | `backup-kdf-bounds.test.ts`, `audit-hardening-regressions.test.ts` |
| Shared merge fixture (blank/newer/older/article none, repeated import) | PASS web + PASS Android | `backup-merge-contract.test.ts`; `BackupMergeContractTest` |
| Import atomicity, review history, sense identity, idempotence | PASS | existing `backup.test.ts`, `data-integrity.test.ts`, Android `BackupManagerIntegrationTest` (in the 159) |
| Android→web→Android file round trip on real implementations | NOT RUN end to end; web `cross-platform-backup.test.ts` imports fixtures and the shared merge fixture runs on both sides |
| Room migrations | PASS | `AppDatabaseMigrationTest` inside the 159 instrumented tests (API 37 only) |
| Android backup exclusion | PASS (functional, local transport only) | below |
| Process death, widget, TalkBack, real-device accessibility | NOT RUN |
| Automated accessibility (axe) | PASS on the configured routes (chromium); this is not a screen-reader test |

**DF-012 device test.** On the API 37 emulator I installed the debug build, confirmed the runtime paths (`databases/deutschflow_database`, `-shm`, `-wal`, `files/datastore/settings.preferences_pb`), wrote a marker file, ran `bmgr backupnow` with `com.android.localtransport`, ran `pm clear`, then `bmgr restore`. The marker and `GlanceAppWidgetManager-*.preferences_pb` returned; the database and `settings.preferences_pb` did not. Limits: local transport only (not Google's), emulator, device-transfer not exercised, and sidecar necessity not isolated. The emulator transport was switched back afterwards.

## 6. Dependencies, KDF, backup, evaluation
- NF-002 advisory IDs, versions, paths and handling: `FINDINGS.md` (NF-002 row) and `npm-audit-*.json`. Residual: none reported by npm; reachability was never established and is no longer needed.
- Secret scan: no scanning tool installed. Regex search over all 247 commits for common key shapes found only fake `gsk_…` fixtures in three test files; `keystore.properties`, `local.properties` and `web/.env.local` are git-ignored and untracked. This is not a full-history scanner result.
- KDF (DF-008): bounds verified (web tests; Android source). Desktop WebCrypto, Chromium 159, n=12: 210k median 26.6 ms / p95 30.1 ms; 600k median 76.4 ms / p95 84.8 ms. No phone, no Android implementation measurement, so default stays 210,000. Proposal for review: raise to 600,000 only after a p95 ≤ 500 ms measurement on the slowest supported phone; readers already accept 50k–1M.
- Backup scale (Node 24 + fake-indexeddb, not a browser): 10,000 cards + 50,000 review events: 12.2 MiB plaintext JSON, 22.8 MiB encrypted file, encrypted export 472 ms, import 1,129 ms, sampled heap growth about 130 MiB. 1,000 cards: 83 ms / 167 ms / about 20 MiB. Sizes are serialization sizes; heap figures are sampled lower bounds.
- Evaluation: schema v1, runner, scoring and provenance validation exist (`contracts/linguistic-evaluation/`, `web/src/lib/eval/`). 14 seed cases, all `draft`, written by me from standard grammar facts and not human-reviewed; authoritative score is null. No model was called. Human-verified corpus is the next phase.

## 7. Verdicts
- **Android, personal use:** CONDITIONAL GO. JVM 304/304, instrumentation 159/159 on API 37, lint 0 errors, backup exclusion confirmed with the local transport. Conditions: signed-artifact build/upgrade verification and a second API level/physical device are not re-run by me.
- **Web, private BYOK:** CONDITIONAL GO. Unit, build, chromium and firefox E2E pass, audit clean. Conditions: WebKit/Safari unverified, SW update and revoked-session reconnect scenarios not run in a browser, hosted deployment and Redis not exercised.
- **Public beta:** NO-GO on current evidence: shared-password model (no learner isolation), `'unsafe-inline'` CSP, no credential-free demo, no human-verified linguistic evaluation, no screen-reader testing, no real-device mobile KDF/memory measurement, no SBOM/dependency verification.

## 8. Remaining issues (by severity)
1. P1 public: linguistic quality unmeasured; learner isolation absent.
2. P2: mobile KDF/memory benchmarks; WebKit; SW update/revocation browser tests; SBOM and Gradle dependency verification; clears/deletions do not propagate (ADR 0001 awaiting a decision).
3. P3: NF-004, NF-005, NF-006; widget-manager preferences are included in OS backup.

Product decisions requested: ADR 0001 option; whether to build the demo (`DEMO_DESIGN.md`); acceptable KDF latency on the slowest phone. Reviewer questions: is the non-blank-wins merge contract acceptable for release; should `article: "none"` remain a stored value at all; who will verify German ground truth?

## 9. Review artifacts
- Logs (secrets redacted, home path shortened): `docs/audits/round2-artifacts/`.
- Patch: `docs/audits/round2-artifacts/round2.patch` = `git diff --binary 8b956ec3717060d066624a42b9613d925eabc5dc HEAD` (code commits). Full baseline-to-final: `baseline-to-final.patch` = `git diff --binary 21e230b47bb717d9dee2dfea92682cb828665f7c HEAD`. Both exclude the user drafts because they are uncommitted. Regenerate with those commands.
- Source ZIP `deutschflow-source-<sha>.zip` from `git archive HEAD` (tracked files only; no build outputs, caches, signing material or untracked secrets).
- Audit documents: `docs/audits/*.md`, `docs/adr/0001-*.md`.

### END OF HANDOFF
