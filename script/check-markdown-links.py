#!/usr/bin/env python3
"""Check relative markdown links under a repo root. Skips http(s), mailto, anchors-only."""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

LINK_RE = re.compile(r"!\[[^\]]*\]\(([^)]+)\)|\[[^\]]*\]\(([^)]+)\)")
SKIP_PREFIXES = ("http://", "https://", "mailto:", "#")


def iter_md_files(root: Path) -> list[Path]:
    out: list[Path] = []
    for p in root.rglob("*.md"):
        if ".git" in p.parts or "node_modules" in p.parts:
            continue
        out.append(p)
    return sorted(out)


def check_file(md: Path, root: Path) -> list[tuple[str, str, str]]:
    broken: list[tuple[str, str, str]] = []
    text = md.read_text(encoding="utf-8", errors="replace")
    for m in LINK_RE.finditer(text):
        target = m.group(1) or m.group(2)
        if not target or target.strip().startswith(SKIP_PREFIXES):
            continue
        # strip optional title after space
        path_part = target.split()[0].strip()
        if path_part.startswith(SKIP_PREFIXES):
            continue
        frag = ""
        if "#" in path_part:
            path_part, frag = path_part.split("#", 1)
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
