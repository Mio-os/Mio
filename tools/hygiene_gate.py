#!/usr/bin/env python3
"""Mechanical code-hygiene gate (hygieneGate) for Mio.

Prevents recurring small detail regressions across Rust & Kotlin:
  H1. Kotlin `runCatching { ... }.onSuccess { ... }` without `.onFailure` / `.getOr*` / `.exceptionOrNull()`
      or explicit `// best-effort:` rationale (prevents silent error swallowing).
  H2. Kotlin typed empty `catch (x: Type) {}` with neither handling nor rationale comment.
  H3. Rust `core/crates/` & `core/platforms/` production `.stderr(Stdio::null())` dropping
      subprocess crash diagnostics (unless marked `// best-effort: <reason>`).
  H4. Android `android/feature/**/*ViewModel.kt` combining Repository flows into `loaded = false` skeleton state
      must guard each auxiliary Repository flow per `combine(...)` block with `.catch` / `.onStart` /
      resilient fallback (or `// combine-guarded: <reason>`).
  H5. Rust `core/crates/` production code must NOT call `std::env::temp_dir()` directly (Android SELinux
      blocks `/data/local/tmp` with EACCES; use `data_dir` / `workspace_root` / source DB dir, or explicitly
      mark `// temp-dir-ok: <reason>`).
  H6. Rust tool argument parsers in `core/crates/` must NOT clamp raw `arg_usize` / `as_u64` / `as_i64`
      directly to `.clamp(1, ...)` / `.max(1)` (silently turns `0` into `1`; use `opt_positive_*` or
      `.filter(|&v| v > 0)`).
  H7. Android dialog files (`android/feature/**/*Dialog*.kt`) must NOT use `surfaceContainerLowest` inside dialog
      surfaces (nearly pure black in dark mode, clashing with `surfaceContainerHigh`; use `AppDialogInsetSurface`
      or `surfaceContainer` instead).
  H8. Rust `core/crates/` & `core/platforms/` production code must NOT construct `reqwest::Client::new()`
      directly (lacks connect/request timeouts; use `reqwest::Client::builder().connect_timeout(...).timeout(...)`).
  H9. Kotlin `android/api/remote/src/main/` production code must NOT wrap suspending `client.*(...)` RPC calls
      in raw `runCatching { ... }` (swallows `CancellationException`; use `runSuspendCatching { ... }`).
  H10. Kotlin production code must NOT use raw `runCatching { ... }` inside `mapLatest`/`flatMapLatest`/`collectLatest`
       blocks (swallows `*Latest` `CancellationException` and flashes stale/empty UI state; use `runSuspendCatching`
       or pure `.close()` / `// non-suspend-ok:` for synchronous cleanup).
  H11. Kotlin production code must NOT call `.start()` on `kotlin.concurrent.thread(...) { ... }` (defaults to
       `start = true`; chaining `.start()` throws `IllegalThreadStateException` at runtime).
  H12. Rust `core/crates/` & `core/platforms/` production code must NOT call `mpsc::unbounded_channel()`
       (unbounded backpressure causes OOM; use bounded `mpsc::channel(cap)`).
  H13. Rust `core/crates/` & `core/platforms/` production code must NOT pass bare `"powershell.exe"` /
       `"powershell"` / `"pwsh"` / `"cmd.exe"` / `"cmd"` to `Command::new(...)` (Windows CWD binary planting
       hijack; resolve an absolute trusted path under `%SystemRoot%` / `%ProgramFiles%`).
  H14. Rust `core/crates/` & `core/platforms/` production code must NOT use
       `while let Ok(Some(...)) = ...chunk().await` (silently truncates HTTP/SSE responses on mid-stream
       network error; propagate `chunk().await?` or match `Err(e)` explicitly).
  H15. Rust `core/crates/` & `core/platforms/` production code outside `mio-llm/src/{media_io.rs,util.rs}`
       must NOT call `parse_safe_local_media_path(...)` directly (it only validates path syntax, NOT
       authorized `allowed_roots` containment or `is_denied_internal_file`; use `MediaResolver` or
       `read_authorized_local_document_snippet` instead).
  H16. Kotlin `shouldOverrideUrlLoading(...) { ... }` (runs on Android Main Thread) must NOT call blocking DNS
       (`WebGrabSsrfGuard.checkUrl(...)` or `InetAddress.getAllByName(...)`), which throws
       `NetworkOnMainThreadException` and breaks redirects; use zero-DNS `WebGrabSsrfGuard.checkUrlLexical(...)`
       on the main thread and run full DNS resolution in background `shouldInterceptRequest`.
  H17. Kotlin production code must NOT call `File.deleteRecursively()` (follows symlinks and Windows NTFS
       junctions outside the target tree; use `com.mine.mio.core.model.deleteTreeNoFollow` or
       `FileOps.deleteTreeNoFollow`).
  H18. Rust `core/crates/` & `core/platforms/` production code must NOT write case-sensitive comparisons
       on RFC-case-insensitive schemes/prefixes (`http://`, `https://`, `file://`, `ws://`, `wss://`, `bytes=`,
       `Bearer `, `Basic `), boolean `std::env::var(...)` switches, `.git` directory names, or `path.extension()`
       equality (use `mio_model::text_case` primitives: `parse_env_bool`, `has_http_scheme`, `has_ws_scheme`,
       `strip_prefix_ignore_ascii_case`, `is_git_dir_name`, `path_has_ext_ignore_ascii_case`).
  H19. Kotlin production code must NOT call `isXIncludeAware` or `setXIncludeAware(...)` on Android XML
       parsers (Android Harmony `DocumentBuilderFactoryImpl` / `SAXParserFactoryImpl` throws
       `UnsupportedOperationException` at runtime even though Desktop JVM tests pass).
  H20. Android chat timeline (`android/feature/chat/`) production code must NOT set `reverseLayout = true`
       (main chat is locked to forward list + `MessageScrollController` / `StickToBottomSpring`
       per ADR-0004).
  H21. Desktop Tauri shell (`desktop/src-tauri/`) must stay a thin window/overlay shell: `src/` allows
       only `main.rs`, `lib.rs`, `window_bounds.rs` (0 subdirs), `[dependencies]` allows only
       `tauri`/`serde`/`serde_json`/`mio-desktop-host` (path `../../core/platforms/desktop-host`),
       and `core/platforms/desktop-host/Cargo.toml` allows only `serde`/`serde_json`/`getrandom`.
"""

from __future__ import annotations

import re
import tomllib
from pathlib import Path

