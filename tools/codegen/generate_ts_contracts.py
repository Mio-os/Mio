#!/usr/bin/env python3
"""Single-source Rust (`core-rs/crates/mio-model`) -> TypeScript generator.

Parses EVERY public `struct` and `enum` in `core-rs/crates/mio-model/src/*.rs` using
real Tree-sitter Rust AST (`ast-grep-py`) — skipping `#[cfg(test)]` — and generates
`desktop/src/api/generated/mioModel.generated.ts` with 100% fidelity to Serde
`rename_all` / `rename` / `skip` / `tag` / `content` attributes.

Usage:
  python tools/codegen/generate_ts_contracts.py          # write generated TS file
  python tools/codegen/generate_ts_contracts.py --check  # fail non-zero if stale
"""

from __future__ import annotations

import argparse
import re
import sys
from dataclasses import dataclass, field
from pathlib import Path

from ast_grep_py import SgRoot

ROOT = Path(__file__).resolve().parent.parent.parent
MODEL_SRC = ROOT / "core-rs" / "crates" / "mio-model" / "src"
OUT_TS = ROOT / "desktop" / "src" / "api" / "generated" / "mioModel.generated.ts"

RUST_CFG_TEST_RE = re.compile(r"cfg\s*\(\s*(?:test|all\s*\([^)]*\btest\b)")
RENAME_ALL_RE = re.compile(r'rename_all\s*=\s*"([^"]+)"')
RENAME_RE = re.compile(r'(?<!_)rename\s*=\s*"([^"]+)"')
TAG_RE = re.compile(r'\btag\s*=\s*"([^"]+)"')
CONTENT_RE = re.compile(r'\bcontent\s*=\s*"([^"]+)"')


@dataclass
class FieldSpec:
    rust_name: str
    wire_name: str
    ts_type: str
    optional: bool
    has_default: bool = False
    skipped: bool = False
    flattened: bool = False


@dataclass
class TypeSpec:
    name: str
    kind: str  # "struct" | "enum" | "tuple_struct" | "unit_struct"
    source_file: str
    line: int
    has_serialize: bool
    rename_all: str | None = None
    serde_tag: str | None = None
    serde_content: str | None = None
    serde_untagged: bool = False
    fields: list[FieldSpec] = field(default_factory=list)
    enum_variants: list[tuple[str, str, list[FieldSpec] | str | None]] = field(default_factory=list)
    inner_ts: str | None = None


def _apply_rename_all(name: str, mode: str | None) -> str:
    if not mode:
        return name
    # Split snake_case or PascalCase into words
    if "_" in name:
        words = [w for w in name.split("_") if w]
    else:
        words = re.findall(r"[A-Z]+(?=[A-Z][a-z]|\b)|[A-Z]?[a-z0-9]+", name) or [name]
    low = [w.lower() for w in words]
    if mode == "camelCase":
        return low[0] + "".join(w.capitalize() for w in low[1:])
    if mode == "snake_case":
        return "_".join(low)
    if mode == "SCREAMING_SNAKE_CASE":
        return "_".join(w.upper() for w in low)
    if mode == "lowercase":
        return "".join(low)
    if mode == "UPPERCASE":
        return "".join(w.upper() for w in low)
    if mode == "kebab-case":
        return "-".join(low)
    if mode == "PascalCase":
        return "".join(w.capitalize() for w in low)
    return name


def _split_top_level(s: str, sep: str = ",") -> list[str]:
    parts: list[str] = []
    depth = 0
    buf: list[str] = []
    for ch in s:
        if ch in "<([":
            depth += 1
        elif ch in ">)]":
            depth = max(0, depth - 1)
        if ch == sep and depth == 0:
            part = "".join(buf).strip()
            if part:
                parts.append(part)
            buf = []
        else:
            buf.append(ch)
    tail = "".join(buf).strip()
    if tail:
        parts.append(tail)
    return parts


