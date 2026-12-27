# DeutschFlow Android test matrix

**7 December 2026 · Baseline 44c2004472a191d68a98cf97d15a6e35ed4ecfa6**

## Build and static checks

| Check | Evidence |
| --- | --- |
| Baseline JVM | 310 tests passed. |
| Baseline debug and test packages | assembleDebug and assembleDebugAndroidTest succeeded. The combined baseline Gradle invocation failed in lint. |
| Baseline lint | Lint analysis threw an internal IntelliJ/Kotlin UAST AsyncExecutionService error during concurrent tasks. The retry used one Gradle worker and in-process Kotlin compilation. |
| Candidate JVM, debug and lint | 304 tests passed after the final source changes. Debug and test APKs built. Debug lint reported 0 errors and 8 warnings for existing tooling/dependency updates, unused strings and icon shape. |
| API 35 isolated instrumentation | The AndroidJUnitRunner reported **OK (152 tests)** in 63.11 seconds on the final source. Both live Groq suites were excluded. The initial candidate run also reported OK (151 tests). The two live recognition tests returned early because this image had no on-device recognizer and the app had no microphone grant. The timed support and early-stop regressions ran with controlled callbacks. The final run also exercised Transcript cancellation during a suspended preferences read, the retained Roleplay restore, and export after XP saturation and card deletion. |
| API 37 isolated smoke | AndroidJUnitRunner reported **OK (6 tests)** in 12.652 seconds. This selection covered platform manifest declarations, support-check timeout and late callback handling, and external word routing. It used the final debug and test packages. |
| Repository static parity | tools/audit_repo.py passed EN/DE key consistency, shared palette, selected WCAG contrast pairs and file hygiene. |
| Release builds and signing | The final source built assembleRelease and bundleRelease, and lintRelease reported 0 errors and 4 warnings. The initial candidate also built assembleBenchmark. The final APK passed APK v2 signature and zipalign checks, and its signer matched the published v1.2.1 APK. The signed bundle passed jarsigner and ZIP integrity checks. Jarsigner reported an untrusted self-signed certificate and lack of timestamp. |
| PWA tests | 609 passed across 41 test files with one Vitest worker, including shared backup, search and SRS behavior. |
| Dependency advisories | OSV Maven batch returned zero matches across the 116 coordinates in the release lint model. |
| Scoped secret patterns | Redacted repository search covered Groq/GitHub/AWS key formats and private-key markers on the tracked baseline. A narrow history pickaxe for the same provider markers and private-key markers returned zero matching commits. Generic secrets and tooling are outside this check. |

## Pixel 7 physical-device retest

The final debug build ran on a physical Pixel 7 with Android 17 (API 37). AndroidJUnitRunner reported **OK (152 tests)** in 71.694 seconds. The selection excluded the two live Groq suites. The existing test package had a different signer, so the runner used a temporary application ID with the same test bytecode and the candidate's debug signer. The release package was outside the test run.

With microphone permission granted to the isolated debug package, the phone reported an available on-device recognition service. The real German recognition session reached the expected no-match result during silence. This exercised microphone startup and terminal callback handling. Transcription accuracy on spoken sentences requires a separate check.

In the isolated app UI, I saved “Fahrrad / bicycle,” revealed the answer and graded it Good. After a process restart, the external word link opened the saved card and the Study dashboard retained 10 XP. A separate pass denied the microphone permission and showed the recovery message. Roleplay showed the account setup guidance with an empty key store. I granted notification permission to the isolated package and sent a Daily Word reminder. Android listed an active notification from that package.

## Pixel accessibility and notification follow-up

