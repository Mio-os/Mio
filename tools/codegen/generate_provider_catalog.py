#!/usr/bin/env python3
"""Single-source offline Provider Catalog validator & Kotlin/TypeScript code generator.

Source of truth: `docs/specs/provider_catalog.json`
Generates deterministically (LF line endings):
  - `android/api/model/src/main/java/com/mine/mio/core/model/ProviderCatalogGenerated.kt`
  - `desktop/src/api/generated/providerCatalog.generated.ts`
(Rust `core-rs/crates/mio-model/src/provider_catalog.rs` embeds the JSON directly via `include_str!`.)

Usage:
  python tools/codegen/generate_provider_catalog.py          # validate & write generated files
  python tools/codegen/generate_provider_catalog.py --check  # fail non-zero if invalid or stale
"""

from __future__ import annotations

import argparse
import difflib
import json
import re
import sys
from pathlib import Path
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parent.parent.parent
CATALOG_REL = Path("docs/specs/provider_catalog.json")
OUT_KT_REL = Path("android/api/model/src/main/java/com/mine/mio/core/model/ProviderCatalogGenerated.kt")
OUT_TS_REL = Path("desktop/src/api/generated/providerCatalog.generated.ts")
RUST_PROVIDER_REL = Path("core-rs/crates/mio-model/src/provider.rs")
RUST_DIALECT_REL = Path("core-rs/crates/mio-model/src/dialect.rs")
RUST_DIALECT_CODEC_REL = Path("core-rs/crates/mio-model/src/dialect_codec.rs")

PROVIDER_TYPE_ORDER: tuple[str, ...] = (
    "OpenAI",
    "OpenAIResponses",
    "Google",
    "GeminiInteractions",
    "Claude",
)
PROVIDER_TYPE_SET = set(PROVIDER_TYPE_ORDER)

POSITIVE_INT_PATCH_KEYS = {
    "schemaVersion",
    "thinkingBudgetTokens",
    "fallbackMaxTokens",
    "serverStateMaxAgeDays",
}
BOOL_PATCH_KEYS = {
    "includeEncryptedReasoning",
    "sendStreamOptions",
    "promptCacheBlockFallback",
    "supportsServerState",
    "strictClaude202610",
    "enableServerCompaction",
    "enableUrlContext",
    "enableCodeExecution",
}

KT_MAX_TOKENS_MAP = {
    "max_tokens": "MaxTokensField.MaxTokens",
    "max_completion_tokens": "MaxTokensField.MaxCompletionTokens",
    "max_output_tokens": "MaxTokensField.MaxOutputTokens",
}
KT_SYSTEM_ROLE_MAP = {
    "system": "SystemRoleMode.System",
    "developer": "SystemRoleMode.Developer",
    "top_level_system": "SystemRoleMode.TopLevelSystem",
    "system_instruction": "SystemRoleMode.SystemInstruction",
    "interactions_system_input": "SystemRoleMode.InteractionsSystemInput",
}
KT_AUTH_STYLE_MAP = {
    "bearer": "AuthStyle.Bearer",
    "x_api_key": "AuthStyle.XApiKey",
    "goog_api_key": "AuthStyle.GoogApiKey",
}
KT_THINKING_DISPLAY_MAP = {
    "summarized": "ThinkingDisplayMode.Summarized",
    "omitted": "ThinkingDisplayMode.Omitted",
}
KT_THINKING_SUMMARIES_MAP = {
    "auto": "ThinkingSummariesMode.Auto",
    "none": "ThinkingSummariesMode.None",
}
KT_PROMPT_CACHE_TTL_MAP = {
    "disabled": "PromptCacheTtl.Disabled",
    "ephemeral5m": "PromptCacheTtl.Ephemeral5m",
    "ephemeral1h": "PromptCacheTtl.Ephemeral1h",
}
KT_PROMPT_CACHE_RETENTION_MAP = {
    "default": "PromptCacheRetention.Default",
    "disabled": "PromptCacheRetention.Disabled",
    "in_memory": "PromptCacheRetention.InMemory",
    "24h": "PromptCacheRetention.Extended24h",
}
KT_TRUNCATION_MAP = {
    "disabled": "TruncationMode.Disabled",
    "auto": "TruncationMode.Auto",
}
KT_SERVER_STATE_MAP = {
    "stateless": "ServerStateMode.Stateless",
    "chained_if_eligible": "ServerStateMode.ChainedIfEligible",
}
KT_REASONING_SUMMARY_MAP = {
    "omit": "ReasoningSummaryMode.Omit",
    "auto": "ReasoningSummaryMode.Auto",
    "concise": "ReasoningSummaryMode.Concise",
    "detailed": "ReasoningSummaryMode.Detailed",
}
KT_CLAUDE_SEARCH_MAP = {
    "web_search20250305": "ClaudeWebSearchVersion.WebSearch20250305",
    "web_search20260209": "ClaudeWebSearchVersion.WebSearch20260209",
    "web_search20260318": "ClaudeWebSearchVersion.WebSearch20260318",
}
KT_TRANSPORT_MAP = {
    "http_sse": "StreamTransportKind.HttpSse",
    "http_sse_resumable": "StreamTransportKind.HttpSseResumable",
    "web_socket": "StreamTransportKind.WebSocket",
}
KT_SIMPLE_THINKING_MODE_MAP = {
    "omit": "ThinkingWireMode.Omit",
    "explicit_disabled": "ThinkingWireMode.ExplicitDisabled",
    "legacy_budget": "ThinkingWireMode.LegacyBudget",
    "level": "ThinkingWireMode.Level",
    "open_ai_effort": "ThinkingWireMode.OpenAiEffort",
    "deep_seek_reasoning_content": "ThinkingWireMode.DeepSeekReasoningContent",
}

DEFAULT_KNOWN_PATCH_KEYS = {
    "schemaVersion",
    "presetId",
    "maxTokensField",
    "systemRoleMode",
    "authStyle",
    "thinkingWireMode",
    "includeEncryptedReasoning",
    "thinkingSummaries",
    "thinkingBudgetTokens",
    "fallbackMaxTokens",
    "sendStreamOptions",
    "promptCacheTtl",
    "promptCacheBlockFallback",
    "promptCacheRetention",
    "promptCacheKey",
    "truncationMode",
    "serverStateMode",
    "supportsServerState",
    "serverStateMaxAgeDays",
    "reasoningSummary",
    "anthropicVersion",
    "strictClaude202610",
    "claudeWebSearchVersion",
    "enableServerCompaction",
    "enableUrlContext",
    "enableCodeExecution",
    "transport",
    "retryableHttpStatuses",
}


def _extract_rust_fn_body(rust_src: str, fn_marker: str) -> str:
    idx = rust_src.find(fn_marker)
    if idx < 0:
        return ""
    open_brace = rust_src.find("{", idx)
    if open_brace < 0:
        return ""
    depth = 0
    for i in range(open_brace, len(rust_src)):
        ch = rust_src[i]
        if ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return rust_src[open_brace + 1 : i]
    return ""


def _parse_rust_provider_fn_map(rust_src: str, fn_marker: str) -> dict[str, str]:
    body = _extract_rust_fn_body(rust_src, fn_marker)
    out: dict[str, str] = {}
    arm_re = re.compile(r'((?:Self::[A-Za-z0-9_]+(?:\s*\|\s*Self::[A-Za-z0-9_]+)*))\s*=>\s*"([^"]+)"')
    for m in arm_re.finditer(body):
        val = m.group(2)
        for part in m.group(1).split("|"):
            variant = part.strip().removeprefix("Self::")
            out[variant] = val
    return out


def _parse_rust_str_slice_const(rust_src: str, const_name: str) -> list[str]:
    m = re.search(rf"pub const {re.escape(const_name)}:\s*&\[&str\]\s*=\s*&\[(.*?)\];", rust_src, re.S)
    if not m:
        return []
    return re.findall(r'"([^"]+)"', m.group(1))


def _is_valid_https_base_url(url: object) -> bool:
    if not isinstance(url, str) or not url or any(ch.isspace() for ch in url):
        return False
    if not url.startswith("https://") or url.endswith("/"):
        return False
    parts = urlsplit(url)
    return (
        parts.scheme == "https"
        and bool(parts.hostname)
        and "@" not in parts.netloc
        and not parts.query
        and not parts.fragment
    )


def _is_positive_int(val: object) -> bool:
    return isinstance(val, int) and not isinstance(val, bool) and val > 0


def _is_clean_lowercase_nonempty(val: object) -> bool:
    return isinstance(val, str) and bool(val) and val.strip() == val and val == val.lower()


def _validate_clean_lowercase_list(
    label: str,
    vals: object,
    errors: list[str],
    *,
    allow_empty: bool = False,
) -> list[str]:
    if not isinstance(vals, list) or (not allow_empty and not vals):
        kind = "字符串数组" if allow_empty else "非空字符串数组"
        errors.append(f"providerCatalogGate: `{label}` 必须是{kind}")
        return []
    bad = [x for x in vals if not _is_clean_lowercase_nonempty(x)]
    if bad:
        errors.append(f"providerCatalogGate: `{label}` 必须全部为非空小写去空白字符串: {bad!r}")
        return []
    return vals


