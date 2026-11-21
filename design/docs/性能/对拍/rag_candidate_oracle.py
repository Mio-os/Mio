#!/usr/bin/env python3
"""RAG 检索候选读取对拍台（旧：整行全量载入 + 内存过滤 vs 新：投影两列 + SQL 内过滤）。

背景：2026-09-25 性能债务 #9 把 `KnowledgeIndexRepositoryImpl.doSearch` 的候选读法从
`SELECT * WHERE kb_id AND embedding IS NOT NULL`（把整库已向量块**连正文带 BLOB** 全载进内存）
+ 内存里 `filter { it.model == model && it.dim == dim }`，改成投影 `SELECT id, embedding` 且把
model/dim 过滤下推到 SQL，正文只为「可能进结果集」的少数块另取（`getTextsByIds`）。

本仓在同类改动上踩过「静默错数」（SQL 与 Kotlin 的 NULL 语义不等价），故此处**不靠推理**：
在真 SQLite 上逐数据集比 ① 候选 id 集 ② embeddedCount ③ 每条命中正文/docId ④ 扫描计划。

用法：python design/docs/性能/对拍/rag_candidate_oracle.py
退出码：0 = 全部数据集三项一致；1 = 存在不一致（打印首个反例）。

⚠ 版本口径：本机 python sqlite3 与 Android 系统 SQLite 版本不同。所用语法（`IS NOT NULL` / `=` /
`IN (…)` / `COUNT(*)`）是 SQLite 3.19 起即稳定的老语义，无版本敏感特性。
"""

import random
import sqlite3
import sys

# 与 KnowledgeChunkEntity 逐条对齐：列序 = 声明序（Room 生成的 DDL 亦按此序）；
# text 非空、embedding/model/dim 可空（null = 待向量化）、kb_id 可空（形态 B 预留）。
# `knowledge_document` 父表刻意不建：本项无 JOIN，外键不参与 WHERE 与索引选择（同 home_stats 对拍台的理由）。
DDL = """
CREATE TABLE knowledge_chunk (
    id TEXT NOT NULL PRIMARY KEY,
    doc_id TEXT NOT NULL,
    kb_id TEXT,
    source_type TEXT NOT NULL,
    scope_type TEXT NOT NULL,
    scope_id TEXT,
    role TEXT,
    text TEXT NOT NULL,
    embedding BLOB,
    model TEXT,
    dim INTEGER,
    created_at INTEGER NOT NULL
)
"""

# 照实体 indices 建齐（**逐条对齐，不得多建**——多一个索引就等于给 planner 开了一条设备上没有的路）。
INDICES = [
    "CREATE INDEX index_knowledge_chunk_doc_id ON knowledge_chunk (doc_id)",
    "CREATE INDEX index_knowledge_chunk_kb_id ON knowledge_chunk (kb_id)",
]

# ===== 旧实现：整行全量载入，model/dim 在内存里过滤（逐字照抄改动前的 DAO 查询 + Kotlin filter）=====
OLD_CANDIDATES = "SELECT * FROM knowledge_chunk WHERE kb_id = :kbId AND embedding IS NOT NULL"


def old_candidates(conn, kb_id, model, dim):
    """旧路径的候选 id 集：SQL 只过滤 kb_id + 已向量，model/dim 由 Kotlin `it.model == model && it.dim == dim` 过滤。

    Kotlin 侧是 `String? == String` / `Int? == Int`：null 与任何非空值**不等于** ⇒ 与 SQL `=` 的 NULL 语义同判，
    这正是本对拍要证的那一条（若有分歧，旧实现会把陈旧块当成候选或反之）。
    """
    rows = conn.execute(OLD_CANDIDATES, {"kbId": kb_id}).fetchall()
    return [r for r in rows if r[9] == model and r[10] == dim]  # r[9]=model, r[10]=dim


# ===== 新实现：投影 + SQL 内过滤（逐字照抄改动后的 KnowledgeChunkDao）=====
NEW_CANDIDATES = (
    "SELECT id, embedding FROM knowledge_chunk WHERE kb_id = :kbId "
    "AND embedding IS NOT NULL AND model = :model AND dim = :dim"
)
COUNT_EMBEDDED = "SELECT COUNT(*) FROM knowledge_chunk WHERE kb_id = :kbId AND embedding IS NOT NULL"
TEXTS_BY_IDS = "SELECT id, doc_id, text FROM knowledge_chunk WHERE id IN ({placeholders})"


def new_candidates(conn, kb_id, model, dim):
    return conn.execute(NEW_CANDIDATES, {"kbId": kb_id, "model": model, "dim": dim}).fetchall()


def texts_by_ids(conn, ids):
    """新路径的正文读取（按 900 分块 = Kotlin 侧的 MAX_SQL_VARS）。"""
    out = {}
    for i in range(0, len(ids), 900):
        chunk = ids[i:i + 900]
        if not chunk:
            continue
        sql = TEXTS_BY_IDS.format(placeholders=",".join("?" * len(chunk)))
        for row in conn.execute(sql, chunk):
            out[row[0]] = (row[1], row[2])  # id → (doc_id, text)
    return out


