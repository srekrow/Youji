#!/usr/bin/env python3
"""Print one version's section from docs/CHANGELOG.md.

Used by the GitHub Actions release job so the Release body always matches the changelog that
ships with the tag — no second copy to keep in sync.

    python3 scripts/changelog_section.py 1.8.0 > release-notes.md

Exit code 1 when the version has no section, so a typo in the tag fails the job instead of
publishing an empty release.
"""

from __future__ import annotations

import pathlib
import re
import sys

CHANGELOG = pathlib.Path(__file__).resolve().parent.parent / "docs" / "CHANGELOG.md"


def section(version: str, path: pathlib.Path = CHANGELOG) -> str:
    text = path.read_text(encoding="utf-8")
    heading = re.compile(rf"^##\s+{re.escape(version)}(?:\s|$)", re.MULTILINE)
    match = heading.search(text)
    if not match:
        raise SystemExit(f"docs/CHANGELOG.md has no section for {version}")

    following = re.compile(r"^##\s+\d", re.MULTILINE).search(text, match.end())
    start = text.find("\n", match.end())
    body = text[start + 1: following.start() if following else len(text)]
    # Drop the horizontal rule that separates sections, so the release body ends on content.
    return body.strip().rstrip("-").rstrip()


def main(argv: list[str]) -> int:
    if len(argv) != 2:
        print(__doc__.strip().splitlines()[0], file=sys.stderr)
        print("usage: changelog_section.py <version>", file=sys.stderr)
        return 2
    print(section(argv[1]))
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
