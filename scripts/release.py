#!/usr/bin/env python3
"""Create a GitHub release and upload APK assets. Standard library only.

Usage:
    export GITHUB_TOKEN=...            # never commit the token
    python scripts/release.py --version 1.7.0 \
        --title "1.7.0 — 更名「邮集」与 HIG 重设计" \
        --assets dist/Youji-1.7.0-release.apk dist/Youji-1.7.0-debug.apk dist/SHA256SUMS.txt

The release body is taken from the matching "## <version>" section of docs/CHANGELOG.md,
so release notes and changelog never drift apart. Requires the tag to be pushed already.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

CHANGELOG = Path(__file__).resolve().parent.parent / "docs" / "CHANGELOG.md"
API = "https://api.github.com"


def request(url: str, token: str, data: bytes | None = None, method: str | None = None,
            content_type: str = "application/json", attempts: int = 3):
    """Call the API, retrying transient socket/proxy failures (large asset uploads love to stall)."""
    last = None
    for attempt in range(1, attempts + 1):
        req = urllib.request.Request(url, data=data, method=method)
        req.add_header("Authorization", f"Bearer {token}")
        req.add_header("Accept", "application/vnd.github+json")
        req.add_header("Content-Type", content_type)
        req.add_header("User-Agent", "youji-release-script")
        try:
            with urllib.request.urlopen(req, timeout=180) as resp:
                raw = resp.read()
                if raw.strip().startswith((b"{", b"[")):
                    return json.loads(raw)
                return raw
        except urllib.error.HTTPError as exc:
            detail = exc.read().decode("utf-8", "replace")
            # 4xx is a real answer (bad token, duplicate asset, missing tag) — don't retry it.
            if exc.code < 500 and exc.code != 429:
                sys.exit(f"HTTP {exc.code} for {url}\n{detail[:800]}")
            last = f"HTTP {exc.code} {detail[:200]}"
        except (TimeoutError, urllib.error.URLError, ConnectionError, OSError) as exc:
            last = f"{type(exc).__name__}: {exc}"
        print(f"  retry {attempt}/{attempts} after {last}", file=sys.stderr)
    sys.exit(f"giving up on {url}\nlast error: {last}")


def section(version: str) -> str:
    """Same extraction the CI release job uses — one parser, no second copy to drift."""
    from changelog_section import section as extract

    if not CHANGELOG.exists():
        sys.exit(f"missing {CHANGELOG}")
    try:
        return extract(version)
    except SystemExit as exc:
        sys.exit(f"{exc}; add the changelog entry first")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--version", required=True, help="must match a '## <version>' section")
    parser.add_argument("--repo", default="srekrow/Youji", help="owner/name")
    parser.add_argument("--title", default=None)
    parser.add_argument("--assets", nargs="*", default=[])
    parser.add_argument("--draft", action="store_true")
    parser.add_argument("--prerelease", action="store_true")
    args = parser.parse_args()

    token = os.environ.get("GITHUB_TOKEN", "").strip()
    if not token:
        sys.exit("GITHUB_TOKEN is not set (export it in the current shell; never hardcode it)")

    tag = f"v{args.version}"
    body = section(args.version)
    payload = json.dumps({
        "tag_name": tag,
        "name": args.title or f"{args.version}",
        "body": body,
        "draft": args.draft,
        "prerelease": args.prerelease,
    }).encode("utf-8")

    release = request(f"{API}/repos/{args.repo}/releases", token, payload, "POST")
    print(f"release created: {release['html_url']}")

    upload_base = release["upload_url"].split("{")[0]
    for asset in args.assets:
        path = Path(asset)
        if not path.exists():
            sys.exit(f"asset not found: {asset}")
        url = f"{upload_base}?name={urllib.parse.quote(path.name)}"
        request(url, token, path.read_bytes(), "POST", "application/octet-stream")
        print(f"uploaded {path.name} ({path.stat().st_size / 1048576:.1f} MiB)")

    latest = request(f"{API}/repos/{args.repo}/releases/tags/{tag}", token)
    print("assets:", ", ".join(a["name"] for a in latest.get("assets", [])) or "(none)")


if __name__ == "__main__":
    main()