KOTLIN_ROOTS = ("android/app", "android/api", "android/feature", "android/client", "android/platform")
CORE_RUST_ROOTS = ("core/crates", "core/platforms")
TYPED_EMPTY_CATCH_RE = re.compile(r"\bcatch\s*\(\s*[A-Za-z_][A-Za-z0-9_]*\s*:\s*[^)]+\)\s*\{\s*\}")
KT_DIALOG_LOWEST_SURFACE_RE = re.compile(r"\bsurfaceContainerLowest\b")
RS_STDERR_NULL_RE = re.compile(r"\.stderr\s*\(\s*(?:std::process::)?Stdio::null\(\s*\)\s*\)")
RS_TEMP_DIR_RE = re.compile(r"\b(?:std::env::)?temp_dir\s*\(\s*\)")
RS_RAW_ZERO_CLAMP_RE = re.compile(
    r"(?:arg_usize\s*\([^)]*\)|args\.get\s*\([^)]*\)\s*\.and_then\s*\(\s*Value::as_(?:u64|i64)\s*\))"
    r"\s*(?:\.unwrap_or\s*\([^)]*\)\s*\.(?:clamp\s*\(\s*1\b|max\s*\(\s*1\s*\))|\.map\s*\(\s*\|\s*[A-Za-z_][A-Za-z0-9_]*\s*\|\s*[A-Za-z_][A-Za-z0-9_]*\.clamp\s*\(\s*1\b)",
    re.S,
)
RS_REQWEST_CLIENT_NEW_RE = re.compile(r"\breqwest::Client::new\s*\(\s*\)")
KT_REMOTE_CLIENT_RPC_RE = re.compile(
    r"\bclient\.(?:get|getOrNull|getBytesOrNull|post|postEmpty|postBytesForJson|put|patch|delete|downloadToFile)\s*(?:<[^()\n]+>)?\s*\("
)
KT_LATEST_OP_RE = re.compile(r"\b(mapLatest|flatMapLatest|collectLatest)\s*\{")
KT_RAW_RUN_CATCHING_RE = re.compile(r"(?<![A-Za-z0-9_])runCatching\s*\{")
KT_PURE_CLOSE_RE = re.compile(r"^\s*[A-Za-z0-9_.?]+\.close\(\s*\)\s*$")
KT_THREAD_DOUBLE_START_RE = re.compile(r"\bthread\s*(?:\([^)]*\))?\s*\{")
RS_UNBOUNDED_CHANNEL_RE = re.compile(r"\bunbounded_channel\s*(?:::<[^>]+>)?\s*\(\s*\)")
RS_BARE_WIN_SHELL_RE = re.compile(
    r'\bCommand::new\s*\(\s*"(?:powershell(?:\.exe)?|pwsh(?:\.exe)?|cmd(?:\.exe)?)"\s*\)',
    re.IGNORECASE,
)
RS_SILENT_CHUNK_LOOP_RE = re.compile(
    r"\bwhile\s+let\s+Ok\s*\(\s*Some\s*\([^)]*\)\s*\)\s*=\s*[^\n;{}]*\.chunk\s*\(\s*\)\s*\.await\b"
)
RS_RAW_LOCAL_MEDIA_PATH_RE = re.compile(r"\bparse_safe_local_media_path\s*\(")
RS_H18_ENV_VAR_RE = re.compile(r'\bstd::env::var\s*\(\s*"([^"]+)"\s*\)')
RS_H18_RFC_PREFIX_RE = re.compile(
    r'\.(?:starts_with|strip_prefix)\s*\(\s*"(https?://|ws://|wss://|file:///|file://|bytes=|Bearer\s+|Basic\s+)"\s*\)'
)
RS_H18_GIT_EQ_RE = re.compile(r'(?:==|!=)\s*(?:Some\s*\(\s*)?"\.git"\s*\)?')
RS_H18_EXT_EQ_RE = re.compile(
    r'\.extension\s*\(\s*\)\s*\.and_then\s*\([^;\n]*?\)\s*(?:==|!=)\s*Some\s*\(\s*"[a-zA-Z0-9]+"\s*\)'
)
RS_H18_ALLOWLIST = {
    "core/crates/mio-model/src/text_case.rs",
}
RS_RAW_LOCAL_MEDIA_ALLOWLIST = {
    "core/crates/mio-llm/src/media_io.rs",
    "core/crates/mio-llm/src/util.rs",
}
KT_SHOULD_OVERRIDE_URL_RE = re.compile(r"\boverride\s+fun\s+shouldOverrideUrlLoading\s*\([^)]*\)\s*:\s*Boolean\s*\{")
KT_BLOCKING_DNS_RE = re.compile(r"\b(?:WebGrabSsrfGuard\.checkUrl|InetAddress\.getAllByName)\s*\(")
KT_DELETE_RECURSIVELY_RE = re.compile(r"\.deleteRecursively\s*\(\s*\)")
KT_ANDROID_XINCLUDE_RE = re.compile(r"\b(?:isXIncludeAware|setXIncludeAware)\b")


def _find_matching_brace(text: str, open_pos: int) -> int:
    depth = 0
    in_str: str | None = None
    in_line_comment = False
    in_block_comment = False
    i = open_pos
    n = len(text)
    while i < n:
        ch = text[i]
        nxt = text[i + 1] if i + 1 < n else ""
        if in_line_comment:
            if ch == "\n":
                in_line_comment = False
            i += 1
            continue
        if in_block_comment:
            if ch == "*" and nxt == "/":
                in_block_comment = False
                i += 2
                continue
            i += 1
            continue
        if in_str:
            if ch == "\\":
                i += 2
                continue
            if ch == in_str:
                in_str = None
            i += 1
            continue
        if ch == "/" and nxt == "/":
            in_line_comment = True
            i += 2
            continue
        if ch == "/" and nxt == "*":
            in_block_comment = True
            i += 2
            continue
        if ch in ('"', "'"):
            in_str = ch
            i += 1
            continue
        if ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return i
        i += 1
    return -1


def _iter_prod_kotlin(root: Path, errors: list[str] | None = None):
    for top in KOTLIN_ROOTS:
        base = root / top
        if not base.is_dir():
            if errors is not None:
                errors.append(f"hygieneGate: Kotlin 扫描根目录缺失 `{top}`（防空转 fail-closed）")
            continue
        for p in sorted(base.rglob("*.kt")):
            parts = p.relative_to(root).parts
            if "build" in parts or "test" in parts or "androidTest" in parts or "jvmTest" in parts:
                continue
            yield p


def _check_kotlin_run_catching(rel: str, text: str, errors: list[str]) -> None:
    idx = 0
    while True:
        pos = text.find("runCatching", idx)
        if pos < 0:
            break
        idx = pos + len("runCatching")
        if pos > 0 and (text[pos - 1].isalnum() or text[pos - 1] == "_"):
            continue
        j = idx
        while j < len(text) and text[j] in " \t\r\n":
            j += 1
        if j >= len(text) or text[j] != "{":
            continue
        close_rc = _find_matching_brace(text, j)
        if close_rc < 0:
            continue

        # Follow chained calls `.onSuccess { ... }`, `.onFailure { ... }`, `.getOr...`, etc.
        cursor = close_rc + 1
        chain_names: list[str] = []
        chain_end = cursor
        while True:
            k = cursor
            while k < len(text) and text[k] in " \t\r\n":
                k += 1
            if k >= len(text) or text[k] != ".":
                break
            m = re.match(r"\.\s*([A-Za-z_][A-Za-z0-9_]*)", text[k:])
            if not m:
                break
            name = m.group(1)
            chain_names.append(name)
            after_name = k + m.end()
            while after_name < len(text) and text[after_name] in " \t\r\n":
                after_name += 1
            if after_name < len(text) and text[after_name] == "(":
                depth = 0
                q = after_name
                while q < len(text):
                    if text[q] == "(":
                        depth += 1
                    elif text[q] == ")":
                        depth -= 1
                        if depth == 0:
                            after_name = q + 1
                            break
                    q += 1
                while after_name < len(text) and text[after_name] in " \t\r\n":
                    after_name += 1
            if after_name < len(text) and text[after_name] == "{":
                end_blk = _find_matching_brace(text, after_name)
                if end_blk < 0:
                    break
                cursor = end_blk + 1
            else:
                cursor = after_name
            chain_end = cursor

        if "onSuccess" in chain_names:
            handled = any(
                n == "onFailure"
                or n.startswith("getOr")
                or n in ("exceptionOrNull", "fold", "recover", "recoverCatching")
                for n in chain_names
            )
            if not handled:
                line_start = text.rfind("\n", 0, pos) + 1
                prev_line_start = text.rfind("\n", 0, max(0, line_start - 1)) + 1
                context = text[prev_line_start:chain_end]
                if "best-effort:" not in context:
                    ln = text[:pos].count("\n") + 1
                    errors.append(
                        f"hygieneGate[H1]: {rel}:{ln} `runCatching {{ ... }}.onSuccess` 缺少 `.onFailure` / 诊断日志（禁止静默吞错；确属尽力而为请标注 `// best-effort: <原因>`）"
                    )