def _validate_patch(preset_id: str, patch: object, known_keys: set[str], errors: list[str]) -> None:
    if not isinstance(patch, dict):
        errors.append(f"providerCatalogGate: preset `{preset_id}` 的 `patch` 必须是 JSON 对象")
        return
    if patch.get("presetId") != preset_id:
        errors.append(f"providerCatalogGate: preset `{preset_id}` 的 `patch.presetId` 必须等于 `{preset_id}`")
    unknown = sorted(set(patch.keys()) - known_keys)
    if unknown:
        errors.append(f"providerCatalogGate: preset `{preset_id}` 包含未知 dialect 字段: {unknown}")

    for key in POSITIVE_INT_PATCH_KEYS:
        if key in patch and patch[key] is not None and not _is_positive_int(patch[key]):
            errors.append(f"providerCatalogGate: preset `{preset_id}` 字段 `{key}` 必须为正整数")

    for key in BOOL_PATCH_KEYS:
        if key in patch and patch[key] is not None and not isinstance(patch[key], bool):
            errors.append(f"providerCatalogGate: preset `{preset_id}` 字段 `{key}` 必须为布尔值")

    if "anthropicVersion" in patch and patch["anthropicVersion"] is not None:
        av = patch["anthropicVersion"]
        if not isinstance(av, str) or not av.strip():
            errors.append(f"providerCatalogGate: preset `{preset_id}` 字段 `anthropicVersion` 必须为非空字符串")

    if "promptCacheKey" in patch and patch["promptCacheKey"] is not None:
        if not isinstance(patch["promptCacheKey"], str):
            errors.append(f"providerCatalogGate: preset `{preset_id}` 字段 `promptCacheKey` 必须为字符串")

    enum_checks: list[tuple[str, dict[str, str]]] = [
        ("maxTokensField", KT_MAX_TOKENS_MAP),
        ("systemRoleMode", KT_SYSTEM_ROLE_MAP),
        ("authStyle", KT_AUTH_STYLE_MAP),
        ("thinkingSummaries", KT_THINKING_SUMMARIES_MAP),
        ("promptCacheTtl", KT_PROMPT_CACHE_TTL_MAP),
        ("promptCacheRetention", KT_PROMPT_CACHE_RETENTION_MAP),
        ("truncationMode", KT_TRUNCATION_MAP),
        ("serverStateMode", KT_SERVER_STATE_MAP),
        ("reasoningSummary", KT_REASONING_SUMMARY_MAP),
        ("claudeWebSearchVersion", KT_CLAUDE_SEARCH_MAP),
        ("transport", KT_TRANSPORT_MAP),
    ]
    for key, valid_map in enum_checks:
        if key in patch and patch[key] is not None and patch[key] not in valid_map:
            errors.append(f"providerCatalogGate: preset `{preset_id}` 字段 `{key}` 值非法: {patch[key]!r}")

    if "thinkingWireMode" in patch and patch["thinkingWireMode"] is not None:
        twm = patch["thinkingWireMode"]
        if not isinstance(twm, dict) or not isinstance(twm.get("mode"), str):
            errors.append(f"providerCatalogGate: preset `{preset_id}` 字段 `thinkingWireMode` 格式非法")
        else:
            mode = twm["mode"]
            if mode == "adaptive":
                if twm.get("display") not in KT_THINKING_DISPLAY_MAP or set(twm.keys()) != {"mode", "display"}:
                    errors.append(f"providerCatalogGate: preset `{preset_id}` adaptive thinkingWireMode 非法: {twm!r}")
            elif mode not in KT_SIMPLE_THINKING_MODE_MAP or set(twm.keys()) != {"mode"}:
                errors.append(f"providerCatalogGate: preset `{preset_id}` thinkingWireMode 非法: {twm!r}")

    if "retryableHttpStatuses" in patch and patch["retryableHttpStatuses"] is not None:
        statuses = patch["retryableHttpStatuses"]
        if not isinstance(statuses, list) or not statuses or any(
            not isinstance(c, int) or isinstance(c, bool) or not (100 <= c <= 599) for c in statuses
        ):
            errors.append(f"providerCatalogGate: preset `{preset_id}` retryableHttpStatuses 非法")


