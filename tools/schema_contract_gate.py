#!/usr/bin/env python3
"""Field-level DTO & column-level SQLite golden contract verifier for Mio.

Called by `tools/check_docs_and_contracts.py` inside `contractGate`:
  1. Verifies 7 high-risk core DTOs (99 wire fields) across Rust, Kotlin, and Desktop TS.
  2. Verifies 238 columns (name, affinity type, NOT NULL, PK) across all 26 shared SQLite
     tables (`mio.db`, `knowledge.db`, `memory.db`) against `docs/specs/sqlite_columns_golden.json`,
     Room KSP-exported `1.json`, and Rust DDL executed in `:memory:` SQLite.
"""

from __future__ import annotations

import json
import re
import sqlite3
from pathlib import Path


def _snake_to_camel(s: str) -> str:
    parts = s.split("_")
    return parts[0] + "".join(p.capitalize() for p in parts[1:])


def _extract_rs_struct_fields(root: Path, rel: str, struct_name: str) -> set[str]:
    txt = (root / rel).read_text(encoding="utf-8")
    m = re.search(rf"pub struct {struct_name}\s*\{{([\s\S]*?)\n\}}", txt)
    if not m:
        return set()
    header = txt[max(0, m.start() - 120) : m.start()]
    is_camel = 'rename_all = "camelCase"' in header
    fields: set[str] = set()
    pending_rename: str | None = None
    for line in m.group(1).splitlines():
        s = line.strip()
        rm = re.search(r'rename\s*=\s*"([^"]+)"', s)
        if rm:
            pending_rename = rm.group(1)
            continue
        fm = re.match(r"pub\s+([a-zA-Z0-9_]+)\s*:", s)
        if fm:
            name = fm.group(1)
            fields.add(pending_rename or (_snake_to_camel(name) if is_camel else name))
            pending_rename = None
    return fields


def _extract_kt_dataclass_fields(root: Path, rel: str, cls_name: str) -> set[str]:
    txt = (root / rel).read_text(encoding="utf-8")
    m = re.search(rf"data class {cls_name}\s*\(([\s\S]*?)\n\)", txt)
    if not m:
        return set()
    fields: set[str] = set()
    pending: str | None = None
    for line in m.group(1).splitlines():
        s = line.strip()
        sm = re.search(r'@SerialName\("([^"]+)"\)', s)
        if sm:
            pending = sm.group(1)
        fm = re.match(r'(?:@SerialName\("[^"]+"\)\s*)?val\s+([a-zA-Z0-9_]+)\s*:', s)
        if fm:
            fields.add(pending or fm.group(1))
            pending = None
    return fields


def _extract_ts_interface_fields(root: Path, rel: str, iface_name: str) -> set[str]:
    txt = (root / rel).read_text(encoding="utf-8")
    m = re.search(rf"export interface {iface_name}\s*\{{([\s\S]*?)\n\}}", txt)
    if not m:
        return set()
    return set(re.findall(r"^\s+([a-zA-Z0-9_]+)\??\s*:", m.group(1), re.M))


def _compare_exact(label: str, expected: set[str], actual: set[str], errors: list[str]) -> None:
    missing = sorted(expected - actual)
    extra = sorted(actual - expected)
    if missing or extra:
        errors.append(f"contractGate[DTO]: {label} 字段不一致 — 缺失={missing}, 多余={extra}")


def _compare_subset(label: str, canonical: set[str], actual: set[str], errors: list[str]) -> None:
    if not actual:
        errors.append(f"contractGate[DTO]: {label} 未提取到字段")
        return
    unknown = sorted(actual - canonical)
    if unknown:
        errors.append(f"contractGate[DTO]: {label} 包含契约未登记字段（疑似拼写漂移）={unknown}")