- **TalkBack.** A temporary probe kept the native service active while checking the debug build. Android reported touch exploration enabled, and accessibility focus reached Speak, Study and Settings. The probe requested focus through the accessibility API. Gesture traversal, spoken announcements and Switch Access were outside this check. [Android UiAutomation reference](https://developer.android.com/reference/android/app/UiAutomation#FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
- **Notification privacy and blocking.** On the Pixel, the posted Daily Word notification had private visibility and a generic public title with no public message body. Blocking only the debug Daily Word channel in Android Settings caused the app to show “Notifications are turned off.” The probe confirmed that no reminder was active. The actual secured lock-screen rendering remains open.
- **Large text.** The compact German word-detail screen initially split “Bearbeiten” and “Löschen” mid-word at 200%. The patched debug APK stacked both labels on single lines on the Pixel. At 100% in English, Edit and Delete still shared a row. I also reviewed the Study dashboard at 200% in light English and dark German. In German, the XP goal was reachable by scrolling. [German detail at 200%](screenshots/android/audit-2026-12-07/pixel-word-actions-de-200.png), [English detail at 100%](screenshots/android/audit-2026-12-07/pixel-word-actions-en-100.png)
- **Keyboard focus.** Injected Android Tab key events on the Pixel. The word-detail focus highlight moved through Settings, Back to library, Speak, Edit, Delete and then bottom navigation. This sampled keyboard focus order on the patched build.
- **Build checks.** The updated debug APK built, 304 JVM tests passed, and debug lint reported 0 errors and 8 warnings. The physical screen-reader and notification follow-up preceded the footer-only change. The font-scale checks used the updated debug APK.

## Minimum supported Android version

On a fresh, offline Android 12 (API 31) emulator, AndroidJUnitRunner reported **OK (152 tests)** in 48.089 seconds against the debug APK with the word-detail fix. The selection excluded live Groq suites. Two recognizer support-check tests reported assumption skips because that API requires Android 13 or later. I also installed the updated signed, minified APK on the same emulator. Its first cold launch returned Status: ok and MainActivity stayed in the foreground. This was a local run.

## Microphone startup follow-up

The recognizer tests distinguish capability checks, waiting for the engine to become ready, and active listening. They cover canceling before readiness, retrying after cancellation, timing out when readiness never arrives, and ignoring obsolete callbacks. The final API 31 run reported **OK (154 tests)** in 54.316 seconds with the two API-33-specific capability tests assumption-skipped. The live Groq suites were excluded.

The follow-up build ran 304 JVM tests and reported zero debug and release lint errors, with eight debug warnings and four release warnings. The Pixel 7 reached the expected no-match result with the real German on-device recognizer during silence. The startup and cancellation regressions use controlled callbacks.

On the physical Pixel 7 (API 37), two earlier runs failed the error banner test before it could inspect the banner. Android showed that the notification shade owned window focus while the test activity was open. After I closed the shade, the same packages completed with **OK (154 tests)** in 86.585 seconds. The selection excluded the two live Groq suites. I removed the temporary debug and runner packages after the test.

## Legacy XP backup recovery

The physical Pixel 7 (API 37) ran **OK (155 tests)** in 85.723 seconds on the v1.2.2 rehearsal build with the live Groq suites excluded. The new regression imports an over-limit daily XP row twice, preserves the identified award, merges a separate same-day award once, and exports again. The PWA covered the same merge and post-restore review. Its full suite passed **610 tests across 41 files**, and typechecking and lint passed.

The upgraded Android app exported the reproduced v1.2.1 totals as v5 through Settings. The first transfer exposed a PWA validation error for an untranslated Roleplay turn, which Android exports with a null translation. After the fix, the PWA imported the actual Android file twice and re-exported it. Android restored the PWA file through Settings. All six Room tables matched the pre-restore snapshot, including the daily and lifetime XP, the original award UUID, review history, and the Roleplay turn. Grading a second card on the upgraded app saved the review and preserved both over-limit totals and the award UUID.

## Hosted candidate verification

The first candidate dispatch remained queued without jobs. GitHub reported a workflow queueing disruption on 7 December 2026. A fresh dispatch reached the Android matrix, but the API 37 job reported success after a streamed APK installation failed with a broken pipe. Its Gradle report contained zero tests. [GitHub incident report](https://www.githubstatus.com/incidents/53t083fsgv4t) · [First executing candidate run](https://github.com/shareef01/deutschflow/actions/runs/47945323247)

The API 37 job builds the APKs before emulator boot, installs them without streaming, and requires a nonzero successful AndroidJUnitRunner summary. The other emulator jobs validate that their Gradle report contains tests. The API 37 commands passed all four smoke tests on a local Google Play image, and the signed app cold-launched there. The hosted Google Play emulator still lost its package service during installation. The workflow now pairs compile SDK 37.1 with the stable API 37.0 x86_64 AOSP Automated Test Device image. [Hosted Google Play retry](https://github.com/shareef01/deutschflow/actions/runs/47946534802)

On 8 December 2026, all nine hosted jobs passed for `27731bb9dff8c2bb5586bbb7ac5ca7bec9f1728d`. The downloaded API 31 report recorded 158 tests, zero failures, and two skips. The API 35 and 36 reports each recorded four tests and zero failures. The API 37 artifact contains `OK (4 tests)`. The release build, PWA build and tests, and Chromium, WebKit and Firefox jobs also passed. Live Groq service verification remains open. [Passing candidate workflow](https://github.com/shareef01/deutschflow/actions/runs/47947320199)

The signed local APK and AAB embed revision `27731bb9dff8c2bb5586bbb7ac5ca7bec9f1728d`. The APK is version 1.2.2 (10202) for local release rehearsals. APK signature and alignment, signer continuity, and AAB signature and ZIP integrity checks passed. The rebuild used the same dependency declarations as the audit baseline. Independent dependency verification and SBOM provenance remain open.

| Signed local artifact | Size | SHA-256 |
| --- | ---: | --- |
| app-release.apk | 4,449,106 bytes | 018a8ed1cb7e8fdc15884ac1be0a9bfbf215a5503e1e1501afad4f1f44d20a19 |
| app-release.aab | 6,143,209 bytes | 0f36f00dcea44328d00a935d689f8280482348dae5df04b66ef0379eb35dad9e |

## Signed v1.2.1 to v1.2.2 upgrade rehearsal

On an isolated, offline Android 12 emulator, the published v1.2.1 APK matched its release checksum. I restored a synthetic v4 backup with a due card, a transcript, a roleplay turn, review history, and XP at the v4 limits. Grading the card Good on v1.2.1 produced 100,010 daily XP and 10,000,010 lifetime XP, reproducing the over-limit data from the published build.

The audit build used v1.2.2 for this local rehearsal. Android accepted the signed in-place upgrade from code 10201 to 10202 and retained the first-install timestamp. The release signer matched. Synthetic rows across all six Room tables matched before and after the upgrade, including the card schedule, two review events, transcript, roleplay turn, and both XP totals. The vocabulary deep link still opened the card, and the synthetic Keystore key still decrypted with networking disabled.

On the same Android 12 emulator, the rehearsal debug package reported **OK (155 tests)** in 50.448 seconds. The selection excluded the two live Groq suites and skipped two API 33-specific speech tests by assumption. All 304 JVM tests passed.

Debug lint reported zero errors and eight warnings. Release lint reported zero errors and four warnings. The rehearsal APK passed APK v2 signature and alignment checks. The AAB passed JAR signature and ZIP integrity checks with the same self-signed certificate, absent timestamp, and streaming-reader warnings as the prior build.

| Local rehearsal artifact | Size | SHA-256 |
| --- | ---: | --- |
| app-release.apk | 4,449,106 bytes | e7e81cefe3b17695e0374513612d7b5f874a01403e3c5de019e2a30333d52ce1 |
| app-release.aab | 6,143,147 bytes | 8ba4eba8384b090d9a71d08fc0ce9e71bec99b62e8e3413f5c829aa8f9a6dfac |

## Low-memory backup and device privacy follow-up

On 8 December 2026, the signed v1.2.2 rehearsal APK ran on an isolated, offline Android 12 emulator reporting 1.92 GiB RAM and a 192 MiB Java heap growth limit. Settings imported a 20,933,529-byte v4 fixture with 10,000 synthetic cards and 100,000 reviews, then exported it. The 32,402,556-byte plaintext export matched every card schedule and review UUID-to-card link. The timings are from the UI action to observed feedback. The memory figures are sampled process PSS and Dalvik heap allocation from `dumpsys meminfo`.

| Operation on the original candidate | Elapsed | Peak Java heap | Peak PSS |
| --- | ---: | ---: | ---: |
| Plaintext import | 20.8 s | 136 MiB | 270 MiB |
| Plaintext export | 4.3 s | 110 MiB | 229 MiB |

The original encrypted export crashed in Android's AES-GCM provider on an allocation of 32,402,568 bytes. After the fix, the same library exported a 31,283,489-byte encrypted envelope and restored through Settings on the same emulator. The restored database matched the pre-restore snapshot. The PWA decrypted the actual file and verified all card schedules and review links.

| Operation after the encrypted backup fix | Elapsed | Peak Java heap | Peak PSS |
| --- | ---: | ---: | ---: |
| Encrypted export | 7.3 s | 132 MiB | 214 MiB |
| Encrypted restore into the populated library | 16.6 s | 186 MiB | 298 MiB |

The sampled restore peak was within 6 MiB of the Java heap growth limit. A physical low-memory phone and larger realistic archives still require verification.

A 43,203,638-byte encrypted fixture using the older pretty-printed plaintext reached the heap limit after the export fix. Settings showed a memory error and preserved the database. After separating parsing from decryption so the encoded document could be released, the signed build restored that same file in 14.4 s, with a sampled Java heap peak of 166 MiB and PSS peak of 277 MiB. Its logical database dump matched the pre-restore dump. The debug reproduction still reached the heap limit and displayed the memory error. The low-memory emulator passed all 32 targeted backup integration tests with the import change.

The signed APK rebuilt from `21e230b47bb717d9dee2dfea92682cb828665f7c` repeated the legacy restore in 13.9 s with a sampled Java heap peak of 144 MiB and PSS peak of 263 MiB. The database again matched its pre-restore snapshot. The emulator's offline instrumentation run reported **OK (155 tests)** in 50.603 s, with two API-specific assumption skips and the live Groq suites excluded.

- A temporary DocumentsProvider supplied 64 KiB of a backup and then closed the pipe with an I/O error. Settings showed import failure. The database's logical dump matched the pre-test dump and `PRAGMA quick_check` returned `ok`.
- The provider also accepted 64 KiB of an encrypted export before closing its output pipe. Settings showed export failure, and the database dump remained identical.
- For a disjoint 10,000-card and 100,000-review import, I cleared the emulator database's WAL via a checkpoint and stopped the app after the WAL grew to 300,792 bytes. On restart, the original 10,000 cards and 100,000 reviews remained intact, with zero incoming cards and the same logical database digest.
- On the secured emulator, the Daily Word showed its generic title while its synthetic word and translation stayed hidden. The temporary test credential was cleared. Physical lock-screen rendering remains open.
- At 200% font scale, the Transcript and Practice controls were present in English on a compact light layout and an expanded dark layout. This sampled the visible controls and scrollable content regions on the emulator.
- The deployed privacy page was reachable. Its Groq and speech disclosures match the source flows reviewed. Transcript sends the recognized or typed text for AI processing after capture if a key is configured. Android recognition uses the on-device recognizer, while the configured read-aloud engine may require network access. The review used the public page and source inspection. [Published privacy policy](https://deutschflow-iota.vercel.app/privacy)

All nine hosted jobs passed for the encrypted-export fix at `743f063e5c28ca0a3f43c4bae4917097a7a7c164`. The API 31 artifact reported 158 tests with zero failures and two skips. The API 35, 36 and 37 smoke reports each recorded four tests and zero failures. Signed local rehearsal artifacts for this commit passed APK signature and alignment checks and AAB signature and ZIP integrity checks. [Hosted backup-fix run](https://github.com/shareef01/deutschflow/actions/runs/47952530418)

| Signed local rehearsal artifact | Size | SHA-256 |
| --- | ---: | --- |
| app-release.apk | 4,449,670 bytes | a81682423bf80031afcdd2bb55a4988eb5058dcf5eba6d05c33578fbcc26f07a |
| app-release.aab | 6,142,907 bytes | 663d518e96f5c3a1783fcda013b13ce01f00bf4b82e859f972bf6d0058024915 |

The final local rehearsal APK and AAB embed `21e230b47bb717d9dee2dfea92682cb828665f7c`. The APK's v2 signature and alignment passed and its signer matched the published release. The AAB passed signature and ZIP integrity checks. Release lint reported zero errors and four warnings.

All nine hosted jobs passed for the same final revision. The API 31 artifact reported 158 tests, zero failures, and two skips. The API 35, 36 and 37 smoke reports each recorded four tests and zero failures. [Final hosted run](https://github.com/shareef01/deutschflow/actions/runs/47954242224)

| Final signed local rehearsal artifact | Size | SHA-256 |
| --- | ---: | --- |
| app-release.apk | 4,449,670 bytes | eff1bf5a2803605f8651b7036270b49761455b3dea22c6f4f66e396f5896b84e |
| app-release.aab | 6,144,035 bytes | feeacec066bb2a46e6d929c4dbbd112ef553c05fa56802b450f09efe68089f9c |

## Candidate code and device scenarios

| Area | Automated or source evidence | Runtime gate |
| --- | --- | --- |
| Persistence and backups | Room migration, stats, vocabulary and backup integration suites cover transaction rollback, legacy versions, encrypted/plain round trips, schedules, and review associations. The new XP test exercises a grade after source data at the portable limits. | Run a signed upgrade and use a low-memory device with interrupted imports and a cloud document provider. |
| Roleplay | Room/ViewModel regression exercises a stale ViewModel, a new scenario restored with sparse positions and successful retry without turn loss. Existing cases cover cancellation and switching scenes during a reply. | Verify background/process restore, no-key UX, retained tab after Settings import, and live linguistic quality. |
| Speech | Tests drive stop, capability support timeouts, old callbacks, queue delivery and cancellation. | Verify physical recording, model download, permission revocation, noise, silence, Bluetooth routing and audio interruptions. |
| Groq | Synthetic JVM fixtures check parsing, response bounds, timeout, canceled requests, retry and localized status inputs. | No real credential or learner data was used. Live account validity, quality corpus and provider quota remain open. |
| Notifications and links | Source checks app/channel status and retains a pending vocabulary ID. Test suites cover deep routing, platform permissions and scheduling. | Confirm channel suppression, cold link during rotation, physical redaction, DST and Doze. |
| Accessibility and UI | Source audit, contrast checks, semantic contracts and a 200% component font-scale test. | Complete TalkBack, Switch Access, keyboard, 200% whole-app, split-screen and tablet verification in EN/DE and light/dark. |
| Resources and performance | Source trace and prior measured startup/library results documented separately. | Complete current startup/jank, heap, battery and low-memory physical profiling. |

The first isolated API 37 boot stalled during APK setup under host memory pressure. A retry after the builds completed recovered the emulator and ran the signed upgrade below. Current runtime results use only audit-owned emulator state. Prior device and release results are in the [historical report](ANDROID_TEST_REPORT.md).


## Emulator screen evidence

The API 35 AVD was offline for these captures. I reviewed the screenshots for the stated states. The empty Study dashboard kept its controls readable at 200% in both a portrait compact window and a simulated expanded window. No-key Roleplay showed the Settings action and disabled input. A user-initiated microphone permission request displayed Android's prompt, and denial surfaced the in-app recovery message.

- [Transcript fresh launch](screenshots/android/audit-2026-12-07/transcript-portrait-light.png) and [microphone denial](screenshots/android/audit-2026-12-07/microphone-denied.png).
- [Practice](screenshots/android/audit-2026-12-07/practice.png) and [offline Roleplay with no key](screenshots/android/audit-2026-12-07/roleplay-offline-no-key.png).
- [Study empty in light mode](screenshots/android/audit-2026-12-07/study-empty-light.png), [portrait dark at 200%](screenshots/android/audit-2026-12-07/study-dark-font-200.png) and [expanded dark at 200%](screenshots/android/audit-2026-12-07/study-expanded-dark-font-200.png).
- [Unsubmitted masked synthetic key before rotation](screenshots/android/audit-2026-12-07/settings-draft-before-rotation.png) and [empty field after recreation](screenshots/android/audit-2026-12-07/settings-draft-after-rotation.png). The key was never submitted.

The expanded capture uses 1500 × 1050 px at 240 dpi on the AVD. These captures cover the sampled English states. Other languages, dialogs, screen sizes and real assistive technology remain verification gates.

## Signed replacement and startup

The published v1.2.1 APK matched its recorded SHA-256. I installed it on the isolated API 35 AVD, saved the synthetic card “Fahrrad / bicycle,” and graded it Good. I then installed the first signed candidate as an in-place replacement. Android kept the same installation time. The cold word link opened the saved detail, and Study showed one learning card, no reviews due, 10 XP and a one-day streak. Both packages used versionCode 10201. This exercised signed replacement and data continuity. A separately versioned upgrade from the current public v1.2.1 APK remains a future release gate.

- [Retained word and deep link](screenshots/android/audit-2026-12-07/release-replace-word.png).
- [Retained Study progress](screenshots/android/audit-2026-12-07/release-replace-progress.png).

The first signed candidate's three process-cold ActivityManager TotalTime samples were 1,192, 1,176, 1,280 ms, with a median of 1,192 ms. The measurements used am start -S -W on the API 35 emulator during host contention. They measure initial activity display and cannot establish input readiness, warm startup, jank or physical-device performance.


On **API 37**, the published v1.2.0 APK matched its recorded SHA-256. I saved “Apfel / apple” and graded the card Good, then installed the final signed candidate in place. Android reported versionCode 10200 → 10201 and kept the original first-install time. The final minified APK cold-launched to the retained card via its word link. Study showed one learning card, no reviews due, 10 XP, and the one-day streak. This is a versioned package upgrade within Room schema 22. Historical schema transitions are covered by the migration suite.

- [Retained vocabulary on API 37](screenshots/android/audit-2026-12-07/api37-upgrade-word.png).
- [Retained review progress on API 37](screenshots/android/audit-2026-12-07/api37-upgrade-progress.png).

## Original audit artifact identity

| Local artifact | Size | SHA-256 |
| --- | ---: | --- |
| app-release.apk | 4,448,178 bytes | d886b8f81a038d20e5b1971a42071b4de563135ad411fa0e609be5e4154043b2 |
| app-release.aab | 6,132,115 bytes | bcce728fed6477a86cfe9faf5c9271398143f8cc708951d5335ca3a3954d85e0 |

The APK signer certificate SHA-256 is 0199a55d58e59c3a614749286d45b197adc3744d44e8edb02cdfa5e0c99ef548. The final Gradle invocation used one worker with in-process Kotlin compilation and a four-processor JVM limit to keep verification within the host's available memory. All requested tasks in that invocation completed. No lint detectors or tests were disabled to complete the builds. The device test used an explicit no-live-provider selection.

## Artifact identity after the word-detail fix

The signed release APK and AAB rebuilt successfully after the footer change. Release lint reported 0 errors and 4 warnings. The APK passed v2 signature and alignment checks, and its signer matched the original audit artifact. The AAB passed signature and ZIP integrity checks.

| Local artifact | Size | SHA-256 |
| --- | ---: | --- |
| app-release.apk | 4,448,178 bytes | 35aff0be0b90523f5448e9a112061848a9cbfcd7176bfb57f9ffec4aecd83f73 |
| app-release.aab | 6,139,281 bytes | 9db4e98d40e378bc5052e73a1d91bbaf99abc01a10bcdeb9b0f9cd8a4cfd8f1f |

## Artifact identity after the microphone startup fix

The signed APK passed signature and alignment checks with the same release signer. It installed and cold-launched on API 31. The signed AAB passed ZIP integrity and JAR signature verification. `jarsigner` reported the self-signed certificate, absent timestamp, and different signature visibility for streaming JAR readers.

| Local artifact | Size | SHA-256 |
| --- | ---: | --- |
| app-release.apk | 4,449,106 bytes | 324524c0d9281dc112fb153fe249a25e1b9f497f99b7f35678acdbca04d7754c |
| app-release.aab | 6,142,987 bytes | e153a00e85d74bb0dcc4a8f18995b3cf4b72532c5346c70e32d88c4226b377f5 |
