#!/usr/bin/env python3
"""主页统计聚合 SQL 对拍台（旧 4 条查询 vs 新 1 条单遍条件聚合）。

背景：2026-09-25 把 `MessageDao` 的 4 条聚合（今日/累计 × token/消息数）合并为
`loadHomeUsageSnapshot` 的单遍 `SUM(CASE WHEN …)`。本仓在同类 SQL 上踩过「静默错数」
（`role = 'user'` 大小写事故，恒返回 0 行且不报错），故此处**不靠推理**，用真 SQLite 逐数据集比数。

用法：python design/docs/性能/对拍/home_stats_agg_oracle.py
退出码：0 = 全部数据集逐字段一致；1 = 存在不一致（打印首个反例的数据与两组结果）。

⚠ 版本口径：本机 python sqlite3（3.50.4）与 Android 系统 SQLite 版本不同。所用语法
（`SUM(CASE WHEN…THEN…ELSE…END)` / `COALESCE` / `>=`）是 SQLite 3.19 起即稳定的老语义，
无版本敏感特性（无窗口函数 / 无 RETURNING / 无严格表）。
"""

import random
import sqlite3
import sys

# 与 MessageEntity 对齐：role TEXT NOT NULL、is_selected INTEGER NOT NULL（Boolean→0/1）、
# created_at INTEGER NOT NULL、token 三列 INTEGER NULL（Entity 侧为 Int?）。
# `parent_id` / `swipe_group_id` 只为让索引能照原样建齐而存在（不参与聚合）。
# 刻意不建 FOREIGN KEY / session 表：外键不影响聚合结果与扫描选择，建了反而要连 session 表一起造。
DDL = """
CREATE TABLE message (
    id TEXT NOT NULL PRIMARY KEY,
    session_id TEXT NOT NULL,
    role TEXT NOT NULL,
    parent_id TEXT,
    swipe_group_id TEXT,
    is_selected INTEGER NOT NULL,
    created_at INTEGER NOT NULL,
    prompt_tokens INTEGER,
    completion_tokens INTEGER,
    cached_tokens INTEGER
)
"""

# 照 MessageEntity 的 indices 建齐（**逐条对齐，不得多建**——多一个索引就等于给 planner 开了一条设备上
# 没有的路，「扫几遍」的证据立刻失真）：session_id / parent_id / swipe_group_id / (session_id, created_at)。
# 结果与索引无关，但「扫几遍」与索引有关 —— 这正是本项要证的那一半。
INDICES = [
    "CREATE INDEX index_message_session_id ON message (session_id)",
    "CREATE INDEX index_message_parent_id ON message (parent_id)",
    "CREATE INDEX index_message_swipe_group_id ON message (swipe_group_id)",
    "CREATE INDEX index_message_session_id_created_at ON message (session_id, created_at)",
]

# ===== 旧实现：4 条独立查询（逐字照抄改动前的 MessageDao）=====
OLD = {
    "totalTokens": """
        SELECT COALESCE(SUM(prompt_tokens), 0) AS promptTokens,
               COALESCE(SUM(completion_tokens), 0) AS completionTokens,
               COALESCE(SUM(cached_tokens), 0) AS cachedTokens
        FROM message
    """,
    "todayTokens": """
        SELECT COALESCE(SUM(prompt_tokens), 0) AS promptTokens,
               COALESCE(SUM(completion_tokens), 0) AS completionTokens,
               COALESCE(SUM(cached_tokens), 0) AS cachedTokens
        FROM message
        WHERE created_at >= :since
    """,
    "totalMessages": "SELECT COUNT(*) FROM message WHERE role = 'User' AND is_selected = 1",
    "todayMessages": (
        "SELECT COUNT(*) FROM message WHERE role = 'User' AND is_selected = 1 AND created_at >= :since"
    ),
}