def validate_catalog(catalog: object, root: Path = ROOT, *, require_rust_sources: bool = True) -> list[str]:
    """Validate `docs/specs/provider_catalog.json` structure, cross-references, and Rust parity."""
    errors: list[str] = []
    if not isinstance(catalog, dict):
        return ["providerCatalogGate: `provider_catalog.json` 根节点必须是 JSON 对象"]

    if not _is_positive_int(catalog.get("schemaVersion")) or catalog.get("schemaVersion") != 1:
        errors.append(f"providerCatalogGate: `schemaVersion` 必须为 1，当前={catalog.get('schemaVersion')!r}")

    known_patch_keys = set(DEFAULT_KNOWN_PATCH_KEYS)
    dialect_rs = root / RUST_DIALECT_REL
    if dialect_rs.is_file():
        parsed_keys = _parse_rust_str_slice_const(dialect_rs.read_text(encoding="utf-8"), "KNOWN_DIALECT_PATCH_KEYS")
        if not parsed_keys:
            if require_rust_sources:
                errors.append(
                    f"providerCatalogGate: 无法从 `{RUST_DIALECT_REL.as_posix()}` 解析 `KNOWN_DIALECT_PATCH_KEYS`（fail-closed）"
                )
        else:
            known_patch_keys = set(parsed_keys)
    elif require_rust_sources:
        errors.append(f"providerCatalogGate: 缺少 Rust 真源 `{RUST_DIALECT_REL.as_posix()}`")

    # 1. dialectPresets
    presets_raw = catalog.get("dialectPresets")
    presets_by_id: dict[str, dict] = {}
    if not isinstance(presets_raw, list) or not presets_raw:
        errors.append("providerCatalogGate: `dialectPresets` 必须是非空数组")
    else:
        for item in presets_raw:
            if not isinstance(item, dict):
                errors.append("providerCatalogGate: `dialectPresets` 条目必须是对象")
                continue
            pid = item.get("id")
            if not isinstance(pid, str) or not pid.strip():
                errors.append("providerCatalogGate: `dialectPresets` 存在空白 `id`")
                continue
            if pid in presets_by_id:
                errors.append(f"providerCatalogGate: `dialectPresets` 存在重复 `id`: `{pid}`")
                continue
            presets_by_id[pid] = item
            if not isinstance(item.get("label"), str) or not item["label"].strip():
                errors.append(f"providerCatalogGate: preset `{pid}` 缺少非空 `label`")
            if not isinstance(item.get("description"), str) or not item["description"].strip():
                errors.append(f"providerCatalogGate: preset `{pid}` 缺少非空 `description`")
            if item.get("protocol") not in PROVIDER_TYPE_SET:
                errors.append(f"providerCatalogGate: preset `{pid}` 的 `protocol` 非法: {item.get('protocol')!r}")
            _validate_patch(pid, item.get("patch"), known_patch_keys, errors)

    codec_rs = root / RUST_DIALECT_CODEC_REL
    if codec_rs.is_file():
        rust_preset_ids = set(
            _parse_rust_str_slice_const(codec_rs.read_text(encoding="utf-8"), "BUILTIN_DIALECT_PRESET_IDS")
        )
        if not rust_preset_ids:
            if require_rust_sources:
                errors.append(
                    f"providerCatalogGate: 无法从 `{RUST_DIALECT_CODEC_REL.as_posix()}` 解析 `BUILTIN_DIALECT_PRESET_IDS`（fail-closed）"
                )
        elif set(presets_by_id.keys()) != rust_preset_ids:
            missing = sorted(rust_preset_ids - set(presets_by_id.keys()))
            extra = sorted(set(presets_by_id.keys()) - rust_preset_ids)
            errors.append(
                f"providerCatalogGate: `dialectPresets` 与 Rust `BUILTIN_DIALECT_PRESET_IDS` 不一致 — 缺失={missing}, 多余={extra}"
            )
    elif require_rust_sources:
        errors.append(f"providerCatalogGate: 缺少 Rust 真源 `{RUST_DIALECT_CODEC_REL.as_posix()}`")

    # 2. protocolMeta + Rust provider.rs parity (fail-closed)
    proto_meta = catalog.get("protocolMeta")
    if not isinstance(proto_meta, dict):
        errors.append("providerCatalogGate: 缺少 `protocolMeta` 对象")
    else:
        if set(proto_meta.keys()) != PROVIDER_TYPE_SET:
            missing = sorted(PROVIDER_TYPE_SET - set(proto_meta.keys()))
            extra = sorted(set(proto_meta.keys()) - PROVIDER_TYPE_SET)
            errors.append(f"providerCatalogGate: `protocolMeta` 协议集合不一致 — 缺失={missing}, 多余={extra}")

        rust_urls: dict[str, str] = {}
        rust_paths: dict[str, str] = {}
        provider_rs = root / RUST_PROVIDER_REL
        if provider_rs.is_file():
            rs_txt = provider_rs.read_text(encoding="utf-8")
            rust_urls = _parse_rust_provider_fn_map(rs_txt, "pub fn default_base_url")
            rust_paths = _parse_rust_provider_fn_map(rs_txt, "pub fn default_path")
            if require_rust_sources:
                if set(rust_urls.keys()) != PROVIDER_TYPE_SET:
                    errors.append(
                        f"providerCatalogGate: 无法从 `{RUST_PROVIDER_REL.as_posix()}` 完整解析 `default_base_url()`"
                        f"（实际={sorted(rust_urls.keys())}，fail-closed）"
                    )
                if set(rust_paths.keys()) != PROVIDER_TYPE_SET:
                    errors.append(
                        f"providerCatalogGate: 无法从 `{RUST_PROVIDER_REL.as_posix()}` 完整解析 `default_path()`"
                        f"（实际={sorted(rust_paths.keys())}，fail-closed）"
                    )
        elif require_rust_sources:
            errors.append(f"providerCatalogGate: 缺少 Rust 真源 `{RUST_PROVIDER_REL.as_posix()}`")

        for proto in PROVIDER_TYPE_ORDER:
            meta = proto_meta.get(proto)
            if not isinstance(meta, dict):
                continue
            label = meta.get("label")
            base_url = meta.get("defaultBaseUrl")
            path = meta.get("defaultPath")
            default_preset = meta.get("defaultPresetId")
            if not isinstance(label, str) or not label.strip():
                errors.append(f"providerCatalogGate: `protocolMeta.{proto}.label` 不能为空")
            if not _is_valid_https_base_url(base_url):
                errors.append(f"providerCatalogGate: `protocolMeta.{proto}.defaultBaseUrl` 非法: {base_url!r}")
            if not isinstance(path, str) or not path.startswith("/") or path.strip() != path:
                errors.append(f"providerCatalogGate: `protocolMeta.{proto}.defaultPath` 必须以 `/` 开头且无首尾空白: {path!r}")
            if default_preset not in presets_by_id:
                errors.append(
                    f"providerCatalogGate: `protocolMeta.{proto}.defaultPresetId` 引用未知 preset: {default_preset!r}"
                )
            elif presets_by_id[default_preset].get("protocol") != proto:
                errors.append(
                    f"providerCatalogGate: `protocolMeta.{proto}.defaultPresetId` (`{default_preset}`) 所属协议不匹配"
                )
            if proto in rust_urls and base_url != rust_urls[proto]:
                errors.append(
                    f"providerCatalogGate: `protocolMeta.{proto}.defaultBaseUrl`={base_url!r} 与 Rust `provider.rs`={rust_urls[proto]!r} 漂移"
                )
            if proto in rust_paths and path != rust_paths[proto]:
                errors.append(
                    f"providerCatalogGate: `protocolMeta.{proto}.defaultPath`={path!r} 与 Rust `provider.rs`={rust_paths[proto]!r} 漂移"
                )

    # 3. providerTemplates
    templates_raw = catalog.get("providerTemplates")
    templates_by_id: dict[str, dict] = {}
    if not isinstance(templates_raw, list) or not templates_raw:
        errors.append("providerCatalogGate: `providerTemplates` 必须是非空数组")
    else:
        for tpl in templates_raw:
            if not isinstance(tpl, dict):
                errors.append("providerCatalogGate: `providerTemplates` 条目必须是对象")
                continue
            tid = tpl.get("id")
            if not isinstance(tid, str) or not tid.strip():
                errors.append("providerCatalogGate: `providerTemplates` 存在空白 `id`")
                continue
            if tid in templates_by_id:
                errors.append(f"providerCatalogGate: `providerTemplates` 存在重复 `id`: `{tid}`")
                continue
            templates_by_id[tid] = tpl
            for k in ("label", "name", "iconName"):
                if not isinstance(tpl.get(k), str) or not tpl[k].strip():
                    errors.append(f"providerCatalogGate: template `{tid}` 缺少非空 `{k}`")
            ptype = tpl.get("type")
            if ptype not in PROVIDER_TYPE_SET:
                errors.append(f"providerCatalogGate: template `{tid}` 的 `type` 非法: {ptype!r}")
            if not _is_valid_https_base_url(tpl.get("baseUrl")):
                errors.append(f"providerCatalogGate: template `{tid}` 的 `baseUrl` 非法: {tpl.get('baseUrl')!r}")
            tpath = tpl.get("path", "")
            if not isinstance(tpath, str) or (tpath != "" and (not tpath.startswith("/") or tpath.strip() != tpath)):
                errors.append(f"providerCatalogGate: template `{tid}` 的 `path` 非法: {tpath!r}")
            pid = tpl.get("presetId")
            if pid not in presets_by_id:
                errors.append(f"providerCatalogGate: template `{tid}` 引用未知 `presetId`: {pid!r}")
            elif ptype in PROVIDER_TYPE_SET and presets_by_id[pid].get("protocol") != ptype:
                errors.append(
                    f"providerCatalogGate: template `{tid}` (`{ptype}`) 与 `presetId` `{pid}` 协议不匹配"
                )
            vchan = tpl.get("videoChannel")
            if vchan is not None and vchan not in ("dashscope", "ark"):
                errors.append(f"providerCatalogGate: template `{tid}` 的 `videoChannel` 非法: {vchan!r}")
            if not isinstance(tpl.get("bootstrapSeed"), bool):
                errors.append(f"providerCatalogGate: template `{tid}` 的 `bootstrapSeed` 必须为布尔值")

    # 4. bootstrapSeeds + exact parity with providerTemplates[].bootstrapSeed
    seeds_raw = catalog.get("bootstrapSeeds")
    if not isinstance(seeds_raw, list) or not seeds_raw:
        errors.append("providerCatalogGate: `bootstrapSeeds` 必须是非空数组")
    else:
        seen_seed_ids: set[str] = set()
        referenced_seed_templates: set[str] = set()
        for seed in seeds_raw:
            if not isinstance(seed, dict):
                errors.append("providerCatalogGate: `bootstrapSeeds` 条目必须是对象")
                continue
            sid = seed.get("id")
            if not isinstance(sid, str) or not sid.strip():
                errors.append("providerCatalogGate: `bootstrapSeeds` 存在空白 `id`")
                continue
            if sid in seen_seed_ids:
                errors.append(f"providerCatalogGate: `bootstrapSeeds` 存在重复 `id`: `{sid}`")
            seen_seed_ids.add(sid)
            if not isinstance(seed.get("name"), str) or not seed["name"].strip():
                errors.append(f"providerCatalogGate: bootstrapSeed `{sid}` 缺少非空 `name`")
            tid = seed.get("templateId")
            if tid not in templates_by_id:
                errors.append(f"providerCatalogGate: bootstrapSeed `{sid}` 引用未知 `templateId`: {tid!r}")
            else:
                referenced_seed_templates.add(tid)
                if seed.get("type") != templates_by_id[tid].get("type"):
                    errors.append(f"providerCatalogGate: bootstrapSeed `{sid}` 的 `type` 与模板 `{tid}` 不一致")
            if not isinstance(seed.get("enabled"), bool):
                errors.append(f"providerCatalogGate: bootstrapSeed `{sid}` 的 `enabled` 必须为布尔值")
        flagged_seed_templates = {
            tid for tid, tpl in templates_by_id.items() if tpl.get("bootstrapSeed") is True
        }
        if flagged_seed_templates != referenced_seed_templates:
            errors.append(
                "providerCatalogGate: `providerTemplates[].bootstrapSeed` 与 `bootstrapSeeds[].templateId` 不一致 — "
                f"flagged={sorted(flagged_seed_templates)}, seeded={sorted(referenced_seed_templates)}"
            )

    # 5. officialVideoChannels
    ovc = catalog.get("officialVideoChannels")
    if not isinstance(ovc, dict):
        errors.append("providerCatalogGate: 缺少 `officialVideoChannels` 对象")
    else:
        for ch_key in ("dashscope", "ark"):
            ch = ovc.get(ch_key)
            if not isinstance(ch, dict):
                errors.append(f"providerCatalogGate: `officialVideoChannels` 缺少 `{ch_key}`")
                continue
            if not isinstance(ch.get("title"), str) or not ch["title"].strip():
                errors.append(f"providerCatalogGate: `officialVideoChannels.{ch_key}.title` 不能为空")
            if not _is_valid_https_base_url(ch.get("baseUrl")):
                errors.append(f"providerCatalogGate: `officialVideoChannels.{ch_key}.baseUrl` 非法")
            cpath = ch.get("chatCompletionsPath")
            if not isinstance(cpath, str) or not cpath.startswith("/") or cpath.strip() != cpath:
                errors.append(f"providerCatalogGate: `officialVideoChannels.{ch_key}.chatCompletionsPath` 非法")
            _validate_clean_lowercase_list(f"officialVideoChannels.{ch_key}.hosts", ch.get("hosts"), errors)
            suffixes = _validate_clean_lowercase_list(
                f"officialVideoChannels.{ch_key}.workspaceHostSuffixes",
                ch.get("workspaceHostSuffixes"),
                errors,
                allow_empty=True,
            )
            if any(not s.startswith(".") for s in suffixes):
                errors.append(f"providerCatalogGate: `officialVideoChannels.{ch_key}.workspaceHostSuffixes` 必须以 `.` 开头")
        _validate_clean_lowercase_list(
            "officialVideoChannels.openaiExcludedHosts", ovc.get("openaiExcludedHosts"), errors
        )

    # 6. videoModelRules & nativeSearchRules & embeddingAsymmetricRules
    vmr = catalog.get("videoModelRules")
    if not isinstance(vmr, dict) or not {"dashscope", "ark", "gemini"}.issubset(vmr.keys()):
        errors.append("providerCatalogGate: `videoModelRules` 必须包含 `dashscope`、`ark`、`gemini`")
    else:
        for ch_key in ("dashscope", "ark", "gemini"):
            rule = vmr.get(ch_key)
            if not isinstance(rule, dict):
                errors.append(f"providerCatalogGate: `videoModelRules.{ch_key}` 必须是对象")
                continue
            for rk in ("exact", "prefixes", "excludeContains"):
                _validate_clean_lowercase_list(
                    f"videoModelRules.{ch_key}.{rk}", rule.get(rk), errors, allow_empty=True
                )

    nsr = catalog.get("nativeSearchRules")
    if not isinstance(nsr, dict) or not {"openaiResponses", "gemini", "claude"}.issubset(nsr.keys()):
        errors.append("providerCatalogGate: `nativeSearchRules` 必须包含 `openaiResponses`、`gemini`、`claude`")
    else:
        oai_s = nsr.get("openaiResponses")
        if not isinstance(oai_s, dict):
            errors.append("providerCatalogGate: `nativeSearchRules.openaiResponses` 必须是对象")
        else:
            for k in (
                "exact",
                "excludeExact",
                "codenamePrefixes",
                "codenames",
                "exactVersions",
                "minorVersionPrefixes",
                "tierSuffixes",
            ):
                _validate_clean_lowercase_list(f"nativeSearchRules.openaiResponses.{k}", oai_s.get(k), errors)
            if not _is_clean_lowercase_nonempty(oai_s.get("versionedPrefix")):
                errors.append("providerCatalogGate: `nativeSearchRules.openaiResponses.versionedPrefix` 必须为非空小写字符串")

        gem_s = nsr.get("gemini")
        if not isinstance(gem_s, dict):
            errors.append("providerCatalogGate: `nativeSearchRules.gemini` 必须是对象")
        else:
            if not _is_clean_lowercase_nonempty(gem_s.get("stripPrefix")):
                errors.append("providerCatalogGate: `nativeSearchRules.gemini.stripPrefix` 必须为非空小写字符串")
            _validate_clean_lowercase_list(
                "nativeSearchRules.gemini.searchAllowsToolsPrefixes",
                gem_s.get("searchAllowsToolsPrefixes"),
                errors,
            )
            for list_key, pref_key in (("fixedFamilies", "prefix"), ("minorVersionedFamilies", "majorPrefix")):
                fams = gem_s.get(list_key)
                if not isinstance(fams, list) or not fams:
                    errors.append(f"providerCatalogGate: `nativeSearchRules.gemini.{list_key}` 必须是非空数组")
                else:
                    for i, fam in enumerate(fams):
                        if not isinstance(fam, dict):
                            errors.append(f"providerCatalogGate: `nativeSearchRules.gemini.{list_key}[{i}]` 必须是对象")
                            continue
                        if not _is_clean_lowercase_nonempty(fam.get(pref_key)):
                            errors.append(
                                f"providerCatalogGate: `nativeSearchRules.gemini.{list_key}[{i}].{pref_key}` 必须为非空小写字符串"
                            )
                        _validate_clean_lowercase_list(
                            f"nativeSearchRules.gemini.{list_key}[{i}].variants", fam.get("variants"), errors
                        )
                        if not isinstance(fam.get("allowOptionalPreviewSuffix"), bool):
                            errors.append(
                                f"providerCatalogGate: `nativeSearchRules.gemini.{list_key}[{i}].allowOptionalPreviewSuffix` 必须为布尔值"
                            )

        cld_s = nsr.get("claude")
        if not isinstance(cld_s, dict):
            errors.append("providerCatalogGate: `nativeSearchRules.claude` 必须是对象")
        else:
            for k in ("exact", "families", "majorVersions"):
                _validate_clean_lowercase_list(f"nativeSearchRules.claude.{k}", cld_s.get(k), errors)
            if not _is_clean_lowercase_nonempty(cld_s.get("familyPrefix")):
                errors.append("providerCatalogGate: `nativeSearchRules.claude.familyPrefix` 必须为非空小写字符串")

    ear = catalog.get("embeddingAsymmetricRules")
    if not isinstance(ear, dict):
        errors.append("providerCatalogGate: 缺少 `embeddingAsymmetricRules` 对象")
    else:
        for k in ("hostContains", "modelPrefixes", "modelContains"):
            _validate_clean_lowercase_list(f"embeddingAsymmetricRules.{k}", ear.get(k), errors)

    # 7. modelCapabilities (per-protocol uniqueness prevents tie-breaking drift across Rust/Kotlin/TS)
    caps_raw = catalog.get("modelCapabilities")
    if not isinstance(caps_raw, list) or not caps_raw:
        errors.append("providerCatalogGate: `modelCapabilities` 必须是非空数组")
    else:
        seen_caps: set[tuple[str, str, str]] = set()
        for idx, cap in enumerate(caps_raw):
            if not isinstance(cap, dict):
                errors.append(f"providerCatalogGate: `modelCapabilities[{idx}]` 必须是对象")
                continue
            mk = cap.get("matchKind")
            pat = cap.get("pattern")
            protos = cap.get("protocols")
            if mk not in ("exact", "prefix"):
                errors.append(f"providerCatalogGate: `modelCapabilities[{idx}].matchKind` 非法: {mk!r}")
            if not _is_clean_lowercase_nonempty(pat):
                errors.append(f"providerCatalogGate: `modelCapabilities[{idx}].pattern` 必须为非空小写去空白字符串: {pat!r}")
            if not isinstance(protos, list) or not protos or any(p not in PROVIDER_TYPE_SET for p in protos):
                errors.append(f"providerCatalogGate: `modelCapabilities[{idx}].protocols` 非法: {protos!r}")
                continue
            if len(set(protos)) != len(protos):
                errors.append(f"providerCatalogGate: `modelCapabilities[{idx}].protocols` 包含重复协议: {protos!r}")
            for proto in protos:
                key = (str(mk), str(pat), str(proto))
                if key in seen_caps:
                    errors.append(f"providerCatalogGate: `modelCapabilities` 存在同协议重复规则: {key}")
                seen_caps.add(key)
            gg = cap.get("geminiGeneration")
            if gg is not None and gg not in ("2.5", "3+"):
                errors.append(f"providerCatalogGate: `modelCapabilities[{idx}].geminiGeneration` 非法: {gg!r}")
            ctc = cap.get("claudeThinkingClass")
            if ctc is not None and ctc not in ("legacy_budget_only", "adaptive_and_budget", "adaptive_only"):
                errors.append(f"providerCatalogGate: `modelCapabilities[{idx}].claudeThinkingClass` 非法: {ctc!r}")
            if not isinstance(cap.get("supportsInMemoryCacheRetention"), bool):
                errors.append(
                    f"providerCatalogGate: `modelCapabilities[{idx}].supportsInMemoryCacheRetention` 必须为布尔值"
                )
            rec = cap.get("recommendedPresetId")
            if rec is not None:
                if rec not in presets_by_id:
                    errors.append(
                        f"providerCatalogGate: `modelCapabilities[{idx}].recommendedPresetId` 引用未知 preset: {rec!r}"
                    )
                elif presets_by_id[rec].get("protocol") not in protos:
                    errors.append(
                        f"providerCatalogGate: `modelCapabilities[{idx}].recommendedPresetId` (`{rec}`) 与 `protocols` 不匹配"
                    )

    return errors


