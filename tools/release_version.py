#!/usr/bin/env python3
"""Single-source release version parser, Android versionCode calculator, and Desktop version sync.

Used by `.github/workflows/release.yml` so Android APK, Windows Portable ZIP, GitHub Release,
and mio.minestars.cn all share one strict SemVer derived from the release tag (`vX.Y.Z[-pre]`).
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from dataclasses import dataclass
from pathlib import Path

SEMVER_TAG_RE = re.compile(
    r"^v?(?P<major>0|[1-9]\d*)\.(?P<minor>0|[1-9]\d*)\.(?P<patch>0|[1-9]\d*)"
    r"(?:-(?P<pre>[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?$"
)
PRE_RANK_RE = re.compile(r"^(alpha|beta|rc)(?:\.(\d+))?$", re.IGNORECASE)


@dataclass(frozen=True)
class ReleaseVersion:
    tag: str
    version: str
    version_code: int
    channel: str
    is_prerelease: bool


def compute_android_version_code(
    major: int, minor: int, patch: int, prerelease: str | None
) -> int:
    """Compute a strictly monotonic Android versionCode from SemVer components.

    Layout (safe well below Android's 2,100,000,000 ceiling):
        major * 10_000_000 + minor * 100_000 + patch * 1_000 + suffix_offset
    where suffix_offset is:
        - alpha.N -> 100 + min(N, 299)
        - beta.N  -> 400 + min(N, 299)
        - rc.N    -> 700 + min(N, 298)
        - other   -> 50
        - stable  -> 999
    """
    if major > 200 or minor > 99 or patch > 99:
        raise ValueError(
            f"SemVer component out of Android versionCode range (max 200.99.99): {major}.{minor}.{patch}"
        )
    base = major * 10_000_000 + minor * 100_000 + patch * 1_000
    if not prerelease:
        offset = 999
    else:
        m = PRE_RANK_RE.match(prerelease)
        if m:
            kind = m.group(1).lower()
            num = int(m.group(2)) if m.group(2) is not None else 0
            if kind == "alpha":
                offset = 100 + min(num, 299)
            elif kind == "beta":
                offset = 400 + min(num, 299)
            else:
                offset = 700 + min(num, 298)
        else:
            offset = 50
    return max(base + offset, 2)


def parse_release_tag(raw_tag: str, channel_override: str = "auto") -> ReleaseVersion:
    cleaned = raw_tag.strip()
    m = SEMVER_TAG_RE.match(cleaned)
    if not m:
        raise ValueError(
            f"非法发布版本号 `{raw_tag}`，必须符合语义化版本格式（如 v0.2.0 或 v0.2.0-beta.1）"
        )
    major = int(m.group("major"))
    minor = int(m.group("minor"))
    patch = int(m.group("patch"))
    pre = m.group("pre")
    version = f"{major}.{minor}.{patch}" + (f"-{pre}" if pre else "")
    tag = f"v{version}"
    is_prerelease = bool(pre)
    code = compute_android_version_code(major, minor, patch, pre)

    ch = channel_override.strip().lower()
    if ch == "auto":
        channel = "beta" if is_prerelease else "stable"
    elif ch in ("beta", "stable"):
        channel = ch
    else:
        raise ValueError(f"非法 channel `{channel_override}`，仅支持 auto / beta / stable")

    return ReleaseVersion(
        tag=tag,
        version=version,
        version_code=code,
        channel=channel,
        is_prerelease=is_prerelease,
    )


def apply_desktop_version(repo_root: Path, version: str) -> None:
    """Update version in desktop/package.json, tauri.conf.json, and src-tauri/Cargo.toml."""
    # Validate SemVer before touching files
    parsed = parse_release_tag(version)
    ver = parsed.version

    for rel in ("desktop/package.json", "desktop/src-tauri/tauri.conf.json"):
        p = repo_root / rel
        data = json.loads(p.read_text(encoding="utf-8"))
        data["version"] = ver
        p.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    cargo_path = repo_root / "desktop/src-tauri/Cargo.toml"
    lines = cargo_path.read_text(encoding="utf-8").splitlines(keepends=True)
    in_package = False
    replaced = False
    out: list[str] = []
    for line in lines:
        stripped = line.strip()
        if stripped.startswith("[") and stripped.endswith("]"):
            in_package = stripped == "[package]"
        if in_package and not replaced and re.match(r'^version\s*=\s*"[^"]*"\s*$', stripped):
            eol = "\r\n" if line.endswith("\r\n") else "\n"
            out.append(f'version = "{ver}"{eol}')
            replaced = True
        else:
            out.append(line)
    if not replaced:
        raise RuntimeError(f"未在 {cargo_path} 的 [package] 段找到 version 字段")
    cargo_path.write_text("".join(out), encoding="utf-8")


def main(argv: list[str] | None = None) -> int:
    for stream in (sys.stdout, sys.stderr):
        reconfigure = getattr(stream, "reconfigure", None)
        if callable(reconfigure):
            reconfigure(encoding="utf-8", errors="replace")

    parser = argparse.ArgumentParser(description="Mio release version utility")
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_parse = sub.add_parser("parse", help="Validate tag and print resolved version fields")
    p_parse.add_argument("--tag", required=True)
    p_parse.add_argument("--channel", default="auto")
    p_parse.add_argument("--github-output", default="")

    p_apply = sub.add_parser("apply-desktop-version", help="Sync desktop manifest versions in workspace")
    p_apply.add_argument("--version", required=True)
    p_apply.add_argument("--root", default=str(Path(__file__).resolve().parent.parent))

    args = parser.parse_args(argv)
    if args.cmd == "parse":
        info = parse_release_tag(args.tag, args.channel)
        kv = {
            "tag": info.tag,
            "version": info.version,
            "version_code": str(info.version_code),
            "channel": info.channel,
            "is_prerelease": "true" if info.is_prerelease else "false",
        }
        if args.github_output:
            with Path(args.github_output).open("a", encoding="utf-8") as fh:
                for k, v in kv.items():
                    fh.write(f"{k}={v}\n")
        print(json.dumps(kv, ensure_ascii=False))
        return 0

    if args.cmd == "apply-desktop-version":
        apply_desktop_version(Path(args.root), args.version)
        print(f"apply-desktop-version OK: synced desktop manifests to {args.version}")
        return 0

    return 1


if __name__ == "__main__":
    raise SystemExit(main())