# ===== 新实现：单遍条件聚合（逐字照抄改动后的 MessageDao.loadHomeUsageSnapshot）=====
NEW = """
    SELECT COALESCE(SUM(prompt_tokens), 0) AS totalPromptTokens,
           COALESCE(SUM(completion_tokens), 0) AS totalCompletionTokens,
           COALESCE(SUM(cached_tokens), 0) AS totalCachedTokens,
           COALESCE(SUM(CASE WHEN created_at >= :since THEN prompt_tokens ELSE 0 END), 0) AS todayPromptTokens,
           COALESCE(SUM(CASE WHEN created_at >= :since THEN completion_tokens ELSE 0 END), 0) AS todayCompletionTokens,
           COALESCE(SUM(CASE WHEN created_at >= :since THEN cached_tokens ELSE 0 END), 0) AS todayCachedTokens,
           COALESCE(SUM(CASE WHEN role = 'User' AND is_selected = 1 THEN 1 ELSE 0 END), 0) AS totalMessages,
           COALESCE(SUM(CASE WHEN role = 'User' AND is_selected = 1 AND created_at >= :since THEN 1 ELSE 0 END), 0) AS todayMessages
    FROM message
"""


def old_read(conn, since):
    """旧路径的 8 个标量（键名与域模型口径一致：token = prompt + completion，cached 不并入）。"""
    total = conn.execute(OLD["totalTokens"]).fetchone()
    today = conn.execute(OLD["todayTokens"], {"since": since}).fetchone()
    return {
        "todayTokens": today[0] + today[1],
        "totalTokens": total[0] + total[1],
        "todayMessages": conn.execute(OLD["todayMessages"], {"since": since}).fetchone()[0],
        "totalMessages": conn.execute(OLD["totalMessages"]).fetchone()[0],
        # cached 一并比（DAO 仍求出、域模型暂不暴露）
        "todayCached": today[2],
        "totalCached": total[2],
    }


def new_read(conn, since):
    row = conn.execute(NEW, {"since": since}).fetchone()
    return {
        "todayTokens": row[3] + row[4],
        "totalTokens": row[0] + row[1],
        "todayMessages": row[7],
        "totalMessages": row[6],
        "todayCached": row[5],
        "totalCached": row[2],
    }


def fresh(rows):
    conn = sqlite3.connect(":memory:")
    conn.execute(DDL)
    for idx in INDICES:
        conn.execute(idx)
    conn.executemany(
        "INSERT INTO message (id, session_id, role, is_selected, created_at,"
        " prompt_tokens, completion_tokens, cached_tokens) VALUES (?,?,?,?,?,?,?,?)",
        rows,
    )
    return conn


def scans(conn, sql, params=None):
    """`EXPLAIN QUERY PLAN` 里的扫描节点（detail 文本），用来数「这张表被扫了几遍」。"""
    return [r[3] for r in conn.execute("EXPLAIN QUERY PLAN " + sql, params or {}).fetchall()]


def row(i, role="Assistant", sel=1, at=1000, p=None, c=None, k=None):
    return (f"m{i}", "s1", role, sel, at, p, c, k)


SINCE = 1000  # 零点；边界行 created_at == SINCE 必须被 >= 计入

CASES: list[tuple[str, list[tuple]]] = [
    ("空表（COALESCE 必须兜成全 0，不得是 NULL）", []),
    ("纯助手消息（消息数须为 0，token 照计）", [row(1, "Assistant", 1, 1500, 10, 20, 5)]),
    (
        "边界：created_at == since 必须计入今日",
        [row(1, "User", 1, SINCE, 7, 8, 1), row(2, "User", 1, SINCE - 1, 100, 100, 0)],
    ),
    (
        "is_selected=0 的行：token 计入、消息数不计（编辑产生的同轮旧版本行）",
        [row(1, "User", 0, 1200, 30, 40, 3), row(2, "User", 1, 1200, 1, 2, 0)],
    ),
    (
        "token 全为 NULL 的行：SUM 忽略之、不得把整行结果污染成 NULL",
        [row(1, "User", 1, 1200), row(2, "User", 1, 1200, 5, 6, 1)],
    ),
    (
        "今日行与历史行的 token 交叉（防今日项误用累计值）",
        [row(1, "User", 1, 999, 1000, 1000, 10), row(2, "User", 1, 1001, 2, 3, 1)],
    ),
    (
        "role 大小写：小写 'user'（MR 口径）不得被计入 —— 计入即为静默错数",
        [row(1, "user", 1, 1200, 50, 50, 5), row(2, "User", 1, 1200, 1, 1, 0)],
    ),
    (
        "since 取 0（全部都是今日）",
        [row(1, "User", 1, 1, 9, 9, 9), row(2, "Assistant", 1, 2, 3, 3, 3)],
    ),
]


