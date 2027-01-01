"""Validate the exact source candidate, then execute its extracted Java domain."""
import hashlib
import importlib.util
import json
import os
import stat
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("package_candidate", ROOT / "scripts/package_candidate.py")
package = importlib.util.module_from_spec(spec)
spec.loader.exec_module(package)


def run(*args, cwd):
    return subprocess.run(args, cwd=cwd, check=True, text=True,
                          capture_output=True, timeout=120).stdout


class CandidateTest(unittest.TestCase):
    def test_rejects_source_alias_and_preserves_previous_archives(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            allowed = root / "README.md"
            outside = root / "fixture-private.txt"
            allowed.write_text("safe", encoding="utf-8")
            outside.write_text("fictitious private content", encoding="utf-8")
            previous = root / "previous.zip"
            previous.write_bytes(b"previous")
            with patch.object(package, "ROOT", root), patch.object(package, "FILES", ("README.md",)):
                # A hard link is a regular file and resolve() alone cannot detect the alias.
                allowed.unlink()
                os.link(outside, allowed)
                with self.assertRaises(ValueError):
                    package.build(root / "candidate.zip")
                self.assertFalse((root / "candidate.zip").exists())
                self.assertEqual(b"previous", previous.read_bytes())
                self.assertEqual("fictitious private content", outside.read_text(encoding="utf-8"))

    def test_rejects_changed_source_identity_before_read(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            allowed = root / "README.md"
            replacement = root / "replacement.txt"
            allowed.write_text("original fixture", encoding="utf-8")
            replacement.write_text("replacement fixture", encoding="utf-8")
            original_open = os.open

            def replace_before_open(filename, flags, *args, **kwargs):
                if Path(filename) == allowed:
                    replacement.replace(allowed)
                return original_open(filename, flags, *args, **kwargs)

            with patch.object(package, "ROOT", root), patch.object(package, "FILES", ("README.md",)):
                with patch.object(os, "open", side_effect=replace_before_open):
                    with self.assertRaises(ValueError):
                        package.build(root / "candidate.zip")
            self.assertFalse((root / "candidate.zip").exists())

    def test_rejects_oversized_source_before_creating_candidate(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            allowed = root / "README.md"
            allowed.write_bytes(b"x" * (2 * 1024 * 1024 + 1))
            output = root / "candidate.zip"
            with patch.object(package, "ROOT", root), patch.object(package, "FILES", ("README.md",)):
                with self.assertRaises(ValueError):
                    package.build(output)
                self.assertFalse(output.exists())
                allowed.write_bytes(b"x" * (2 * 1024 * 1024))
                package.build(output)
            with zipfile.ZipFile(output) as archive:
                self.assertEqual(2 * 1024 * 1024, len(archive.read("README.md")))

    def test_rejects_source_growing_after_stat(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            allowed = root / "README.md"
            allowed.write_bytes(b"small fixture")
            output = root / "candidate.zip"
            original_fstat = os.fstat

            def append_after_stat(fd):
                observed = original_fstat(fd)
                if observed.st_ino == allowed.stat().st_ino:
                    with allowed.open("ab") as writer:
                        writer.write(b"x" * (2 * 1024 * 1024))
                return observed

            with patch.object(package, "ROOT", root), patch.object(package, "FILES", ("README.md",)):
                with patch.object(os, "fstat", side_effect=append_after_stat):
                    with self.assertRaises(ValueError):
                        package.build(output)
            self.assertFalse(output.exists())

    def test_rejects_same_size_source_modified_during_read(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            allowed = root / "README.md"
            allowed.write_bytes(b"original fixture")
            previous = root / "previous.zip"
            previous.write_bytes(b"previous")
            output = root / "candidate.zip"
            original_fstat = os.fstat
            modified = False

            def modify_after_open(fd):
                nonlocal modified
                observed = original_fstat(fd)
                if not modified and os.path.samestat(observed, allowed.stat()):
                    modified = True
                    allowed.write_bytes(b"modified fixture")
                    # Keep the original size, guarantee a detectable timestamp change.
                    os.utime(allowed, ns=(observed.st_atime_ns, observed.st_mtime_ns + 2_000_000_000))
                return observed

            with patch.object(package, "ROOT", root), patch.object(package, "FILES", ("README.md",)):
                with patch.object(os, "fstat", side_effect=modify_after_open):
                    with self.assertRaises(ValueError):
                        package.build(output)
            self.assertTrue(modified)
            self.assertFalse(output.exists())
            self.assertEqual(b"previous", previous.read_bytes())
            self.assertEqual(b"modified fixture", allowed.read_bytes())

    @unittest.skipUnless(os.name == "posix", "POSIX allows replacement of an open source")
    def test_rejects_source_replaced_while_open(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            allowed = root / "README.md"
            allowed.write_bytes(b"original fixture")
            replacement = root / "replacement.txt"
            replacement.write_bytes(b"replacement fixture")
            output = root / "candidate.zip"
            original_fstat = os.fstat
            replaced = False

            def replace_after_open(fd):
                nonlocal replaced
                observed = original_fstat(fd)
                if not replaced and os.path.samestat(observed, allowed.stat()):
                    replaced = True
                    replacement.replace(allowed)
                return observed

            with patch.object(package, "ROOT", root), patch.object(package, "FILES", ("README.md",)):
                with patch.object(os, "fstat", side_effect=replace_after_open):
                    with self.assertRaises(ValueError):
                        package.build(output)
            self.assertTrue(replaced)
            self.assertFalse(output.exists())
            self.assertEqual(b"replacement fixture", allowed.read_bytes())

    def test_rejects_change_to_source_already_collected(self):
        for change in ("edit", "replace"):
            with self.subTest(change=change), tempfile.TemporaryDirectory() as folder:
                root = Path(folder).resolve()
                first = root / "README.md"
                second = root / "pom.xml"
                first.write_bytes(b"synthetic original")
                second.write_bytes(b"second fixture")
                previous = root / "previous.zip"
                previous.write_bytes(b"previous")
                output = root / "candidate.zip"
                revised = b"synthetic revised!"
                original_open = os.open
                changed = False

                def change_before_next_open(filename, flags, *args, **kwargs):
                    nonlocal changed
                    if not changed and Path(filename) == second:
                        changed = True
                        before = first.stat()
                        if change == "replace":
                            replacement = root / "replacement"
                            replacement.write_bytes(revised)
                            replacement.replace(first)
                        else:
                            self.assertEqual(len(revised), before.st_size)
                            first.write_bytes(revised)
                            os.utime(first, ns=(before.st_atime_ns, before.st_mtime_ns + 2_000_000_000))
                    return original_open(filename, flags, *args, **kwargs)

                with patch.object(package, "ROOT", root), patch.object(
                    package, "FILES", ("README.md", "pom.xml")
                ), patch.object(os, "open", side_effect=change_before_next_open):
                    with self.assertRaises(ValueError):
                        package.build(output)
                self.assertTrue(changed)
                self.assertFalse(output.exists())
                self.assertEqual(revised, first.read_bytes())
                self.assertEqual(b"second fixture", second.read_bytes())
                self.assertEqual(b"previous", previous.read_bytes())

    @unittest.skipUnless(os.name == "posix", "POSIX file permissions")
    def test_archive_is_private_even_with_permissive_umask(self):
        with tempfile.TemporaryDirectory() as folder:
            output = Path(folder) / "candidate.zip"
            old_mask = os.umask(0)
            try:
                package.build(output)
            finally:
                os.umask(old_mask)
            self.assertEqual(0o600, stat.S_IMODE(output.stat().st_mode))

    def test_failed_archive_is_not_left_as_a_candidate(self):
        with tempfile.TemporaryDirectory() as folder:
            output = Path(folder) / "candidate.zip"
            with patch.object(zipfile.ZipFile, "writestr", side_effect=OSError("synthetic write failure")):
                with self.assertRaises(OSError):
                    package.build(output)
            self.assertFalse(output.exists())

    @unittest.skipUnless(os.name == "posix", "POSIX allows replacement of an open file")
    def test_failed_write_does_not_delete_a_replaced_destination(self):
        with tempfile.TemporaryDirectory() as folder:
            output = Path(folder) / "candidate.zip"

            def replace_then_fail(*args, **kwargs):
                output.write_bytes(b"replacement fixture")
                raise OSError("synthetic write failure")

            with patch.object(zipfile.ZipFile, "writestr", side_effect=replace_then_fail):
                with self.assertRaises(OSError):
                    package.build(output)
            self.assertEqual(b"replacement fixture", output.read_bytes())

    def test_destination_is_not_visible_during_failed_write(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            output = root / "candidate.zip"

            def fail(*args, **kwargs):
                self.assertFalse(output.exists())
                raise OSError("synthetic write failure")

            with patch.object(zipfile.ZipFile, "writestr", side_effect=fail):
                with self.assertRaises(OSError):
                    package.build(output)
            self.assertEqual([], list(root.iterdir()))

    def test_rejects_source_changed_during_archive_write(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder).resolve()
            source = root / "README.md"
            source.write_bytes(b"synthetic original")
            output = root / "candidate.zip"
            original = zipfile.ZipFile.writestr

            def mutate(archive, *args, **kwargs):
                source.write_bytes(b"synthetic changed during archive")
                return original(archive, *args, **kwargs)

            with patch.object(package, "ROOT", root), patch.object(package, "FILES", ("README.md",)):
                with patch.object(zipfile.ZipFile, "writestr", new=mutate):
                    with self.assertRaises(ValueError):
                        package.build(output)
            self.assertFalse(output.exists())
            self.assertEqual([source], list(root.iterdir()))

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
            self.assertIn("Turno na prévia do grupo: noite", preview)
            self.assertIn("Turno confirmado do grupo: noite", preview)
            print(f"Candidato: {len(original)} bytes SHA256 {hashlib.sha256(original).hexdigest()}")


if __name__ == "__main__":
    unittest.main()
