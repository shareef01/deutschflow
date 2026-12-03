# DeutschFlow Android release checklist

Android distribution uses GitHub Releases. Follow the existing release format with a signed APK and its SHA-256 checksum. Record the candidate commit and artifact checksum before publication.

## Data and learning

[Post-release Android QA results](ANDROID_TEST_REPORT.md#post-release-android-qa) cover a Pixel 7 synthetic offline speech round trip and TalkBack traversal in Library and Study, emulator lock-screen redaction, and a 10,000-card backup including interrupted restore. Physical-device coverage and the unverified cases below remain open.

- [x] Run the historical migration suite, including 20 → 21 and 21 → 22. Rehearse a signed, minified v21 → v22 upgrade on a physical phone using the isolated benchmark package.
- [ ] Rehearse restore and export in both directions with Android and PWA v1–v3 fixtures, a renamed card, review history, conflicting spellings, and an encrypted envelope. Confirm the rollback outcome for conflicting imports.
- [x] Repair duplicate vocabulary UUIDs during migration and preserve the cards, schedules, and review links.
- [x] Implement independent lexical senses in Android and the PWA, including identical spellings and articles. Keep existing review history with the original card.
- [x] Verify manual Add, Edit, Undo and a cross-client v4 backup restore on the isolated physical Android upgrade.
- [ ] Run the large-library import/export check on a low-memory Android phone and record peak heap and elapsed time. Include interruptions during read and transaction.
- [ ] Verify review behavior through clock and zone changes and process death. Track persisted submission IDs if the product needs idempotency across independent sessions.

## Privacy and platform

- [ ] On physical Android 31 and 37 devices, verify installed German speech models, permission denial and recovery, transcription without network, TTS unavailable and fallback flows, Bluetooth routing and audio interruptions.
- [ ] Verify lock-screen notification redaction, widget visibility, deep links, notification permission and reminders through DST, time-zone changes and Doze.
- [ ] Review the public privacy policy against actual Groq and TTS transfers. Test private-session UX and retention separately if adopted.
- [ ] Run the fixed German corpus using a dedicated Groq test key and score linguistic correctness against the checklist. Confirm model access, retry/error behavior and learner review before vocabulary persistence.
- [ ] Check current Android dependency advisories and run a full secret scan with redacted output. Decide on checked Gradle dependency verification metadata and SBOM provenance for the release pipeline.

## Candidate build and accessibility

- [x] Run candidate CI on the minimum SDK and intermediate platform levels. All seven jobs passed.
- [ ] Add API 37 to the recurring CI smoke matrix after verifying the runner image.
- [x] Build minified signed release artifacts, verify their signing fingerprint, and exercise the release-equivalent benchmark package on the Pixel 7.
- [x] Set the Android version to 1.2.0 and verify an in-place upgrade from the published v1.1.0 APK with a synthetic reviewed card.
- [x] Publish [GitHub release v1.2.0](https://github.com/shareef01/deutschflow/releases/tag/v1.2.0) with release notes, signed APK, and SHA-256 checksum.
- [x] Set the Android version to 1.2.1, verify an in-place upgrade from the published v1.2.0 APK, and publish [GitHub release v1.2.1](https://github.com/shareef01/deutschflow/releases/tag/v1.2.1) with release notes, signed APK, and SHA-256 checksum.
- [ ] Verify TalkBack order and announcements, Switch Access, keyboard focus, 200% font scaling, reduced motion, portrait/landscape, and compact/expanded layouts in both locales and themes.
- [ ] Record optimized startup and frame measurements on representative hardware. Confirm the large-data improvements with end-to-end traces, including Android memory pressure and notification scheduling.
- [ ] Attach the candidate evidence and resolve or explicitly accept each remaining P1 item. Publish only after owner authorization.

See [ANDROID_TEST_REPORT.md](ANDROID_TEST_REPORT.md) for checks run during this audit and [ANDROID_AUDIT.md](archive/ANDROID_AUDIT.md) for open risks.
