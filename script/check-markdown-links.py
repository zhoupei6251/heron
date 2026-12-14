#!/usr/bin/env python3
"""Check relative markdown links under a repo root. Skips http(s), mailto, anchors-only,
other URI schemes and vendored upstream imports."""
from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path

LINK_RE = re.compile(r"!\[[^\]]*\]\(([^)]+)\)|\[[^\]]*\]\(([^)]+)\)")
SKIP_PREFIXES = ("http://", "https://", "mailto:", "#")
# line suffix used across docs: Foo.java:112 or Foo.java#L112
LINE_SUFFIX_RE = re.compile(r"(?::\d+(?:-\d+)?|#L\d+(?:-L?\d+)?)$")
# e.g. asset://img_001 — not repo-relative paths
URI_SCHEME_RE = re.compile(r"^[A-Za-z][A-Za-z0-9+.-]*://")
# vendored upstream copies (pinned commits); their internal links refer to their own layout
VENDORED_PREFIXES = (
    "data/creative-knowledge/reference-cards/huashu-art-motion/style-recipes/",
    "data/creative-knowledge/reference-cards/mg-styles-15/upstream-README.md",
    "data/creative-knowledge/reference-cards/vibe-knowledge/ACKNOWLEDGEMENTS.md",
    "data/knowledge/how-to-live-better/",
)
# links deliberately pointing at sibling checkouts
SIBLING_RE = re.compile(r"^(?:\.\./)+(?:heron-ui|personal-ai-context|harness-factory)(?:/|$)")


def iter_md_files(root: Path) -> list[Path]:
    """Tracked plus untracked-but-not-ignored .md files; falls back to a tree walk outside git."""
    try:
        listed = subprocess.run(
            ["git", "-C", str(root), "ls-files", "-z", "--cached", "--others", "--exclude-standard", "--", "*.md"],
            check=True, capture_output=True,
        ).stdout.decode("utf-8").split("\0")
    except (OSError, subprocess.CalledProcessError):
        listed = None
    if listed is not None:
        return sorted({root / rel for rel in listed if rel and (root / rel).is_file()})
    out: list[Path] = []
    for p in root.rglob("*.md"):
        if ".git" in p.parts or "node_modules" in p.parts:
            continue
        out.append(p)
    return sorted(out)


def check_file(md: Path, root: Path) -> list[tuple[str, str, str]]:
    broken: list[tuple[str, str, str]] = []
    if str(md.relative_to(root)).replace("\\", "/").startswith(VENDORED_PREFIXES):
        return broken
    text = md.read_text(encoding="utf-8", errors="replace")
    for m in LINK_RE.finditer(text):
        target = m.group(1) or m.group(2)
        if not target or target.strip().startswith(SKIP_PREFIXES):
            continue
        # strip optional title after space
        path_part = target.split()[0].strip()
        if path_part.startswith(SKIP_PREFIXES):
            continue
        path_part = path_part.replace("\\", "/")
        if URI_SCHEME_RE.match(path_part) or SIBLING_RE.match(path_part):
            continue
        frag = ""
        if "#" in path_part:
            path_part, frag = path_part.split("#", 1)
        # drop :112 / #L112 line suffix (both forms are used across docs)
        path_part = LINE_SUFFIX_RE.sub("", path_part)
        if not path_part:
            continue
        if path_part.startswith("/"):
            resolved = root / path_part.lstrip("/")
        else:
            resolved = (md.parent / path_part).resolve()
        try:
            resolved.relative_to(root.resolve())
        except ValueError:
            broken.append((str(md.relative_to(root)), target, "outside repo"))
            continue
        if not resolved.exists():
            broken.append((str(md.relative_to(root)), target, "missing"))
    return broken


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("root", nargs="?", default=".", type=Path)
    ap.add_argument("--prefix", action="append", default=[], help="only report files under these prefixes")
    ap.add_argument("--exclude-prefix", action="append", default=[], help="skip reporting under prefixes")
    args = ap.parse_args()
    root = args.root.resolve()
    all_broken: list[tuple[str, str, str]] = []
    for md in iter_md_files(root):
        rel = str(md.relative_to(root))
        if args.prefix and not any(rel.startswith(p) for p in args.prefix):
            continue
        if args.exclude_prefix and any(rel.startswith(p) for p in args.exclude_prefix):
            continue
        all_broken.extend(check_file(md, root))

    # dedupe
    seen: set[tuple[str, str, str]] = set()
    uniq: list[tuple[str, str, str]] = []
    for b in all_broken:
        if b not in seen:
            seen.add(b)
            uniq.append(b)

    print(f"root={root}")
    print(f"broken_links={len(uniq)}")
    for src, tgt, why in sorted(uniq):
        print(f"{src} -> {tgt} ({why})")
    return 1 if uniq else 0


if __name__ == "__main__":
    sys.exit(main())