def _rust_type_to_ts(raw: str, known_types: set[str]) -> tuple[str, bool]:
    """Convert Rust type expression to (ts_type, is_optional)."""
    t = " ".join(raw.split())
    # Strip lifetimes / references / Box / Arc
    for wrapper in ("Box<", "Arc<", "Cow<"):
        if t.startswith(wrapper) and t.endswith(">"):
            inner = t[len(wrapper) : -1].strip()
            if wrapper == "Cow<":
                args = _split_top_level(inner)
                inner = args[-1] if args else "string"
            return _rust_type_to_ts(inner, known_types)
    if t.startswith("&"):
        t = re.sub(r"^&(?:'[a-zA-Z0-9_]+\s+)?(?:mut\s+)?", "", t).strip()
        if t == "str":
            return ("string", False)

    if t.startswith("Option<") and t.endswith(">"):
        inner_ts, _ = _rust_type_to_ts(t[7:-1].strip(), known_types)
        return (f"{inner_ts} | null", True)

    if t.startswith("Vec<") and t.endswith(">"):
        inner_ts, _ = _rust_type_to_ts(t[4:-1].strip(), known_types)
        if "|" in inner_ts and not (inner_ts.startswith("(") and inner_ts.endswith(")")):
            return (f"Array<{inner_ts}>", False)
        return (f"{inner_ts}[]", False)

    for map_prefix in ("HashMap<", "BTreeMap<", "std::collections::HashMap<", "std::collections::BTreeMap<"):
        if t.startswith(map_prefix) and t.endswith(">"):
            args = _split_top_level(t[len(map_prefix) : -1])
            if len(args) == 2:
                k_ts, _ = _rust_type_to_ts(args[0], known_types)
                v_ts, _ = _rust_type_to_ts(args[1], known_types)
                key_t = "string" if k_ts not in ("string", "number") else k_ts
                return (f"Record<{key_t}, {v_ts}>", False)

    for set_prefix in ("HashSet<", "BTreeSet<", "std::collections::HashSet<", "std::collections::BTreeSet<"):
        if t.startswith(set_prefix) and t.endswith(">"):
            inner_ts, _ = _rust_type_to_ts(t[len(set_prefix) : -1].strip(), known_types)
            if "|" in inner_ts and not (inner_ts.startswith("(") and inner_ts.endswith(")")):
                return (f"Array<{inner_ts}>", False)
            return (f"{inner_ts}[]", False)

    if t.startswith("(") and t.endswith(")"):
        inner = t[1:-1].strip()
        if not inner:
            return ("null", False)
        elems = [_rust_type_to_ts(e, known_types)[0] for e in _split_top_level(inner)]
        return (f"[{', '.join(elems)}]", False)

    # Strip crate/module qualifiers (e.g., `serde_json::Value`, `crate::foo::Bar`)
    base = t.split("<", 1)[0].strip()
    leaf = base.split("::")[-1]

    if leaf in ("String", "str", "PathBuf", "Uuid", "char"):
        return ("string", False)
    if leaf == "bool":
        return ("boolean", False)
    if leaf in ("i8", "i16", "i32", "i64", "i128", "isize", "u8", "u16", "u32", "u64", "u128", "usize", "f32", "f64"):
        return ("number", False)
    if leaf in ("Value", "Map") or t in ("serde_json::Value", "serde_json::Map<String, Value>"):
        return ("JsonValue", False) if leaf == "Value" else ("Record<string, JsonValue>", False)
    if leaf in known_types:
        return (leaf, False)
    return ("JsonValue", False)


def _leading_attrs(node) -> list[str]:
    attrs: list[str] = []
    cur = node.prev()
    while cur is not None and cur.kind() in ("attribute_item", "line_comment", "block_comment"):
        if cur.kind() == "attribute_item":
            attrs.append(cur.text())
        cur = cur.prev()
    attrs.reverse()
    return attrs