def _check_kotlin_empty_catch(rel: str, text: str, errors: list[str]) -> None:
    for m in TYPED_EMPTY_CATCH_RE.finditer(text):
        ln = text[: m.start()].count("\n") + 1
        errors.append(
            f"hygieneGate[H2]: {rel}:{ln} 出现无日志且无说明注释的空 `catch` 块（禁止静默吞错）"
        )


RUST_TEST_MOD_RE = re.compile(r"#\[cfg\((?:test|all\([^)]*\btest\b[^)]*\))\)\]")
REPO_PARAM_RE = re.compile(
    r"\b(?:private\s+|internal\s+)?(?:val\s+)?([A-Za-z_][A-Za-z0-9_]*)\s*:\s*(?:[A-Za-z0-9_.]*\.)?[A-Za-z0-9_]*Repository\b"
)
LOCAL_FLOW_VAL_RE = re.compile(
    r"\b(?:private\s+)?val\s+([A-Za-z_][A-Za-z0-9_]*)(?:\s*:[^=\n]+)?\s*=\s*(.+?)(?=\n\s*(?:private\s+|internal\s+|override\s+|val\s+|var\s+|fun\s+|init\b|\}))",
    re.S,
)


def _find_matching_delim(text: str, open_pos: int, open_ch: str, close_ch: str) -> int:
    depth = 0
    in_str: str | None = None
    in_line_comment = False
    in_block_comment = False
    i = open_pos
    n = len(text)
    while i < n:
        ch = text[i]
        nxt = text[i + 1] if i + 1 < n else ""
        if in_line_comment:
            if ch == "\n":
                in_line_comment = False
            i += 1
            continue
        if in_block_comment:
            if ch == "*" and nxt == "/":
                in_block_comment = False
                i += 2
                continue
            i += 1
            continue
        if in_str:
            if ch == "\\":
                i += 2
                continue
            if ch == in_str:
                in_str = None
            i += 1
            continue
        if ch == "/" and nxt == "/":
            in_line_comment = True
            i += 2
            continue
        if ch == "/" and nxt == "*":
            in_block_comment = True
            i += 2
            continue
        if ch in ('"', "'"):
            in_str = ch
            i += 1
            continue
        if ch == open_ch:
            depth += 1
        elif ch == close_ch:
            depth -= 1
            if depth == 0:
                return i
        i += 1
    return -1


def _split_top_level_args(arg_text: str) -> list[str]:
    parts: list[str] = []
    cur_start = 0
    p_depth = b_depth = s_depth = 0
    in_str: str | None = None
    in_line = False
    in_blk = False
    i = 0
    n = len(arg_text)
    while i < n:
        ch = arg_text[i]
        nxt = arg_text[i + 1] if i + 1 < n else ""
        if in_line:
            if ch == "\n":
                in_line = False
            i += 1
            continue
        if in_blk:
            if ch == "*" and nxt == "/":
                in_blk = False
                i += 2
                continue
            i += 1
            continue
        if in_str:
            if ch == "\\":
                i += 2
                continue
            if ch == in_str:
                in_str = None
            i += 1
            continue
        if ch == "/" and nxt == "/":
            in_line = True
            i += 2
            continue
        if ch == "/" and nxt == "*":
            in_blk = True
            i += 2
            continue
        if ch in ('"', "'"):
            in_str = ch
            i += 1
            continue
        if ch == "(":
            p_depth += 1
        elif ch == ")":
            p_depth -= 1
        elif ch == "{":
            b_depth += 1
        elif ch == "}":
            b_depth -= 1
        elif ch == "[":
            s_depth += 1
        elif ch == "]":
            s_depth -= 1
        elif ch == "," and p_depth == 0 and b_depth == 0 and s_depth == 0:
            part = arg_text[cur_start:i].strip()
            if part:
                parts.append(part)
            cur_start = i + 1
        i += 1
    tail = arg_text[cur_start:].strip()
    if tail:
        parts.append(tail)
    return parts


def _check_rust_stderr_null(root: Path, errors: list[str]) -> None:
    for sub in ("crates", "platforms"):
        scan_dir = root / "core" / sub
        if not scan_dir.is_dir():
            continue
        for p in sorted(scan_dir.rglob("*.rs")):
            if "target" in p.parts or "tests" in p.parts:
                continue
            raw = p.read_text(encoding="utf-8")
            prod = _strip_rust_cfg_test_items(raw)
            rel = p.relative_to(root).as_posix()
            for m in RS_STDERR_NULL_RE.finditer(prod):
                line_start = prod.rfind("\n", 0, m.start()) + 1
                line_end = prod.find("\n", m.end())
                line = prod[line_start : (line_end if line_end >= 0 else len(prod))]
                if "best-effort:" in line:
                    continue
                ln = prod[: m.start()].count("\n") + 1
                errors.append(
                    f"hygieneGate[H3]: {rel}:{ln} 禁止 `.stderr(Stdio::null())` 丢弃子进程错误输出（请捕获有界 stderr 附入诊断；确属尽力而为清理请标注 `// best-effort: <原因>`）"
                )


def _has_flow_guard(snippet: str) -> bool:
    return (
        ".onStart" in snippet
        or ".catch" in snippet
        or "resilient" in snippet.lower()
        or "combine-guarded:" in snippet
    )