def fuzz(n_sets=400, seed=20260925):
    """随机数据集：NULL 可空列、随机 role（含小写/空串）、随机选中态、created_at 围绕零点两侧。"""
    rng = random.Random(seed)
    roles = ["User", "Assistant", "user", "USER", ""]
    out = []
    for s in range(n_sets):
        rows = [
            row(
                i,
                rng.choice(roles),
                rng.choice([0, 1]),
                SINCE + rng.choice([-2, -1, 0, 1, 2, 10 ** 6]),
                rng.choice([None, 0, 1, 7, 12345]),
                rng.choice([None, 0, 3, 99, 54321]),
                rng.choice([None, 0, 2, 55]),
            )
            for i in range(rng.randint(0, 40))
        ]
        out.append((f"fuzz#{s}（{len(rows)} 行）", rows))
    return out


def main():
    cases = CASES + fuzz()
    mismatches = []
    for name, rows in cases:
        conn = fresh(rows)
        a, b = old_read(conn, SINCE), new_read(conn, SINCE)
        conn.close()
        if a != b:
            mismatches.append((name, a, b))

    print(f"数据集 {len(cases)} 组（{len(CASES)} 组定向边界 + {len(cases) - len(CASES)} 组随机），"
          f"逐字段比对：不一致 {len(mismatches)} 组")

    # 打印两组「有内容」的基准数字，证明比对不是「全零 vs 全零」的空转
    for name, rows in CASES[:3] + [CASES[5]]:
        conn = fresh(rows)
        got = new_read(conn, SINCE)
        conn.close()
        print(f"  · {name} → {got}")

    if mismatches:
        name, a, b = mismatches[0]
        print(f"\n❌ 首个反例：{name}\n   旧 = {a}\n   新 = {b}", file=sys.stderr)
        return 1
    print("\n✅ 全部数据集：新旧两组口径逐字段一致（含 cached 与空表）")

    # ===== 另一半主张：4 遍扫 → 1 遍扫 =====
    conn = fresh([row(i, "User", 1, SINCE + i, 1, 2, 3) for i in range(200)])
    old_plans: list[str] = []
    for key in ("totalTokens", "todayTokens", "totalMessages", "todayMessages"):
        old_plans += scans(conn, OLD[key], {"since": SINCE} if ":since" in OLD[key] else None)
    new_plans = scans(conn, NEW, {"since": SINCE})
    conn.close()
    print(f"\n扫描遍数（EXPLAIN QUERY PLAN，表内 200 行、索引照 MessageEntity 建齐）：")
    print(f"  · 旧：4 条查询 → {len(old_plans)} 个扫描节点  {old_plans}")
    print(f"  · 新：1 条查询 → {len(new_plans)} 个扫描节点  {new_plans}")
    assert len(new_plans) == 1, f"合并后应只剩 1 个扫描节点，实得 {new_plans}"
    print("  ⇒ 合并收益成立：累计 SUM 本就要求全表扫，今日两项与两条 count 原是同表同遍的重复扫")

    # ===== 附证：#3「今日 token 走全表扫」的债务已被本条吞掉 =====
    print("\n附证：合并查询里累计项必须全表扫 ⇒ 即使日后加 `created_at` 单列索引也无法被本查询用上，")
    print("      故 §11.3 #3「今日 token 无单列索引」作为独立债务已消解（全仓另无按 created_at 取范围的查询）。")
    return 0


if __name__ == "__main__":
    # Windows 控制台默认 GBK：不重设编码时，中文与 ✅/❌ 会在最后一刻抛 UnicodeEncodeError，
    # 让「比对通过」也以退出码 1 收场（把门变成噪声）。故显式改 UTF-8，errors=replace 兜非 UTF-8 终端。
    for stream in (sys.stdout, sys.stderr):
        stream.reconfigure(encoding="utf-8", errors="replace")
    sys.exit(main())