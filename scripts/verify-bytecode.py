#!/usr/bin/env python3
"""Check the selected JAR for classes listed in the local plugin descriptor.

Pass an absolute path or a path relative to the current working directory.
Without a path, the check selects the composed JAR from the build output.
Intermediate archives can still contain classes that ProGuard removed
from the final plugin.
"""

from __future__ import annotations

import argparse
import subprocess
import sys
from pathlib import Path

from _plugin_xml import REPO_ROOT, extract_plugin_classes

BUILD_LIBS = REPO_ROOT / "build" / "libs"
_EXCLUDED_SUFFIXES = ("-base", "-instrumented", "-sources")


def find_composed_jar() -> Path | None:
    """Select the largest plugin JAR after excluding intermediate and source archives."""
    candidates = [
        path
        for path in BUILD_LIBS.glob("ayu-jetbrains-*.jar")
        if not any(path.stem.endswith(sfx) for sfx in _EXCLUDED_SUFFIXES)
    ]
    if not candidates:
        return None
    return max(candidates, key=lambda path: path.stat().st_size)


def class_in_jar(jar: Path, fqn: str) -> bool:
    """Return whether the Java class inspector can read the named class in the JAR."""
    result = subprocess.run(
        ["javap", "-public", "-cp", str(jar), fqn],
        capture_output=True,
        text=True,
        check=False,
    )
    return result.returncode == 0


def main() -> int:
    """Verify class references in the selected archive."""
    parser = argparse.ArgumentParser(
        description=__doc__,
        formatter_class=argparse.RawDescriptionHelpFormatter,
    )
    parser.add_argument("jar", nargs="?", type=Path, help="Optional explicit JAR path")
    args = parser.parse_args()

    jar: Path | None = args.jar
    if jar is None:
        jar = find_composed_jar()
    if jar is None:
        print(
            "ERROR: No composed JAR in build/libs/. Run ./gradlew buildPlugin first.",
            file=sys.stderr,
        )
        return 1
    if not jar.is_file():
        print(f"ERROR: JAR not found: {jar}", file=sys.stderr)
        return 1
    display_path = jar.relative_to(REPO_ROOT) if jar.is_relative_to(REPO_ROOT) else jar
    print(f"JAR: {display_path}")

    classes = extract_plugin_classes()
    if not classes:
        print("ERROR: No dev.ayuislands.* classes found in plugin.xml", file=sys.stderr)
        return 1

    missing: list[str] = []
    for cls in classes:
        if class_in_jar(jar, cls):
            print(f"  PASS  {cls}")
        else:
            print(f"  FAIL  {cls}")
            missing.append(cls)

    print()
    print(f"Results: {len(classes) - len(missing)}/{len(classes)} classes found in JAR")
    if missing:
        print()
        print("MISSING CLASSES:")
        for cls in missing:
            print(f"  - {cls}")
        return 1
    print("All plugin.xml class references verified.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
