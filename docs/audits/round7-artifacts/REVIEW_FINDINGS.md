# Round 7 findings
| ID | Severity | Evidence | Disposition |
|---|---|---|---|
| R7-001 no re-check between authorisation and mutation (Gradle build gap) | P2 | Round 6 scripts: fake device swapped to gone/offline/not-qemu/other AVD during build, install still performed (suite log, 24+ failures) | Confirmed and fixed (`df_check_target` before every mutation). Residual: serial/AVD labels, ms race; accident prevention only |
| R7-002 symlink parent accepted with trailing slash | P2 | `link/` and `link//` accepted, results written through the link (old suite) | Confirmed and fixed. Policy documented in `df_make_run_dir`; ancestor/temp aliases accepted deliberately |
| R7-003 relative parent resolved after `cd` / RESULTS relative | P3 | old upgrade printed relative RESULTS; roundtrip interprets after `cd "$ROOT"` | Confirmed and fixed (made absolute before any cd) |
| R7-004 weak regression evidence | P3 | 36 assertions, no exit-code-2 check, no identity-change, no relative/TMPDIR cases | Confirmed and fixed: 129 assertions; 46 fail on Round 6 scripts |
| R7-005 overstated claims | P3 | Round 6 addendum text | Corrected in Round 7 addendum |
| R7-006 callers | n/a | grep of tracked tree: no caller passes an output dir | Not reproduced; external callers unverified |
| IR-002 evidence | n/a | test name/comment match assertions | Confirmed accurate; residual risk needs owner acceptance for private use |
| Other found: non-Gradle baseline crashed with rc 127 after uninstalls | P3 | old suite | Fixed: upgrade validates gradlew before any uninstall |