def _kt_str(s: str) -> str:
    escaped = (
        s.replace("\\", "\\\\")
        .replace('"', '\\"')
        .replace("$", "\\$")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
        .replace("\t", "\\t")
    )
    return f'"{escaped}"'


def _kt_opt_str(s: str | None) -> str:
    return "null" if s is None else _kt_str(s)


def _kt_str_list(items: list[str], fn: str = "listOf") -> str:
    if not items:
        return "emptyList()" if fn == "listOf" else "emptySet()"
    return f"{fn}(" + ", ".join(_kt_str(x) for x in items) + ")"


def _kt_patch_expr(patch: dict) -> str:
    args: list[str] = []
    if patch.get("schemaVersion") is not None:
        args.append(f"schemaVersion = {patch['schemaVersion']}")
    if patch.get("presetId") is not None:
        args.append(f"presetId = {_kt_str(patch['presetId'])}")
    if patch.get("maxTokensField") is not None:
        args.append(f"maxTokensField = {KT_MAX_TOKENS_MAP[patch['maxTokensField']]}")
    if patch.get("systemRoleMode") is not None:
        args.append(f"systemRoleMode = {KT_SYSTEM_ROLE_MAP[patch['systemRoleMode']]}")
    if patch.get("authStyle") is not None:
        args.append(f"authStyle = {KT_AUTH_STYLE_MAP[patch['authStyle']]}")
    if patch.get("thinkingWireMode") is not None:
        twm = patch["thinkingWireMode"]
        if twm["mode"] == "adaptive":
            args.append(f"thinkingWireMode = ThinkingWireMode.Adaptive({KT_THINKING_DISPLAY_MAP[twm['display']]})")
        else:
            args.append(f"thinkingWireMode = {KT_SIMPLE_THINKING_MODE_MAP[twm['mode']]}")
    if patch.get("includeEncryptedReasoning") is not None:
        args.append(f"includeEncryptedReasoning = {str(patch['includeEncryptedReasoning']).lower()}")
    if patch.get("thinkingSummaries") is not None:
        args.append(f"thinkingSummaries = {KT_THINKING_SUMMARIES_MAP[patch['thinkingSummaries']]}")
    if patch.get("thinkingBudgetTokens") is not None:
        args.append(f"thinkingBudgetTokens = {patch['thinkingBudgetTokens']}")
    if patch.get("fallbackMaxTokens") is not None:
        args.append(f"fallbackMaxTokens = {patch['fallbackMaxTokens']}")
    if patch.get("sendStreamOptions") is not None:
        args.append(f"sendStreamOptions = {str(patch['sendStreamOptions']).lower()}")
    if patch.get("promptCacheTtl") is not None:
        args.append(f"promptCacheTtl = {KT_PROMPT_CACHE_TTL_MAP[patch['promptCacheTtl']]}")
    if patch.get("promptCacheBlockFallback") is not None:
        args.append(f"promptCacheBlockFallback = {str(patch['promptCacheBlockFallback']).lower()}")
    if patch.get("promptCacheRetention") is not None:
        args.append(f"promptCacheRetention = {KT_PROMPT_CACHE_RETENTION_MAP[patch['promptCacheRetention']]}")
    if patch.get("promptCacheKey") is not None:
        args.append(f"promptCacheKey = {_kt_str(patch['promptCacheKey'])}")
    if patch.get("truncationMode") is not None:
        args.append(f"truncationMode = {KT_TRUNCATION_MAP[patch['truncationMode']]}")
    if patch.get("serverStateMode") is not None:
        args.append(f"serverStateMode = {KT_SERVER_STATE_MAP[patch['serverStateMode']]}")
    if patch.get("supportsServerState") is not None:
        args.append(f"supportsServerState = {str(patch['supportsServerState']).lower()}")
    if patch.get("serverStateMaxAgeDays") is not None:
        args.append(f"serverStateMaxAgeDays = {patch['serverStateMaxAgeDays']}")
    if patch.get("reasoningSummary") is not None:
        args.append(f"reasoningSummary = {KT_REASONING_SUMMARY_MAP[patch['reasoningSummary']]}")
    if patch.get("anthropicVersion") is not None:
        args.append(f"anthropicVersion = {_kt_str(patch['anthropicVersion'])}")
    if patch.get("strictClaude202610") is not None:
        args.append(f"strictClaude202610 = {str(patch['strictClaude202610']).lower()}")
    if patch.get("claudeWebSearchVersion") is not None:
        args.append(f"claudeWebSearchVersion = {KT_CLAUDE_SEARCH_MAP[patch['claudeWebSearchVersion']]}")
    if patch.get("enableServerCompaction") is not None:
        args.append(f"enableServerCompaction = {str(patch['enableServerCompaction']).lower()}")
    if patch.get("enableUrlContext") is not None:
        args.append(f"enableUrlContext = {str(patch['enableUrlContext']).lower()}")
    if patch.get("enableCodeExecution") is not None:
        args.append(f"enableCodeExecution = {str(patch['enableCodeExecution']).lower()}")
    if patch.get("transport") is not None:
        args.append(f"transport = {KT_TRANSPORT_MAP[patch['transport']]}")
    if patch.get("retryableHttpStatuses") is not None:
        nums = ", ".join(str(x) for x in patch["retryableHttpStatuses"])
        args.append(f"retryableHttpStatuses = listOf({nums})")
    return f"ProtocolDialectPatch({', '.join(args)})"