def _check_viewmodel_skeleton_combine(rel: str, text: str, errors: list[str]) -> None:
    if not (rel.startswith("android/feature/") and rel.endswith("ViewModel.kt")):
        return
    if "loaded = false" not in text or "combine(" not in text:
        return

    repo_names = set(REPO_PARAM_RE.findall(text))
    # Also include any explicit `*Repo` / `*Repository` identifier referenced via dot access.
    repo_names.update(re.findall(r"\b(\w*(?:Repo|Repository))\s*\??\.", text))
    if not repo_names:
        return
    repo_access_re = re.compile(
        r"\b(?:" + "|".join(re.escape(n) for n in sorted(repo_names)) + r")\s*\??\."
    )

    # Map local flow val names to their initializer expressions so `combine(a, containerStatuses)` resolves.
    local_vals: dict[str, str] = {}
    for m in LOCAL_FLOW_VAL_RE.finditer(text):
        val_name, init_expr = m.group(1), m.group(2)
        if val_name not in ("uiState",):
            local_vals[val_name] = init_expr

    # Inspect every `combine(...)` invocation individually rather than file-wide keyword matching.
    for m in re.finditer(r"\bcombine\s*\(", text):
        open_paren = m.end() - 1
        close_paren = _find_matching_delim(text, open_paren, "(", ")")
        if close_paren < 0:
            continue
        arg_slice = text[open_paren + 1 : close_paren]
        args = _split_top_level_args(arg_slice)
        # Skip outer aggregator `combine(combine(...), combine(...))` whose direct children are nested combines.
        unguarded_flows: list[str] = []
        guarded_count = 0
        for arg in args:
            # Skip transform function references like `::Pair` / `::Triple` or nested `combine(...)`.
            if arg.startswith("::") or re.match(r"^combine\s*\(", arg):
                continue
            resolved = arg
            if re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]*", arg) and arg in local_vals:
                resolved = local_vals[arg]
            if not repo_access_re.search(resolved):
                continue
            if _has_flow_guard(arg) or _has_flow_guard(resolved):
                guarded_count += 1
            else:
                unguarded_flows.append(arg.splitlines()[0].strip())

        if not unguarded_flows:
            continue
        # Check whether this `combine(...)` is genuinely nested inside an open `flatMapLatest { ... }` block
        # (so a sibling property declared after `flatMapLatest { ... }` closes is NOT misclassified).
        in_flatmap = False
        fm_idx = text.rfind("flatMapLatest", max(0, m.start() - 800), m.start())
        while fm_idx >= 0:
            between = text[fm_idx : m.start()]
            if between.count("{") > between.count("}"):
                in_flatmap = True
                break
            fm_idx = text.rfind("flatMapLatest", max(0, m.start() - 800), fm_idx)
        if len(unguarded_flows) >= 2 or (in_flatmap and len(unguarded_flows) >= 1):
            ln = text[: m.start()].count("\n") + 1
            sample = ", ".join(unguarded_flows[:3])
            errors.append(
                f"hygieneGate[H4]: {rel}:{ln} `combine(...)` 块内存在未兜底的 Repository 流（{sample}），可能拖死 `loaded = false` 骨架屏（请为每条辅流添加 `.onStart` / `.catch` / resilient 兜底或 `// combine-guarded: <原因>`）"
            )
        elif guarded_count == 0 and len(unguarded_flows) == 1:
            # Check if the surrounding block has a `// combine-guarded:` comment; if this combine mixes
            # a single unguarded repo flow with other non-StateFlow streams without guard, still flag it
            # unless the single repo flow is the primary stream alongside pure local StateFlow/flowOf.
            line_start = text.rfind("\n", 0, m.start()) + 1
            prev_start = text.rfind("\n", 0, max(0, line_start - 1)) + 1
            if "combine-guarded:" in text[prev_start:close_paren]:
                continue
            # Single primary flow inside `combine(primaryRepoFlow, auxGuarded...)` is allowed only if
            # there is at least one guarded flow or only local MutableStateFlow/flowOf peers.
            non_repo_args = [
                a for a in args
                if not a.startswith("::")
                and not re.match(r"^combine\s*\(", a)
                and not repo_access_re.search(local_vals.get(a, a))
            ]
            # If any peer is an arbitrary method call (not flowOf / local val), flag it.
            if any("(" in a and not a.startswith("flowOf(") for a in non_repo_args):
                ln = text[: m.start()].count("\n") + 1
                errors.append(
                    f"hygieneGate[H4]: {rel}:{ln} `combine(...)` 块内的 Repository 流（{unguarded_flows[0]}）缺少 `.catch` / `.onStart` 兜底"
                )


def _check_rust_temp_dir_and_zero_clamp(root: Path, errors: list[str]) -> None:
    scan_dir = root / "core" / "crates"
    if not scan_dir.is_dir():
        return
    for p in sorted(scan_dir.rglob("*.rs")):
        if "target" in p.parts or "tests" in p.parts:
            continue
        raw = p.read_text(encoding="utf-8")
        prod = _strip_rust_cfg_test_items(raw)
        rel = p.relative_to(root).as_posix()
        for m in RS_TEMP_DIR_RE.finditer(prod):
            line_start = prod.rfind("\n", 0, m.start()) + 1
            line_end = prod.find("\n", m.end())
            line = prod[line_start : (line_end if line_end >= 0 else len(prod))]
            if "temp-dir-ok:" in line:
                continue
            ln = prod[: m.start()].count("\n") + 1
            errors.append(
                f"hygieneGate[H5]: {rel}:{ln} 禁止在核心生产路径直接调用 `std::env::temp_dir()`（Android SELinux 下 `/data/local/tmp` 必报 EACCES；请改用 `data_dir` / 同目录，确属兜底请标 `// temp-dir-ok: <原因>`）"
            )
        for m in RS_RAW_ZERO_CLAMP_RE.finditer(prod):
            ln = prod[: m.start()].count("\n") + 1
            errors.append(
                f"hygieneGate[H6]: {rel}:{ln} 禁止对原始 `arg_usize`/`Value::as_u64` 直接 `.clamp(1, ...)` 或 `.max(1)`（会把显式 0 误夹成 1；请改用 `opt_positive_usize`/`opt_positive_u64` 或 `.filter(|&v| v > 0)`）"
            )


def _check_dialog_lowest_surface(rel: str, text: str, errors: list[str]) -> None:
    if not rel.startswith("android/feature/") or "Dialog" not in Path(rel).name:
        return
    for m in KT_DIALOG_LOWEST_SURFACE_RE.finditer(text):
        line_start = text.rfind("\n", 0, m.start()) + 1
        line_end = text.find("\n", m.end())
        line = text[line_start : (line_end if line_end >= 0 else len(text))]
        if line.lstrip().startswith("//"):
            continue
        ln = text[: m.start()].count("\n") + 1
        errors.append(
            f"hygieneGate[H7]: {rel}:{ln} 弹窗内禁止使用 `surfaceContainerLowest`（暗色下近纯黑会与外层 `surfaceContainerHigh` 严重割裂，请改用公共 `AppDialogInsetSurface` 或 `surfaceContainer`）"
        )


def _check_rust_reqwest_client_new(root: Path, errors: list[str]) -> None:
    for sub in ("crates", "platforms"):
        scan_dir = root / "core" / sub
        if not scan_dir.is_dir():
            continue
        for p in sorted(scan_dir.rglob("*.rs")):
            if "target" in p.parts or "tests" in p.parts:
                continue
            raw = p.read_text(encoding="utf-8")
            prod = _strip_rust_cfg_test_items(raw)
            rel = p.relative_to(root).as_posix()
            for m in RS_REQWEST_CLIENT_NEW_RE.finditer(prod):
                line_start = prod.rfind("\n", 0, m.start()) + 1
                line_end = prod.find("\n", m.end())
                line = prod[line_start : (line_end if line_end >= 0 else len(prod))]
                if line.lstrip().startswith("//"):
                    continue
                ln = prod[: m.start()].count("\n") + 1
                errors.append(
                    f"hygieneGate[H8]: {rel}:{ln} 禁止在核心/平台生产代码直接调用 `reqwest::Client::new()`（缺少连接与总超时；请用 `Client::builder().connect_timeout(...).timeout(...)`）"
                )


def _check_remote_suspend_run_catching(rel: str, text: str, errors: list[str]) -> None:
    if not rel.startswith("android/api/remote/src/main/"):
        return
    idx = 0
    while True:
        pos = text.find("runCatching", idx)
        if pos < 0:
            break
        idx = pos + len("runCatching")
        if pos > 0 and (text[pos - 1].isalnum() or text[pos - 1] == "_"):
            continue
        j = idx
        while j < len(text) and text[j] in " \t\r\n":
            j += 1
        if j >= len(text) or text[j] != "{":
            continue
        close_rc = _find_matching_brace(text, j)
        if close_rc < 0:
            continue
        body = text[j + 1 : close_rc]
        if KT_REMOTE_CLIENT_RPC_RE.search(body):
            ln = text[:pos].count("\n") + 1
            errors.append(
                f"hygieneGate[H9]: {rel}:{ln} `android/api/remote` 挂起 RPC 禁止包裹在裸 `runCatching` 中（会吞掉 `CancellationException`；请改用 `runSuspendCatching`）"
            )