def _parse_serde_meta(attrs: list[str]) -> dict:
    meta = {
        "serialize": False,
        "rename_all": None,
        "rename": None,
        "tag": None,
        "content": None,
        "untagged": False,
        "skip": False,
        "skip_serializing_if": False,
        "flatten": False,
        "default": False,
        "cfg_test": False,
    }
    for a in attrs:
        if RUST_CFG_TEST_RE.search(a):
            meta["cfg_test"] = True
        if "derive(" in a and ("Serialize" in a or "Deserialize" in a):
            meta["serialize"] = True
        if "serde(" in a:
            m = RENAME_ALL_RE.search(a)
            if m:
                meta["rename_all"] = m.group(1)
            m = RENAME_RE.search(a)
            if m:
                meta["rename"] = m.group(1)
            m = TAG_RE.search(a)
            if m:
                meta["tag"] = m.group(1)
            m = CONTENT_RE.search(a)
            if m:
                meta["content"] = m.group(1)
            stripped_a = re.sub(r'"(?:\\.|[^"])*"', '""', a)
            if re.search(r"\buntagged\b", stripped_a):
                meta["untagged"] = True
            if re.search(r"\bskip\b|\bskip_serializing\b", stripped_a) and "skip_serializing_if" not in stripped_a:
                meta["skip"] = True
            if "skip_serializing_if" in stripped_a:
                meta["skip_serializing_if"] = True
            if re.search(r"\bflatten\b", stripped_a):
                meta["flatten"] = True
            if re.search(r"\bdefault\b", stripped_a):
                meta["default"] = True
    return meta


def _parse_field_list(
    body_node,
    rename_all: str | None,
    known_types: set[str],
    struct_default: bool = False,
) -> list[FieldSpec]:
    fields: list[FieldSpec] = []
    for child in body_node.children():
        if child.kind() != "field_declaration":
            continue
        fattrs = _leading_attrs(child)
        fmeta = _parse_serde_meta(fattrs)
        name_node = next((c for c in child.children() if c.kind() == "field_identifier"), None)
        if name_node is None:
            continue
        # Type is the child immediately after `:`
        seen_colon = False
        type_text = "Value"
        for c in child.children():
            if c.text() == ":":
                seen_colon = True
                continue
            if seen_colon:
                type_text = c.text()
                break
        rname = name_node.text().removeprefix("r#")
        wname = fmeta["rename"] or _apply_rename_all(rname, rename_all)
        ts_type, is_opt = _rust_type_to_ts(type_text, known_types)
        fields.append(
            FieldSpec(
                rust_name=rname,
                wire_name=wname,
                ts_type=ts_type,
                optional=is_opt or fmeta["skip_serializing_if"],
                has_default=fmeta["default"] or struct_default,
                skipped=fmeta["skip"],
                flattened=fmeta["flatten"],
            )
        )
    return fields


