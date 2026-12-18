import os, sys, tempfile, unittest
sys.path.insert(0, os.path.dirname(__file__))
import android_cyclonedx as g


class BomTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp()
        self.jar, self.aar = os.path.join(self.dir, "core-1.0.jar"), os.path.join(self.dir, "core-1.0.aar")
        open(self.jar, "wb").write(b"jar-bytes"); open(self.aar, "wb").write(b"aar-bytes")

    def resolved(self):
        return {"application": {"id": "x.app", "versionName": "9.8.7", "versionCode": 90807},
                "artifacts": [
                    {"kind": "module", "group": "g", "name": "core", "version": "1.0", "file": self.jar, "fileName": "core-1.0.jar", "variant": "jar"},
                    {"kind": "module", "group": "g", "name": "core", "version": "1.0", "file": self.aar, "fileName": "core-1.0.aar", "variant": "aar"},
                    {"kind": "module", "group": "g", "name": "gone", "version": "2", "file": "/nonexistent/x.jar", "fileName": "x.jar", "variant": "jar"},
                    {"kind": "project", "name": ":app", "file": "", "fileName": "app", "variant": ""}],
                "metadataOnly": [{"group": "g", "name": "bom", "version": "3"}]}

    def test_multi_artifact_coordinate_keeps_each_artifact_and_its_own_hash(self):
        bom = g.build_bom(self.resolved()); g.validate(bom)
        core = [c for c in bom["components"] if c["name"] == "core"]
        self.assertEqual(2, len(core))
        self.assertEqual(2, len({c["hashes"][0]["content"] for c in core}))
        import hashlib
        by_file = {next(p["value"] for p in c["properties"] if p["name"] == "df:file"): c["hashes"][0]["content"] for c in core}
        self.assertEqual(hashlib.sha256(b"jar-bytes").hexdigest(), by_file["core-1.0.jar"])
        self.assertEqual(hashlib.sha256(b"aar-bytes").hexdigest(), by_file["core-1.0.aar"])

    def test_metadata_only_and_unreadable_files_carry_no_hash(self):
        bom = g.build_bom(self.resolved())
        meta = next(c for c in bom["components"] if c["name"] == "bom")
        self.assertNotIn("hashes", meta)
        self.assertTrue(any(p["name"] == "df:artifact" for p in meta["properties"]))
        gone = next(c for c in bom["components"] if c["name"] == "gone")
        self.assertNotIn("hashes", gone)

    def test_application_version_comes_from_the_build_and_the_project_is_not_a_library(self):
        bom = g.build_bom(self.resolved())
        self.assertEqual("9.8.7", bom["metadata"]["component"]["version"])
        self.assertFalse(any(c["name"] == ":app" for c in bom["components"]))


if __name__ == "__main__":
    unittest.main()