def verify_core_dto_fields(root: Path, dto_spec: dict[str, list[str]], errors: list[str]) -> None:
    if not dto_spec:
        errors.append("contractGate[DTO]: `docs/specs/contracts.json` 缺少 `coreDtoFields` 段")
        return

    # 1. SessionConfig: Rust sessions_db defaults, Kotlin SessionConfig, Desktop SessionConfig
    exp_sc = set(dto_spec["SessionConfig"])
    sdb = (root / "core-rs/crates/mio-db/src/sessions_db.rs").read_text(encoding="utf-8")
    m_def = re.search(r"pub fn get_global_config[\s\S]*?json!\(\{([\s\S]*?)\}\);", sdb)
    rs_sc = set(re.findall(r'"([a-zA-Z0-9_]+)":', m_def.group(1))) if m_def else set()
    kt_sc = _extract_kt_dataclass_fields(
        root, "core/model/src/main/java/com/mine/mio/core/model/SessionConfig.kt", "SessionConfig"
    )
    ts_sc = _extract_ts_interface_fields(root, "desktop/src/api/types.ts", "SessionConfig")
    _compare_exact("Rust SessionConfig (sessions_db)", exp_sc, rs_sc, errors)
    _compare_exact("Kotlin SessionConfig", exp_sc, kt_sc, errors)
    _compare_exact("Desktop SessionConfig", exp_sc, ts_sc, errors)

    # 2. Remaining 6 shared DTOs
    matrix = [
        ("WorkEnv", "core-rs/crates/mio-model/src/workenv_dtos.rs", "WorkEnv", "core/model/src/main/java/com/mine/mio/core/model/WorkEnv.kt", "WorkEnv", "desktop/src/api/configTypes.ts", "WorkEnv", True),
        ("Workspace", "core-rs/crates/mio-model/src/tools.rs", "Workspace", "core/model/src/main/java/com/mine/mio/core/model/Workspace.kt", "Workspace", "desktop/src/api/types.ts", "Workspace", True),
        ("ChatSession", "core-rs/crates/mio-model/src/chat.rs", "ChatSession", "core/model/src/main/java/com/mine/mio/core/model/ChatSession.kt", "ChatSession", "desktop/src/api/types.ts", "ChatSession", False),
        ("AutomationTask", "core-rs/crates/mio-model/src/ops.rs", "AutomationTask", "core/model/src/main/java/com/mine/mio/core/model/Automation.kt", "AutomationTask", "desktop/src/api/configTypes.ts", "AutomationTask", False),
        ("KnowledgeBase", "core-rs/crates/mio-model/src/knowledge.rs", "KnowledgeBase", "core/model/src/main/java/com/mine/mio/core/model/KnowledgeBase.kt", "KnowledgeBase", "desktop/src/api/configTypes.ts", "KnowledgeBase", True),
        ("ServerInfoResponse", "core-rs/crates/mio-model/src/protocol.rs", "ServerInfoResponse", "core/server-api/src/main/java/com/mine/mio/core/server/api/ServerProtocol.kt", "ServerInfoResponse", "desktop/src/api/types.ts", "ServerInfoResponse", True),
    ]
    for key, r_rel, r_cls, k_rel, k_cls, t_rel, t_cls, ts_exact in matrix:
        exp = set(dto_spec[key])
        _compare_exact(f"Rust {key}", exp, _extract_rs_struct_fields(root, r_rel, r_cls), errors)
        _compare_exact(f"Kotlin {key}", exp, _extract_kt_dataclass_fields(root, k_rel, k_cls), errors)
        ts_actual = _extract_ts_interface_fields(root, t_rel, t_cls)
        if ts_exact:
            _compare_exact(f"Desktop {key}", exp, ts_actual, errors)
        else:
            _compare_subset(f"Desktop {key}", exp, ts_actual, errors)


def _load_room_columns(root: Path, json_rel: str) -> dict[str, dict[str, dict[str, object]]]:
    data = json.loads((root / json_rel).read_text(encoding="utf-8"))
    tables: dict[str, dict[str, dict[str, object]]] = {}
    for ent in data["database"]["entities"]:
        if ent.get("ftsVersion"):
            continue
        pks = set(ent.get("primaryKey", {}).get("columnNames", []))
        cols: dict[str, dict[str, object]] = {}
        for f in ent["fields"]:
            cols[f["columnName"]] = {
                "type": f["affinity"].upper(),
                "notNull": bool(f.get("notNull", False)),
                "pk": f["columnName"] in pks,
            }
        tables[ent["tableName"]] = cols
    return tables