def discover_mio_model_types(model_dir: Path = MODEL_SRC) -> list[TypeSpec]:
    """Discover EVERY `pub struct` & `pub enum` in `mio-model/src/*.rs` via Rust AST."""
    # Pass 1: collect all public type names first so cross-references resolve accurately
    files = sorted(p for p in model_dir.rglob("*.rs") if p.is_file())
    parsed_roots: list[tuple[Path, object]] = []
    known_names: set[str] = set()

    for p in files:
        txt = p.read_text(encoding="utf-8")
        root = SgRoot(txt, "rust").root()
        parsed_roots.append((p, root))
        for node in root.children():
            if node.kind() not in ("struct_item", "enum_item"):
                continue
            if not any(c.kind() == "visibility_modifier" and c.text().startswith("pub") for c in node.children()):
                continue
            if _parse_serde_meta(_leading_attrs(node))["cfg_test"]:
                continue
            id_node = next((c for c in node.children() if c.kind() == "type_identifier"), None)
            if id_node is not None:
                known_names.add(id_node.text())

    # Pass 2: parse full fields & variants
    specs: list[TypeSpec] = []
    seen: set[str] = set()
    for p, root in parsed_roots:
        try:
            rel = p.relative_to(ROOT).as_posix()
        except ValueError:
            rel = p.name
        for node in root.children():
            if node.kind() not in ("struct_item", "enum_item"):
                continue
            vis = next((c for c in node.children() if c.kind() == "visibility_modifier"), None)
            if vis is None or not vis.text().startswith("pub"):
                continue
            attrs = _leading_attrs(node)
            meta = _parse_serde_meta(attrs)
            if meta["cfg_test"]:
                continue
            id_node = next((c for c in node.children() if c.kind() == "type_identifier"), None)
            if id_node is None:
                continue
            name = id_node.text()
            if name in seen:
                continue
            seen.add(name)
            line1 = node.range().start.line + 1

            if node.kind() == "struct_item":
                field_list = next((c for c in node.children() if c.kind() == "field_declaration_list"), None)
                ordered_list = next((c for c in node.children() if c.kind() == "ordered_field_declaration_list"), None)
                if field_list is not None:
                    fspecs = _parse_field_list(field_list, meta["rename_all"], known_names, struct_default=meta["default"])
                    specs.append(
                        TypeSpec(
                            name=name,
                            kind="struct",
                            source_file=rel,
                            line=line1,
                            has_serialize=meta["serialize"],
                            rename_all=meta["rename_all"],
                            fields=fspecs,
                        )
                    )
                elif ordered_list is not None:
                    inner_types = [
                        _rust_type_to_ts(c.text(), known_names)[0]
                        for c in ordered_list.children()
                        if c.kind() not in ("(", ")", ",", "visibility_modifier", "attribute_item", "line_comment")
                    ]
                    inner_ts = inner_types[0] if len(inner_types) == 1 else f"[{', '.join(inner_types)}]"
                    specs.append(
                        TypeSpec(
                            name=name,
                            kind="tuple_struct",
                            source_file=rel,
                            line=line1,
                            has_serialize=meta["serialize"],
                            inner_ts=inner_ts or "JsonValue",
                        )
                    )
                else:
                    specs.append(
                        TypeSpec(
                            name=name,
                            kind="unit_struct",
                            source_file=rel,
                            line=line1,
                            has_serialize=meta["serialize"],
                            inner_ts="null",
                        )
                    )
            else:
                vlist = next((c for c in node.children() if c.kind() == "enum_variant_list"), None)
                variants: list[tuple[str, str, list[FieldSpec] | str | None]] = []
                if vlist is not None:
                    for v in vlist.children():
                        if v.kind() != "enum_variant":
                            continue
                        vmeta = _parse_serde_meta(_leading_attrs(v))
                        if vmeta["skip"]:
                            continue
                        vname_node = next((c for c in v.children() if c.kind() == "identifier"), None)
                        if vname_node is None:
                            continue
                        vrname = vname_node.text()
                        vwname = vmeta["rename"] or _apply_rename_all(vrname, meta["rename_all"])
                        vfields = next((c for c in v.children() if c.kind() == "field_declaration_list"), None)
                        vtuple = next((c for c in v.children() if c.kind() == "ordered_field_declaration_list"), None)
                        if vfields is not None:
                            variants.append((vrname, vwname, _parse_field_list(vfields, vmeta["rename_all"] or meta["rename_all"], known_names)))
                        elif vtuple is not None:
                            itypes = [
                                _rust_type_to_ts(c.text(), known_names)[0]
                                for c in vtuple.children()
                                if c.kind() not in ("(", ")", ",", "attribute_item", "line_comment")
                            ]
                            its = itypes[0] if len(itypes) == 1 else f"[{', '.join(itypes)}]"
                            variants.append((vrname, vwname, its or "JsonValue"))
                        else:
                            variants.append((vrname, vwname, None))
                specs.append(
                    TypeSpec(
                        name=name,
                        kind="enum",
                        source_file=rel,
                        line=line1,
                        has_serialize=meta["serialize"],
                        rename_all=meta["rename_all"],
                        serde_tag=meta["tag"],
                        serde_content=meta["content"],
                        serde_untagged=meta["untagged"],
                        enum_variants=variants,
                    )
                )
    return specs


