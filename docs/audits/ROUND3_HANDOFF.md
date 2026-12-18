# Round 3 handoff: release hardening

For independent review. Everything here is either EXECUTED (a command ran and the result is quoted) or says otherwise. Nothing was pushed, deployed or run against production, no paid AI call was made, and `keystore.properties` was never opened.

## Revisions

| | SHA |
| --- | --- |
| Original baseline | `21e230b47bb717d9dee2dfea92682cb828665f7c` |
| Round 3 start | `05a269f195000483fbb5191b6bc42bac542644f9` |
| Last code commit | `37a4692` (see `git log`) |
| Final HEAD | printed in the terminal at the end of the session, not recorded here (a tracked file cannot contain its own commit) |

Protected owner drafts, byte-identical at start and end:
`ANDROID_FINDINGS_REGISTER.md` `4148337b…1b06`, `ANDROID_RELEASE_CHECKLIST.md` `0b27f783…c0ec`, `ANDROID_TEST_MATRIX.md` `4a3539b6…76fa`. They are still modified-and-uncommitted in the working tree, as the owner left them. Four stash entries preserved untouched.

**Process disclosure:** in Round 2 a broad `git add docs` briefly committed those three drafts. I undid it with a soft reset and recommitted only my files; the hashes were verified unchanged. Round 3 used explicit paths only.

## Verification matrix (final tree)

| Check | Result |
| --- | --- |
| `tsc --noEmit`, `eslint --max-warnings=0` | exit 0, exit 0 |
| Vitest | 45 files passed, 1 skipped; 648 tests passed, 1 skipped |
| `npm run build` | exit 0 |
| Playwright chromium, `CI=1` | 134 passed, 5 skipped (opt-in specs: SW update, performance, visual) |
| Playwright chromium + firefox-smoke + webkit-smoke in `mcr.microsoft.com/playwright:v1.65.1-noble`, before the test fixes | 155 passed, 6 failed (all WebKit, test defects, NF-010) |
| Same, after the fixes, `runtime-failures` only on webkit-smoke + firefox-smoke | 18 passed. **The full three-project run was not repeated after the fix.** |
| Opt-in SW update spec, chromium | 10 consecutive runs, 3 of 3 each (reload retried up to 3 times; retries are recorded as annotations) |
| `npm audit`, all and `--omit=dev` | 0 vulnerabilities each |
| `tools/audit_repo.py` | all checks passed |
| Android JVM tests | 315 run, 0 failures |
| Android lint (debug) | 0 errors, 8 warnings |
| Android instrumentation, API 37 (`audit_api37`) | 161 run, 0 failures |
| Android instrumentation, API 31 (disposable `audit_api31_disposable`) | 161 run, 0 failures, 3 skipped (2 need a speech-recognition service the emulator lacks; 1 is the driven round-trip phase) |
| Unsigned release APK and AAB | built from a clean `git archive` copy without signing; APK sha256 starts `326874f30a57…` |
| gitleaks, full history (256 commits) | 3 findings, all false positives: two placeholder keys inside test strings that check redaction, one IDE UUID |

## Priority dispositions

**A. NF-004: DONE.** Web and Android now keep the typed sentence until translation succeeds. The web tests failed on the old code and pass on the new, on Chromium, Firefox and WebKit. On Android only the decision function is tested.

**B: PARTIAL.**
- NF-005 was not reproduced in about 18 full runs plus 160 stress repeats; the cause is unknown and no code was changed. Treat it as an unexplained flake, not a fixed one.
- NF-006: no pixel baselines were ever committed, so pixel comparison is now opt-in. **Nothing verifies visual regression.**
- WebKit/Firefox: native WebKit lacks libraries here. Owner command, not run (needs root): `sudo apt-get install libevent-2.1-7t64 libavif16 libmanette-0.2-0 gstreamer1.0-libav` or `npx playwright install-deps webkit`. The official image works without root and was used.