def _check_latest_run_catching(rel: str, text: str, errors: list[str]) -> None:
    for m in KT_LATEST_OP_RE.finditer(text):
        open_b = m.end() - 1
        close_b = _find_matching_brace(text, open_b)
        if close_b < 0:
            continue
        body = text[open_b + 1 : close_b]
        for rm in KT_RAW_RUN_CATCHING_RE.finditer(body):
            rc_open = open_b + 1 + rm.end() - 1
            rc_close = _find_matching_brace(text, rc_open)
            if rc_close < 0:
                continue
            rc_body = text[rc_open + 1 : rc_close]
            if KT_PURE_CLOSE_RE.match(rc_body):
                continue
            line_start = text.rfind("\n", 0, open_b + 1 + rm.start()) + 1
            prev_start = text.rfind("\n", 0, max(0, line_start - 1)) + 1
            if "non-suspend-ok:" in text[prev_start : rc_close + 1]:
                continue
            ln = text[: open_b + 1 + rm.start()].count("\n") + 1
            errors.append(
                f"hygieneGate[H10]: {rel}:{ln} `{m.group(1)} {{ ... }}` 内禁止裸用 `runCatching`（会吞掉 `{m.group(1)}` 取消信号 `CancellationException` 致界面闪烁/空态；请改用 `runSuspendCatching`，纯同步清理请标 `// non-suspend-ok:`）"
            )


def _check_kotlin_thread_double_start(rel: str, text: str, errors: list[str]) -> None:
    for m in KT_THREAD_DOUBLE_START_RE.finditer(text):
        header = m.group(0)
        if re.search(r"\bstart\s*=\s*false\b", header):
            continue
        open_b = m.end() - 1
        close_b = _find_matching_brace(text, open_b)
        if close_b < 0:
            continue
        tail = text[close_b + 1 : close_b + 40]
        if re.match(r"\s*\.start\s*\(\s*\)", tail):
            ln = text[: m.start()].count("\n") + 1
            errors.append(
                f"hygieneGate[H11]: {rel}:{ln} `kotlin.concurrent.thread {{ ... }}` 默认 `start = true`，链式 `.start()` 必抛 `IllegalThreadStateException`（请去掉 `.start()` 或显式传 `start = false`）"
            )


def _check_webview_override_blocking_dns(rel: str, text: str, errors: list[str]) -> None:
    for m in KT_SHOULD_OVERRIDE_URL_RE.finditer(text):
        open_b = m.end() - 1
        close_b = _find_matching_brace(text, open_b)
        if close_b < 0:
            continue
        body = text[open_b + 1 : close_b]
        for dm in KT_BLOCKING_DNS_RE.finditer(body):
            abs_pos = open_b + 1 + dm.start()
            line_start = text.rfind("\n", 0, abs_pos) + 1
            line_end = text.find("\n", abs_pos)
            line = text[line_start : (line_end if line_end >= 0 else len(text))]
            if line.lstrip().startswith("//"):
                continue
            ln = text[:abs_pos].count("\n") + 1
            errors.append(
                f"hygieneGate[H16]: {rel}:{ln} `shouldOverrideUrlLoading` 运行在 Android 主线程，禁止调用同步 DNS（`WebGrabSsrfGuard.checkUrl` / `InetAddress.getAllByName`，会触发 `NetworkOnMainThreadException` 误杀重定向；请改用零 DNS 的 `WebGrabSsrfGuard.checkUrlLexical`，完整 DNS 校验放后台 `shouldInterceptRequest`）"
            )


def _check_kotlin_delete_recursively(rel: str, text: str, errors: list[str]) -> None:
    for m in KT_DELETE_RECURSIVELY_RE.finditer(text):
        line_start = text.rfind("\n", 0, m.start()) + 1
        line_end = text.find("\n", m.end())
        line = text[line_start : (line_end if line_end >= 0 else len(text))]
        if line.lstrip().startswith("//") or line.lstrip().startswith("*"):
            continue
        ln = text[: m.start()].count("\n") + 1
        errors.append(
            f"hygieneGate[H17]: {rel}:{ln} 禁止在生产 Kotlin 中调用 `File.deleteRecursively()`（会跟随符号链接与 Windows NTFS 目录联接误删外部文件；请改用 `com.mine.mio.core.model.deleteTreeNoFollow` 或 `FileOps.deleteTreeNoFollow`）"
        )


def _check_rust_unbounded_channel_and_bare_win_shell(root: Path, errors: list[str]) -> None:
    for sub in ("crates", "platforms"):
        scan_dir = root / "core" / sub
        if not scan_dir.is_dir():
            continue
        for p in sorted(scan_dir.rglob("*.rs")):
            if "target" in p.parts or "tests" in p.parts:
                continue
            raw = p.read_text(encoding="utf-8")
            prod = _strip_rust_cfg_test_items(raw)
            rel = p.relative_to(root).as_posix()
            for m in RS_UNBOUNDED_CHANNEL_RE.finditer(prod):
                line_start = prod.rfind("\n", 0, m.start()) + 1
                line_end = prod.find("\n", m.end())
                line = prod[line_start : (line_end if line_end >= 0 else len(prod))]
                if line.lstrip().startswith("//"):
                    continue
                ln = prod[: m.start()].count("\n") + 1
                errors.append(
                    f"hygieneGate[H12]: {rel}:{ln} 禁止在核心/平台生产代码使用 `unbounded_channel()`（背压失控可致 OOM；请改用有界 `mpsc::channel(cap)`）"
                )
            for m in RS_BARE_WIN_SHELL_RE.finditer(prod):
                line_start = prod.rfind("\n", 0, m.start()) + 1
                line_end = prod.find("\n", m.end())
                line = prod[line_start : (line_end if line_end >= 0 else len(prod))]
                if line.lstrip().startswith("//"):
                    continue
                ln = prod[: m.start()].count("\n") + 1
                errors.append(
                    f"hygieneGate[H13]: {rel}:{ln} 禁止向 `Command::new(...)` 传入裸 Windows Shell 名称（易被当前目录恶意二进制劫持；请解析 `%SystemRoot%`/`%ProgramFiles%` 下的绝对路径）"
                )
            for m in RS_SILENT_CHUNK_LOOP_RE.finditer(prod):
                line_start = prod.rfind("\n", 0, m.start()) + 1
                line_end = prod.find("\n", m.end())
                line = prod[line_start : (line_end if line_end >= 0 else len(prod))]
                if line.lstrip().startswith("//"):
                    continue
                ln = prod[: m.start()].count("\n") + 1
                errors.append(
                    f"hygieneGate[H14]: {rel}:{ln} 禁止使用 `while let Ok(Some(...)) = ...chunk().await`（网络中断会被静默吞掉导致截断响应体或误报 EOF；请用 `chunk().await?` 或显式 `match Err`）"
                )
            if rel not in RS_RAW_LOCAL_MEDIA_ALLOWLIST:
                for m in RS_RAW_LOCAL_MEDIA_PATH_RE.finditer(prod):
                    line_start = prod.rfind("\n", 0, m.start()) + 1
                    line_end = prod.find("\n", m.end())
                    line = prod[line_start : (line_end if line_end >= 0 else len(prod))]
                    if line.lstrip().startswith("//"):
                        continue
                    ln = prod[: m.start()].count("\n") + 1
                    errors.append(
                        f"hygieneGate[H15]: {rel}:{ln} 禁止在 `mio-llm` 外直接调用 `parse_safe_local_media_path(...)` 读盘（仅校语法不含目录围栏与内部敏感文件黑名单；请经 `MediaResolver` 或 `read_authorized_local_document_snippet`）"
                    )


