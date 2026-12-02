# DeutschFlow Android implementation log

The working changes start from `c21b34eb5ad9d3b37599f5a2cc56d3faf84d303b`. This log follows the findings in [ANDROID_AUDIT.md](ANDROID_AUDIT.md). Neither client requires a new backup envelope.

| Area | Files | Change and regression coverage |
| --- | --- | --- |
| Renamed cards | `BackupManager.kt`, `VocabularyDao.kt`, `web/src/lib/db/backup.ts`, `BackupManagerIntegrationTest.kt`, `web/tests/audit-hardening-regressions.test.ts`, `docs/BACKUP_FORMAT.md` | Read a lightweight local identity projection on Android and use the existing vocabulary snapshot on the PWA. Resolve a stable UUID before a spelling collision. Preserve the local card ID when applying a newer spelling, and map imported review events to that ID. Roll back conflicting targets and leave existing users' data recoverable. Android integration and web regression cases exercise a spelling correction and repeat import. |
| Review lookup | `AppDatabase.kt`, `Migrations.kt`, `ReviewEventEntity.kt`, Room `21.json`, `AppDatabaseMigrationTest.kt`, `README.md` | Room 20 → 21 creates a non-unique UUID index. The index removes the full-table scan from per-event restore deduplication. Migration validation covers duplicate legacy UUIDs and orphan history. Versions 2–20 retain their explicit migration paths. |
| Backup parser and KDF buffers | `BackupManager.kt`, `BackupCrypto.kt`, `BackupValidationTest.kt`, `docs/BACKUP_FORMAT.md` | Bound parser nesting to 32 containers before Android parses plaintext or decrypted data. Reject nonstandard comment and quote forms that complicate the bound. Limit salt/IV representations before Base64 decoding. Clear temporary derived bytes and the KDF's passphrase copy. Historical v1–v3 library formats and encrypted v1 remain readable. |
| Transport | `AndroidManifest.xml`, `GroqHelper.kt`, `GroqCancellationTest.kt` | Make cleartext and redirect policies explicit. Put the existing bounded retries under one 45-second request deadline and reuse the cancellation disconnect. Test redirect status handling and deadline expiry with a local HTTP fixture using synthetic credentials. |
| Key handling | `PreferenceManager.kt`, `KeystoreCipher.kt`, `docs/SECURITY.md` | Keep current credential state while replacing value-bearing string representations. Compare the legacy entry inside the atomic migration edit. Document hardware backing accurately. Existing encrypted keys retain the same alias and cipher. Recovery on encryption failure still preserves the legacy value. |
| Synthesis | `AndroidManifest.xml`, `TTSHelper.kt`, `values/strings.xml`, `values-de/strings.xml` | Declare package visibility. Keep engine creation lazy and serialize ownership on the main looper. Engine and utterance IDs scope callbacks. Check the focus and queueing results, bound initialization, and display localized failures. Keep offline-first voice selection and disclose the existing network fallback. |
| Recognition | `SpeechRecognizerHelper.kt`, `TranscriptViewModel.kt`, `RoleplayViewModel.kt`, `SpeechResultDeliveryTest.kt`, `SpeechRecognizerHelperSessionTest.kt`, localized strings | Bound the pending queue to 32, wait for the initial consumer, surface a full queue, accept one terminal callback per listener, and stop active TTS before two additional microphone entry points. Tests cover pre-subscription handoff, maximum backlog, later callbacks after a terminal and ordering under contention. |
| Reminders and notification privacy | `DailyWordWorker.kt`, `DailyWordNotification.kt` | Await WorkManager's enqueue result before persisting the zone offset and serialize foreground and worker reschedules. Show generic content where Android requests a redacted notification. Preserve the existing channel, explicit immutable intent and inexact periodic schedule. |
| Study UX and accessibility | `StudyScreen.kt`, `StudyViewModel.kt` | Compose one card face across the existing flip animation, so the hidden answer and hidden audio button leave the tree. Give the flip control a button role. Use one review timestamp for scheduling and history within the transaction. Preserve the current SM-2 behavior and backup format. |
| Debug data protection | `DatabaseModule.kt`, `Migrations.kt` | Remove the debug-only destructive fallback. The debug installation still uses its separate application ID. |
| Tests and evidence | `VocabularyMergeTest.kt`, `ANDROID_AUDIT.md`, `ANDROID_TEST_REPORT.md`, `ANDROID_RELEASE_CHECKLIST.md`, `ANDROID_AI_EVALUATION.md`, `docs/measurements/`, `docs/screenshots/android/audit-2026-12-02/` | Extend existing DAO fakes for the identity projection. Record source and runtime evidence, readiness gaps, and a fixed language evaluation corpus. |

## Compatibility decisions

The Room index requires the normal forward migration on Android. Older APKs cannot open the newer database in place, so rollback requires a compatible backup and a validated recovery path. Dexie remains v11. Backup formats and scheme versions are shared with older clients. Older builds still use their original restore matching behavior when restoring into existing data.

An existing unique spelling key cannot represent arbitrary lexical senses. This pass retains existing sense collisions while preventing UUID duplication caused by restores of renamed cards. A data repair for stores already containing duplicate UUIDs must preserve both rows and their attached history. Removal or rekeying requires a learner-visible recovery rule.

The reminder, audio and backup changes reuse platform libraries and existing application boundaries. No new runtime dependency was introduced.


## Independent vocabulary senses

- Room v22 and Dexie v12 index folded spellings for lookup. Migrations preserve numeric card IDs, schedules and review links. The earliest card retains a repeated valid UUID, and other affected cards receive fresh UUIDs.
- Manual Add creates a separate card and offers an optional article. Edits and Undo retain the card identity. Repeated AI saves can fill in metadata only when the spelling, gloss and article identify a single existing card.
- Both clients write backup v4 and read v1–4. V4 restores links by vocabulary UUID and remaps review references to local numeric IDs. Reviews previously recorded against a combined card stay with that card.
