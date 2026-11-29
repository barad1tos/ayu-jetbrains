"""Compare ordinary and duration-balanced JVMs sequentially on one benchmark runner."""

from __future__ import annotations

import csv
import gzip
import hashlib
import json
import math
import os
import re
import subprocess
import sys
import time
from collections import Counter
from pathlib import Path

from defusedxml.ElementTree import parse

ROOT = Path(__file__).resolve().parents[1]
INIT = ROOT / "scripts" / "balanced-unit.init.gradle"
SEED_RUN = "46234010250"
GRADLE = [
    "./gradlew",
    "--console=plain",
    "--no-daemon",
    "--no-build-cache",
    "--max-workers=4",
]


def make_groups(seed: Path, output: Path) -> None:
    weights: dict[str, float] = {}
    for row in json.loads(seed.read_text(encoding="utf-8")):
        if row["task"] != "test":
            continue
        name, seconds = row["suite"], row["seconds"]
        if (
            not isinstance(name, str)
            or not re.fullmatch(r"[\w$]+(?:\.[\w$]+)*", name)
            or name in weights
        ):
            raise ValueError("Invalid or duplicate unit class")
        if (
            isinstance(seconds, bool)
            or not isinstance(seconds, (int, float))
            or not math.isfinite(seconds)
            or seconds < 0
        ):
            raise ValueError("Invalid class duration")
        weights[name] = seconds
    # Same longest-first assignment as the matrix benchmark, using the previous main run.
    groups: list[list[str]] = [[], []]
    loads = [0.0, 0.0]
    for name in sorted(weights, key=lambda item: (-weights[item], item)):
        group = min(range(2), key=lambda index: (loads[index], len(groups[index])))
        groups[group].append(name)
        loads[group] += weights[name]
    if not all(groups):
        raise ValueError("Expected two nonempty groups")
    output.write_text("\n".join(groups[1]) + "\n", encoding="utf-8")


def digest(value: object) -> str:
    return hashlib.sha256(json.dumps(value, separators=(",", ":")).encode()).hexdigest()


def capture(directory: Path, candidate: bool) -> dict[str, str | float | int]:
    cases: Counter[tuple[str, str, str, bool]] = Counter()
    phases = [
        ("unit", ROOT / "build/test-results/test"),
        ("integration", ROOT / "build/test-results/integrationTest"),
    ]
    if candidate:
        phases.append(("unit", directory / "second-xml"))
    for phase, reports in phases:
        files = sorted(reports.glob("TEST-*.xml"))
        if not files:
            raise ValueError(f"Missing {phase} reports")
        for file in files:
            suite = parse(file, forbid_dtd=True).getroot()
            if suite is None:
                raise ValueError("Empty suite report")
            if any(int(suite.attrib[attr]) for attr in ("errors", "failures")):
                raise ValueError(f"Failed cases in {file.name}")
            for case in suite.findall("testcase"):
                cases[
                    (
                        phase,
                        case.attrib["classname"],
                        case.attrib["name"],
                        case.find("skipped") is not None,
                    )
                ] += 1
    report = parse(ROOT / "build/reports/kover/report.xml", forbid_dtd=True).getroot()
    if report is None:
        raise ValueError("Empty coverage report")
    lines = sorted(
        (
            package.attrib["name"],
            source.attrib["name"],
            int(line.attrib["nr"]),
            int(line.attrib["ci"]) > 0,
        )
        for package in report.findall("package")
        for source in package.findall("sourcefile")
        for line in source.findall("line")
    )
    if not lines or not cases:
        raise ValueError("Expected nonempty coverage and case inventory")
    workers: dict[str, list[list[int]]] = {}
    for name in ["_test", "_integrationTest"] + (
        ["_balancedWorker_test"] if candidate else []
    ):
        workers[name] = [
            list(map(int, row.split()))
            for row in (directory / f"{name}.workers").read_text().splitlines()
        ]
    unit = workers["_test"] + workers.get("_balancedWorker_test", [])
    integration = workers["_integrationTest"]
    if (
        len(unit) != 2
        or len(integration) != 1
        or max(r[1] for r in unit) > integration[0][0]
    ):
        raise ValueError("Expected two unit JVMs followed by one integration JVM")
    overlap = min(row[1] for row in unit) - max(row[0] for row in unit)
    if overlap <= 0:
        raise ValueError("Unit workers did not overlap")
    for phase, workers_for_phase in (("unit", unit), ("integration", integration)):
        xml_count = sum(
            count for (kind, _, _, _), count in cases.items() if kind == phase
        )
        if sum(row[2] for row in workers_for_phase) != xml_count:
            raise ValueError(f"{phase} worker and XML test counts differ")
    with gzip.open(directory / "inventory.json.gz", "wt", encoding="utf-8") as stream:
        # Keep enough evidence to locate coverage drift without publishing test display names.
        json.dump(
            {
                "cases": sorted(
                    (phase, cls, digest(name), skipped, count)
                    for (phase, cls, name, skipped), count in cases.items()
                ),
                "lines": lines,
            },
            stream,
        )
    return {
        "tests": sum(cases.values()),
        "skipped": sum(count for (_, _, _, skipped), count in cases.items() if skipped),
        "case_digest": digest(sorted(cases.items())),
        "line_digest": digest(lines),
        "covered": sum(row[-1] for row in lines),
        "lines": len(lines),
        "unit_seconds": (max(row[1] for row in unit) - min(row[0] for row in unit))
        / 1000,
        "tail_seconds": abs(unit[1][1] - unit[0][1]) / 1000,
        "overlap_seconds": overlap / 1000,
    }


