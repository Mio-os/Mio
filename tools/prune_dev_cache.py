#!/usr/bin/env python3
"""Automatic Cargo dev/test cache ceiling guard for Mio.

Prevents `CARGO_TARGET_DIR/debug` from silently growing to tens or hundreds of GB
on Windows MSVC (Cargo never garbage-collects old `<crate>/<hash>` build dirs or
`incremental/` sessions). Runs automatically inside `tools/pre_commit_check.py`
and can also be invoked standalone:

    python tools/prune_dev_cache.py [--max-gb 10] [--min-free-gb 35] [--force] [--dry-run]

Safety guarantees:
  - ONLY touches `<CARGO_TARGET_DIR>/debug` (never `release/`, never `aarch64-linux-android/`,
    never `crates/` or user files).
  - Tolerates locked files gracefully when another cargo build is active.
"""

from __future__ import annotations

import argparse
import os
import shutil
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DEFAULT_MAX_DEBUG_GB = 10.0
DEFAULT_MIN_FREE_GB = 35.0
BYTES_PER_GB = 1024.0 ** 3


def dir_size_bytes(path: Path) -> int:
    if not path.exists():
        return 0
    total = 0
    stack = [path]
    while stack:
        cur = stack.pop()
        try:
            with os.scandir(cur) as it:
                for entry in it:
                    try:
                        if entry.is_symlink():
                            continue
                        if entry.is_dir(follow_symlinks=False):
                            stack.append(Path(entry.path))
                        else:
                            total += entry.stat(follow_symlinks=False).st_size
                    except OSError:
                        pass
        except OSError:
            pass
    return total


def _remove_tree(path: Path, dry_run: bool) -> int:
    if not path.exists():
        return 0
    size = dir_size_bytes(path)
    if dry_run:
        return size
    if path.is_file() or path.is_symlink():
        try:
            path.unlink()
            return size
        except OSError:
            return 0

    def _on_err(_func, _p, _exc):
        # Skip actively locked files gracefully (e.g., concurrent cargo build).
        return None

    shutil.rmtree(path, onerror=_on_err)
    remaining = dir_size_bytes(path) if path.exists() else 0
    return max(0, size - remaining)


def _prune_stale_build_hashes(debug_dir: Path, dry_run: bool) -> int:
    """In Cargo's `debug/build/<crate>/<hash>` layout, keep only the newest hash per crate."""
    build_dir = debug_dir / "build"
    if not build_dir.is_dir():
        return 0
    freed = 0
    try:
        crate_entries = [Path(e.path) for e in os.scandir(build_dir) if e.is_dir(follow_symlinks=False)]
    except OSError:
        return 0

    for crate_dir in crate_entries:
        try:
            sub_dirs = [Path(e.path) for e in os.scandir(crate_dir) if e.is_dir(follow_symlinks=False)]
        except OSError:
            continue
        if len(sub_dirs) <= 1:
            continue
        # Only prune nested Cargo hash directories (contain out/ or fingerprint/artifact outputs),
        # keep the most recently modified one.
        sub_dirs.sort(key=lambda p: p.stat().st_mtime if p.exists() else 0.0, reverse=True)
        for stale in sub_dirs[1:]:
            freed += _remove_tree(stale, dry_run=dry_run)
    return freed


def resolve_cargo_target_dir(root: Path = ROOT) -> Path:
    env_dir = os.environ.get("CARGO_TARGET_DIR", "").strip()
    if env_dir:
        return Path(env_dir)
    return root / "core-rs" / "target"


