"""Exercise the bytecode check with a compiled plugin class."""

from __future__ import annotations

import shutil
import subprocess
import sys
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile

SCRIPTS = Path(__file__).resolve().parent.parent


class VerifyBytecodeTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        directory = TemporaryDirectory(prefix="ayu-jetbrains-class-")
        output = Path(cls.enterClassContext(directory))
        source = output / "Sample.java"
        source.write_text(
            "package dev.ayuislands; public class Sample {}", encoding="utf-8"
        )
        subprocess.run(["javac", "-d", output, source], check=True)
        cls.sample_jar = output / "Sample plugin.jar"
        with ZipFile(cls.sample_jar, "w") as archive:
            entry = "dev/ayuislands/Sample.class"
            archive.write(output / entry, entry)

    def setUp(self) -> None:
        directory = TemporaryDirectory(prefix="ayu-jetbrains-bytecode-")
        self.caller = Path(self.enterContext(directory)).resolve()
        project = self.caller / "project"
        scripts = project / "scripts"
        scripts.mkdir(parents=True)
        self.script = scripts / "verify-bytecode.py"
        shutil.copyfile(SCRIPTS / self.script.name, self.script)
        shutil.copyfile(SCRIPTS / "_plugin_xml.py", scripts / "_plugin_xml.py")
        descriptor = project / "src/main/resources/META-INF/plugin.xml"
        descriptor.parent.mkdir(parents=True)
        descriptor.write_text(
            '<idea-plugin><action class="dev.ayuislands.Sample"/></idea-plugin>',
            encoding="utf-8",
        )
        self.libs = project / "build/libs"
        self.libs.mkdir(parents=True)

    def run_verifier(self, *arguments: Path) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [sys.executable, self.script, *arguments],
            cwd=self.caller,
            capture_output=True,
            text=True,
            check=False,
        )

    def test_relative_to_caller(self) -> None:
        relative = Path("Sample plugin.jar")
        shutil.copyfile(self.sample_jar, self.caller / relative)

        result = self.run_verifier(relative)

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("JAR: Sample plugin.jar", result.stdout)
        self.assertIn("1/1 classes found in JAR", result.stdout)

    def test_external_absolute_path(self) -> None:
        result = self.run_verifier(self.sample_jar)

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn(f"JAR: {self.sample_jar}", result.stdout)
        self.assertIn("1/1 classes found in JAR", result.stdout)

    def test_missing_path_prevents_fallback(self) -> None:
        shutil.copyfile(self.sample_jar, self.libs / "ayu-jetbrains-1.jar")

        result = self.run_verifier(Path("missing.jar"))

        self.assertEqual(1, result.returncode)
        self.assertIn("JAR not found: missing.jar", result.stderr)

    def test_missing_class(self) -> None:
        empty = self.libs / "empty.jar"
        with ZipFile(empty, "w"):
            pass

        result = self.run_verifier(empty)

        self.assertEqual(1, result.returncode)
        self.assertIn("FAIL  dev.ayuislands.Sample", result.stdout, result.stderr)
        self.assertIn("0/1 classes found in JAR", result.stdout)

    def test_largest_eligible_jar(self) -> None:
        (self.libs / "ayu-jetbrains-1.jar").touch()
        shutil.copyfile(self.sample_jar, self.libs / "ayu-jetbrains-2.jar")
        for suffix in ("base", "instrumented", "sources"):
            (self.libs / f"ayu-jetbrains-2-{suffix}.jar").write_bytes(b"x" * 4096)

        result = self.run_verifier()

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("JAR: build/libs/ayu-jetbrains-2.jar", result.stdout)
        self.assertIn("1/1 classes found in JAR", result.stdout)

    def test_only_base_jar_needs_build(self) -> None:
        shutil.copyfile(self.sample_jar, self.libs / "ayu-jetbrains-1-base.jar")

        result = self.run_verifier()

        self.assertEqual(1, result.returncode)
        self.assertIn("No composed JAR", result.stderr)
        self.assertIn("./gradlew buildPlugin", result.stderr)


if __name__ == "__main__":
    unittest.main()
