#!/usr/bin/env python3
"""Check installation guidance and repository navigation without dependencies."""

import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from urllib.parse import unquote, urlsplit


def check(root):
    errors = []
    ns = {"m": "http://maven.apache.org/POM/4.0.0"}
    pom = ET.parse(root / "pom.xml").getroot()
    properties = {
        node.tag.rsplit("}", 1)[-1]: node.text or ""
        for node in pom.find("m:properties", ns)
    }
    baseline = properties["jenkins.version"]
    for _ in range(16):
        expanded = re.sub(
            r"\$\{([^}]+)\}",
            lambda match: properties.get(match[1], match[0]),
            baseline,
        )
        if expanded == baseline:
            break
        baseline = expanded
    if not re.fullmatch(r"\d+\.\d+\.\d+", baseline):
        errors.append("Cannot resolve the Jenkins LTS version from pom.xml properties.")

    installation_docs = {
        "README.md": r"Jenkins\s+(\d+\.\d+\.\d+)\s+or\s+newer",
        "docs/publishing.md": r"\| Minimum Jenkins version \| `([^`]+)` \|",
    }
    for name, pattern in installation_docs.items():
        match = re.search(pattern, (root / name).read_text())
        if match is None or match[1] != baseline:
            errors.append(
                f"{name}: document the minimum Jenkins version as {baseline}, "
                "matching pom.xml; retain the installation sentence/table."
            )

    docs = [root / "AGENTS.md", root / "README.md", *sorted((root / "docs").rglob("*.md"))]
    for path in docs:
        content = path.read_text()
        # Match ordinary inline links, including angle-bracket paths and titles.
        # Leave complex Markdown constructs to a Markdown-aware renderer.
        links = r'\]\((<[^<>\n]+>|[^()\s]+)(?:\s+(?:"[^"\n]*"|\'[^\'\n]*\'|\([^()\n]*\)))?\)'
        for target in re.findall(links, content):
            target = target.strip().strip("<>")
            url = urlsplit(target)
            if url.scheme or url.netloc or not url.path:
                continue
            destination = path.parent / unquote(url.path)
            if not destination.exists():
                errors.append(
                    f"{path.relative_to(root)}: broken local link {target!r}; "
                    "update the link or restore its target."
                )
        if path.parent == root / "docs/failures":
            prevention = re.search(r"^## Prevention\s*\n(.*?)(?=^## |\Z)", content, re.M | re.S)
            if prevention is None or not prevention[1].strip():
                errors.append(
                    f"{path.relative_to(root)}: add a Prevention section naming "
                    "the regression check or concrete manual verification."
                )
    return errors


def main():
    root = Path(__file__).resolve().parents[1]
    try:
        errors = check(root)
    except (OSError, ET.ParseError, KeyError, TypeError, ValueError) as error:
        print(f"Harness check could not read repository guidance: {error}", file=sys.stderr)
        return 1
    if errors:
        print("Harness check failed:\n- " + "\n- ".join(errors), file=sys.stderr)
        return 1
    print("Harness check passed: installation baseline, local links, and failure prevention notes.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
