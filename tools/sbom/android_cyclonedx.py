#!/usr/bin/env python3
"""CycloneDX 1.5 inventory of the Android release runtime classpath.

Method (no network, no plugin): `gradlew :app:dependencies --configuration
releaseRuntimeClasspath` gives the resolved graph; each artifact's sha256 is computed
from the file in the local Gradle cache. LIMITS: this lists what Gradle resolved for
THIS machine's cache, so the hashes are "what I built with", not an independent
statement of what the repository published (that needs Gradle dependency
verification against a trusted source, see docs/audits/ROUND4_HANDOFF.md). Build
tooling (AGP, KSP, compiler plugins) and test dependencies are out of scope.
Usage: python3 tools/sbom/android_cyclonedx.py <repo-root> > out.cdx.json
"""
import hashlib, json, os, re, subprocess, sys, uuid, datetime

root = sys.argv[1]
env = dict(os.environ, ANDROID_HOME=os.environ.get("ANDROID_HOME", os.path.expanduser("~/Android/Sdk")))
out = subprocess.run(["./gradlew", "--offline", ":app:dependencies", "--configuration", "releaseRuntimeClasspath", "-q"],
                     cwd=root, env=env, capture_output=True, text=True, check=True).stdout
coords = {}
for line in out.splitlines():
    m = re.search(r"([A-Za-z0-9_.\-]+):([A-Za-z0-9_.\-]+):([^\s]+?)(?: -> ([^\s]+))?(?: \(\*\)| \(c\))?\s*$", line)
    if not m or "project :" in line:
        continue
    g, a, v, resolved = m.group(1), m.group(2), m.group(3), m.group(4)
    coords[(g, a)] = resolved or v
cache = os.path.expanduser("~/.gradle/caches/modules-2/files-2.1")
components = []
for (g, a), v in sorted(coords.items()):
    base = os.path.join(cache, g, a, v)
    sha = None
    if os.path.isdir(base):
        for d, _, files in os.walk(base):
            for f in files:
                if f.endswith((".aar", ".jar")) and not f.endswith(("-sources.jar", "-javadoc.jar")):
                    sha = hashlib.sha256(open(os.path.join(d, f), "rb").read()).hexdigest()
    comp = {"type": "library", "group": g, "name": a, "version": v, "purl": f"pkg:maven/{g}/{a}@{v}", "scope": "required"}
    if sha:
        comp["hashes"] = [{"alg": "SHA-256", "content": sha}]
    components.append(comp)
print(json.dumps({
    "bomFormat": "CycloneDX", "specVersion": "1.5", "serialNumber": f"urn:uuid:{uuid.uuid4()}", "version": 1,
    "metadata": {"timestamp": datetime.datetime.now(datetime.timezone.utc).isoformat(), "component": {"type": "application", "name": "deutschflow-android", "version": "1.2.1"},
                 "properties": [{"name": "scope", "value": "app releaseRuntimeClasspath, resolved from local Gradle cache"}]},
    "components": components}, indent=1))
