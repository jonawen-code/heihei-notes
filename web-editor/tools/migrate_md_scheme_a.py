#!/usr/bin/env python3
"""
V2.6.8-heynote: Migrate existing `notes-md/` files to Scheme A naming:
    `<title>__<id_prefix_8>.md`

Safety defaults:
- Runs in read-only `--dry-run` mode by default. Nothing is renamed unless `--apply` is passed.
- Never overwrites an existing target file.
- Files without YAML frontmatter `id` and any naming collisions are reported separately.
- Handles variable-length legacy IDs cleanly (e.g., `miui_12` -> `miui_12`).

Usage:
    python web-editor/tools/migrate_md_scheme_a.py --root "\\\\192.168.31.94\\...\\notes-md"
    python web-editor/tools/migrate_md_scheme_a.py --root /data/notes-md --apply
"""

import argparse
import re
import sys
from collections import defaultdict
from pathlib import Path
from typing import Optional

MAX_FILENAME_LENGTH = 50
SHORT_ID_LENGTH = 8
FRONTMATTER_RE = re.compile(r"^---\r?\n(.*?)\r?\n---", re.S)
ID_RE = re.compile(r'^id:\s*["\']?([^"\'\r\n]+)["\']?', re.M)
H1_RE = re.compile(r"^#\s+(.*)$", re.M)
FORBIDDEN_RE = re.compile(r'[<>:"/\\|?*]')
WS_RE = re.compile(r"\s+")


def sanitize_filename(title: str) -> str:
    cleaned = FORBIDDEN_RE.sub("_", title or "")
    cleaned = WS_RE.sub(" ", cleaned)[:MAX_FILENAME_LENGTH].strip("_ ")
    return cleaned or "untitled"


def extract_meta(md_path: Path) -> tuple[Optional[str], str]:
    text = md_path.read_text(encoding="utf-8", errors="ignore")
    fm_match = FRONTMATTER_RE.match(text)
    fm = fm_match.group(1) if fm_match else ""
    body = text[fm_match.end():] if fm_match else text

    id_match = ID_RE.search(fm)
    note_id = id_match.group(1).strip() if id_match else None

    h1_match = H1_RE.search(body)
    title = h1_match.group(1).strip() if h1_match else md_path.stem
    return note_id, title


def target_stem(title: str, note_id: str, full_id: bool = False) -> str:
    base = sanitize_filename(title)
    suffix = note_id if full_id else note_id[:SHORT_ID_LENGTH]
    return f"{base}__{suffix}"


def main() -> int:
    parser = argparse.ArgumentParser(description="Migrate notes-md filenames to Scheme A (dry-run by default).")
    parser.add_argument("--root", required=True, help="Path to the notes-md directory.")
    parser.add_argument("--apply", action="store_true", help="Actually perform renames (default: dry-run preview).")
    args = parser.parse_args()

    root = Path(args.root)
    if not root.is_dir():
        print(f"ERROR: Directory not found: {root}", file=sys.stderr)
        return 1

    files = sorted(p for p in root.rglob("*.md") if not p.name.startswith("."))
    already_ok = []
    no_id = []
    planned = []
    target_claims = defaultdict(list)

    for path in files:
        rel = path.relative_to(root)
        note_id, title = extract_meta(path)
        if not note_id:
            no_id.append(str(rel))
            continue

        expected_name = f"{target_stem(title, note_id)}.md"
        target_path = path.with_name(expected_name)
        target_rel = target_path.relative_to(root)

        if path.name == expected_name:
            already_ok.append(str(rel))
            target_claims[str(target_rel)].append(str(rel))
            continue

        planned.append((path, target_path, note_id, title))
        target_claims[str(target_rel)].append(str(rel))

    collisions = {t: srcs for t, srcs in target_claims.items() if len(srcs) > 1}
    safe_renames = []
    blocked = []

    for src, dst, note_id, title in planned:
        src_rel = str(src.relative_to(root))
        dst_rel = str(dst.relative_to(root))
        if dst_rel in collisions:
            blocked.append((src_rel, dst_rel, note_id, "collision_in_plan"))
        elif dst.exists() and dst.resolve() != src.resolve():
            blocked.append((src_rel, dst_rel, note_id, "target_already_exists"))
        else:
            safe_renames.append((src, dst, note_id))

    mode_label = "APPLY" if args.apply else "DRY-RUN (read-only)"
    print(f"=== HeyNote notes-md Scheme A Migration [{mode_label}] ===")
    print(f"Root: {root}")
    print(f"Total .md files : {len(files)}")
    print(f"Already Scheme A: {len(already_ok)}")
    print(f"Safe to rename  : {len(safe_renames)}")
    print(f"No YAML id      : {len(no_id)}")
    print(f"Blocked/Conflict: {len(blocked)}")

    if no_id:
        print("\n[NO YAML ID]")
        for item in no_id:
            print(f"  - {item}")

    if blocked:
        print("\n[BLOCKED / CONFLICTS]")
        for src_rel, dst_rel, note_id, reason in blocked:
            print(f"  - {src_rel} -> {dst_rel} (id={note_id}, reason={reason})")

    if safe_renames:
        print("\n[PLANNED RENAMES]")
        for src, dst, note_id in safe_renames:
            print(f"  {src.relative_to(root)}  ->  {dst.relative_to(root)}  (id={note_id})")

    if not args.apply:
        print("\nDry-run complete. Re-run with --apply after reviewing the plan above.")
        return 0

    renamed_count = 0
    for src, dst, _ in safe_renames:
        if dst.exists():
            print(f"SKIP (exists): {src} -> {dst}")
            continue
        src.rename(dst)
        renamed_count += 1

    print(f"\nDone. Renamed {renamed_count} file(s).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
