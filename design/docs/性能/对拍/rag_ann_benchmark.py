"""Windows/desktop benchmark for the SQLite and USearch retrieval design."""

import argparse
import importlib.metadata
import json
import os
from pathlib import Path
import platform
import sqlite3
import tempfile
import threading
import time

# One search thread, as in the Android JNI path.
for variable in ("OPENBLAS_NUM_THREADS", "OMP_NUM_THREADS", "MKL_NUM_THREADS"):
    os.environ[variable] = "1"

import numpy as np
import psutil
from usearch.index import Index

DIM = 1024
PAGE_SIZE = 256
TOP = 80
RECALL = 320
FILTER = "kb_id='kb' AND embedding IS NOT NULL AND model='model' AND dim=1024"
PROCESS = psutil.Process()


class WorkingSet:
    def __enter__(self):
        self.start = self.peak = PROCESS.memory_info().rss
        self.stop = threading.Event()
        self.thread = threading.Thread(target=self.sample)
        self.thread.start()
        return self

    def sample(self):
        while not self.stop.wait(0.01):
            self.peak = max(self.peak, PROCESS.memory_info().rss)

    def __exit__(self, *exc):
        self.peak = max(self.peak, PROCESS.memory_info().rss)
        self.stop.set()
        self.thread.join()

    @property
    def delta_mib(self):
        return round((self.peak - self.start) / 2**20, 2)


def normalize(vectors):
    return vectors / np.linalg.norm(vectors, axis=1, keepdims=True)


def create_database(path, count, query_count):
    rng = np.random.default_rng(20261116)
    centers = normalize(rng.standard_normal((128, DIM), dtype=np.float32))
    db = sqlite3.connect(path)
    db.executescript("""
        CREATE TABLE knowledge_chunk(
            id TEXT PRIMARY KEY, kb_id TEXT, embedding BLOB, model TEXT, dim INTEGER
        );
        CREATE INDEX index_knowledge_chunk_kb_id ON knowledge_chunk(kb_id);
    """)
    for start in range(0, count, PAGE_SIZE):
        size = min(count - start, PAGE_SIZE)
        labels = rng.integers(0, len(centers), size=size)
        noise = rng.standard_normal((size, DIM), dtype=np.float32)
        vectors = normalize(centers[labels] + noise * np.float32(0.65 / np.sqrt(DIM)))
        db.executemany(
            "INSERT INTO knowledge_chunk VALUES (?, 'kb', ?, 'model', 1024)",
            ((str(start + i), row.tobytes()) for i, row in enumerate(vectors)),
        )
    db.commit()
    query_noise = rng.standard_normal((query_count, DIM), dtype=np.float32)
    labels = rng.integers(0, len(centers), size=query_count)
    queries = centers[labels] + query_noise * np.float32(0.85 / np.sqrt(DIM))
    queries[::4] = query_noise[::4]
    return db, normalize(queries)


def candidates(db):
    after = 0
    while True:
        rows = db.execute(
            f"SELECT rowid, embedding FROM knowledge_chunk WHERE {FILTER} "
            "AND rowid > ? ORDER BY rowid LIMIT ?", (after, PAGE_SIZE),
        ).fetchall()
        if not rows:
            return
        yield rows
        after = rows[-1][0]


def arrays(rows):
    ids = np.array([row[0] for row in rows], dtype=np.int64)
    vectors = np.frombuffer(b"".join(row[1] for row in rows), dtype="<f4").reshape(-1, DIM)
    return ids, vectors


def retain_top(ids, scores):
    if len(ids) <= TOP:
        selection = np.arange(len(ids))
    else:
        selection = np.argpartition(scores, -TOP)[-TOP:]
    return ids[selection], scores[selection]


def exact_search(db, query):
    best_ids = np.empty(0, dtype=np.int64)
    best_scores = np.empty(0, dtype=np.float32)
    for rows in candidates(db):
        ids, vectors = arrays(rows)
        scores = vectors @ query
        best_ids, best_scores = retain_top(
            np.concatenate((best_ids, ids)), np.concatenate((best_scores, scores)),
        )
    return best_ids


