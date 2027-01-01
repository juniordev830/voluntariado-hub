"""Build a reproducible internal source candidate; no binaries or dependencies."""
import argparse
import hashlib
import json
import os
import stat
import tempfile
from pathlib import Path
import zipfile

ROOT = Path(__file__).resolve().parents[1]
VERSION = "0.1.0-candidate"
MAX_SOURCE_BYTES = 2 * 1024 * 1024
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


def same_source(before, after):
    """Detect ordinary concurrent changes to one regular source."""
    return (stat.S_ISREG(after.st_mode) and after.st_nlink == 1
            and os.path.samestat(before, after)
            and (before.st_mode, before.st_size, before.st_mtime_ns, before.st_ctime_ns)
            == (after.st_mode, after.st_size, after.st_mtime_ns, after.st_ctime_ns))


def read_source(name):
    source = ROOT / name
    before = source.lstat()
    if (source.resolve(strict=True) != source or not stat.S_ISREG(before.st_mode)
            or before.st_nlink != 1):
        raise ValueError(f"Fonte regular sem alias obrigatória: {name}")
    flags = os.O_RDONLY | getattr(os, "O_NOFOLLOW", 0) | getattr(os, "O_NONBLOCK", 0)
    flags |= getattr(os, "O_BINARY", 0)
    with os.fdopen(os.open(source, flags), "rb") as stream:
        opened = os.fstat(stream.fileno())
        if not same_source(before, opened):
            raise ValueError(f"Fonte alterada durante abertura: {name}")
        if opened.st_size > MAX_SOURCE_BYTES:
            raise ValueError(f"Fonte excede o limite de 2 MiB: {name}")
        content = stream.read(MAX_SOURCE_BYTES + 1)
        if len(content) > MAX_SOURCE_BYTES:
            raise ValueError(f"Fonte excede o limite de 2 MiB: {name}")
        # A bounded read can still return inconsistent bytes if the same inode
        # changes, or the path is replaced while its old descriptor stays open.
        after = os.fstat(stream.fileno())
        current = source.lstat()
        if (len(content) != opened.st_size or not same_source(opened, after)
                or not same_source(after, current) or source.resolve(strict=True) != source):
            raise ValueError(f"Fonte alterada durante leitura: {name}")
        return content, after


def verify_sources(collected):
    for name, expected in collected.items():
        source = ROOT / name
        try:
            current = source.lstat()
            if (source.resolve(strict=True) != source
                    or not same_source(expected, current)):
                raise ValueError(f"Fonte alterada antes da publicação: {name}")
        except (OSError, RuntimeError):
            raise ValueError(f"Fonte alterada antes da publicação: {name}") from None


def build(destination):
    entries = {}
    collected = {}
    for name in FILES:
        entries[name], collected[name] = read_source(name)
    # A source can change after its own verified read while a later source
    # is collected. Recheck the entire set before creating the ZIP.
    verify_sources(collected)
    entries["MANIFEST.json"] = (json.dumps({
        "version": VERSION,
        "status": "internal-source-candidate",
        "sha256": {name: hashlib.sha256(content).hexdigest()
                   for name, content in entries.items()},
    }, sort_keys=True, indent=2) + "\n").encode("utf-8")

    # Store uncompressed for reproducibility; expose only a complete validated ZIP.
    # A same-directory hard link is exclusive, so an existing destination survives.
    destination = Path(destination)
    temporary = None
    try:
        with tempfile.NamedTemporaryFile(mode="w+b", dir=destination.parent,
                                         prefix=".candidate-", suffix=".tmp",
                                         delete=False) as stream:
            temporary = Path(stream.name)
            with zipfile.ZipFile(stream, mode="w") as archive:
                for name, content in sorted(entries.items()):
                    info = zipfile.ZipInfo(name, (2026, 12, 25, 0, 0, 0))
                    info.create_system = 3
                    info.external_attr = 0o100644 << 16
                    archive.writestr(info, content, compress_type=zipfile.ZIP_STORED)
            stream.flush()
            os.fsync(stream.fileno())
            stream.seek(0)
            with zipfile.ZipFile(stream, mode="r") as archive:
                if archive.namelist() != sorted(entries) or archive.testzip() is not None:
                    raise ValueError("ZIP temporário inválido")
            verify_sources(collected)
            if not same_source(os.fstat(stream.fileno()), temporary.lstat()):
                raise ValueError("ZIP temporário alterado")
        os.link(temporary, destination)
    finally:
        if temporary is not None:
            temporary.unlink(missing_ok=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="new ZIP destination")
    args = parser.parse_args()
    build(args.output)