def prune_dev_cache(
    target_dir: Path,
    max_debug_gb: float = DEFAULT_MAX_DEBUG_GB,
    min_free_gb: float = DEFAULT_MIN_FREE_GB,
    force: bool = False,
    dry_run: bool = False,
) -> dict[str, float | bool]:
    debug_dir = target_dir / "debug"
    probe_dir = debug_dir if debug_dir.exists() else (target_dir if target_dir.exists() else target_dir.parent)
    try:
        free_gb = shutil.disk_usage(probe_dir).free / BYTES_PER_GB
    except OSError:
        free_gb = -1.0
    if not debug_dir.is_dir():
        return {"triggered": False, "freed_gb": 0.0, "before_gb": 0.0, "after_gb": 0.0, "free_gb": free_gb}

    before_bytes = dir_size_bytes(debug_dir)
    before_gb = before_bytes / BYTES_PER_GB

    should_prune = force or before_gb > max_debug_gb or (free_gb < min_free_gb and before_gb > 1.0)
    if not should_prune:
        return {
            "triggered": False,
            "freed_gb": 0.0,
            "before_gb": before_gb,
            "after_gb": before_gb,
            "free_gb": free_gb,
        }

    freed_bytes = 0
    # Step 1: always wipe unbounded incremental cache first.
    inc_dir = debug_dir / "incremental"
    if inc_dir.is_dir():
        freed_bytes += _remove_tree(inc_dir, dry_run=dry_run)

    # Step 2: prune stale historical `<crate>/<hash>` dirs while keeping newest 1 per crate.
    freed_bytes += _prune_stale_build_hashes(debug_dir, dry_run=dry_run)

    # Step 3: remove stray root `.pdb` files inside debug/.
    try:
        for entry in os.scandir(debug_dir):
            if entry.is_file(follow_symlinks=False) and entry.name.lower().endswith(".pdb"):
                freed_bytes += _remove_tree(Path(entry.path), dry_run=dry_run)
    except OSError:
        pass

    after_bytes = max(0, before_bytes - freed_bytes) if dry_run else dir_size_bytes(debug_dir)
    after_gb = after_bytes / BYTES_PER_GB

    # Step 4: if still above ceiling (or force), wipe entire `debug/` (release/ & android targets untouched).
    if force or after_gb > max_debug_gb:
        freed_bytes += _remove_tree(debug_dir, dry_run=dry_run)
        after_bytes = 0 if dry_run else dir_size_bytes(debug_dir)
        after_gb = after_bytes / BYTES_PER_GB

    try:
        free_after_gb = shutil.disk_usage(target_dir).free / BYTES_PER_GB
    except OSError:
        free_after_gb = free_gb

    return {
        "triggered": True,
        "freed_gb": freed_bytes / BYTES_PER_GB,
        "before_gb": before_gb,
        "after_gb": after_gb,
        "free_gb": free_after_gb,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Auto-prune stale Cargo target/debug caches.")
    parser.add_argument(
        "--max-gb",
        type=float,
        default=float(os.environ.get("MIO_MAX_RUST_DEBUG_GB", str(DEFAULT_MAX_DEBUG_GB))),
        help="Auto-prune threshold for target/debug in GB (default: 10)",
    )
    parser.add_argument(
        "--min-free-gb",
        type=float,
        default=DEFAULT_MIN_FREE_GB,
        help="Trigger pruning early when free disk space drops below this GB (default: 35)",
    )
    parser.add_argument("--force", action="store_true", help="Force clean target/debug immediately")
    parser.add_argument("--dry-run", action="store_true", help="Report reclaimable bytes without deleting")
    parser.add_argument("--verbose", action="store_true", help="Always print status even when under threshold")
    args = parser.parse_args(argv)

    target_dir = resolve_cargo_target_dir()
    res = prune_dev_cache(
        target_dir=target_dir,
        max_debug_gb=args.max_gb,
        min_free_gb=args.min_free_gb,
        force=args.force,
        dry_run=args.dry_run,
    )
    if res["triggered"] and res["freed_gb"] >= 0.01:
        tag = "[dry-run] " if args.dry_run else ""
        print(
            f"dev-cache ✓ {tag}自动清理 Rust debug 过期缓存，释放 {res['freed_gb']:.2f} GB"
            f"（debug: {res['before_gb']:.2f} -> {res['after_gb']:.2f} GB，盘空余 {res['free_gb']:.2f} GB）"
        )
    elif args.verbose:
        print(
            f"dev-cache ✓ Rust debug 当前 {res['after_gb']:.2f} GB <= 上限 {args.max_gb:.1f} GB"
            f"（盘空余 {res['free_gb']:.2f} GB）"
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