def ann_search(db, index, query):
    keys = index.search(query, count=RECALL, threads=1).keys.tolist()
    slots = ",".join("?" for _ in keys)
    rows = db.execute(
        f"SELECT rowid, embedding FROM knowledge_chunk WHERE {FILTER} AND rowid IN ({slots})", keys,
    ).fetchall()
    ids, vectors = arrays(rows)
    return retain_top(ids, vectors @ query)[0]


def count_diagnostics(db):
    db.execute("SELECT COUNT(*) FROM knowledge_chunk WHERE kb_id='kb' AND embedding IS NOT NULL").fetchone()
    db.execute(f"SELECT COUNT(*) FROM knowledge_chunk WHERE {FILTER}").fetchone()


def timed_queries(queries, search, diagnostic_db=None):
    search(queries[0])
    timings = []
    answers = []
    with WorkingSet() as memory:
        for query in queries:
            started = time.perf_counter()
            if diagnostic_db is not None:
                count_diagnostics(diagnostic_db)
            answers.append(set(search(query)))
            timings.append((time.perf_counter() - started) * 1000)
    return float(np.percentile(timings, 95)), answers, memory.delta_mib


def benchmark(count, query_count, diagnostics):
    with tempfile.TemporaryDirectory(prefix="minechat-ann-") as temp:
        root = Path(temp)
        db, queries = create_database(root / "knowledge.db", count, query_count)
        path = root / "ann.usearch"
        try:
            diagnostic_db = db if diagnostics else None
            p95, truth, exact_rss = timed_queries(queries, lambda query: exact_search(db, query), diagnostic_db)
            result = {"vectors": count, "exact_p95_ms": round(p95, 2), "exact_extra_rss_mib": exact_rss}
            if count < 10_000:
                return result
            with WorkingSet() as build_memory:
                started = time.perf_counter()
                index = Index(ndim=DIM, metric="cos", dtype="f16", connectivity=16,
                              expansion_add=200, expansion_search=400)
                for rows in candidates(db):
                    ids, vectors = arrays(rows)
                    index.add(ids.astype(np.uint64), vectors, threads=1)
                index.save(str(path))
                build_s = time.perf_counter() - started
                del index
            started = time.perf_counter()
            index = Index.restore(str(path), view=True)
            index.expansion_search = 400
            open_ms = (time.perf_counter() - started) * 1000
            p95, approximate, ann_rss = timed_queries(
                queries, lambda query: ann_search(db, index, query), diagnostic_db,
            )
            recall = [len(expected & actual) / len(expected) for expected, actual in zip(truth, approximate)]
            result.update({
                "ann_p95_ms": round(p95, 2),
                "ann_extra_rss_mib": ann_rss,
                "build_extra_rss_mib": build_memory.delta_mib,
                "recall_at_80": round(float(np.mean(recall)), 4),
                "min_recall_at_80": round(min(recall), 4),
                "build_s": round(build_s, 2),
                "mmap_open_ms": round(open_ms, 2),
                "index_mib": round(path.stat().st_size / 2**20, 2),
            })
            del index
            return result
        finally:
            db.close()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--counts", type=int, nargs="+", default=[1_000, 10_000, 50_000])
    parser.add_argument("--queries", type=int, default=32)
    parser.add_argument("--diagnostics", action="store_true", help="Include both SQLite counts in query timing")
    args = parser.parse_args()
    print(json.dumps({"platform": platform.platform(), "sqlite": sqlite3.sqlite_version,
                      "usearch": importlib.metadata.version("usearch"),
                      "dimensions": DIM, "queries": args.queries, "diagnostics": args.diagnostics}), flush=True)
    for count in args.counts:
        print(json.dumps(benchmark(count, args.queries, args.diagnostics)), flush=True)


if __name__ == "__main__":
    main()
