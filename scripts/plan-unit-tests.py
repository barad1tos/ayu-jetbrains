"""Assign historical unit suites to two equally loaded test workers."""

from __future__ import annotations

import json
import math
import re
import sys
from pathlib import Path
from typing import cast


def second_group(history: Path) -> list[str]:
    rows = json.loads(history.read_text(encoding="utf-8"))
    if not isinstance(rows, list):
        raise TypeError("Expected a list of suite timings")
    weights: dict[str, float] = {}
    seen: set[str] = set()
    for record in cast(list[object], rows):
        if not isinstance(record, dict):
            raise TypeError("Invalid timing record")
        row = cast(dict[str, object], record)
        if row["task"] != "test":
            continue
        name, duration = row["suite"], row["seconds"]
        if (
            not isinstance(name, str)
            or not re.fullmatch(r"[\w$]+(?:\.[\w$]+)*", name)
            or name in seen
        ):
            raise ValueError("Invalid or duplicate suite")
        if (
            isinstance(duration, bool)
            or not isinstance(duration, (int, float))
            or not math.isfinite(duration)
            or duration < 0
        ):
            raise ValueError("Invalid suite duration")
        seen.add(name)
        # A nested suite belongs to the JVM that discovers its enclosing class.
        outer = name.partition("$")[0]
        weights[outer] = weights.get(outer, 0.0) + duration

    groups: list[list[str]] = [[], []]
    loads = [0.0, 0.0]
    for name in sorted(weights, key=lambda suite: (-weights[suite], suite)):
        index = min(range(2), key=lambda i: (loads[i], len(groups[i])))
        groups[index].append(name)
        loads[index] += weights[name]
    return groups[1]


def main(directory: Path) -> None:
    try:
        selected = second_group(directory / "ci-test-timings.json")
    except (OSError, TypeError, ValueError, KeyError, OverflowError):
        selected = []
    if not selected:
        print(
            "No usable unit timing history. Running the full suite with the default Gradle forks."
        )
    else:
        print(
            f"Balancing unit tests using prior main timings. Second worker: {len(selected)} classes."
        )
    (directory / "second.txt").write_text(
        "".join(f"{name}\n" for name in selected), encoding="utf-8"
    )


if __name__ == "__main__":
    main(Path(sys.argv[1]))
