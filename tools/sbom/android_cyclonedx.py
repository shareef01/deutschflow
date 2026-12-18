#!/usr/bin/env python3
"""CycloneDX 1.5 inventory of the Android release runtime classpath (IR-005).

Source of truth is Gradle's own resolution result for :app releaseRuntimeClasspath, written by
tools/sbom/resolved-artifacts.init.gradle: the exact files the build uses, one entry per resolved
artifact (so a coordinate with several artifacts/variants yields several components), plus the
components that resolved to metadata only. SHA-256 is computed from each resolved file itself.
The application version/id come from the build's own defaultConfig, never from this script.

WHAT THE HASHES ARE: checksums of what Gradle resolved on THIS machine from its cache. They
describe the build's inputs; they are not independent provenance (no signature or source check;
Gradle dependency verification metadata is deliberately not committed). Components with no
artifact file carry no hash. This is an inventory, not a vulnerability assessment: no CVE data
is joined to it (run an SCA scanner against the SBOM for that).

Usage: python3 tools/sbom/android_cyclonedx.py <repo-root> [resolved.json] > out.cdx.json
  (with no resolved.json it runs Gradle offline to produce one)
"""
import datetime, hashlib, json, os, subprocess, sys, tempfile, uuid


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def purl(group, name, version, classifier=None):
    base = f"pkg:maven/{group}/{name}@{version}"
    return base + (f"?classifier={classifier}" if classifier else "")


def build_bom(resolved, hasher=sha256_file, now=None):
    app = resolved["application"]
    components, seen = [], set()
    for a in resolved["artifacts"]:
        if a["kind"] == "project":
            continue  # the application itself
        file_name = a["fileName"]
        group, name, version = a.get("group", ""), a["name"], a.get("version", "")
        ref = f"{group}:{name}:{version}:{file_name}"
        if ref in seen:
            continue
        seen.add(ref)
        comp = {
            "type": "library", "bom-ref": ref, "group": group, "name": name, "version": version, "scope": "required",
            "purl": purl(group, name, version),
            "properties": [{"name": "df:file", "value": file_name}, {"name": "df:variant", "value": a.get("variant", "")}],
        }
        path = a.get("file")
        if path and os.path.isfile(path):
            comp["hashes"] = [{"alg": "SHA-256", "content": hasher(path)}]
        else:
            comp["properties"].append({"name": "df:hash", "value": "unavailable: resolved file not readable"})
        components.append(comp)
    for m in resolved.get("metadataOnly", []):
        ref = f"{m['group']}:{m['name']}:{m['version']}:metadata"
        if ref in seen:
            continue
        seen.add(ref)
        components.append({
            "type": "library", "bom-ref": ref, "group": m["group"], "name": m["name"], "version": m["version"], "scope": "required",
            "purl": purl(m["group"], m["name"], m["version"]),
            "properties": [{"name": "df:artifact", "value": "none (metadata-only component: BOM, platform or relocated POM)"}],
        })
    components.sort(key=lambda c: c["bom-ref"])
    stamp = (now or datetime.datetime.now(datetime.timezone.utc)).isoformat()
    return {
        "bomFormat": "CycloneDX", "specVersion": "1.5", "serialNumber": f"urn:uuid:{uuid.uuid4()}", "version": 1,
        "metadata": {
            "timestamp": stamp,
            "component": {"type": "application", "bom-ref": app["id"], "name": app["id"], "version": app["versionName"],
                          "properties": [{"name": "versionCode", "value": str(app["versionCode"])}]},
            "properties": [
                {"name": "df:scope", "value": resolved.get("configuration", "releaseRuntimeClasspath")},
                {"name": "df:hashes", "value": "SHA-256 of Gradle-resolved files on the generating machine; not independent provenance"},
                {"name": "df:vulnerability-data", "value": "none included"},
            ],
        },
        "components": components,
    }


def validate(bom):
    """Structural checks for what this script promises (not a full CycloneDX schema validation)."""
    assert bom["bomFormat"] == "CycloneDX" and bom["specVersion"] == "1.5"
    refs = set()
    for c in bom["components"]:
        for k in ("type", "bom-ref", "name", "version", "purl"):
            assert c.get(k), f"component missing {k}: {c}"
        assert c["bom-ref"] not in refs, f"duplicate bom-ref {c['bom-ref']}"
        refs.add(c["bom-ref"])
        for h in c.get("hashes", []):
            assert h["alg"] == "SHA-256" and len(h["content"]) == 64
    assert bom["metadata"]["component"]["version"], "application version missing"


def main():
    root = sys.argv[1]
    if len(sys.argv) > 2:
        resolved = json.load(open(sys.argv[2]))
    else:
        with tempfile.TemporaryDirectory() as d:
            out = os.path.join(d, "resolved.json")
            env = dict(os.environ, ANDROID_HOME=os.environ.get("ANDROID_HOME", os.path.expanduser("~/Android/Sdk")))
            subprocess.run(["./gradlew", "--offline", "-I", "tools/sbom/resolved-artifacts.init.gradle", ":app:dfResolvedArtifacts",
                            f"-PdfSbomOut={out}", "-q"], cwd=root, env=env, check=True, stdout=sys.stderr)
            resolved = json.load(open(out))
    bom = build_bom(resolved)
    validate(bom)
    json.dump(bom, sys.stdout, indent=1)
    print()


if __name__ == "__main__":
    main()