def _fmt_prop_key(k: str) -> str:
    return k if re.match(r"^[A-Za-z_$][A-Za-z0-9_$]*$", k) else json_quote(k)


def json_quote(s: str) -> str:
    return '"' + s.replace("\\", "\\\\").replace('"', '\\"') + '"'


def render_ts(specs: list[TypeSpec]) -> str:
    serializable = [s for s in specs if s.has_serialize]
    known_ser_names = {s.name for s in serializable}
    lines: list[str] = [
        "/* eslint-disable */",
        "// AUTO-GENERATED FROM `core-rs/crates/mio-model/src/*.rs` — DO NOT EDIT MANUALLY.",
        "// Regenerate with: `python tools/codegen/generate_ts_contracts.py`",
        f"// Coverage: {len(serializable)} serializable Rust structs/enums out of {len(specs)} total public mio-model types.",
        "",
        "export type JsonValue =",
        "  | string",
        "  | number",
        "  | boolean",
        "  | null",
        "  | JsonValue[]",
        "  | { [key: string]: JsonValue };",
        "",
    ]

    for s in serializable:
        lines.append(f"// Source: {s.source_file}:{s.line}")
        if s.kind == "struct":
            active = [f for f in s.fields if not f.skipped]
            has_flatten = any(f.flattened for f in active)
            lines.append(f"export interface {s.name} {{")
            for f in active:
                if f.flattened:
                    continue
                opt = "?" if f.optional else ""
                lines.append(f"  {_fmt_prop_key(f.wire_name)}{opt}: {f.ts_type};")
            if has_flatten:
                lines.append("  [extra: string]: unknown;")
            lines.append("}")
            # Emit flatten-safe `<Name>Input` when any non-Option field carries `#[serde(default)]`
            if any(f.has_default and not f.optional and not f.flattened for f in active):
                input_name = f"{s.name}Input"
                if input_name in known_ser_names:
                    raise ValueError(f"Generated input alias `{input_name}` collides with Rust mio-model type")
                lines.append(f"export interface {input_name} {{")
                for f in active:
                    if f.flattened:
                        continue
                    opt = "?" if (f.optional or f.has_default) else ""
                    lines.append(f"  {_fmt_prop_key(f.wire_name)}{opt}: {f.ts_type};")
                if has_flatten:
                    lines.append("  [extra: string]: unknown;")
                lines.append("}")
        elif s.kind in ("tuple_struct", "unit_struct"):
            lines.append(f"export type {s.name} = {s.inner_ts or 'JsonValue'};")
        elif s.kind == "enum":
            if not s.enum_variants:
                lines.append(f"export type {s.name} = never;")
            elif all(payload is None for _, _, payload in s.enum_variants):
                union = " | ".join(json_quote(w) for _, w, _ in s.enum_variants)
                lines.append(f"export type {s.name} = {union};")
            else:
                arms: list[str] = []
                for _, vw, payload in s.enum_variants:
                    if s.serde_untagged:
                        if isinstance(payload, list):
                            inner = "; ".join(
                                f"{_fmt_prop_key(f.wire_name)}{'?' if f.optional else ''}: {f.ts_type}"
                                for f in payload if not f.skipped and not f.flattened
                            )
                            arms.append(f"{{ {inner} }}")
                        elif isinstance(payload, str):
                            arms.append(payload)
                        else:
                            arms.append("null")
                    elif s.serde_tag and s.serde_content:
                        if isinstance(payload, list):
                            inner = "; ".join(
                                f"{_fmt_prop_key(f.wire_name)}{'?' if f.optional else ''}: {f.ts_type}"
                                for f in payload if not f.skipped and not f.flattened
                            )
                            arms.append(f"{{ {_fmt_prop_key(s.serde_tag)}: {json_quote(vw)}; {_fmt_prop_key(s.serde_content)}: {{ {inner} }} }}")
                        elif isinstance(payload, str):
                            arms.append(f"{{ {_fmt_prop_key(s.serde_tag)}: {json_quote(vw)}; {_fmt_prop_key(s.serde_content)}: {payload} }}")
                        else:
                            arms.append(f"{{ {_fmt_prop_key(s.serde_tag)}: {json_quote(vw)} }}")
                    elif s.serde_tag:
                        if isinstance(payload, list):
                            inner = "; ".join(
                                [f"{_fmt_prop_key(s.serde_tag)}: {json_quote(vw)}"]
                                + [
                                    f"{_fmt_prop_key(f.wire_name)}{'?' if f.optional else ''}: {f.ts_type}"
                                    for f in payload if not f.skipped and not f.flattened
                                ]
                            )
                            arms.append(f"{{ {inner} }}")
                        elif isinstance(payload, str):
                            arms.append(f"({payload} & {{ {_fmt_prop_key(s.serde_tag)}: {json_quote(vw)} }})")
                        else:
                            arms.append(f"{{ {_fmt_prop_key(s.serde_tag)}: {json_quote(vw)} }}")
                    else:
                        # Externally tagged default serde representation
                        if isinstance(payload, list):
                            inner = "; ".join(
                                f"{_fmt_prop_key(f.wire_name)}{'?' if f.optional else ''}: {f.ts_type}"
                                for f in payload if not f.skipped and not f.flattened
                            )
                            arms.append(f"{{ {_fmt_prop_key(vw)}: {{ {inner} }} }}")
                        elif isinstance(payload, str):
                            arms.append(f"{{ {_fmt_prop_key(vw)}: {payload} }}")
                        else:
                            arms.append(json_quote(vw))
                lines.append(f"export type {s.name} =")
                for arm in arms:
                    lines.append(f"  | {arm}")
                lines[-1] += ";"
        lines.append("")

    return "\n".join(lines)