def render_kotlin(catalog: dict) -> str:
    """Render deterministic, compact Kotlin `ProviderCatalogGenerated.kt` (<= 480 lines, nesting <= 4)."""
    proto_meta = catalog["protocolMeta"]
    ovc = catalog["officialVideoChannels"]
    vmr = catalog["videoModelRules"]
    nsr = catalog["nativeSearchRules"]
    ear = catalog["embeddingAsymmetricRules"]

    lines: list[str] = [
        "// AUTO-GENERATED FROM `docs/specs/provider_catalog.json` — DO NOT EDIT MANUALLY.",
        "// Regenerate with: `python tools/codegen/generate_provider_catalog.py`",
        "package com.mine.mio.core.model",
        "",
        "import java.util.Locale",
        "",
        "data class ProtocolMetaSpec(",
        "    val type: ProviderType,",
        "    val label: String,",
        "    val defaultBaseUrl: String,",
        "    val defaultPath: String,",
        "    val defaultPresetId: String,",
        ")",
        "",
        "data class DialectPresetSpec(",
        "    val id: String,",
        "    val label: String,",
        "    val description: String,",
        "    val protocol: ProviderType,",
        "    val patch: ProtocolDialectPatch,",
        ")",
        "",
        "data class ProviderTemplateSpec(",
        "    val id: String,",
        "    val label: String,",
        "    val name: String,",
        "    val type: ProviderType,",
        "    val baseUrl: String,",
        "    val path: String,",
        "    val iconName: String,",
        "    val presetId: String,",
        "    val videoChannel: String? = null,",
        "    val bootstrapSeed: Boolean = false,",
        ")",
        "",
        "data class BootstrapSeedSpec(",
        "    val id: String,",
        "    val name: String,",
        "    val type: ProviderType,",
        "    val templateId: String,",
        "    val enabled: Boolean,",
        ")",
        "",
        "data class AdvisoryModelCapability(",
        "    val matchedPattern: String?,",
        "    val geminiGeneration: String?,",
        "    val claudeThinkingClass: String?,",
        "    val supportsInMemoryCacheRetention: Boolean,",
        "    val recommendedPresetId: String,",
        ")",
        "",
        "private data class VideoModelRule(",
        "    val exact: Set<String>,",
        "    val prefixes: List<String>,",
        "    val excludeContains: List<String>,",
        ")",
        "",
        "private data class GeminiFamilyRule(",
        "    val prefix: String,",
        "    val variants: Set<String>,",
        "    val allowOptionalPreviewSuffix: Boolean,",
        ")",
        "",
        "private data class AdvisoryCapabilityRule(",
        "    val isExact: Boolean,",
        "    val pattern: String,",
        "    val protocols: Set<ProviderType>,",
        "    val geminiGeneration: String?,",
        "    val claudeThinkingClass: String?,",
        "    val supportsInMemoryCacheRetention: Boolean,",
        "    val recommendedPresetId: String?,",
        ")",
        "",
        "object ProviderCatalogGenerated {",
        f"    const val SCHEMA_VERSION: Int = {catalog['schemaVersion']}",
        "",
        "    val protocolMeta: Map<ProviderType, ProtocolMetaSpec> = linkedMapOf(",
    ]

    for proto in PROVIDER_TYPE_ORDER:
        m = proto_meta[proto]
        lines.append(
            f"        ProviderType.{proto} to ProtocolMetaSpec("
            f"ProviderType.{proto}, {_kt_str(m['label'])}, {_kt_str(m['defaultBaseUrl'])}, "
            f"{_kt_str(m['defaultPath'])}, {_kt_str(m['defaultPresetId'])}),"
        )
    lines.append("    )")
    lines.append("")
    lines.append("    val dialectPresets: List<DialectPresetSpec> = listOf(")
    for preset in catalog["dialectPresets"]:
        lines.append(
            f"        DialectPresetSpec({_kt_str(preset['id'])}, {_kt_str(preset['label'])}, "
            f"{_kt_str(preset['description'])}, ProviderType.{preset['protocol']}, {_kt_patch_expr(preset['patch'])}),"
        )
    lines.append("    )")
    lines.append("    val dialectPresetsById: Map<String, DialectPresetSpec> = dialectPresets.associateBy { it.id }")
    lines.append("")
    lines.append("    val providerTemplates: List<ProviderTemplateSpec> = listOf(")
    for tpl in catalog["providerTemplates"]:
        lines.append(
            f"        ProviderTemplateSpec({_kt_str(tpl['id'])}, {_kt_str(tpl['label'])}, {_kt_str(tpl['name'])}, "
            f"ProviderType.{tpl['type']}, {_kt_str(tpl['baseUrl'])}, {_kt_str(tpl.get('path', ''))}, "
            f"{_kt_str(tpl['iconName'])}, {_kt_str(tpl['presetId'])}, {_kt_opt_str(tpl.get('videoChannel'))}, "
            f"{str(bool(tpl.get('bootstrapSeed', False))).lower()}),"
        )
    lines.append("    )")
    lines.append("    val providerTemplatesById: Map<String, ProviderTemplateSpec> = providerTemplates.associateBy { it.id }")
    lines.append("")
    lines.append("    val bootstrapSeeds: List<BootstrapSeedSpec> = listOf(")
    for seed in catalog["bootstrapSeeds"]:
        lines.append(
            f"        BootstrapSeedSpec({_kt_str(seed['id'])}, {_kt_str(seed['name'])}, "
            f"ProviderType.{seed['type']}, {_kt_str(seed['templateId'])}, {str(seed['enabled']).lower()}),"
        )
    lines.append("    )")
    lines.append("")

    ds_ovc = ovc["dashscope"]
    ark_ovc = ovc["ark"]
    lines.extend(
        [
            f"    val dashScopeTitle: String = {_kt_str(ds_ovc['title'])}",
            f"    val dashScopeBaseUrl: String = {_kt_str(ds_ovc['baseUrl'])}",
            f"    val dashScopeChatCompletionsPath: String = {_kt_str(ds_ovc['chatCompletionsPath'])}",
            f"    val dashScopeHosts: Set<String> = {_kt_str_list(ds_ovc['hosts'], 'setOf')}",
            f"    val dashScopeWorkspaceHostSuffixes: List<String> = {_kt_str_list(ds_ovc['workspaceHostSuffixes'])}",
            f"    val arkTitle: String = {_kt_str(ark_ovc['title'])}",
            f"    val arkBaseUrl: String = {_kt_str(ark_ovc['baseUrl'])}",
            f"    val arkChatCompletionsPath: String = {_kt_str(ark_ovc['chatCompletionsPath'])}",
            f"    val arkHosts: Set<String> = {_kt_str_list(ark_ovc['hosts'], 'setOf')}",
            f"    val openAiVideoExcludedHosts: Set<String> = {_kt_str_list(ovc['openaiExcludedHosts'], 'setOf')}",
            "",
            "    private val videoRules: Map<String, VideoModelRule> = mapOf(",
        ]
    )
    for ch_key in ("dashscope", "ark", "gemini"):
        rule = vmr[ch_key]
        lines.append(
            f"        {_kt_str(ch_key)} to VideoModelRule("
            f"{_kt_str_list(rule['exact'], 'setOf')}, "
            f"{_kt_str_list(rule['prefixes'])}, "
            f"{_kt_str_list(rule['excludeContains'])}),"
        )
    lines.append("    )")
    lines.append("")

    oai_s = nsr["openaiResponses"]
    gem_s = nsr["gemini"]
    cld_s = nsr["claude"]
    lines.extend(
        [
            f"    private val openAiSearchExact: Set<String> = {_kt_str_list(oai_s['exact'], 'setOf')}",
            f"    private val openAiSearchExcludeExact: Set<String> = {_kt_str_list(oai_s['excludeExact'], 'setOf')}",
            f"    private val openAiSearchCodenamePrefixes: List<String> = {_kt_str_list(oai_s['codenamePrefixes'])}",
            f"    private val openAiSearchCodenames: Set<String> = {_kt_str_list(oai_s['codenames'], 'setOf')}",
            f"    private val openAiSearchVersionedPrefix: String = {_kt_str(oai_s['versionedPrefix'])}",
            f"    private val openAiSearchExactVersions: Set<String> = {_kt_str_list(oai_s['exactVersions'], 'setOf')}",
            f"    private val openAiSearchMinorPrefixes: List<String> = {_kt_str_list(oai_s['minorVersionPrefixes'])}",
            f"    private val openAiSearchTierSuffixes: List<String> = {_kt_str_list(oai_s['tierSuffixes'])}",
            f"    private val geminiStripPrefix: String = {_kt_str(gem_s['stripPrefix'])}",
            "    private val geminiSearchFixedFamilies: List<GeminiFamilyRule> = listOf(",
        ]
    )
    for fam in gem_s["fixedFamilies"]:
        lines.append(
            f"        GeminiFamilyRule({_kt_str(fam['prefix'])}, {_kt_str_list(fam['variants'], 'setOf')}, "
            f"{str(bool(fam['allowOptionalPreviewSuffix'])).lower()}),"
        )
    lines.append("    )")
    lines.append("    private val geminiSearchMinorFamilies: List<GeminiFamilyRule> = listOf(")
    for fam in gem_s["minorVersionedFamilies"]:
        lines.append(
            f"        GeminiFamilyRule({_kt_str(fam['majorPrefix'])}, {_kt_str_list(fam['variants'], 'setOf')}, "
            f"{str(bool(fam['allowOptionalPreviewSuffix'])).lower()}),"
        )
    lines.extend(
        [
            "    )",
            f"    private val geminiSearchAllowsToolsPrefixes: List<String> = {_kt_str_list(gem_s['searchAllowsToolsPrefixes'])}",
            f"    private val claudeSearchExact: Set<String> = {_kt_str_list(cld_s['exact'], 'setOf')}",
            f"    private val claudeSearchFamilyPrefix: String = {_kt_str(cld_s['familyPrefix'])}",
            f"    private val claudeSearchFamilies: List<String> = {_kt_str_list(cld_s['families'])}",
            f"    private val claudeSearchMajorVersions: List<String> = {_kt_str_list(cld_s['majorVersions'])}",
            f"    private val embedAsymHostContains: List<String> = {_kt_str_list(ear['hostContains'])}",
            f"    private val embedAsymModelPrefixes: List<String> = {_kt_str_list(ear['modelPrefixes'])}",
            f"    private val embedAsymModelContains: List<String> = {_kt_str_list(ear['modelContains'])}",
            "",
            "    private val advisoryCapabilityRules: List<AdvisoryCapabilityRule> = listOf(",
        ]
    )
    for cap in catalog["modelCapabilities"]:
        proto_expr = "setOf(" + ", ".join(f"ProviderType.{p}" for p in cap["protocols"]) + ")"
        lines.append(
            f"        AdvisoryCapabilityRule({str(cap['matchKind'] == 'exact').lower()}, {_kt_str(cap['pattern'])}, "
            f"{proto_expr}, {_kt_opt_str(cap['geminiGeneration'])}, {_kt_opt_str(cap['claudeThinkingClass'])}, "
            f"{str(cap['supportsInMemoryCacheRetention']).lower()}, {_kt_opt_str(cap['recommendedPresetId'])}),"
        )
    lines.extend(
        [
            "    )",
            "",
            "    fun protocolMeta(type: ProviderType): ProtocolMetaSpec = protocolMeta.getValue(type)",
            "",
            "    fun dialectPresetPatch(presetId: String): ProtocolDialectPatch? = dialectPresetsById[presetId]?.patch",
            "",
            "    fun bootstrapSeedProviders(): List<Provider> = bootstrapSeeds.map { seed ->",
            "        val tpl = providerTemplatesById.getValue(seed.templateId)",
            "        val meta = protocolMeta(seed.type)",
            "        Provider(",
            "            id = seed.id,",
            "            name = seed.name,",
            "            type = seed.type,",
            "            baseUrl = tpl.baseUrl,",
            "            path = meta.defaultPath,",
            "            enabled = seed.enabled,",
            "        )",
            "    }",
            "",
            "    fun isDashScopeHost(host: String): Boolean = host.lowercase(Locale.ROOT) in dashScopeHosts",
            "",
            "    fun isDashScopeWorkspaceHost(host: String): Boolean {",
            "        val lower = host.lowercase(Locale.ROOT)",
            "        return dashScopeWorkspaceHostSuffixes.any { suffix ->",
            "            if (!lower.endsWith(suffix)) return@any false",
            "            val prefix = lower.removeSuffix(suffix)",
            "            prefix.isNotEmpty() && isAsciiLowerAlnum(prefix[0]) && prefix.all { isAsciiLowerAlnum(it) || it == '-' }",
            "        }",
            "    }",
            "",
            "    fun isArkHost(host: String): Boolean = host.lowercase(Locale.ROOT) in arkHosts",
            "",
            "    fun isOpenAiVideoExcludedHost(host: String): Boolean = host.lowercase(Locale.ROOT) in openAiVideoExcludedHosts",
            "",
            "    fun matchesVideoModel(channel: String, modelWireId: String): Boolean {",
            "        val key = channel.lowercase(Locale.ROOT)",
            "        val rule = videoRules[key] ?: return false",
            "        val trimmedLower = modelWireId.trim().lowercase(Locale.ROOT)",
            "        val lower = if (key == \"gemini\") trimmedLower.removePrefix(geminiStripPrefix) else trimmedLower",
            "        if (lower.isEmpty() || rule.excludeContains.any { it in lower }) return false",
            "        return lower in rule.exact || rule.prefixes.any { lower.startsWith(it) }",
            "    }",
            "",
            "    fun matchesNativeSearchModel(type: ProviderType, modelWireId: String): Boolean {",
            "        val cleanId = modelWireId.removePrefix(geminiStripPrefix)",
            "        return when (type) {",
            "            ProviderType.OpenAIResponses -> cleanId !in openAiSearchExcludeExact && isOpenAiSearchModel(cleanId)",
            "            ProviderType.Google, ProviderType.GeminiInteractions -> isGeminiSearchModel(cleanId)",
            "            ProviderType.Claude -> isClaudeSearchModel(cleanId)",
            "            ProviderType.OpenAI -> false",
            "        }",
            "    }",
            "",
            "    fun geminiSearchAllowsTools(modelWireId: String): Boolean {",
            "        val lower = modelWireId.removePrefix(geminiStripPrefix).lowercase(Locale.ROOT)",
            "        return geminiSearchAllowsToolsPrefixes.any { lower.startsWith(it) }",
            "    }",
            "",
            "    fun lookupAdvisoryModelCapability(protocol: ProviderType, modelWireId: String): AdvisoryModelCapability {",
            "        val norm = normalizeModelId(modelWireId)",
            "        val defaultPreset = protocolMeta(protocol).defaultPresetId",
            "        if (norm.isEmpty()) return AdvisoryModelCapability(null, null, null, false, defaultPreset)",
            "        val exact = advisoryCapabilityRules.firstOrNull {",
            "            it.isExact && protocol in it.protocols && it.pattern == norm",
            "        }",
            "        val matched = exact ?: advisoryCapabilityRules",
            "            .filter { !it.isExact && protocol in it.protocols && matchesBoundaryPrefix(norm, it.pattern) }",
            "            .maxByOrNull { it.pattern.length }",
            "        if (matched == null) return AdvisoryModelCapability(null, null, null, false, defaultPreset)",
            "        return AdvisoryModelCapability(",
            "            matchedPattern = matched.pattern,",
            "            geminiGeneration = matched.geminiGeneration,",
            "            claudeThinkingClass = matched.claudeThinkingClass,",
            "            supportsInMemoryCacheRetention = matched.supportsInMemoryCacheRetention,",
            "            recommendedPresetId = matched.recommendedPresetId ?: defaultPreset,",
            "        )",
            "    }",
            "",
            "    fun needsAsymmetricEmbeddingInputType(baseUrl: String, modelWireId: String): Boolean {",
            "        val urlLower = baseUrl.lowercase(Locale.ROOT)",
            "        val modelLower = modelWireId.lowercase(Locale.ROOT)",
            "        return embedAsymHostContains.any { it in urlLower } ||",
            "            embedAsymModelPrefixes.any { modelLower.startsWith(it) } ||",
            "            embedAsymModelContains.any { it in modelLower }",
            "    }",
            "",
            "    private fun isAsciiLowerAlnum(ch: Char): Boolean = (ch in 'a'..'z') || (ch in '0'..'9')",
            "",
            "    private fun isAsciiDigits(s: String): Boolean = s.isNotEmpty() && s.all { it in '0'..'9' }",
            "",
            "    private fun normalizeModelId(raw: String): String {",
            "        val lower = raw.trim().lowercase(Locale.ROOT)",
            "        return lower.removePrefix(geminiStripPrefix)",
            "    }",
            "",
            "    private fun matchesBoundaryPrefix(model: String, prefix: String): Boolean {",
            "        if (!model.startsWith(prefix)) return false",
            "        if (model.length == prefix.length) return true",
            "        return model[prefix.length] in charArrayOf('-', '.', '_', '/', ':')",
            "    }",
            "",
            "    private fun stripIsoDateSuffix(s: String): String {",
            "        val n = s.length",
            "        val ok = n > 11 && s[n - 11] == '-' && s.substring(n - 10, n - 8) == \"20\" &&",
            "            isAsciiDigits(s.substring(n - 8, n - 6)) && s[n - 6] == '-' &&",
            "            isAsciiDigits(s.substring(n - 5, n - 3)) && s[n - 3] == '-' &&",
            "            isAsciiDigits(s.substring(n - 2))",
            "        return if (ok) s.substring(0, n - 11) else s",
            "    }",
            "",
            "    private fun stripClaudeVersionSuffix(s: String): String {",
            "        if (s.endsWith(\"-latest\")) return s.removeSuffix(\"-latest\")",
            "        val n = s.length",
            "        val ok = n > 9 && s[n - 9] == '-' && s.substring(n - 8, n - 6) == \"20\" && isAsciiDigits(s.substring(n - 6))",
            "        return if (ok) s.substring(0, n - 9) else s",
            "    }",
            "",
            "    private fun stripGeminiPreviewDateSuffix(s: String): String {",
            "        val n = s.length",
            "        val ok = n > 14 && s.substring(n - 14, n - 5) == \"-preview-\" &&",
            "            isAsciiDigits(s.substring(n - 5, n - 3)) && s[n - 3] == '-' && isAsciiDigits(s.substring(n - 2))",
            "        return if (ok) s.substring(0, n - 14) else s",
            "    }",
            "",
            "    private fun isOpenAiSearchModel(id: String): Boolean {",
            "        val base = stripIsoDateSuffix(id)",
            "        if (base in openAiSearchExact) return true",
            "        if (!base.startsWith(openAiSearchVersionedPrefix)) return false",
            "        if (openAiSearchCodenamePrefixes.any { p -> base.startsWith(p) && base.removePrefix(p) in openAiSearchCodenames }) {",
            "            return true",
            "        }",
            "        val rest = base.removePrefix(openAiSearchVersionedPrefix)",
            "        val tier = openAiSearchTierSuffixes.firstOrNull { rest.endsWith(it) }",
            "        val ver = if (tier != null) rest.removeSuffix(tier) else rest",
            "        return ver in openAiSearchExactVersions ||",
            "            openAiSearchMinorPrefixes.any { p -> ver.startsWith(p) && isAsciiDigits(ver.removePrefix(p)) }",
            "    }",
            "",
            "    private fun isGeminiSearchModel(id: String): Boolean {",
            "        val base = stripGeminiPreviewDateSuffix(id)",
            "        for (fam in geminiSearchFixedFamilies) {",
            "            if (!base.startsWith(fam.prefix)) continue",
            "            val raw = base.removePrefix(fam.prefix)",
            "            val variant = if (fam.allowOptionalPreviewSuffix) raw.removeSuffix(\"-preview\") else raw",
            "            if (variant in fam.variants) return true",
            "        }",
            "        for (fam in geminiSearchMinorFamilies) {",
            "            if (!base.startsWith(fam.prefix)) continue",
            "            val tail = extractMinorTail(base.removePrefix(fam.prefix)) ?: continue",
            "            val variant = if (fam.allowOptionalPreviewSuffix) tail.removeSuffix(\"-preview\") else tail",
            "            if (variant in fam.variants) return true",
            "        }",
            "        return false",
            "    }",
            "",
            "    private fun extractMinorTail(afterMajor: String): String? {",
            "        if (afterMajor.startsWith('-')) return afterMajor.substring(1)",
            "        if (!afterMajor.startsWith('.')) return null",
            "        val dashIdx = afterMajor.indexOf('-', startIndex = 1)",
            "        if (dashIdx <= 1) return null",
            "        val minor = afterMajor.substring(1, dashIdx)",
            "        return if (isAsciiDigits(minor)) afterMajor.substring(dashIdx + 1) else null",
            "    }",
            "",
            "    private fun isClaudeSearchModel(id: String): Boolean {",
            "        val base = stripClaudeVersionSuffix(id)",
            "        if (base in claudeSearchExact) return true",
            "        if (!base.startsWith(claudeSearchFamilyPrefix)) return false",
            "        val rest = base.removePrefix(claudeSearchFamilyPrefix)",
            "        val fam = claudeSearchFamilies.firstOrNull { rest.startsWith(it) } ?: return false",
            "        val ver = rest.removePrefix(fam)",
            "        return claudeSearchMajorVersions.any { major ->",
            "            ver == major || (ver.startsWith(\"$major-\") && isAsciiDigits(ver.removePrefix(\"$major-\")))",
            "        }",
            "    }",
            "}",
            "",
        ]
    )
    return "\n".join(lines)


