"""Verify dependency pins in the actual executable Spring Boot archive."""
import argparse
from pathlib import Path
import zipfile

EXPECTED = {
    "tomcat-embed-core-11.0.30.jar",
    "tomcat-embed-el-11.0.30.jar",
    "tomcat-embed-websocket-11.0.30.jar",
    "snakeyaml-2.7.jar",
}


def verify(path):
    with zipfile.ZipFile(path) as archive:
        if archive.testzip() is not None:
            raise ValueError("CRC inválido no JAR")
        members = archive.namelist()
        names = [
            name.removeprefix("BOOT-INF/lib/")
            for name in members
            if name.startswith(("BOOT-INF/lib/tomcat-embed-", "BOOT-INF/lib/snakeyaml-"))
            and name.endswith(".jar")
        ]
        if set(names) != EXPECTED or len(names) != len(EXPECTED):
            raise ValueError(f"Versões inesperadas: {sorted(names)}")
        return set(names)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("jar", type=Path)
    args = parser.parse_args()
    for name in sorted(verify(args.jar)):
        print(name)