def fresh(rows):
    conn = sqlite3.connect(":memory:")
    conn.execute(DDL)
    for idx in INDICES:
        conn.execute(idx)
    conn.executemany(
        "INSERT INTO knowledge_chunk (id, doc_id, kb_id, source_type, scope_type, scope_id, role,"
        " text, embedding, model, dim, created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
        rows,
    )
    return conn


def row(i, *, kb="kb1", model="m1", dim=1536, embedded=True, text=None, doc="d1", blob_dim=None):
    """造一行。`blob_dim` 只影响 BLOB 字节数（量级账用），与 `dim` 列可不同 —— 模拟「列值异常但向量照存」。"""
    size = (blob_dim if blob_dim is not None else (dim if dim is not None else 1536)) * 4
    return (
        f"c{i}", doc, kb, "DOCUMENT", "GLOBAL", None, None,
        text if text is not None else f"正文{i}", b"\x00" * size if embedded else None,
        model if embedded else None, dim if embedded else None, 1000 + i,
    )


MODEL, DIM = "m1", 1536
KB = "kb1"

CASES: list[tuple[str, list[tuple]]] = [
    ("空库（无块）", []),
    ("全部匹配（3 块）", [row(i) for i in range(3)]),
    ("有陈旧块：model 不符（换过嵌入模型）", [row(1), row(2, model="m0"), row(3, model="m0")]),
    ("有陈旧块：dim 不符（换过维度配置）", [row(1), row(2, dim=768), row(3, dim=3072)]),
    (
        "model/dim 为 NULL 但 embedding 非空（updateEmbedding 三列同写，理论上不存在——两路必须同判排除）",
        [row(1), row(2, model=None, dim=None)],
    ),
    ("待向量化块（embedding IS NULL）必须两边都排除", [row(1), row(2, embedded=False), row(3, embedded=False)]),
    ("别的库同 model/dim 的块不得入选", [row(1), row(2, kb="kb2"), row(3, kb="kb2")]),
    ("kb_id 为 NULL 的块（形态 B 预留）不得被任何库选中", [row(1), row(2, kb=None)]),
    ("model 为空串（'' ≠ NULL，不得与 NULL 同判）", [row(1), row(2, model="")]),
    ("dim=0（边界值，非 NULL）", [row(1), row(2, dim=0)]),
    ("全部陈旧（换模型后未重建）⇒ 候选与已向量数分离", [row(i, model="m0") for i in range(5)]),
]


def fuzz(n_sets=400, seed=20260925):
    """随机数据集：model/dim 取 NULL/空串/他值、kb 取 NULL/他库、embedding 取 NULL，混一起。"""
    rng = random.Random(seed)
    models = ["m1", "m0", None, ""]
    dims = [1536, 768, None, 0]
    kbs = ["kb1", "kb2", None]
    out = []
    for s in range(n_sets):
        rows = []
        for i in range(rng.randint(0, 30)):
            m, d = rng.choice(models), rng.choice(dims)
            rows.append(row(i, kb=rng.choice(kbs), model=m, dim=d, embedded=rng.random() > 0.25))
        out.append((f"fuzz#{s}（{len(rows)} 行）", rows))
    return out


def check(conn):
    """三项比对：候选 id 集 / embeddedCount / 命中正文。返回不一致描述或 None。"""
    old = old_candidates(conn, KB, MODEL, DIM)
    old_ids = sorted(r[0] for r in old)
    new = new_candidates(conn, KB, MODEL, DIM)
    new_ids = sorted(r[0] for r in new)
    if old_ids != new_ids:
        return f"候选 id 集不同：旧={old_ids} 新={new_ids}"

    old_embedded = len(conn.execute(OLD_CANDIDATES, {"kbId": KB}).fetchall())
    new_embedded = conn.execute(COUNT_EMBEDDED, {"kbId": KB}).fetchone()[0]
    if old_embedded != new_embedded:
        return f"embeddedCount 不同：旧={old_embedded} 新={new_embedded}"

    # 命中正文：新路径按 id 另取 ⇒ 必须与「整行里本来就带着的那份」逐条相同
    old_text = {r[0]: (r[1], r[7]) for r in old}  # id → (doc_id, text)
    for cid, (doc, text) in texts_by_ids(conn, new_ids).items():
        if old_text.get(cid) != (doc, text):
            return f"命中正文不同：{cid} 旧={old_text.get(cid)} 新={(doc, text)}"
    if sorted(texts_by_ids(conn, new_ids).keys()) != new_ids:
        return "getTextsByIds 漏行"
    return None


def scans(conn, sql, params=None):
    return [r[3] for r in conn.execute("EXPLAIN QUERY PLAN " + sql, params or {}).fetchall()]