def _load_rust_columns_from_ddl(root: Path, rs_rel: str) -> dict[str, dict[str, dict[str, object]]]:
    txt = (root / rs_rel).read_text(encoding="utf-8").split("#[cfg(test)]", 1)[0]
    stmts = re.findall(
        r'CREATE TABLE IF NOT EXISTS\s+[`"]?[a-zA-Z0-9_]+[`"]?\s*\([\s\S]*?\);',
        txt,
        re.I,
    )
    conn = sqlite3.connect(":memory:")
    try:
        for stmt in stmts:
            conn.execute(stmt.replace('\\"', '"'))
        tables: dict[str, dict[str, dict[str, object]]] = {}
        for (tname,) in conn.execute(
            "SELECT name FROM sqlite_master WHERE type='table' "
            "AND name NOT IN ('room_master_table', 'sqlite_sequence') "
            "AND name NOT LIKE '_mio_mig_%'"
        ):
            cols: dict[str, dict[str, object]] = {}
            for _cid, name, ctype, notnull, _dflt, pk in conn.execute(
                f'PRAGMA table_info("{tname}")'
            ):
                cols[name] = {
                    "type": (ctype or "").upper(),
                    "notNull": bool(notnull) or bool(pk),
                    "pk": bool(pk),
                }
            tables[tname] = cols
        return tables
    finally:
        conn.close()


def _compare_db_columns(
    label: str,
    expected: dict[str, dict[str, dict[str, object]]],
    actual: dict[str, dict[str, dict[str, object]]],
    errors: list[str],
) -> None:
    for table in sorted(set(expected) | set(actual)):
        if table not in expected:
            errors.append(f"contractGate[SQLite]: {label} 出现未登记表 `{table}`")
            continue
        if table not in actual:
            errors.append(f"contractGate[SQLite]: {label} 缺少表 `{table}`")
            continue
        exp_cols = expected[table]
        act_cols = actual[table]
        for col in sorted(set(exp_cols) | set(act_cols)):
            if exp_cols.get(col) != act_cols.get(col):
                errors.append(
                    f"contractGate[SQLite]: {label}.{table}.{col} 列契约漂移 — 黄金={exp_cols.get(col)}, 实际={act_cols.get(col)}"
                )


def verify_sqlite_column_golden(root: Path, errors: list[str]) -> None:
    golden_path = root / "docs" / "specs" / "sqlite_columns_golden.json"
    if not golden_path.is_file():
        errors.append("contractGate[SQLite]: 缺少 `docs/specs/sqlite_columns_golden.json`")
        return
    golden = json.loads(golden_path.read_text(encoding="utf-8"))["databases"]

    pairs = [
        (
            "mio",
            "core/database/schemas/com.mine.mio.core.database.db.MioDatabase/1.json",
            "core-rs/crates/mio-db/src/schema.rs",
        ),
        (
            "knowledge",
            "core/knowledge/schemas/com.mine.mio.core.knowledge.db.KnowledgeDatabase/1.json",
            "core-rs/crates/mio-knowledge/src/knowledge_schema.rs",
        ),
        (
            "memory",
            "core/memory/schemas/com.mine.mio.core.memory.db.MemoryDatabase/1.json",
            "core-rs/crates/mio-knowledge/src/memory_format.rs",
        ),
    ]
    for db_key, room_rel, rs_rel in pairs:
        exp = golden.get(db_key, {})
        _compare_db_columns(f"Room({db_key}.db)", exp, _load_room_columns(root, room_rel), errors)
        _compare_db_columns(f"Rust({db_key}.db)", exp, _load_rust_columns_from_ddl(root, rs_rel), errors)
