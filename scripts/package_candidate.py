"""Build a reproducible internal source candidate; no binaries or dependencies."""
import argparse
import hashlib
import json
from pathlib import Path
import zipfile

ROOT = Path(__file__).resolve().parents[1]
VERSION = "0.1.0-candidate"
FILES = (
    ".github/workflows/ci.yml",
    ".gitignore",
    "README.md",
    "docs/CANDIDATO.md",
    "docs/ENGENHARIA_REVERSA.md",
    "docs/GUIA_DE_VALIDACAO.md",
    "docs/specs/capacidade-por-acao-http.md",
    "docs/specs/consulta-turno-id-http.md",
    "docs/specs/inscricao-em-grupo.md",
    "examples/PreviaDeInscricao.java",
    "http-test/VolunteerHttpDemoTest.java",
    "pom.xml",
    "scripts/check-runtime-versions.py",
    "scripts/package_candidate.py",
    "src/VolunteerHttpDemo.java",
    "src/VolunteerHub.java",
    "test/VolunteerHubTest.java",
    "tests/test_candidate.py",
    "tests/test_runtime_versions.py",
)


def build(destination):
    entries = {}
    for name in FILES:
        source = ROOT / name
        if source.resolve(strict=True) != source or not source.is_file():
            raise ValueError(f"Fonte regular obrigatória: {name}")
        entries[name] = source.read_bytes()
    entries["MANIFEST.json"] = (json.dumps({
        "version": VERSION,
        "status": "internal-source-candidate",
        "sha256": {name: hashlib.sha256(content).hexdigest()
                   for name, content in entries.items()},
    }, sort_keys=True, indent=2) + "\n").encode("utf-8")

    # Store uncompressed to remove differences between compression implementations.
    # Opening in exclusive mode also preserves any previous candidate.
    with zipfile.ZipFile(destination, mode="x") as archive:
        for name, content in sorted(entries.items()):
            info = zipfile.ZipInfo(name, (2026, 12, 25, 0, 0, 0))
            info.create_system = 3
            info.external_attr = 0o100644 << 16
            archive.writestr(info, content, compress_type=zipfile.ZIP_STORED)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="new ZIP destination")
    args = parser.parse_args()
    build(args.output)