def payload_bytes(conn, kb_id, model, dim, pool_size):
    """量级账：旧路径每候选都物化（正文 + BLOB），新路径只物化候选的 BLOB + 池内少数几条正文。"""
    old_rows = conn.execute(OLD_CANDIDATES, {"kbId": kb_id}).fetchall()
    old_bytes = sum(len(r[7].encode()) + len(r[8]) for r in old_rows)
    new_rows = new_candidates(conn, kb_id, model, dim)
    pool = [r[0] for r in new_rows[:pool_size]]
    texts = texts_by_ids(conn, pool)
    new_bytes = sum(len(r[1]) for r in new_rows) + sum(len(t.encode()) for _, t in texts.values())
    return old_bytes, new_bytes, len(old_rows), len(new_rows)


def main():
    cases = CASES + fuzz()
    mismatches = []
    for name, rows in cases:
        conn = fresh(rows)
        bad = check(conn)
        conn.close()
        if bad:
            mismatches.append((name, bad))

    print(f"数据集 {len(cases)} 组（{len(CASES)} 组定向边界 + {len(cases) - len(CASES)} 组随机），"
          f"比 候选 id 集 / embeddedCount / 命中正文：不一致 {len(mismatches)} 组")

    if mismatches:
        name, bad = mismatches[0]
        print(f"\n❌ 首个反例：{name}\n   {bad}", file=sys.stderr)
        return 1
    print("\n✅ 全部数据集：新旧两路的候选集、已向量数、命中正文逐条一致")

    # 打印有内容的基准数字，证明比对不是「空 vs 空」的空转
    for name, rows in CASES[1:4]:
        conn = fresh(rows)
        got = sorted(r[0] for r in new_candidates(conn, KB, MODEL, DIM))
        emb = conn.execute(COUNT_EMBEDDED, {"kbId": KB}).fetchone()[0]
        conn.close()
        print(f"  · {name} → 候选 {got}，已向量 {emb}")

    # ===== 扫描计划：加了 model/dim 之后必须仍走 kb_id 索引，不得退化成全表扫 =====
    big = [row(i, doc=f"d{i // 200}") for i in range(2400)]
    conn = fresh(big)
    print("\n扫描计划（EXPLAIN QUERY PLAN，表内 2400 行、索引照实体建齐）：")
    for label, sql, params in (
        ("旧：候选（SELECT *）", OLD_CANDIDATES, {"kbId": KB}),
        ("新：候选（投影 + model/dim）", NEW_CANDIDATES, {"kbId": KB, "model": MODEL, "dim": DIM}),
        ("新：已向量计数", COUNT_EMBEDDED, {"kbId": KB}),
    ):
        plan = scans(conn, sql, params)
        full = any("SCAN knowledge_chunk" in p for p in plan)
        print(f"  · {label} → {plan}{'  ⚠ 全表扫' if full else ''}")
        assert not full, f"{label} 退化为全表扫：{plan}"
    print("  ⇒ 三条查询都走 index_knowledge_chunk_kb_id；加 model/dim 未改变访问路径（无回归）")

    # ===== 量级账（两种真实档位：正文长度 800 字封顶；CJK 3B/字，英文 1B/字）=====
    print("\n载入字节账（2400 候选；池 = 候选前 topK×4 = 20 条；真实命中集需算余弦，此处只量量级）：")
    for label, text_unit, dim in (("英文正文 800B + 1536 维", 800, 1536), ("中文正文 2400B + 3072 维", 2400, 3072)):
        rows = [row(i, dim=dim, text="x" * text_unit) for i in range(2400)]
        conn2 = fresh(rows)
        old_b, new_b, n_old, n_new = payload_bytes(conn2, KB, MODEL, dim, 20)
        conn2.close()
        print(f"  · {label}：旧 {old_b / 1048576:.1f}MB（{n_old} 行） → "
              f"新 {new_b / 1048576:.1f}MB（{n_new} 行候选 + 20 条正文） = 省 {(1 - new_b / old_b) * 100:.0f}%")
    print("  ⇒ 省下的是「非命中块的正文 + 非向量列」；BLOB 是打分的必需品，省不掉"
          "（故本项的主收益在别处：见下方附证）")

    # ===== 附证：陈旧块场景下 SQL 内过滤的真实收益（换模型/换维度后，全库块皆陈旧）=====
    stale = [row(i, model="m0") for i in range(2400)]
    conn3 = fresh(stale)
    old_b, new_b, n_old, n_new = payload_bytes(conn3, KB, MODEL, DIM, 20)
    conn3.close()
    print(f"\n附证：换过嵌入模型（全库陈旧）时 —— 旧路径仍载入 {n_old} 行 / {old_b / 1048576:.1f}MB 再在内存里"
          f"全部丢弃；新路径载入 {n_new} 行 / {new_b / 1048576:.1f}MB。")
    print("      ⇒ 「陈旧块不进内存」是本项在真实运维场景下的主要收益，靠 SQL 内过滤拿到（零 schema 变更）。")
    print("\n附注：本项**不引入 ANN / 向量索引结构**，也不给 model/dim 加索引 —— 后者要改 schema，"
          "触发 knowledge.db 的 destructive 重建（用户已付费的向量全丢）。")
    return 0


if __name__ == "__main__":
    for stream in (sys.stdout, sys.stderr):
        stream.reconfigure(encoding="utf-8", errors="replace")
    sys.exit(main())