# DeutschFlow

**Speak or type German, understand it, and keep the words worth keeping.** A local-first German learning app with a native Android client and an installable Next.js PWA.

[![Build](https://github.com/shareef01/deutschflow/actions/workflows/build.yml/badge.svg)](https://github.com/shareef01/deutschflow/actions/workflows/build.yml)
[![Release](https://img.shields.io/github/v/release/shareef01/deutschflow?label=Android%20APK&color=0b62c4)](https://github.com/shareef01/deutschflow/releases/latest)
![Android 12+](https://img.shields.io/badge/Android-12%2B-3DDC84?logo=android&logoColor=white)
![Next.js PWA](https://img.shields.io/badge/Web-Next.js%20PWA-0b62c4?logo=next.js&logoColor=white)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

<p align="center">
  <img src="docs/screenshots/portfolio/transcript-result-desktop-dark.png" width="580" alt="DeutschFlow web: German transcript, translation, key vocabulary, and grammar spotlight" />
  &nbsp;
  <img src="docs/screenshots/android/v1.2.1-transcript.png" width="165" alt="DeutschFlow Android v1.2.1: Transcript screen" />
</p>

## Highlights

- **Transcribe & analyze:** Speak (`de-DE`, `de-AT`, `de-CH`) or type German to get translations, grammar spotlights, and tappable word cards (article, plural, forms, example, pronunciation).
- **Spaced repetition & library:** Save independent meanings per word and review with SM-2 flashcards, interval previews, XP, streaks, and a 12-week activity heatmap.
- **Practice & roleplay:** Listen-and-repeat shadowing (honest word-recognition feedback, not a fake accent score) and CEFR-tuned AI roleplay scenarios by voice or text.
- **Local-first & portable:** Learning records are stored locally, with no analytics or ads. Both clients share one v4 backup format (plain JSON or passphrase-encrypted) and encrypt your Groq API key at rest (Android Keystore / WebCrypto AES-GCM).

## Screenshots

<p align="center">
  <img src="docs/screenshots/android/v1.2.1-library.png" width="175" alt="Android Library" />
  <img src="docs/screenshots/android/v1.2.1-word-detail.png" width="175" alt="Android Word Detail" />
  <img src="docs/screenshots/android/v1.2.1-study.png" width="175" alt="Android Study Dashboard" />
  <img src="docs/screenshots/android/v1.2.1-roleplay.png" width="175" alt="Android Roleplay" />
</p>

## Install & Run

### Android (12+ / API 31+)

**Install from GitHub Releases:** Download the signed `deutschflow-v*.apk` and `.sha256` checksum from the [latest release](https://github.com/shareef01/deutschflow/releases/latest). Opening a newer APK over an existing GitHub release upgrades in place and preserves your data.

**Build from source** (JDK 21, Android SDK Platform 37.1):

```bash
./gradlew assembleDebug               # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest lintDebug
./gradlew connectedDebugAndroidTest   # API 31+ device or emulator
```

### Web PWA (Node.js 22.13+ or 24+)

```bash
cd web
npm ci
cp .env.example .env.local            # set SITE_PASSWORD and SESSION_SECRET
npm run dev                           # http://localhost:3000
```

Run checks with `npm run lint && npm run typecheck && npm test` and Playwright E2E/accessibility suites with `npm run test:e2e`. Add a [Groq API key](https://console.groq.com/) in **Settings** on either client to enable AI translations, word lookup, and roleplay.

## Project Layout

```text
app/    Native Android client (Kotlin, Jetpack Compose, Hilt, Room v22, on-device speech, Glance widget)
web/    Next.js 16 / React 19 / Tailwind CSS 4 PWA (Dexie v12, WebCrypto, Playwright + axe-core tests)
docs/   Design system, security model, backup spec, engineering case study, and audit reports
tools/  Repo checks: string parity, Kotlin↔CSS palette parity, and WCAG AA contrast
```

## Privacy, Portability & Verification

- **On-device storage:** Room on Android and IndexedDB on web. Android excludes learning data and settings from OS backup and device transfer. Groq receives submitted text and the relevant conversation context for AI features, using your own key. Android playback prefers offline voices and may use a network voice exposed by the device’s TTS engine.
- **Cross-client backups:** Export/import plain or AES-GCM passphrase-encrypted archives between Android and web without API keys; see [`docs/BACKUP_FORMAT.md`](docs/BACKUP_FORMAT.md).
- **CI:** [GitHub Actions](.github/workflows/build.yml) runs `python3 tools/audit_repo.py`, Android unit/lint/release/instrumented checks (API 31, 35, 36), and web lint/typecheck/unit/Playwright/axe-core suites.

Further reading: [Android audit](docs/ANDROID_AUDIT_REPORT.md) · [Design system](docs/DESIGN_SYSTEM.md) · [Security](docs/SECURITY.md) · [Case study](docs/portfolio-case-study.md)

## License

[MIT](LICENSE)