def _check_rust_case_sensitivity_boundaries(root: Path, errors: list[str]) -> None:
    for sub in ("crates", "platforms"):
        scan_dir = root / "core" / sub
        if not scan_dir.is_dir():
            continue
        for p in sorted(scan_dir.rglob("*.rs")):
            if "target" in p.parts or "tests" in p.parts:
                continue
            rel = p.relative_to(root).as_posix()
            if rel in RS_H18_ALLOWLIST:
                continue
            raw = p.read_text(encoding="utf-8")
            prod = _strip_rust_cfg_test_items(raw)
            lines = prod.splitlines()

            for m in RS_H18_ENV_VAR_RE.finditer(prod):
                ln = prod[: m.start()].count("\n") + 1
                line = lines[ln - 1]
                if line.lstrip().startswith("//") or "case-sensitive-ok:" in line:
                    continue
                ctx = "\n".join(lines[ln - 1 : min(len(lines), ln + 4)])
                if any(tok in ctx for tok in ('"true"', '"false"', '"yes"', '"no"', '"on"', '"off"')):
                    if not any(
                        k in ctx
                        for k in (
                            "parse_env_bool",
                            "parse_bool_flag",
                            "to_ascii_lowercase",
                            "to_lowercase",
                            "eq_ignore_ascii_case",
                        )
                    ):
                        errors.append(
                            f"hygieneGate[H18]: {rel}:{ln} 禁止对环境变量布尔开关做大小写敏感比对（请改用 `mio_model::parse_env_bool`）"
                        )

            for m in RS_H18_RFC_PREFIX_RE.finditer(prod):
                ln = prod[: m.start()].count("\n") + 1
                line = lines[ln - 1]
                if line.lstrip().startswith("//") or "case-sensitive-ok:" in line:
                    continue
                prev = "\n".join(lines[max(0, ln - 7) : ln])
                if any(k in prev for k in ("to_ascii_lowercase", "to_lowercase")):
                    continue
                errors.append(
                    f"hygieneGate[H18]: {rel}:{ln} 禁止对 RFC 大小写无关前缀 `{m.group(1)}` 使用裸 `starts_with`/`strip_prefix`（请改用 `mio_model::has_http_scheme` / `has_ws_scheme` / `strip_prefix_ignore_ascii_case`）"
                )

            for m in RS_H18_GIT_EQ_RE.finditer(prod):
                ln = prod[: m.start()].count("\n") + 1
                line = lines[ln - 1]
                if line.lstrip().startswith("//") or "case-sensitive-ok:" in line:
                    continue
                prev = "\n".join(lines[max(0, ln - 4) : ln])
                if any(k in prev for k in ("to_ascii_lowercase", "to_lowercase")):
                    continue
                errors.append(
                    f"hygieneGate[H18]: {rel}:{ln} 禁止对 `.git` 目录名做大小写敏感判等（Windows NTFS 上 `.GIT` 可绕过保护；请改用 `mio_model::is_git_dir_name`）"
                )

            for m in RS_H18_EXT_EQ_RE.finditer(prod):
                ln = prod[: m.start()].count("\n") + 1
                line = lines[ln - 1]
                if line.lstrip().startswith("//") or "case-sensitive-ok:" in line:
                    continue
                errors.append(
                    f"hygieneGate[H18]: {rel}:{ln} 禁止对 `path.extension()` 做大小写敏感判等（请改用 `mio_model::path_has_ext_ignore_ascii_case`）"
                )


def _check_kotlin_android_xinclude(rel: str, text: str, errors: list[str]) -> None:
    lines = text.splitlines()
    for m in KT_ANDROID_XINCLUDE_RE.finditer(text):
        ln = text[: m.start()].count("\n") + 1
        line = lines[ln - 1]
        if line.lstrip().startswith("//") or line.lstrip().startswith("*"):
            continue
        errors.append(
            f"hygieneGate[H19]: {rel}:{ln} 禁止在 Android Kotlin 生产代码调用 `{m.group(0)}`（Android 内置 Harmony XML 解析器必抛 UnsupportedOperationException；请改用前置词法拦截 XInclude 命名空间）"
        )


KT_CHAT_REVERSE_LAYOUT_RE = re.compile(r"\breverseLayout\s*=\s*true\b")


def _check_chat_reverse_layout(rel: str, text: str, errors: list[str]) -> None:
    if not rel.startswith("android/feature/chat/"):
        return
    lines = text.splitlines()
    for m in KT_CHAT_REVERSE_LAYOUT_RE.finditer(text):
        ln = text[: m.start()].count("\n") + 1
        line = lines[ln - 1]
        if line.lstrip().startswith("//") or line.lstrip().startswith("*"):
            continue
        errors.append(
            f"hygieneGate[H20]: {rel}:{ln} 主聊天锁定正向列表 (ADR-0004)，禁止设置 `reverseLayout = true`"
        )


TAURI_THIN_SHELL_FILES = {"main.rs", "lib.rs", "window_bounds.rs"}
TAURI_ALLOWED_DEPS = {"tauri", "serde", "serde_json", "mio-desktop-host"}
TAURI_ALLOWED_BUILD_DEPS = {"tauri-build"}
TAURI_ALLOWED_HOST_PATH = "../../core/platforms/desktop-host"
DESKTOP_HOST_ALLOWED_DEPS = {"serde", "serde_json", "getrandom"}
TAURI_FORBIDDEN_PROD_CRATE_RE = re.compile(
    r"(?:\b(?:use|extern\s+crate)\s+|\b)(?:mio_model|mio_db|mio_kernel|mio_llm|mio_tools|mio_server|"
    r"mio_ffi|mio_agent|mio_http|mio_session|mio_prompt|mio_knowledge|mio_plugin|"
    r"mio_platform_desktop|mio_platform_windows|mio_platform_android|tauri_plugin_[A-Za-z0-9_]+|"
    r"rusqlite|reqwest|axum|tokio|rquickjs)(?:::|\b\s*(?:;|as\b))"
)
DESKTOP_HOST_FORBIDDEN_PROD_CRATE_RE = re.compile(
    r"(?:\b(?:use|extern\s+crate)\s+|\b)(?:tauri|tauri_plugin_[A-Za-z0-9_]+|mio_model|mio_db|"
    r"mio_kernel|mio_llm|mio_tools|mio_server|mio_ffi|mio_agent|mio_http|mio_session|mio_prompt|"
    r"mio_knowledge|mio_plugin|mio_platform_desktop|mio_platform_windows|mio_platform_android|"
    r"rusqlite|reqwest|axum|tokio|rquickjs)(?:::|\b\s*(?:;|as\b))"
)
RUST_EXTERNAL_INCLUDE_ESCAPE_RE = re.compile(
    r'#\s*\[\s*path\s*=|\binclude(?:_str|_bytes)?!\s*\('
)
RUST_CFG_TEST_ATTR_RE = re.compile(r"#\s*\[\s*cfg\s*\(\s*(?:test|all\([^)]*\btest\b[^)]*\))\s*\)\s*\]")


def _scan_rust_raw_string(raw: str, pos: int) -> int | None:
    """If raw[pos:] starts a Rust raw string (`r"..."`, `r#"..."#`, `br#"..."#`), return end index."""
    n = len(raw)
    i = pos
    if i < n and raw[i] == "b":
        i += 1
    if i >= n or raw[i] != "r":
        return None
    if pos > 0 and (raw[pos - 1].isalnum() or raw[pos - 1] == "_"):
        return None
    i += 1
    hashes = 0
    while i < n and raw[i] == "#":
        hashes += 1
        i += 1
    if i >= n or raw[i] != '"':
        return None
    i += 1
    closing = '"' + ("#" * hashes)
    end_idx = raw.find(closing, i)
    return n if end_idx < 0 else end_idx + len(closing)


def _scan_rust_char_literal(raw: str, pos: int) -> int | None:
    """If raw[pos:] is a Rust char literal (`'a'`, `'\\''`, `'\\x7f'`, `'\\u{...}'`), return end index.
    Never consumes lifetimes like `'a` or `'static`."""
    n = len(raw)
    if pos >= n or raw[pos] != "'":
        return None
    if pos + 2 < n and raw[pos + 1] == "\\":
        j = pos + 2
        if j < n and raw[j] == "u" and j + 1 < n and raw[j + 1] == "{":
            close_brace = raw.find("}", j + 2)
            if close_brace > 0 and close_brace + 1 < n and raw[close_brace + 1] == "'":
                return close_brace + 2
            return None
        if j < n and raw[j] == "x" and j + 3 < n and raw[j + 3] == "'":
            return j + 4
        if j + 1 < n and raw[j + 1] == "'":
            return j + 2
        return None
    if pos + 2 < n and raw[pos + 1] != "'" and raw[pos + 1] != "\n" and raw[pos + 2] == "'":
        return pos + 3
    return None


