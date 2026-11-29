"""Behavior checks for the dependency-free repository guidance checker."""

import runpy
import tempfile
import unittest
from pathlib import Path


CHECK = runpy.run_path(str(Path(__file__).with_name("check-harness.py")))["check"]


class GuidanceCheckTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory(prefix="bytebase-guidance-")
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        (self.root / "docs/failures").mkdir(parents=True)
        (self.root / "pom.xml").write_text(
            '<project xmlns="http://maven.apache.org/POM/4.0.0"><properties>'
            '<jenkins.baseline>2.555</jenkins.baseline>'
            '<jenkins.version>${jenkins.baseline}.3</jenkins.version>'
            '</properties></project>',
            encoding="utf-8",
        )
        self.write("README.md", "Jenkins 2.555.3 or newer")
        self.write("docs/publishing.md", "| Minimum Jenkins version | `2.555.3` |")
        self.write("AGENTS.md", "Repository guidance")

    def write(self, name, content):
        (self.root / name).write_text(content, encoding="utf-8")

    def test_valid_repository_guidance(self):
        self.assertEqual([], CHECK(self.root))

    def test_markdown_examples_do_not_fail_metadata_checks(self):
        examples = [
            "```markdown\n[Example](missing.md)\n```",
            "~~~markdown\n[Example](missing.md)\n~~~",
            "> ~~~markdown\n> [Example](missing.md)\n> ~~~",
            "Use `[Example](missing.md)` as syntax.",
            "Example:\n\n    [Example](missing.md)\n",
        ]
        for example in examples:
            with self.subTest(example=example):
                self.write("AGENTS.md", example)
                self.assertEqual([], CHECK(self.root))

    def test_publishing_baseline_drift_is_rejected(self):
        self.write("docs/publishing.md", "| Minimum Jenkins version | `1.0.0` |")
        self.assertTrue(any("docs/publishing.md: document the minimum" in e for e in CHECK(self.root)))

    def test_unresolved_baseline_is_rejected(self):
        path = self.root / "pom.xml"
        path.write_text(path.read_text().replace("${jenkins.baseline}.3", "${missing}"))
        self.assertTrue(any("Cannot resolve the Jenkins LTS version" in e for e in CHECK(self.root)))

    def test_installation_baseline_drift_is_rejected(self):
        self.write("README.md", "Jenkins 1.0.0 or newer")
        self.assertTrue(any("minimum Jenkins version as 2.555.3" in e for e in CHECK(self.root)))

    def test_failure_note_requires_prevention(self):
        self.write("docs/failures/example.md", "# Failure\n\n## Summary\nAn example.")
        self.assertTrue(any("add a Prevention section" in e for e in CHECK(self.root)))
        self.write("docs/failures/example.md", "# Failure\n\n## Prevention\nRun the regression check.")
        self.assertEqual([], CHECK(self.root))


if __name__ == "__main__":
    unittest.main()
