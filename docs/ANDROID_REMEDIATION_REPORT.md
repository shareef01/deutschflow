# DeutschFlow Android remediation report

**7 December 2026**

## Implemented changes

- **Roleplay and Room (DF-02, DF-03).** Refresh persisted conversation state on entry, including after Settings import or wipe. Keep the composer unavailable during restore. Compact sparse accepted positions transactionally and surface errors before restarting against stale rows. Cancellation still invalidates outstanding provider responses, and a restored final user turn can be retried.
- **Speech (DF-04, DF-05).** Own the recognizer while the support query is pending, release it on exit or early Stop, and apply a ten-second support deadline. Transcript owns and cancels the prerequisite dialect read. The app still selects platform on-device recognition.
- **Credential entry (DF-01).** Keep unsubmitted Groq keys and backup passphrases in transient Compose state with password keyboard hints. Activity recreation clears an unfinished secret draft. Stored keys continue to use Android Keystore.
- **Progress and portable backups (DF-06, DF-10).** Keep review and schedule writes atomic while limiting the stored XP and streak to the portable format. Write JSON null for any review whose linked vocabulary row is absent from the archive, including a locally deleted card. Room schema 22 and portable backup v4 remain readable.
- **Provider and platform feedback (DF-07 to DF-09).** Localize Groq failures using HTTP status and known error codes. Use Retry-After guidance and identify rejected credentials. Check app and channel status before confirming a notification. Save pending word IDs through Activity recreation until Library consumes them.

- **AI provenance and prompt identity (DF-11, DF-12).** Label current AI translations and grammar notes in English and German. History can contain imported records of unknown provenance and keeps its general translation label. Roleplay resolves system prompt instructions from the bundled catalog even when an archive references an unknown scenario.

- **Word detail actions (DF-13).** The footer uses localized text measurements and a wrapping layout. At 200% in German, Edit and Delete each get a full row. At normal text size in English, the controls still share a row. The [Pixel test results](ANDROID_TEST_MATRIX.md#pixel-accessibility-and-notification-follow-up) record the actual layouts.

- **Microphone startup (DF-14).** Transcript, Practice and Roleplay show a cancelable setup state. Listening starts on the recognizer's audio callback, and the same ten-second deadline covers the capability query and engine startup. Canceling setup re-arms the microphone control for a retry.
- **Legacy XP recovery (DF-15).** Android and the PWA export over-limit XP in v5 backups, preserve award IDs and amounts on merge, and keep ordinary backups on v4. New grades preserve an already over-limit total.
- **Roleplay archive compatibility (DF-16).** The PWA accepts Android's explicit null for an untranslated turn and normalizes it to an absent translation.
- **Encrypted backup memory (DF-17).** Export serializes compact JSON and writes the encrypted envelope's Base64 directly to the selected document. Import separates parsing from decryption so the original encoded document can be collected first. Settings surfaces a localized backup error when an archive exhausts device memory.

## Changed files

| Area | Production source |
| --- | --- |
| App entry | MainActivity.kt |
| Persistence | BackupManager.kt, ActivityDao.kt, ActivityEntity.kt, RoleplayDao.kt |
| Services | GroqHelper.kt, SpeechRecognizerHelper.kt, DailyWordNotification.kt |
| Interaction | SettingsScreen.kt, TranscriptScreen.kt, PracticeScreen.kt, RoleplayScreen.kt, VocabularyDetailScreen.kt, RoleplayViewModel.kt, TranscriptViewModel.kt, PracticeViewModel.kt, StudyViewModel.kt |
| Resources and documentation | English and German strings.xml, data extraction rules commentary, README privacy notes and the five requested audit documents |

The Android tests extend the Room backup, Roleplay, Study, Transcript and speech lifecycle integration suites. Groq JVM tests exercise typed status classification and structured model error codes. The old pure support decision test covered a deferred-stop behavior that no longer exists. Real-looper tests now cover the new immediate-stop, timeout, and late-callback behavior.

The patches use the existing Hilt, Room, Compose and WorkManager dependencies. Android and PWA retain the shared fixture and archive contracts. PWA source and release version were outside the remediation changes. See the [test matrix](ANDROID_TEST_MATRIX.md) and [release checklist](ANDROID_RELEASE_CHECKLIST.md) for open verification.