def _strip_rust_cfg_test_items(raw: str) -> str:
    """Block-level removal of #[cfg(test)] items while skipping comments, normal/raw strings,
    and char literals, preserving production code after an isolated #[cfg(test)] helper fn."""
    n = len(raw)
    out: list[str] = []
    i = 0
    in_line_comment = False
    block_comment_depth = 0
    in_str = False

    while i < n:
        ch = raw[i]
        nxt = raw[i + 1] if i + 1 < n else ""
        if in_line_comment:
            out.append(ch)
            if ch == "\n":
                in_line_comment = False
            i += 1
            continue
        if block_comment_depth > 0:
            if ch == "/" and nxt == "*":
                block_comment_depth += 1
                out.append("/*")
                i += 2
                continue
            if ch == "*" and nxt == "/":
                block_comment_depth -= 1
                out.append("*/")
                i += 2
                continue
            out.append(ch)
            i += 1
            continue
        if in_str:
            if ch == "\\" and i + 1 < n:
                out.append(raw[i : i + 2])
                i += 2
                continue
            out.append(ch)
            if ch == '"':
                in_str = False
            i += 1
            continue
        if ch == "/" and nxt == "/":
            in_line_comment = True
            out.append("//")
            i += 2
            continue
        if ch == "/" and nxt == "*":
            block_comment_depth = 1
            out.append("/*")
            i += 2
            continue
        if ch in ("r", "b"):
            raw_end = _scan_rust_raw_string(raw, i)
            if raw_end is not None:
                out.append(raw[i:raw_end])
                i = raw_end
                continue
        if ch == "'":
            ch_end = _scan_rust_char_literal(raw, i)
            if ch_end is not None:
                out.append(raw[i:ch_end])
                i = ch_end
                continue
        if ch == '"':
            in_str = True
            out.append(ch)
            i += 1
            continue

        if ch == "#":
            m = RUST_CFG_TEST_ATTR_RE.match(raw, i)
            if m:
                j = m.end()
                depth = 0
                in_attr_bracket = 0
                str_mode = False
                l_comm = False
                b_comm = 0
                seen_brace = False
                while j < n:
                    c = raw[j]
                    cn = raw[j + 1] if j + 1 < n else ""
                    if l_comm:
                        if c == "\n":
                            l_comm = False
                        j += 1
                        continue
                    if b_comm > 0:
                        if c == "/" and cn == "*":
                            b_comm += 1
                            j += 2
                            continue
                        if c == "*" and cn == "/":
                            b_comm -= 1
                            j += 2
                            continue
                        j += 1
                        continue
                    if str_mode:
                        if c == "\\" and j + 1 < n:
                            j += 2
                            continue
                        if c == '"':
                            str_mode = False
                        j += 1
                        continue
                    if c == "/" and cn == "/":
                        l_comm = True
                        j += 2
                        continue
                    if c == "/" and cn == "*":
                        b_comm = 1
                        j += 2
                        continue
                    if c in ("r", "b"):
                        raw_end = _scan_rust_raw_string(raw, j)
                        if raw_end is not None:
                            j = raw_end
                            continue
                    if c == "'":
                        ch_end = _scan_rust_char_literal(raw, j)
                        if ch_end is not None:
                            j = ch_end
                            continue
                    if c == '"':
                        str_mode = True
                        j += 1
                        continue
                    if c == "[" and depth == 0:
                        in_attr_bracket += 1
                        j += 1
                        continue
                    if c == "]" and depth == 0 and in_attr_bracket > 0:
                        in_attr_bracket -= 1
                        j += 1
                        continue
                    if in_attr_bracket > 0:
                        j += 1
                        continue
                    if c == "{":
                        depth += 1
                        seen_brace = True
                        j += 1
                        continue
                    if c == "}":
                        depth -= 1
                        j += 1
                        if seen_brace and depth == 0:
                            break
                        continue
                    if c == ";" and depth == 0 and not seen_brace:
                        j += 1
                        break
                    j += 1
                out.append("\n" * raw[i:j].count("\n"))
                i = j
                continue

        out.append(ch)
        i += 1

    return "".join(out)


def _iter_toml_dep_tables(parsed: dict) -> list[tuple[str, str, dict]]:
    tables: list[tuple[str, str, dict]] = []
    for kind in ("dependencies", "build-dependencies", "dev-dependencies"):
        tbl = parsed.get(kind)
        if isinstance(tbl, dict):
            tables.append((kind, kind, tbl))
    target_tbl = parsed.get("target")
    if isinstance(target_tbl, dict):
        for cfg_key, cfg_val in target_tbl.items():
            if not isinstance(cfg_val, dict):
                continue
            for kind in ("dependencies", "build-dependencies", "dev-dependencies"):
                tbl = cfg_val.get(kind)
                if isinstance(tbl, dict):
                    tables.append((f"target.{cfg_key}.{kind}", kind, tbl))
    return tables


def _check_cargo_toml_h21(
    toml_path: Path,
    rel: str,
    allowed_deps: set[str],
    allowed_build_deps: set[str],
    required_path_deps: dict[str, str],
    errors: list[str],
) -> None:
    try:
        parsed = tomllib.loads(toml_path.read_text(encoding="utf-8"))
    except Exception as exc:
        errors.append(f"hygieneGate[H21]: {rel} TOML 解析失败（Fail-Closed）：{exc}")
        return

    if parsed.get("patch") or parsed.get("replace"):
        errors.append(f"hygieneGate[H21]: {rel} 禁止使用 `[patch]` / `[replace]` 绕过依赖白名单")

    pkg = parsed.get("package")
    if isinstance(pkg, dict) and pkg.get("build") not in (None, False, "build.rs"):
        errors.append(f"hygieneGate[H21]: {rel} `package.build` 超出允许范围：`{pkg.get('build')}`")

    lib_sec = parsed.get("lib")
    if isinstance(lib_sec, dict) and "path" in lib_sec and lib_sec["path"] != "src/lib.rs":
        errors.append(f"hygieneGate[H21]: {rel} `[lib].path` 禁止指向 `src/lib.rs` 以外路径：`{lib_sec['path']}`")

    bins = parsed.get("bin")
    if isinstance(bins, list):
        for b in bins:
            if isinstance(b, dict) and b.get("path") not in (None, "src/main.rs"):
                errors.append(f"hygieneGate[H21]: {rel} `[[bin]].path` 禁止指向 `src/main.rs` 以外路径：`{b.get('path')}`")

    seen_required: set[str] = set()
    for table_label, kind, tbl in _iter_toml_dep_tables(parsed):
        if kind == "dependencies":
            whitelist = allowed_deps
        elif kind == "build-dependencies":
            whitelist = allowed_build_deps
        else:
            whitelist = set()
        for dep_name, dep_spec in tbl.items():
            if dep_name not in whitelist:
                errors.append(
                    f"hygieneGate[H21]: {rel} `[{table_label}]` 禁止依赖 `{dep_name}`（仅允许 {sorted(whitelist)}）"
                )
                continue
            if isinstance(dep_spec, dict):
                if "package" in dep_spec:
                    errors.append(
                        f"hygieneGate[H21]: {rel} `[{table_label}].{dep_name}` 禁止使用 `package =` 重命名走私依赖"
                    )
                if "git" in dep_spec:
                    errors.append(
                        f"hygieneGate[H21]: {rel} `[{table_label}].{dep_name}` 禁止使用 `git =` 依赖"
                    )
                path_val = dep_spec.get("path")
                if dep_name in required_path_deps:
                    seen_required.add(dep_name)
                    if path_val != required_path_deps[dep_name]:
                        errors.append(
                            f"hygieneGate[H21]: {rel} `[{table_label}].{dep_name}` 必须精确指向 `{required_path_deps[dep_name]}`，实际 `{path_val}`"
                        )
                elif path_val is not None:
                    errors.append(
                        f"hygieneGate[H21]: {rel} `[{table_label}].{dep_name}` 禁止使用本地 `path =` 依赖（`{path_val}`）"
                    )
            elif dep_name in required_path_deps:
                seen_required.add(dep_name)
                errors.append(
                    f"hygieneGate[H21]: {rel} `[{table_label}].{dep_name}` 必须为带 `path = \"{required_path_deps[dep_name]}\"` 的依赖表"
                )

    for req_dep in sorted(required_path_deps):
        if req_dep not in seen_required:
            errors.append(
                f"hygieneGate[H21]: {rel} 缺少必需的路径依赖 `{req_dep} -> {required_path_deps[req_dep]}`"
            )


