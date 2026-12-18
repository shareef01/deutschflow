# Baseline

- Branch `codex/android-audit-candidate`, original SHA `21e230b47bb717d9dee2dfea92682cb828665f7c`.
- Dirty at start: `docs/ANDROID_FINDINGS_REGISTER.md`, `docs/ANDROID_RELEASE_CHECKLIST.md`, `docs/ANDROID_TEST_MATRIX.md` (pre-existing user edits; left uncommitted and untouched).
- Toolchain: Node v24.22.3, npm 11.19.1, OpenJDK 21.0.13.1, Gradle 9.9.2 (wrapper), Linux.
- Layout: `app/` (Kotlin/Compose, Room, minSdk 31), `web/` (Next.js 16, React 19, Dexie), `docs/`, `tools/`, `.github/workflows/build.yml` (SHA-pinned actions, `contents: read`).
- Note: the repository already contains extensive prior Android audit docs (`docs/ANDROID_*`); this mission's DF IDs overlap with but are not the same as the Android register's DF-nn IDs.

## Commands run (all in this session)

| Command | Exit | Result |
|---|---|---|
| `npm run typecheck` (web) | 0 | clean |
| `npm run lint` (web, `--max-warnings=0`) | 0 | clean |
| `npm test` (Vitest), before changes, stale node_modules | 0 | 41 files, 610 tests passed |
| `npm ci` | 0 | node_modules synced to lockfile (see NF-001) |
| `npm test`, after changes, locked deps | 0 | 41 files, 612 passed (610 + 1 vault regression + 1 backup contract test); typecheck and lint re-run clean |
| `npm run build` (web) | 0 | Next production build succeeded |
| `./gradlew --offline testDebugUnitTest` | 0 | 304 tests, 0 failures, 0 errors, 0 skipped (summed from result XML) |
| `npm audit` / `npm audit --omit=dev` | non-zero | see NF-002 |

## Not run (environmental)

- Playwright E2E, accessibility and WebKit/Firefox smoke: browsers not installed (`~/.cache/ms-playwright` absent). Not installed because that is a large external download I did not have authorization for.
- Android instrumentation/emulator: no emulator or device used. Prior results in `docs/ANDROID_TEST_MATRIX.md` are historical and not re-verified.
- Lint/lint-release for Android, secret-scan tooling, SBOM generation: not run. A targeted `git log -S"gsk_"` search found no key-shaped literals outside tests; that is not a full secret scan.
- No live Groq calls, no benchmarks beyond the Node PBKDF2 timing.
