# DeutschFlow Android engineering audit

**7 December 2026 · Baseline 44c2004472a191d68a98cf97d15a6e35ed4ecfa6**

The Android client has a coherent local-first architecture and an established migration and backup contract. This pass identified defects in Roleplay restoration, speech startup and resource ownership, credential entry, Groq error classification, notification feedback, and backup integrity at the XP limits. See the [findings register](ANDROID_FINDINGS_REGISTER.md#confirmed-defects) for triggering conditions and changes. The [test matrix](ANDROID_TEST_MATRIX.md) records independent release gates. The production-readiness decision is **hold** pending the open candidate checks in the [release checklist](ANDROID_RELEASE_CHECKLIST.md).

No P0 issue was established in this pass. The open release gates include production account behavior, device accessibility, platform coverage and data continuity.

## Repository and architecture

The clean baseline contains one native application module, :app, plus the independent Next.js PWA under web/. Recent changes gated CI by changed paths, published Android 1.2.1, and shipped independent vocabulary senses with schema 22 and portable backup v4. The archived Android audit and [historical test report](ANDROID_TEST_REPORT.md) include upgrade and interoperability tests for the commits identified there.

- MainApp creates the Hilt graph and schedules WorkManager. MainActivity hosts edge-to-edge Compose navigation and accepts a positive vocabulary ID from widget or notification launches. Screen-scoped ViewModels expose StateFlows. They share Room, DataStore and TTS, and each recording ViewModel owns its recognizer. Direct DAO integrations fit the current boundaries. Cross-DAO backup and review transactions are explicit.
- Study, Transcript and Practice preserve some state across saved tab entries. Room restores user records after process death. Study's in-flight deck and reveal state are transient. Transcript saves text before analysis, so a no-key or offline attempt can still appear in History.
- Six Room tables store vocabulary, transcripts, stats, daily activity, the current Roleplay and review events. Explicit migrations cover schemas 2–22. Reviews use archive UUIDs and local numeric card references. Deletion preserves review activity so Undo can restore the link. Android and PWA share German normalization, SRS and backup vectors. NFC and locale-invariant folding cover umlaut variants for search. Vocabulary identity and relaxed speech matching use separate rules to preserve distinct meanings. [Backup format](BACKUP_FORMAT.md)

Android resolves Compose BOM 2026.11.01, Kotlin 2.4.21 with KSP2, Hilt 2.60.1, Room 2.8.5, Navigation Compose, DataStore, WorkManager and Glance from the version catalog. The PWA has its own Next.js, Dexie and WebCrypto boundaries. Network access in Android is the Groq HTTPS client plus Android speech/TTS integrations and user-selected document providers. [Version catalog](../gradle/libs.versions.toml)

## Feature inventory

| Entry point | Source trace and outcomes | Evidence limits |
| --- | --- | --- |
| Transcript, voice and typing | Recording permission → on-device recognizer or typed input → TranscriptViewModel → raw Room row → optional Groq translation, keywords and grammar → History. Translation and word-detail failures have separate result state. | JVM tests for typed input, AI responses and cancellation. Live corpus and physical microphone quality remain open. |
| History | Library History tab → transcript search/filter → persisted translation and grammar → expandable card, speech, copy, delete and Undo. Empty and search-empty states have separate messages. | Source and ViewModel coverage. Full process-death, large-list and assistive-device checks remain open. |
| Vocabulary | Library → search/sort/manual add, word detail, edit, delete/Undo and speech. AI suggestions are saved through explicit actions. DAO preserves separate senses and review identity. Widget and notification open the detail. | German folding, merges and backup contracts have fixtures. Exercise long EN/DE cards across windows and font sizes. |
| Study | Dashboard and flashcards → reveal, grade or Skip → SM-2 schedule, review event and eligible XP in one transaction. Due and extra practice use different award rules. Stats expose goals, streak, mastery and activity. | Shared SRS fixtures and Study ViewModel tests. Long sessions, time-zone changes and process restore remain open. |
| Practice | Reference sentence, TTS, start/stop recognition, recognized-word comparison and feedback. Labels distinguish recognition feedback from pronunciation scoring. | Deterministic feedback tests. Ambient noise, headset routes and actual speech quality remain open. |
| Roleplay | Practice tab → CEFR scenario → typed or recognized turn → bounded Groq chat → local saved conversation, translation and optional speech. Restart and switch use confirmation for a conversation with user messages. | ViewModel and backup coverage. Provider accuracy, long sessions and interruption scenarios require separate verification. |
| Settings | Dialect and CEFR, autoplay, add/remove key, notification test, SAF backup and restore, and a confirmed data wipe. Key storage uses Keystore. Backup merges apply in one Room transaction. | Tests cover synthetic keys, data writes, rollback and import/export. Cloud-provider SAF behavior and document cancellation remain open. |
| Daily word and widget | WorkManager chooses a seeded daily word, refreshes the Glance widget and posts a notification where enabled. Both navigate to Library detail. Empty libraries have fallbacks. | Schedule and launch contracts have tests. Physical lock-screen policy, Doze and time-zone timing require device verification. |

Grammar and writing practice live in Transcript and Roleplay. Playback and shadowing provide listening practice. The CEFR selector records a learner preference for prompts. A lesson catalog, deterministic grammar grader, standalone reading tests, placement exam and acoustic pronunciation assessment are outside the implemented features.

Android now keeps new award writes within the shared archive limits. The PWA still adds awards directly and validates the export against the shared cap. An archive at the limit can therefore be imported on the PWA and exceed the cap on its next review. This is a separate PWA follow-up. [PWA award writes](../web/src/lib/db/repository.ts#L528), [PWA export validation](../web/src/lib/db/backup.ts#L102)

## Security and privacy

| Flow | Data and recipient | Review |
| --- | --- | --- |
| AI analysis and lookup | Groq receives the bearer key and submitted German text or lookup term, with CEFR guidance where set. | Fixed HTTPS endpoint, platform certificate validation and redirects disabled. AI content reaches text rendering and explicitly defined application fields. |
| Roleplay | Groq receives the selected scenario, CEFR context, current turn and a bounded tail of prior messages. | Non-streaming JSON mode, local field and size checks, 45-second deadline, bounded transient-error retries, localized authentication and rate-limit failures. The provider can still perform work after client cancellation. |
| Recognition | Android's selected on-device recognizer receives microphone audio while the feature is active. | DeutschFlow selects on-device recognition explicitly. Model downloads and language support are platform-owned. |
| Playback | Android TTS receives the requested German text. | Offline voices are preferred. Settings discloses that an engine may use its network voice when a local match is unavailable. |
| Backup and surfaces | Explicit SAF export sends the archive to the selected document provider, which can be a cloud service. The launcher widget displays a saved word and translation. Android mediates lock-screen visibility. | Archives omit API credentials. Plain JSON is readable by its holder. Passphrase exports use PBKDF2 and AES-GCM. OS extraction rules exclude settings and the Room database in both channels. |
| Local records | Room and DataStore use the app sandbox. | Credentials are Keystore-encrypted. Study tables rely on platform isolation and device encryption. Hardware backing is device dependent. No analytics, ad SDK, WebView or account sync was found in the Android source. |

The merged manifest has an exported launcher and Glance widget receiver. The launcher routes within the app. Library-managed exported job and RemoteViews services require platform binding permissions, and diagnostic receivers require DUMP. The app requests microphone access in context and notification permission on applicable versions. SAF avoids broad storage grants. Legacy credential migration, task snapshots and provider retention remain privacy considerations. [OWASP MASVS](https://mas.owasp.org/MASVS/03-Using_the_MASVS/), [Android backup security](https://developer.android.com/privacy-and-security/risks/backup-best-practices), [Android Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files)

On 7 December, the OSV batch query returned zero matches for the 116 Maven coordinates in the resolved release lint model. This covers known entries for those coordinates at query time. Build-time tooling, unpublished vulnerabilities and artifact integrity require separate checks. [OSV query API](https://google.github.io/osv.dev/api/)

## Platform, accessibility and performance

Min SDK is 31, target SDK is 37, and compile SDK is 37.1. CI has an Android 31 full instrumentation job and API 35/36 subsets. Android 17 removes the large-screen orientation and resizing opt-out for apps targeting 37. The app uses compact navigation and an expanded rail with adaptive panes. GitHub Releases is the distribution channel. Android's published Play timeline places target-37 enforcement in August 2027 for new apps and updates. [Android 17 behavior changes](https://developer.android.com/about/versions/17/behavior-changes-17), [Android 17 resizability guidance](https://developer.android.com/blog/posts/prepare-your-app-for-the-resizability-and-orientation-changes-in-android-17), [Google Play target requirements](https://developer.android.com/google/play/requirements/target-sdk)

The source review covered tabs, rail and dialogs, the keyboard/input dock, flashcard semantics, voice controls and lazy lists, Settings and backup controls. The static audit checks EN/DE resources, shared palette, and selected contrast pairs. Semantic tree, visual and assistive-technology results are listed in the test matrix. Existing screenshot galleries and screen-reader sampling are historical evidence.

SQL handles dashboard aggregates and daily word lookup, and Room indexes review and vocabulary identity. Large library and history sorting, Room snapshots and JSON import/export remain candidates for profiling because they materialize collections. The archived 10,000-card and 100,000-review measurements provide useful starting loads. Track end-to-end memory, first usable frame, jank and wakeups before changing data access or scheduling. [Historical Android measurements](ANDROID_TEST_REPORT.md#post-release-android-qa)

Local builds use the wrapper-pinned Gradle 9.9.2, AGP 9.5.3, the JDK 21 daemon toolchain and JVM 11 application bytecode. The release and benchmark variants run R8 and resource shrinking. Debug and benchmark use isolated application IDs. CI pins actions by commit and uses its own unsigned release build when signing configuration is absent. Dependency checksums and bit-for-bit independent builds remain open.
