# SBOM commands

Web runtime (npm, CycloneDX 1.5, production dependencies only):

```bash
cd web && npm ci && npm sbom --sbom-format cyclonedx --omit=dev --sbom-type application > ../sbom-web-runtime.cdx.json
```

Android release runtime classpath (Gradle's resolved artifacts; needs the Gradle cache populated, runs offline):

```bash
python3 tools/sbom/android_cyclonedx.py "$PWD" > sbom-android-release-runtime.cdx.json
python3 tools/sbom/test_android_cyclonedx.py   # generator self-test, no Gradle
```

Limits, stated once: hashes are SHA-256 of the files Gradle resolved on the generating machine, i.e. a record
of build inputs, not independent provenance (no signature or upstream-checksum verification; Gradle dependency
verification metadata is intentionally not committed because trust-on-first-use hashes would be presented as more
than they are). Components that resolved to metadata only (BOMs, platforms) have no hash and say so. The SBOMs
contain no vulnerability data: `npm audit` covers the web lockfile only (0 findings at the Round 5 tree); nothing
equivalent was run for Android dependencies, so absence of Android advisories is not established.
