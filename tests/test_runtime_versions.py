"""Test the runtime version guard on small synthetic archives."""
import importlib.util
from pathlib import Path
import tempfile
import unittest
import zipfile

spec = importlib.util.spec_from_file_location("guard", Path(__file__).resolve().parents[1] / "scripts/check-runtime-versions.py")
guard = importlib.util.module_from_spec(spec)
spec.loader.exec_module(guard)

EXPECTED = [
    "tomcat-embed-core-11.0.30.jar",
    "tomcat-embed-el-11.0.30.jar",
    "tomcat-embed-websocket-11.0.30.jar",
    "snakeyaml-2.7.jar",
]


class RuntimeVersionsTest(unittest.TestCase):
    def check(self, names):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "fixture.jar"
            with zipfile.ZipFile(path, "w") as archive:
                for name in names:
                    archive.writestr("BOOT-INF/lib/" + name, b"fixture")
            return guard.verify(path)

    def test_exact_versions(self):
        self.assertEqual(self.check(EXPECTED + ["unrelated.jar"]), set(EXPECTED))

    def test_rejects_old_mixed_and_missing(self):
        cases = [
            [name.replace("11.0.30", "11.0.27") for name in EXPECTED],
            EXPECTED + ["tomcat-embed-core-11.0.27.jar"],
            EXPECTED[:-1],
            EXPECTED[:-1] + ["snakeyaml-2.5.jar"],
        ]
        for names in cases:
            with self.subTest(names=names), self.assertRaises(ValueError):
                self.check(names)


if __name__ == "__main__":
    unittest.main()