def main() -> None:
    destination = Path(sys.argv[1]).resolve()
    destination.mkdir(parents=True, exist_ok=True)
    env = os.environ.copy()
    env.pop("GH_TOKEN", None)
    env.pop("GITHUB_TOKEN", None)

    def gradle(args: list[str], environment: dict[str, str]) -> None:
        subprocess.run([*GRADLE, *args], cwd=ROOT, env=environment, check=True)

    # Resolve dependencies once. Every timed trial still builds from clean outputs with a fresh daemon.
    gradle(
        [
            ":test",
            "--test-dry-run",
            ":integrationTest",
            "--test-dry-run",
            ":koverXmlReport",
        ],
        env,
    )
    trials: list[dict[str, str | float | int]] = []
    for label in ("A1", "B1", "B2", "A2"):
        candidate = label.startswith("B")
        directory = destination / label
        directory.mkdir()
        trial_env = dict(env, BALANCE_RESULTS=str(directory))
        gradle([":clean"], trial_env)
        started = time.monotonic()
        options = ["-I", str(INIT)]
        tasks = [":test", "--rerun"]
        if candidate:
            subprocess.run(
                [
                    "gh",
                    "run",
                    "download",
                    SEED_RUN,
                    "--repo",
                    os.environ["GITHUB_REPOSITORY"],
                    "--name",
                    "ci-test-timings-1",
                    "--dir",
                    str(directory),
                ],
                check=True,
            )
            make_groups(directory / "ci-test-timings.json", directory / "second.txt")
            options.extend(["--parallel", "-Dbalance.candidate=true"])
            tasks.extend([":balancedWorker:test", "--rerun"])
        plan_seconds = time.monotonic() - started
        gradle(
            [
                *options,
                *tasks,
                ":integrationTest",
                "--rerun",
                ":koverXmlReport",
                ":koverVerify",
            ],
            trial_env,
        )
        elapsed = time.monotonic() - started
        result = capture(directory, candidate)
        result.update(
            trial=label, seconds=round(elapsed, 3), plan_seconds=round(plan_seconds, 3)
        )
        trials.append(result)
        (destination / "results.json").write_text(json.dumps(trials, indent=2) + "\n")
        print(json.dumps(result), flush=True)
    with (destination / "results.csv").open("w", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=list(trials[0]))
        writer.writeheader()
        writer.writerows(trials)
    if (
        len({row["case_digest"] for row in trials}) != 1
        or len({row["line_digest"] for row in trials}) != 1
    ):
        raise ValueError(
            "The four trials did not exercise identical JUnit cases and production lines"
        )


if __name__ == "__main__":
    main()