def main() -> int:
    parser = argparse.ArgumentParser(description="Generate TS bindings from Rust mio-model.")
    parser.add_argument("--check", action="store_true", help="Verify generated file is up to date without writing.")
    args = parser.parse_args()

    specs = discover_mio_model_types(MODEL_SRC)
    rendered = render_ts(specs)

    if args.check:
        if not OUT_TS.is_file():
            print(f"codegenGate ✗ 缺少自动生成文件 `{OUT_TS.relative_to(ROOT).as_posix()}`，请运行 `python tools/codegen/generate_ts_contracts.py`", file=sys.stderr)
            return 1
        current = OUT_TS.read_text(encoding="utf-8")
        if current != rendered:
            print(
                f"codegenGate ✗ `{OUT_TS.relative_to(ROOT).as_posix()}` 与 Rust `mio-model` 真源不一致（疑似过时或被手工修改）。"
                "严禁手改 `desktop/src/api/generated/`，请运行 `python tools/codegen/generate_ts_contracts.py` 重新生成。",
                file=sys.stderr,
            )
            return 1
        print(f"codegenGate ✓ {OUT_TS.relative_to(ROOT).as_posix()} 与 Rust mio-model 真源 100% 字节一致（{sum(1 for s in specs if s.has_serialize)} 个可序列化类型）")
        return 0

    OUT_TS.parent.mkdir(parents=True, exist_ok=True)
    OUT_TS.write_text(rendered, encoding="utf-8")
    print(f"Generated {OUT_TS.relative_to(ROOT).as_posix()} ({sum(1 for s in specs if s.has_serialize)} serializable / {len(specs)} total mio-model types)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
