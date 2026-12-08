# DeutschFlow Android release checklist

Android distribution uses GitHub Releases. Follow the existing release format with a signed APK and its SHA-256 checksum. Record the candidate commit and artifact checksum before publication.

## 7 December 2026 candidate gate

The current audit candidate is on **hold**. The checkboxes below this section record earlier release work where marked complete. See the [current test matrix](ANDROID_TEST_MATRIX.md) for candidate evidence and the [findings register](ANDROID_FINDINGS_REGISTER.md#potential-risks-and-open-verification) for outstanding verification.

- [x] Run local JVM tests, API 35 instrumentation and debug/release lint. Build and verify the signed APK and AAB.
- [x] Rehearse a signed v1.2.0 → candidate upgrade on API 37 with a reviewed synthetic card and verify the resulting Library and Study state.
- [x] Run instrumentation and launch the updated minified APK locally on API 31.
- [ ] Re-run hosted candidate CI after the follow-up import memory fix. [All nine jobs passed for the preceding export fix `743f063`](https://github.com/shareef01/deutschflow/actions/runs/47952530418).
- [x] Run a signed in-place upgrade from the published v1.2.1 to a local v1.2.2 rehearsal package. Verify synthetic vocabulary, schedules, transcripts, roleplay, XP and Keystore access after upgrade.
- [x] Run the final offline instrumentation selection and candidate smoke checks on a physical Pixel 7. Check German microphone startup and terminal callback handling.
- [x] On API 31, verify that microphone setup can be canceled and retried, a missing readiness callback times out, and obsolete callbacks cannot restart listening.
- [x] Check sampled TalkBack focus, the reminder’s public payload, blocked-channel feedback, and word details at 200% on the Pixel.
- [ ] Verify spoken recognition quality, Bluetooth routing, audio interruptions, TalkBack gesture traversal and announcements, Switch Access, and secured lock-screen rendering on hardware. Exercise compact and expanded layouts with large text in both themes and locales.
- [ ] Verify Groq account behavior and score the fixed synthetic language corpus with a dedicated test key.
- [x] Profile plaintext and encrypted backups and check read and database-write interruptions on the low-memory Android 12 emulator.
- [ ] Repeat the archive checks on a representative physical low-memory device.
- [ ] Record the commit, APK/AAB verification, signer continuity, SBOM or dependency verification decisions, and release checksum. Obtain owner authorization before publication.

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
- [x] Review the deployed privacy policy against the Android Groq and TTS code paths. Live service verification is tracked separately.
- [ ] Run the fixed German corpus using a dedicated Groq test key and score linguistic correctness against the checklist. Confirm model access, retry/error behavior and learner review before vocabulary persistence.
- [ ] Check current Android dependency advisories and run a full secret scan with redacted output. Decide on checked Gradle dependency verification metadata and SBOM provenance for the release pipeline.

## Candidate build and accessibility

- [x] Run candidate CI on the minimum SDK and intermediate platform levels. All seven jobs passed.
- [x] Add an API 37 smoke entry using the stable x86_64 AOSP Automated Test Device image for API 37.0. The entry installs the 37.1 compile SDK and requires a successful test summary.
- [x] Build minified signed release artifacts, verify their signing fingerprint, and exercise the release-equivalent benchmark package on the Pixel 7.
- [x] Set the Android version to 1.2.0 and verify an in-place upgrade from the published v1.1.0 APK with a synthetic reviewed card.
- [x] Publish [GitHub release v1.2.0](https://github.com/shareef01/deutschflow/releases/tag/v1.2.0) with release notes, signed APK, and SHA-256 checksum.
- [x] Set the Android version to 1.2.1, verify an in-place upgrade from the published v1.2.0 APK, and publish [GitHub release v1.2.1](https://github.com/shareef01/deutschflow/releases/tag/v1.2.1) with release notes, signed APK, and SHA-256 checksum.
- [ ] Verify TalkBack order and announcements, Switch Access, keyboard focus, 200% font scaling, reduced motion, portrait/landscape, and compact/expanded layouts in both locales and themes.
- [ ] Record optimized startup and frame measurements on representative hardware. Confirm the large-data improvements with end-to-end traces, including Android memory pressure and notification scheduling.
- [ ] Attach the candidate evidence and resolve or explicitly accept each remaining P1 item. Publish only after owner authorization.

See [ANDROID_TEST_REPORT.md](ANDROID_TEST_REPORT.md) for checks run during this audit and [ANDROID_AUDIT.md](archive/ANDROID_AUDIT.md) for open risks.
