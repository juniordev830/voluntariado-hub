"""Validate the exact source candidate, then execute its extracted Java domain."""
import hashlib
import importlib.util
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("package_candidate", ROOT / "scripts/package_candidate.py")
package = importlib.util.module_from_spec(spec)
spec.loader.exec_module(package)


def run(*args, cwd):
    return subprocess.run(args, cwd=cwd, check=True, text=True,
                          capture_output=True, timeout=120).stdout


class CandidateTest(unittest.TestCase):
    def test_reproducible_complete_and_executable(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            a, b, c = (root / name for name in ("a.zip", "b.zip", "c.zip"))
            package.build(a)
            package.build(b)
            original = a.read_bytes()
            self.assertEqual(original, b.read_bytes())
            with self.assertRaises(FileExistsError):
                package.build(a)
            self.assertEqual(original, a.read_bytes())

            extracted = root / "source"
            with zipfile.ZipFile(a) as archive:
                self.assertIsNone(archive.testzip())
                self.assertEqual(archive.namelist(), sorted((*package.FILES, "MANIFEST.json")))
                manifest = json.loads(archive.read("MANIFEST.json"))
                self.assertEqual(manifest["version"], package.VERSION)
                self.assertEqual(manifest["status"], "internal-source-candidate")
                self.assertEqual(set(manifest["sha256"]), set(package.FILES))
                for name, digest in manifest["sha256"].items():
                    self.assertEqual(hashlib.sha256(archive.read(name)).hexdigest(), digest)
                archive.extractall(extracted)
            run(sys.executable, "-B", "scripts/package_candidate.py", str(c), cwd=extracted)
            self.assertEqual(original, c.read_bytes())

            (extracted / "out").mkdir()
            run("javac", "-Xlint:all", "-Werror", "-d", "out", "src/VolunteerHub.java",
                "test/VolunteerHubTest.java", cwd=extracted)
            self.assertIn("PASS:", run("java", "-cp", "out", "VolunteerHubTest", cwd=extracted))
            self.assertIn("2 inscritos, 0 vagas livres",
                          run("java", "-cp", "out", "VolunteerHub", cwd=extracted))
            preview = run("java", "-cp", "out", "examples/PreviaDeInscricao.java", cwd=extracted)
            self.assertIn("Turno na prévia: manha", preview)
            self.assertIn("Turno confirmado: tarde", preview)
            print(f"Candidato: {len(original)} bytes SHA256 {hashlib.sha256(original).hexdigest()}")


if __name__ == "__main__":
    unittest.main()
