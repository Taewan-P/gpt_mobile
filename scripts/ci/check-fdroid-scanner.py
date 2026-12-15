"""Exercise the installed F-Droid scanner on isolated copies of Gradle settings.

The project settings must scan clean. Replacing the Central mirror host with an
unapproved host must be rejected for both repository declarations.
"""

from pathlib import Path
from tempfile import TemporaryDirectory

from fdroidserver import common, scanner


def main():
    common.get_config()
    settings = Path(__file__).resolve().parents[2] / "settings.gradle.kts"
    source = settings.read_text(encoding="utf-8")
    mirror = "maven-central.storage-download.googleapis.com"
    if source.count(mirror) != 2:
        raise SystemExit("Expected the Central mirror in both Gradle repository blocks")

    with TemporaryDirectory() as directory:
        fixture = Path(directory) / settings.name
        fixture.write_text(source, encoding="utf-8")
        if scanner.scan_source(directory) != 0:
            raise SystemExit("F-Droid rejected the project's Gradle settings")

        fixture.write_text(source.replace(mirror, "unapproved.invalid"), encoding="utf-8")
        if scanner.scan_source(directory) != 2:
            raise SystemExit("F-Droid must reject both unapproved repository declarations")
    print("F-Droid accepted the Central mirror and rejected both unapproved URLs.")


if __name__ == "__main__":
    main()
