# DeutschFlow Android test report

**Date** 2 December 2026
**Baseline** `c21b34eb5ad9d3b37599f5a2cc56d3faf84d303b`

## Environment

Linux x86_64 on an AMD Ryzen 7 4800H host, JDK 21, Gradle wrapper 9.9.2, Android compile SDK 37.1, target SDK 37 and min SDK 31. PWA checks used Node.js 24.22.3. Local device work uses the Medium Phone Google Play Android 37 x86_64 AVD, running headless with two guest cores and 4 GiB of RAM, 1080 × 2400 at 420 dpi. The Play image raised the RAM allocation to 4 GiB even when started with a smaller value. Local release-equivalent tests use the isolated `.benchmark` package when available. No production device data or service credentials are required by the deterministic suites.

## Baseline checks

| Command or source | Result |
| --- | --- |
| `git status --short --branch`, `git rev-parse HEAD`, history and source inspection | Clean `main` at the SHA above. |
| `./gradlew clean :app:assembleDebug :app:lintDebug :app:testDebugUnitTest :app:assembleBenchmark :app:processReleaseMainManifest` | Clean debug APK assembled, release manifest merged and 303 JVM tests passed across 38 suites. The combined command experienced host memory pressure while lint and R8 were active. The client was stopped after two lint subtasks reported failure and the available baseline artifacts were preserved. |
| Baseline debug APK installation and `am start -W` | Installed and opened Transcript on API 37. A single observed cold launch was 3,817 ms while the host was busy with the baseline build. |
| `python3 tools/audit_repo.py` | Passed 324 Android and 314 PWA localization keys, palette parity and configured contrast pairs. |
| `npm test -- --run` | 607 tests passed across 41 suites. |
| [GitHub Actions baseline run](https://github.com/shareef01/deutschflow/actions/runs/45950109714) | Seven jobs succeeded, including Android lint/release assembly, API 31 full instrumentation, API 35 and 36 platform smoke tests, three-browser coverage and PWA lint/test/build. |

## Candidate checks

| Command or source | Result |
| --- | --- |
| `./gradlew --offline --max-workers=3 :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest :app:processReleaseMainManifest` | Successful in 6m 35s. 309 JVM tests passed across 38 suites, with zero failures or skips. Debug APK 76,283,228 bytes. |
| `./gradlew --offline --max-workers=2 :app:lintDebug` | Successful in 3m 42s. Android Lint reported no issues. |
| `./gradlew --offline --max-workers=2 :app:assembleBenchmark` | Successful in 2m 50s, including benchmark vital lint, R8 and resource shrinking. The APK is 4,397,743 bytes and `apksigner verify` confirmed an APK Signature Scheme v2 signature. This is the isolated, debug-signed, non-debuggable release-equivalent variant. |
| `./gradlew --offline --max-workers=2 :app:assembleRelease :app:bundleRelease` | Successful in 3m 21s, including release vital lint, R8, resource shrinking and signing. |
| Merged release manifest inspection | Verified the TTS service query, explicit cleartext denial and binding permissions on exported library components. |
| `python3 tools/audit_repo.py` | Passed 327 Android and 314 PWA localization keys, palette parity and configured contrast pairs. |
| PWA `npm run lint`, `npm run typecheck`, `npm test -- --run`, `npm run build` | All passed. 608 tests across 41 suites, 13 static pages built. An initial type check exposed a test fixture spreading an `unknown` value. The fixture now uses a typed card and the full sequence passed again. |
| `CI=1 npx playwright test --project=chromium --workers=2 tests/scroll-regions.spec.ts` | 3 passed. The cases import a generated library in the browser, then check mobile and desktop scrolling and word-detail layout. |
| `npm audit --omit=dev` | Registry reported zero production dependency advisories. This check covers the PWA tree. |
| Git history checks | No historical paths matched the expected local signing/developer credential filenames, and a targeted Groq/private-key marker search returned zero matching commits. A dedicated full-history secret scan and Android advisory scan remain release checks. |
| API 37 instrumentation via `adb shell am instrument -w -r` | All 150 named cases reported success across two runs. First run passed 146 and failed four migration cases because the asset merge ran before Room initially generated v21. Rebuilt with the generated schema and confirmed `21.json` in the test APK. All four migration cases passed on the rerun. The emulator shut down during case 64 of that rerun, after 63 successes. No single uninterrupted run of the rebuilt APK is represented by those totals. |

## API 37 installation, migration and visual review

Installed the original v20 debug APK with an isolated synthetic database. Replaced that APK in place with the candidate. SQLite subsequently reported schema 21, the new index, three vocabulary rows, one transcript and one review. The review retained its original vocabulary ID and `GOOD` rating. The test did not use an existing learner library.

Captured and visually checked 20 screenshots in the `audit-2026-12-02` Android audit gallery (later pruned from the repo after being superseded by `v1.2.1` captures). The set covers Transcript, Library, History, Word Details, Study Dashboard, both flashcard faces, Practice, Roleplay and Settings in light and dark themes. It uses synthetic data and a no-key Roleplay state. UI Automator exposed only the visible flashcard face in each theme. The front included the playback control and the back excluded it. The system TTS logs showed a successful bind to the installed engine. Headless emulator output cannot establish audible playback quality.

Installed the R8-minified benchmark APK on a fresh API 37 emulator. The app opened Transcript, saved `Fahrrad` from the manual entry dialog, displayed its answer in Study, accepted a Good review and reached the completion screen. Practice, the no-key Roleplay state and Settings opened afterward. This exercised release-equivalent resources, navigation and Room writes. The signed release package was built separately.

The screenshot set demonstrates the compact portrait layout at regular font scale. It does not establish tablet, foldable, 200% full-app, keyboard navigation or screen-reader behavior.

## Storage measurement

The host-only SQL probe instantiated the actual Room v20 DDL and indexes in SQLite 3.46.1 in memory. It seeded 10,000 synthetic vocabulary records and 100,000 review events, then ran 25 warm samples per query. The same prototype database was then given the migration's non-unique UUID index. The test included SQLite execution and Python row materialization. It excluded Room, Android UI, disk and archive serialization.

| Query | Median | p95 | Evidence |
| --- | ---: | ---: | --- |
| Read all vocabulary in timestamp order | 28.821 ms | 33.276 ms | Timestamp index scan, 10,000 materialized rows |
| Latest eligible review for one card | 0.007 ms | 0.037 ms | Vocabulary ID index lookup |
| Look up a late review UUID in v20 | 6.999 ms | 8.798 ms | Full review table scan |
| Look up that UUID with the v21 index | 0.005 ms | 0.039 ms | Review UUID index lookup |

The measurements justify the UUID index and do not establish end-to-end backup throughput. No pagination or Compose optimization was justified by this isolated test. Raw query plans and timing summaries are in [android-sqlite-2026-12-02.json](archive/measurements/android-sqlite-2026-12-02.json).

## Emulator startup

Ran `tools/measure_android_startup.py --serial emulator-5560 --runs 5` for each installed variant. ActivityManager reported the following process-cold initial-display times. Both packages used the fresh, isolated API 37 emulator. The optimized package ran first. These times include emulator scheduling and measure initial display. They cannot establish physical-device performance or time to full usability.

| Variant | Samples (ms) | Median |
| --- | --- | ---: |
| R8 and resource-shrunk benchmark | 2,595 · 2,830 · 3,498 · 2,569 · 2,622 | 2,622 ms |
| Debug | 4,442 · 3,470 · 3,528 · 2,886 · 2,928 | 3,470 ms |

Raw samples are in [optimized startup](archive/measurements/android-startup-optimized-2026-12-02.json) and [debug startup](archive/measurements/android-startup-debug-2026-12-02.json). Warm launch, frame timing, energy, peak heap and end-to-end backup throughput were not measured in this audit.

## Release artifacts

| Artifact | Size | SHA-256 |
| --- | ---: | --- |
| `app/build/outputs/apk/release/app-release.apk` | 4,397,703 bytes | `0a1080fea84eb29c00680c8ff4be51311ee0b76c5d6e31c5edd011370f5b5ad4` |
| `app/build/outputs/bundle/release/app-release.aab` | 6,074,512 bytes | `d6d5fb3157c42c6d9afe55dd1d6e4c63439569850513d691ba11c561cb346ea3` |

`apksigner verify` accepted the APK's v2 signature. `jarsigner -verify` reported `jar verified` for the bundle. It also reported the self-signed certificate, absent timestamp and different streaming-versus-random-access JAR diagnostics. The APK and AAB signer fingerprints match. Bundletool 1.18.3 successfully validated the bundle, and `unzip -tq` found no compressed-data errors. [Android command-line build and signing documentation](https://developer.android.com/build/building-cmdline)

## External checks

The request deadline, redirects and response reads can be tested using local fixtures. Provider-side quota consumption, acknowledgment of canceled inference, account model availability and the evaluation corpus require a dedicated Groq test key. The current public catalog lists the configured model. [Groq model documentation](https://console.groq.com/docs/model/openai/gpt-oss-120b)

Physical-device checks remain necessary for hardware backing, alternate audio engines, secure lock-screen and widget visibility, battery and Doze, real speech accuracy and large-library memory pressure. Device-specific font, TalkBack and Switch Access results are separate from parity and contrast checks.

## Independent vocabulary senses and physical-device upgrade

All seven [candidate CI jobs](https://github.com/shareef01/deutschflow/actions/runs/46983848385) passed at `eb5e46ef32f3a3058deca86456e87eb0eb54426d`. The [first CI run](https://github.com/shareef01/deutschflow/actions/runs/46781576412) passed six jobs and reported two API 31 test failures. The historical NOCASE test now checks the schema where that constraint was active. The encrypted backup regression now seeds complete study schedules.

- **Android**. All 310 JVM tests passed. The [candidate API 31 run](https://github.com/shareef01/deutschflow/actions/runs/46983848385) passed all 151 instrumentation tests. API 35 and 36 platform smoke tests also passed.
- **PWA**. Candidate CI passed lint, TypeScript, unit tests, production build, and the Chromium, WebKit and Firefox jobs. A local run passed 609 tests across 41 suites. An additional local interoperability test used an archive produced by the phone.
- **Signed build**. `assembleRelease`, `bundleRelease` and `assembleBenchmark` succeeded with minification and resource shrinking. Android `apksigner` verified the APK and `jarsigner` verified the AAB signature. Both release artifacts use the same signing certificate, which matches the production APK installed on the test phone. The APK from the [current GitHub v1.1.0 release](https://github.com/shareef01/deutschflow/releases/tag/v1.1.0) also passed its published checksum and has the same signing certificate as the candidate.
- **Physical Pixel 7, API 37**. Used the isolated, debug-signed, minified benchmark package with synthetic data. Saved and reviewed `Bank` (bench) on Room v21. Replaced the APK in place with the Room v22 candidate. Exported before and after the install and verified equality of the existing vocabulary row and review event, including their UUIDs, schedule, and numeric link.
- **Android → PWA → Android**. Imported the phone’s v3 export into the PWA, added and reviewed a second `Bank` meaning, exported v4, and restored it on the phone. Exporting again showed both card UUIDs, independent schedules, and the two correctly linked reviews. On the phone, manual Add created a third sense, Edit changed its spelling to `Sandbank`, and Delete → Undo restored the reviewed financial sense. A final export verified that both earlier review events and their card links were identical to the pre-edit export.
- **Device limits**. The app successfully bound to the phone’s TTS engine after an explicit playback action. Audible quality, microphone recognition, TalkBack and lock-screen notification behavior remain unverified. The production package on the phone was left in place. The candidate still uses versionCode 10100. Assign a new version for the next GitHub tag and repeat the in-place test using the current GitHub release APK and the final signed APK.

| Signed artifact | Bytes | SHA-256 |
| --- | ---: | --- |
| Release APK | 4,415,139 | `f6bd64a658cdd68de91628626e515be3e788bdb04c0d52bade022d2dbe816a4b` |
| Release AAB | 6,080,712 | `88f9cdd650569b473829175e1397ba9e9bb8dc759cffbbcad943dae4be55927c` |

## GitHub release v1.2.0

[DeutschFlow v1.2.0](https://github.com/shareef01/deutschflow/releases/tag/v1.2.0) points to `b11262b9d92ae1efbefa990b11ef0f525278a58b`. [All seven CI jobs](https://github.com/shareef01/deutschflow/actions/runs/46987755525) passed for that commit.

Verified the published v1.1.0 APK against its checksum and installed it in an isolated API 37 emulator. Imported a synthetic reviewed card and exported its v3 archive. Installed the release-signed v1.2.0 APK in place, kept the original install timestamp and exported v4. The card UUID, schedule, complete review event and review link matched. The v4 archive also included the expected last-study time from the review event. The GitHub APK SHA-256 is `679861f9cde9894f35a3430d657ffc5d969650bf929cbeacc1e823a2ee78e565`.

## Post-release Android QA

The [post-merge build](https://github.com/shareef01/deutschflow/actions/runs/46990177365) passed all seven jobs for `d70cdb9e4c8a87e64213fa4684618593da4a168b`.

- **Pixel 7, API 37**. In the isolated benchmark app, denying microphone permission displayed the in-app recovery message. A temporary instrumentation probe queried Android’s on-device recognizer without recording audio. It returned German (Germany) `de-DE` as installed. Tapping Speak requested audio focus and created a Google TTS speech playback track. In a follow-up probe, Android’s installed offline TTS voice generated PCM for four synthetic German sentences. The on-device `de-DE` recognizer received that PCM directly through a file descriptor and returned all four sentences word for word after normalizing punctuation and case. The test app had microphone permission denied. This measures the platform engine’s response to synthetic speech. Live microphone accuracy and audible playback quality still require a human check.
- **TalkBack on Pixel 7**. Verified that the TalkBack service was running and touch exploration was enabled. Instrumentation kept the service active and confirmed accessibility focus on the library’s Speak control and Study tab. Android’s virtual touchscreen then moved actual TalkBack focus forward and backward across Library cards, Speak and More actions. On the flashcard front, focus exposed Speak and the instruction to reveal the answer. After flipping, focus reached the English translation and then Again, Hard, Good, Easy and Skip in order. The temporary test app was removed and the phone’s accessibility and microphone settings were restored. Spoken announcements, other screens, and Switch Access still need verification. [Android input test interface](https://android.googlesource.com/platform/frameworks/base/%2Bshow/41e385456d614ee0f80d756cebe7cbbffd1d3980/cmds/uinput/README.md)
- **Lock-screen notification, API 37 emulator**. The released APK posted a test notification with Android’s sensitive-content setting enabled. The secure lock screen displayed only the generic “Daily German Word” title. After unlocking, the shade displayed the synthetic German word and its translation. Physical lock-screen and manufacturer-specific behavior remain open.
- **Large-library backup, API 37 emulator**. The released APK imported 10,000 synthetic cards and 100,000 review events from a 23,028,008-byte v4 archive in approximately 16.3 seconds. Export produced 32,357,056 bytes in approximately 3.1 seconds. Sampled process PSS peaked at 295 MiB during the import observation window and 151 MiB during the export observation window. The export preserved every card schedule and review UUID-to-card link. Force-stopping a second import six seconds after file selection left the original 10,000 cards and 100,000 linked reviews intact on re-export. The exact interruption phase was unobserved. These are single-run emulator measurements with roughly 3.8 GiB of guest RAM and leave low-memory physical-device and peak Java heap measurements open.

## GitHub release v1.2.1

[DeutschFlow v1.2.1](https://github.com/shareef01/deutschflow/releases/tag/v1.2.1) points to `eaf5d6ba2d83f2368d947ac1aa04c2a0f8be937d` (built on [PR #119](https://github.com/shareef01/deutschflow/pull/119), where all 9 CI checks passed).

Verified the published v1.2.0 APK against its SHA-256 checksum (`679861f9cde9894f35a3430d657ffc5d969650bf929cbeacc1e823a2ee78e565`) and installed it in an isolated API 37 emulator. Imported a synthetic v4 archive containing 3 vocabulary cards (including two distinct senses of `Bank`), 1 transcript, 10 XP, a 1-day streak, and a 2-turn Bakery Roleplay conversation. Verified the release-signed v1.2.1 APK signing certificate matches v1.2.0 (`CN=DeutschFlow GitHub Release`, SHA-256 `0199a55d58e59c3a614749286d45b197adc3744d44e8edb02cdfa5e0c99ef548`) and installed it in place (`versionCode=10201`, `versionName=1.2.1`). Confirmed `firstInstallTime` remained unchanged and that all Library cards, the saved Roleplay conversation, and Settings stats survived intact. The GitHub APK size is 4,446,398 bytes and its SHA-256 is `e65d5964a1e1f9de53c147fd1e0fa3f12db8a94a3c64485d8b29dd6c5be2a3f9`.