**C. Service worker: PARTIAL.** New real A-to-B update, interrupted-update and post-logout specs (`sw-update.spec.ts`, opt-in via `DEUTSCHFLOW_SW_UPDATE_DIRS`, needs two builds with different `VERCEL_GIT_COMMIT_SHA`). A negative control (A against A) failed as it should. Finding NF-007: the new worker often stays `waiting`, so the spec does not assert activation timing. A navigation can also be aborted mid-reload during the swap, which the spec tolerates and records. Not done: long-offline expired-session reconnect; cache-write failure injected inside the worker.

**D. Round trip: PARTIAL.** `tools/roundtrip/run.sh` drives an emulator, the real `BackupManager`, the real web importer and exporters. It passed, and the edits are visible in the intermediate files (blank example did not clear Android's; a real article change propagated; the `"none"` sentinel did not erase `die`). Inverse direction and old-version migration archives not run.

**E: PARTIAL.** See matrix. Lint warnings: five dependency-update notices (not applied, no unreviewed upgrades), two unused strings (`library_article_none`, `action_translate`), one launcher-icon shape notice. `minSdk` is 31, so `dataExtractionRules` is the only backup rule that applies; it excludes the database and the settings file from cloud backup and device transfer. The widget's Glance preferences file holds widget IDs only (Round 2 inspection), is not excluded, and no learner data is in it. The backup transport itself was not exercised, so no claim beyond the rules as written. Owner signed-release command (reads the owner's keystore): `./gradlew bundleRelease`.

**F: PARTIAL.** Real Chromium on this development machine (headless, not a phone):

| Cards (3 reviews each) | Archive | Import | Searches | Export | JS heap |
| --- | --- | --- | --- | --- | --- |
| 1,000 | 1.0 MB | 0.43 s | 157, 62, 62, 87 ms | 0.26 s | 58 MB |
| 10,000 | 10.1 MB | 3.4 s | 1,464 (first), 71, 74, 68 ms | 1.9 s | 202 MB |

The first search at 10,000 cards is about 1.5 s; later searches are about 70 ms. KDF: no physical-phone evidence, so **210,000 iterations stay**. `tools/kdf-benchmark/index.html` is the runnable phone benchmark; on this development machine (Node, not a phone) 210,000 took about 31 ms and 600,000 about 84 ms at p95, which says nothing about phones. Not investigated: Gradle dependency verification and SBOM (note that checksum pinning proves integrity, not provenance).

**G: DONE.** Evaluator: a source of "ChatGPT" passed as ground truth for a verified case, and `contains-all` matched fragments inside longer words; both fixed with failing-first tests. Ten more draft cases (24 total) were written by the agent from standard grammar facts and are **unreviewed drafts**, none labelled verified. `node tools/eval/export-review.mjs out.csv` produces a sheet for a German reviewer. Disclosure: web test confirms the statement sits beside the key field and that no request reaches Groq from browsing or saving. Android gained the disclosure (it had none) with a resource test; not seen on a device.

**H. Demo: DEFERRED.** Design in `DEMO_DESIGN.md`. No code. Reason: it needs its own origin, build configuration and a worker scope that cannot collide with production; that is a reviewed change, not a tail-end addition.

## Verdicts

- **Android, personal use: CONDITIONAL GO.** Passes the full device suite on API 31 and 37; open items are unexercised process death, permission denial, and a physical-phone check.
- **Web, private bring-your-own-key use: CONDITIONAL GO.** Tests and audit are clean; conditions are NF-005 unexplained, no visual baselines, and the WebKit/Firefox runs being smoke subsets.
- **Isolated demo: NOT BUILT** (no verdict).
- **Public consumer service: NO-GO.** Unchanged: no accounts, sync or managed AI gateway, the AI evaluation set has no human-verified case, and no physical-phone KDF data exists.

## Review bundle

Created outside tracked source (path printed in the terminal): Round 3 patch from `05a269f` to HEAD, cumulative patch from `21e230b` to HEAD, changed-file list, diff stat, commit log, sanitized logs, a `git archive` ZIP, and `SHA256SUMS`. Upload the patch and this file to ChatGPT.