def _check_rust_thin_source_h21(
    path: Path,
    root: Path,
    forbidden_re: re.Pattern[str],
    label: str,
    errors: list[str],
) -> None:
    raw = path.read_text(encoding="utf-8")
    prod = _strip_rust_cfg_test_items(raw)
    rel = path.relative_to(root).as_posix()
    for m in RUST_EXTERNAL_INCLUDE_ESCAPE_RE.finditer(prod):
        line_start = prod.rfind("\n", 0, m.start()) + 1
        line_end = prod.find("\n", m.end())
        line = prod[line_start : (line_end if line_end >= 0 else len(prod))]
        if line.lstrip().startswith("//"):
            continue
        ln = prod[: m.start()].count("\n") + 1
        errors.append(
            f"hygieneGate[H21]: {rel}:{ln} {label}禁止使用 `#[path = ...]` / `include*!` 偷引外部源码"
        )
    for m in forbidden_re.finditer(prod):
        line_start = prod.rfind("\n", 0, m.start()) + 1
        line_end = prod.find("\n", m.end())
        line = prod[line_start : (line_end if line_end >= 0 else len(prod))]
        if line.lstrip().startswith("//"):
            continue
        ln = prod[: m.start()].count("\n") + 1
        errors.append(
            f"hygieneGate[H21]: {rel}:{ln} {label}生产代码禁止引入重型/禁止 crate `{m.group(0)}`"
        )


def _check_tauri_thin_shell_and_desktop_host(root: Path, errors: list[str]) -> None:
    tauri_src = root / "desktop/src-tauri/src"
    tauri_toml = root / "desktop/src-tauri/Cargo.toml"
    host_src = root / "core/platforms/desktop-host/src"
    host_toml = root / "core/platforms/desktop-host/Cargo.toml"
    core_toml = root / "core/Cargo.toml"

    if not tauri_src.is_dir():
        errors.append("hygieneGate[H21]: 缺少 `desktop/src-tauri/src/` 目录（Fail-Closed）")
    else:
        for entry in sorted(tauri_src.iterdir(), key=lambda p: p.name):
            if entry.is_dir():
                errors.append(
                    f"hygieneGate[H21]: `desktop/src-tauri/src/{entry.name}/` 禁止新增子目录（桌面壳仅保留薄窗口代码，业务/宿主逻辑收口至 `core/platforms/desktop-host`）"
                )
                continue
            if entry.name not in TAURI_THIN_SHELL_FILES:
                errors.append(
                    f"hygieneGate[H21]: `desktop/src-tauri/src/{entry.name}` 超出薄壳文件白名单 {sorted(TAURI_THIN_SHELL_FILES)}"
                )
                continue
            _check_rust_thin_source_h21(
                entry, root, TAURI_FORBIDDEN_PROD_CRATE_RE, "桌面壳", errors
            )

    if not tauri_toml.is_file():
        errors.append("hygieneGate[H21]: 缺少 `desktop/src-tauri/Cargo.toml`（Fail-Closed）")
    else:
        _check_cargo_toml_h21(
            tauri_toml,
            "desktop/src-tauri/Cargo.toml",
            TAURI_ALLOWED_DEPS,
            TAURI_ALLOWED_BUILD_DEPS,
            {"mio-desktop-host": TAURI_ALLOWED_HOST_PATH},
            errors,
        )

    if not host_toml.is_file():
        errors.append("hygieneGate[H21]: 缺少 `core/platforms/desktop-host/Cargo.toml`（Fail-Closed）")
    else:
        _check_cargo_toml_h21(
            host_toml,
            "core/platforms/desktop-host/Cargo.toml",
            DESKTOP_HOST_ALLOWED_DEPS,
            set(),
            {},
            errors,
        )

    if host_src.is_dir():
        for entry in sorted(host_src.rglob("*.rs")):
            _check_rust_thin_source_h21(
                entry, root, DESKTOP_HOST_FORBIDDEN_PROD_CRATE_RE, "`mio-desktop-host` ", errors
            )

    if core_toml.is_file():
        try:
            core_parsed = tomllib.loads(core_toml.read_text(encoding="utf-8"))
        except Exception as exc:
            errors.append(f"hygieneGate[H21]: core/Cargo.toml TOML 解析失败（Fail-Closed）：{exc}")
        else:
            ws_deps = (core_parsed.get("workspace") or {}).get("dependencies") or {}
            if isinstance(ws_deps, dict):
                for dep_name in sorted(DESKTOP_HOST_ALLOWED_DEPS):
                    spec = ws_deps.get(dep_name)
                    if isinstance(spec, dict) and any(k in spec for k in ("path", "git", "package")):
                        errors.append(
                            f"hygieneGate[H21]: core/Cargo.toml `[workspace.dependencies].{dep_name}` 禁止使用 `path`/`git`/`package` 劫持轻依赖"
                        )


def _check_core_rust_roots_present(root: Path, errors: list[str]) -> None:
    for rel in CORE_RUST_ROOTS:
        if not (root / rel).is_dir():
            errors.append(
                f"hygieneGate: 缺少期望的 Rust 核心代码根目录 `{rel}`（Fail-Closed 防目录改名导致门禁空转）"
            )


def run_hygiene_gate(root: Path) -> list[str]:
    errors: list[str] = []
    _check_core_rust_roots_present(root, errors)
    for p in _iter_prod_kotlin(root, errors):
        rel = p.relative_to(root).as_posix()
        text = p.read_text(encoding="utf-8")
        _check_kotlin_run_catching(rel, text, errors)
        _check_kotlin_empty_catch(rel, text, errors)
        _check_viewmodel_skeleton_combine(rel, text, errors)
        _check_dialog_lowest_surface(rel, text, errors)
        _check_remote_suspend_run_catching(rel, text, errors)
        _check_latest_run_catching(rel, text, errors)
        _check_kotlin_thread_double_start(rel, text, errors)
        _check_webview_override_blocking_dns(rel, text, errors)
        _check_kotlin_delete_recursively(rel, text, errors)
        _check_kotlin_android_xinclude(rel, text, errors)
        _check_chat_reverse_layout(rel, text, errors)
    _check_rust_stderr_null(root, errors)
    _check_rust_temp_dir_and_zero_clamp(root, errors)
    _check_rust_reqwest_client_new(root, errors)
    _check_rust_unbounded_channel_and_bare_win_shell(root, errors)
    _check_rust_case_sensitivity_boundaries(root, errors)
    _check_tauri_thin_shell_and_desktop_host(root, errors)
    return errors
