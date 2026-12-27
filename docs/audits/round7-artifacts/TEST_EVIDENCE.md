# Test evidence (current unless marked)
- `bash -n` tools/lib/adb-guard.sh, upgrade/run.sh, roundtrip/run.sh, tests/test-adb-guard.sh: OK. `shellcheck -x -S warning` on all four: clean. `git diff --check`: clean.
- `tools/tests/test-adb-guard.sh` (fake adb/gradlew/npx, `env -i`, non-root uid 1000, ext filesystem honours modes): **154 passed, 0 failed, 0 skipped** (129 first Round 7 commit, 140 after acceptance pass 1, 154 after FA-001..003). Negative controls: old preflight 8 failures, harness overwriting a parent file 6 failures (negcontrol-*.txt) (log: shell-suite-against-round7.txt).
- Same suite against the Round 6 scripts: **83 passed, 46 failed** (shell-suite-against-round6-scripts.txt).
- Mocked harness logic only; no Android/web data-integrity claim. Non-root, so the non-writable-parent case actually ran (it would be reported SKIP under root).
- Real emulator harness runs: NOT RUN (no emulator attached; none started). Browser tests: not re-run (no service-worker change). Round 5/6 matrix results are historical.
- NF-017 unresolved. Protected drafts unchanged; 4 stashes unchanged.