def _ts_json(val: object, indent: int = 2) -> str:
    return json.dumps(val, ensure_ascii=False, indent=indent)


def render_typescript(catalog: dict) -> str:
    """Render deterministic TypeScript `providerCatalog.generated.ts` with LF line endings."""
    proto_meta_ordered = {
        proto: {"type": proto, **catalog["protocolMeta"][proto]} for proto in PROVIDER_TYPE_ORDER
    }
    default_urls = {proto: catalog["protocolMeta"][proto]["defaultBaseUrl"] for proto in PROVIDER_TYPE_ORDER}
    default_paths = {proto: catalog["protocolMeta"][proto]["defaultPath"] for proto in PROVIDER_TYPE_ORDER}
    type_labels = {proto: catalog["protocolMeta"][proto]["label"] for proto in PROVIDER_TYPE_ORDER}

    parts: list[str] = [
        "/* eslint-disable */",
        "// AUTO-GENERATED FROM `docs/specs/provider_catalog.json` — DO NOT EDIT MANUALLY.",
        "// Regenerate with: `python tools/codegen/generate_provider_catalog.py`",
        "",
        'import type { ProtocolDialectPatch, ProviderType } from "./mioModel.generated";',
        "",
        f"export const PROVIDER_CATALOG_SCHEMA_VERSION = {catalog['schemaVersion']} as const;",
        "",
        "export interface ProtocolMetaSpec {",
        "  readonly type: ProviderType;",
        "  readonly label: string;",
        "  readonly defaultBaseUrl: string;",
        "  readonly defaultPath: string;",
        "  readonly defaultPresetId: string;",
        "}",
        "",
        "export interface DialectPresetSpec {",
        "  readonly id: string;",
        "  readonly label: string;",
        "  readonly description: string;",
        "  readonly protocol: ProviderType;",
        "  readonly patch: Readonly<ProtocolDialectPatch>;",
        "}",
        "",
        "export interface ProviderCatalogTemplate {",
        "  readonly id: string;",
        "  readonly label: string;",
        "  readonly name: string;",
        "  readonly type: ProviderType;",
        "  readonly baseUrl: string;",
        "  readonly path: string;",
        "  readonly iconName: string;",
        "  readonly presetId: string;",
        "  readonly videoChannel: string | null;",
        "  readonly bootstrapSeed: boolean;",
        "}",
        "",
        "export interface AdvisoryModelCapabilitySpec {",
        '  readonly matchKind: "exact" | "prefix";',
        "  readonly pattern: string;",
        "  readonly protocols: readonly ProviderType[];",
        '  readonly geminiGeneration: "2.5" | "3+" | null;',
        '  readonly claudeThinkingClass: "legacy_budget_only" | "adaptive_and_budget" | "adaptive_only" | null;',
        "  readonly supportsInMemoryCacheRetention: boolean;",
        "  readonly recommendedPresetId: string | null;",
        "}",
        "",
        "export interface AdvisoryModelCapability {",
        "  readonly matchedPattern: string | null;",
        '  readonly geminiGeneration: "2.5" | "3+" | null;',
        '  readonly claudeThinkingClass: "legacy_budget_only" | "adaptive_and_budget" | "adaptive_only" | null;',
        "  readonly supportsInMemoryCacheRetention: boolean;",
        "  readonly recommendedPresetId: string;",
        "}",
        "",
        "export interface VideoChannelSpec {",
        "  readonly title: string;",
        "  readonly baseUrl: string;",
        "  readonly chatCompletionsPath: string;",
        "  readonly hosts: readonly string[];",
        "  readonly workspaceHostSuffixes: readonly string[];",
        "}",
        "",
        "export interface OfficialVideoChannelsSpec {",
        "  readonly dashscope: VideoChannelSpec;",
        "  readonly ark: VideoChannelSpec;",
        "  readonly openaiExcludedHosts: readonly string[];",
        "}",
        "",
        "export interface VideoModelRuleSpec {",
        "  readonly exact: readonly string[];",
        "  readonly prefixes: readonly string[];",
        "  readonly excludeContains: readonly string[];",
        "}",
        "",
        'export type VideoModelChannel = "dashscope" | "ark" | "gemini";',
        "",
        "export interface OpenAiSearchRulesSpec {",
        "  readonly exact: readonly string[];",
        "  readonly excludeExact: readonly string[];",
        "  readonly codenamePrefixes: readonly string[];",
        "  readonly codenames: readonly string[];",
        "  readonly versionedPrefix: string;",
        "  readonly exactVersions: readonly string[];",
        "  readonly minorVersionPrefixes: readonly string[];",
        "  readonly tierSuffixes: readonly string[];",
        "}",
        "",
        "export interface GeminiFixedFamilyRuleSpec {",
        "  readonly prefix: string;",
        "  readonly variants: readonly string[];",
        "  readonly allowOptionalPreviewSuffix: boolean;",
        "}",
        "",
        "export interface GeminiMinorFamilyRuleSpec {",
        "  readonly majorPrefix: string;",
        "  readonly variants: readonly string[];",
        "  readonly allowOptionalPreviewSuffix: boolean;",
        "}",
        "",
        "export interface GeminiSearchRulesSpec {",
        "  readonly stripPrefix: string;",
        "  readonly fixedFamilies: readonly GeminiFixedFamilyRuleSpec[];",
        "  readonly minorVersionedFamilies: readonly GeminiMinorFamilyRuleSpec[];",
        "  readonly searchAllowsToolsPrefixes: readonly string[];",
        "}",
        "",
        "export interface ClaudeSearchRulesSpec {",
        "  readonly exact: readonly string[];",
        "  readonly familyPrefix: string;",
        "  readonly families: readonly string[];",
        "  readonly majorVersions: readonly string[];",
        "}",
        "",
        "export interface NativeSearchRulesSpec {",
        "  readonly openaiResponses: OpenAiSearchRulesSpec;",
        "  readonly gemini: GeminiSearchRulesSpec;",
        "  readonly claude: ClaudeSearchRulesSpec;",
        "}",
        "",
        "export interface EmbeddingAsymmetricRulesSpec {",
        "  readonly hostContains: readonly string[];",
        "  readonly modelPrefixes: readonly string[];",
        "  readonly modelContains: readonly string[];",
        "}",
        "",
        f"export const PROVIDER_PROTOCOL_ORDER: readonly ProviderType[] = {_ts_json(list(PROVIDER_TYPE_ORDER))};",
        "",
        f"export const PROVIDER_PROTOCOL_META: Readonly<Record<ProviderType, ProtocolMetaSpec>> = {_ts_json(proto_meta_ordered)};",
        "",
        f"export const DEFAULT_BASE_URL_BY_TYPE_GENERATED: Readonly<Record<ProviderType, string>> = {_ts_json(default_urls)};",
        "",
        f"export const DEFAULT_PATH_BY_TYPE_GENERATED: Readonly<Record<ProviderType, string>> = {_ts_json(default_paths)};",
        "",
        f"export const PROVIDER_TYPE_LABELS_GENERATED: Readonly<Record<ProviderType, string>> = {_ts_json(type_labels)};",
        "",
        f"export const DIALECT_PRESET_SPECS: readonly DialectPresetSpec[] = {_ts_json(catalog['dialectPresets'])};",
        "",
        f"export const PROVIDER_CATALOG_TEMPLATES: readonly ProviderCatalogTemplate[] = {_ts_json(catalog['providerTemplates'])};",
        "",
        f"export const OFFICIAL_VIDEO_CHANNELS: OfficialVideoChannelsSpec = {_ts_json(catalog['officialVideoChannels'])};",
        "",
        f"export const VIDEO_MODEL_RULES: Readonly<Record<VideoModelChannel, VideoModelRuleSpec>> = {_ts_json(catalog['videoModelRules'])};",
        "",
        f"export const NATIVE_SEARCH_RULES: NativeSearchRulesSpec = {_ts_json(catalog['nativeSearchRules'])};",
        "",
        f"export const MODEL_CAPABILITY_RULES: readonly AdvisoryModelCapabilitySpec[] = {_ts_json(catalog['modelCapabilities'])};",
        "",
        "export const ADVISORY_MODEL_CAPABILITIES: readonly AdvisoryModelCapabilitySpec[] = MODEL_CAPABILITY_RULES;",
        "",
        f"export const EMBEDDING_ASYMMETRIC_RULES: EmbeddingAsymmetricRulesSpec = {_ts_json(catalog['embeddingAsymmetricRules'])};",
        "",
        "const WORKSPACE_PREFIX_RE = /^[a-z0-9][a-z0-9-]*$/;",
        "const ASCII_DIGITS_RE = /^[0-9]+$/;",
        "const ISO_DATE_SUFFIX_RE = /^(.+)-20[0-9]{2}-[0-9]{2}-[0-9]{2}$/;",
        "const CLAUDE_DATE_SUFFIX_RE = /^(.+)-20[0-9]{6}$/;",
        "const GEMINI_PREVIEW_DATE_SUFFIX_RE = /^(.+)-preview-[0-9]{2}-[0-9]{2}$/;",
        "",
        "export function isDashScopeHost(host: string): boolean {",
        "  return OFFICIAL_VIDEO_CHANNELS.dashscope.hosts.includes(host.toLowerCase());",
        "}",
        "",
        "export function isDashScopeWorkspaceHost(host: string): boolean {",
        "  const lower = host.toLowerCase();",
        "  return OFFICIAL_VIDEO_CHANNELS.dashscope.workspaceHostSuffixes.some((suffix) => {",
        "    if (!lower.endsWith(suffix)) return false;",
        "    const prefix = lower.slice(0, lower.length - suffix.length);",
        "    return WORKSPACE_PREFIX_RE.test(prefix);",
        "  });",
        "}",
        "",
        "export function isArkHost(host: string): boolean {",
        "  return OFFICIAL_VIDEO_CHANNELS.ark.hosts.includes(host.toLowerCase());",
        "}",
        "",
        "export function isOpenAiVideoExcludedHost(host: string): boolean {",
        "  return OFFICIAL_VIDEO_CHANNELS.openaiExcludedHosts.includes(host.toLowerCase());",
        "}",
        "",
        "export function matchesVideoModel(channel: VideoModelChannel, modelWireId: string): boolean {",
        "  const rule = VIDEO_MODEL_RULES[channel];",
        "  if (!rule) return false;",
        "  const trimmedLower = modelWireId.trim().toLowerCase();",
        "  const stripPrefix = NATIVE_SEARCH_RULES.gemini.stripPrefix;",
        '  const lower = channel === "gemini" && trimmedLower.startsWith(stripPrefix) ? trimmedLower.slice(stripPrefix.length) : trimmedLower;',
        "  if (!lower || rule.excludeContains.some((needle) => lower.includes(needle))) return false;",
        "  return rule.exact.includes(lower) || rule.prefixes.some((p) => lower.startsWith(p));",
        "}",
        "",
        "function stripIsoDateSuffix(s: string): string {",
        "  const m = ISO_DATE_SUFFIX_RE.exec(s);",
        "  return m ? m[1] : s;",
        "}",
        "",
        "function stripClaudeVersionSuffix(s: string): string {",
        '  if (s.endsWith("-latest")) return s.slice(0, -7);',
        "  const m = CLAUDE_DATE_SUFFIX_RE.exec(s);",
        "  return m ? m[1] : s;",
        "}",
        "",
        "function stripGeminiPreviewDateSuffix(s: string): string {",
        "  const m = GEMINI_PREVIEW_DATE_SUFFIX_RE.exec(s);",
        "  return m ? m[1] : s;",
        "}",
        "",
        "function isOpenAiSearchModel(id: string): boolean {",
        "  const rules = NATIVE_SEARCH_RULES.openaiResponses;",
        "  const base = stripIsoDateSuffix(id);",
        "  if (rules.exact.includes(base)) return true;",
        "  if (!base.startsWith(rules.versionedPrefix)) return false;",
        "  if (rules.codenamePrefixes.some((p) => base.startsWith(p) && rules.codenames.includes(base.slice(p.length)))) {",
        "    return true;",
        "  }",
        "  const rest = base.slice(rules.versionedPrefix.length);",
        "  const tier = rules.tierSuffixes.find((suffix) => rest.endsWith(suffix));",
        "  const ver = tier ? rest.slice(0, rest.length - tier.length) : rest;",
        "  return (",
        "    rules.exactVersions.includes(ver) ||",
        "    rules.minorVersionPrefixes.some((p) => ver.startsWith(p) && ASCII_DIGITS_RE.test(ver.slice(p.length)))",
        "  );",
        "}",
        "",
        "function extractGeminiMinorTail(afterMajor: string): string | null {",
        '  if (afterMajor.startsWith("-")) return afterMajor.slice(1);',
        '  if (!afterMajor.startsWith(".")) return null;',
        '  const dashIdx = afterMajor.indexOf("-", 1);',
        "  if (dashIdx <= 1) return null;",
        "  const minor = afterMajor.slice(1, dashIdx);",
        "  return ASCII_DIGITS_RE.test(minor) ? afterMajor.slice(dashIdx + 1) : null;",
        "}",
        "",
        "function matchesGeminiVariant(raw: string, variants: readonly string[], allowOptionalPreview: boolean): boolean {",
        '  const variant = allowOptionalPreview && raw.endsWith("-preview") ? raw.slice(0, -8) : raw;',
        "  return variants.includes(variant);",
        "}",
        "",
        "function isGeminiSearchModel(id: string): boolean {",
        "  const rules = NATIVE_SEARCH_RULES.gemini;",
        "  const base = stripGeminiPreviewDateSuffix(id);",
        "  for (const fam of rules.fixedFamilies) {",
        "    if (!base.startsWith(fam.prefix)) continue;",
        "    if (matchesGeminiVariant(base.slice(fam.prefix.length), fam.variants, fam.allowOptionalPreviewSuffix)) {",
        "      return true;",
        "    }",
        "  }",
        "  for (const fam of rules.minorVersionedFamilies) {",
        "    if (!base.startsWith(fam.majorPrefix)) continue;",
        "    const tail = extractGeminiMinorTail(base.slice(fam.majorPrefix.length));",
        "    if (tail !== null && matchesGeminiVariant(tail, fam.variants, fam.allowOptionalPreviewSuffix)) {",
        "      return true;",
        "    }",
        "  }",
        "  return false;",
        "}",
        "",
        "function isClaudeSearchModel(id: string): boolean {",
        "  const rules = NATIVE_SEARCH_RULES.claude;",
        "  const base = stripClaudeVersionSuffix(id);",
        "  if (rules.exact.includes(base)) return true;",
        "  if (!base.startsWith(rules.familyPrefix)) return false;",
        "  const rest = base.slice(rules.familyPrefix.length);",
        "  const fam = rules.families.find((f) => rest.startsWith(f));",
        "  if (!fam) return false;",
        "  const ver = rest.slice(fam.length);",
        "  return rules.majorVersions.some(",
        '    (major) => ver === major || (ver.startsWith(`${major}-`) && ASCII_DIGITS_RE.test(ver.slice(major.length + 1))),',
        "  );",
        "}",
        "",
        "export function matchesNativeSearchModel(providerType: ProviderType, modelWireId: string): boolean {",
        "  const stripPrefix = NATIVE_SEARCH_RULES.gemini.stripPrefix;",
        "  const cleanId = modelWireId.startsWith(stripPrefix) ? modelWireId.slice(stripPrefix.length) : modelWireId;",
        "  switch (providerType) {",
        '    case "OpenAIResponses":',
        "      return !NATIVE_SEARCH_RULES.openaiResponses.excludeExact.includes(cleanId) && isOpenAiSearchModel(cleanId);",
        '    case "Google":',
        '    case "GeminiInteractions":',
        "      return isGeminiSearchModel(cleanId);",
        '    case "Claude":',
        "      return isClaudeSearchModel(cleanId);",
        '    case "OpenAI":',
        "      return false;",
        "  }",
        "}",
        "",
        "export function geminiSearchAllowsTools(modelWireId: string): boolean {",
        "  const rules = NATIVE_SEARCH_RULES.gemini;",
        "  const clean = modelWireId.startsWith(rules.stripPrefix) ? modelWireId.slice(rules.stripPrefix.length) : modelWireId;",
        "  const lower = clean.toLowerCase();",
        "  return rules.searchAllowsToolsPrefixes.some((p) => lower.startsWith(p));",
        "}",
        "",
        "function normalizeModelId(raw: string): string {",
        "  const stripPrefix = NATIVE_SEARCH_RULES.gemini.stripPrefix;",
        "  const lower = raw.trim().toLowerCase();",
        "  return lower.startsWith(stripPrefix) ? lower.slice(stripPrefix.length) : lower;",
        "}",
        "",
        "function matchesBoundaryPrefix(model: string, prefix: string): boolean {",
        "  if (!model.startsWith(prefix)) return false;",
        "  if (model.length === prefix.length) return true;",
        "  const ch = model[prefix.length];",
        '  return ch === "-" || ch === "." || ch === "_" || ch === "/" || ch === ":";',
        "}",
        "",
        "export function lookupAdvisoryModelCapability(",
        "  providerType: ProviderType,",
        "  modelWireId: string,",
        "): AdvisoryModelCapability {",
        "  const defaultPreset = PROVIDER_PROTOCOL_META[providerType].defaultPresetId;",
        "  const norm = normalizeModelId(modelWireId);",
        "  if (!norm) {",
        "    return {",
        "      matchedPattern: null,",
        "      geminiGeneration: null,",
        "      claudeThinkingClass: null,",
        "      supportsInMemoryCacheRetention: false,",
        "      recommendedPresetId: defaultPreset,",
        "    };",
        "  }",
        "  const exact = MODEL_CAPABILITY_RULES.find(",
        '    (e) => e.matchKind === "exact" && e.protocols.includes(providerType) && e.pattern === norm,',
        "  );",
        "  let matched: AdvisoryModelCapabilitySpec | undefined = exact;",
        "  if (!matched) {",
        "    for (const rule of MODEL_CAPABILITY_RULES) {",
        '      if (rule.matchKind !== "prefix" || !rule.protocols.includes(providerType)) continue;',
        "      if (!matchesBoundaryPrefix(norm, rule.pattern)) continue;",
        "      if (!matched || rule.pattern.length > matched.pattern.length) {",
        "        matched = rule;",
        "      }",
        "    }",
        "  }",
        "  if (!matched) {",
        "    return {",
        "      matchedPattern: null,",
        "      geminiGeneration: null,",
        "      claudeThinkingClass: null,",
        "      supportsInMemoryCacheRetention: false,",
        "      recommendedPresetId: defaultPreset,",
        "    };",
        "  }",
        "  return {",
        "    matchedPattern: matched.pattern,",
        "    geminiGeneration: matched.geminiGeneration,",
        "    claudeThinkingClass: matched.claudeThinkingClass,",
        "    supportsInMemoryCacheRetention: matched.supportsInMemoryCacheRetention,",
        "    recommendedPresetId: matched.recommendedPresetId ?? defaultPreset,",
        "  };",
        "}",
        "",
        "export function needsAsymmetricEmbeddingInputType(baseUrl: string, modelWireId: string): boolean {",
        "  const urlLower = baseUrl.toLowerCase();",
        "  const modelLower = modelWireId.toLowerCase();",
        "  return (",
        "    EMBEDDING_ASYMMETRIC_RULES.hostContains.some((h) => urlLower.includes(h)) ||",
        "    EMBEDDING_ASYMMETRIC_RULES.modelPrefixes.some((p) => modelLower.startsWith(p)) ||",
        "    EMBEDDING_ASYMMETRIC_RULES.modelContains.some((c) => modelLower.includes(c))",
        "  );",
        "}",
        "",
    ]
    return "\n".join(parts)


def _read_utf8_exact(path: Path) -> str:
    with path.open("r", encoding="utf-8", newline="") as fh:
        return fh.read()


def _write_utf8_lf(path: Path, content: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8", newline="\n") as fh:
        fh.write(content)


def _diff_summary(label: str, expected: str, actual: str) -> str:
    diff = list(
        difflib.unified_diff(
            actual.splitlines(keepends=True),
            expected.splitlines(keepends=True),
            fromfile=f"{label} (disk)",
            tofile=f"{label} (expected)",
            n=2,
        )
    )
    snippet = "".join(diff[:20]).strip()
    return f"providerCatalogGate: `{label}` 已过时或被手工篡改！请运行 `python tools/codegen/generate_provider_catalog.py`。\n{snippet}"


def verify_provider_catalog(root: Path = ROOT, *, require_rust_sources: bool = True) -> tuple[list[str], dict[str, int]]:
    """Validate `provider_catalog.json` and check both Kotlin & TS generated files are byte-identical."""
    cat_path = root / CATALOG_REL
    if not cat_path.is_file():
        return ([f"providerCatalogGate: 缺少单源目录文件 `{CATALOG_REL.as_posix()}`"], {})
    try:
        catalog = json.loads(cat_path.read_text(encoding="utf-8"))
    except Exception as exc:
        return ([f"providerCatalogGate: `{CATALOG_REL.as_posix()}` JSON 解析失败: {exc}"], {})

    errors = validate_catalog(catalog, root=root, require_rust_sources=require_rust_sources)
    if errors:
        return (errors, {})

    expected_kt = render_kotlin(catalog)
    expected_ts = render_typescript(catalog)

    kt_path = root / OUT_KT_REL
    if not kt_path.is_file():
        errors.append(
            f"providerCatalogGate: 缺少生成文件 `{OUT_KT_REL.as_posix()}`，请运行 `python tools/codegen/generate_provider_catalog.py`。"
        )
    else:
        actual_kt = _read_utf8_exact(kt_path)
        if actual_kt != expected_kt:
            errors.append(_diff_summary(OUT_KT_REL.as_posix(), expected_kt, actual_kt))

    ts_path = root / OUT_TS_REL
    if not ts_path.is_file():
        errors.append(
            f"providerCatalogGate: 缺少生成文件 `{OUT_TS_REL.as_posix()}`，请运行 `python tools/codegen/generate_provider_catalog.py`。"
        )
    else:
        actual_ts = _read_utf8_exact(ts_path)
        if actual_ts != expected_ts:
            errors.append(_diff_summary(OUT_TS_REL.as_posix(), expected_ts, actual_ts))

    stats = {
        "protocols": len(catalog["protocolMeta"]),
        "presets": len(catalog["dialectPresets"]),
        "templates": len(catalog["providerTemplates"]),
        "capabilities": len(catalog["modelCapabilities"]),
        "kotlinLines": len(expected_kt.splitlines()),
        "tsLines": len(expected_ts.splitlines()),
    }
    return (errors, stats)


def generate_provider_catalog(root: Path = ROOT, *, require_rust_sources: bool = True) -> tuple[list[str], dict[str, int]]:
    """Validate `provider_catalog.json` and write deterministic Kotlin & TS outputs."""
    cat_path = root / CATALOG_REL
    if not cat_path.is_file():
        return ([f"providerCatalogGate: 缺少单源目录文件 `{CATALOG_REL.as_posix()}`"], {})
    try:
        catalog = json.loads(cat_path.read_text(encoding="utf-8"))
    except Exception as exc:
        return ([f"providerCatalogGate: `{CATALOG_REL.as_posix()}` JSON 解析失败: {exc}"], {})

    errors = validate_catalog(catalog, root=root, require_rust_sources=require_rust_sources)
    if errors:
        return (errors, {})

    kt_text = render_kotlin(catalog)
    ts_text = render_typescript(catalog)
    _write_utf8_lf(root / OUT_KT_REL, kt_text)
    _write_utf8_lf(root / OUT_TS_REL, ts_text)

    stats = {
        "protocols": len(catalog["protocolMeta"]),
        "presets": len(catalog["dialectPresets"]),
        "templates": len(catalog["providerTemplates"]),
        "capabilities": len(catalog["modelCapabilities"]),
        "kotlinLines": len(kt_text.splitlines()),
        "tsLines": len(ts_text.splitlines()),
    }
    return ([], stats)


def main() -> int:
    parser = argparse.ArgumentParser(description="Validate provider_catalog.json and generate Kotlin/TS catalogs.")
    parser.add_argument("--check", action="store_true", help="Fail non-zero if catalog is invalid or generated files drift.")
    args = parser.parse_args()

    if args.check:
        errors, stats = verify_provider_catalog(ROOT)
        if errors:
            for e in errors:
                print(f"✗ {e}", file=sys.stderr)
            return 1
        print(
            f"providerCatalogGate ✓ {stats['protocols']} 协议 · {stats['presets']} 方言预设 · "
            f"{stats['templates']} 模板 · {stats['capabilities']} 建议能力条目 "
            f"(Kotlin {stats['kotlinLines']}L / TS {stats['tsLines']}L 字节一致)"
        )
        return 0

    errors, stats = generate_provider_catalog(ROOT)
    if errors:
        for e in errors:
            print(f"✗ {e}", file=sys.stderr)
        return 1
    print(
        f"Generated {OUT_KT_REL.as_posix()} ({stats['kotlinLines']}L) & "
        f"{OUT_TS_REL.as_posix()} ({stats['tsLines']}L) from {CATALOG_REL.as_posix()} "
        f"({stats['protocols']} protocols, {stats['presets']} presets, "
        f"{stats['templates']} templates, {stats['capabilities']} capability rules)."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
