"""Refresh this delivery from frozen current-run evidence; never run builds or edit old evidence."""
from pathlib import Path
import argparse
import collections
import csv
import datetime
import hashlib
import json
import re
import subprocess
import xml.etree.ElementTree as ET

DEST = Path(__file__).resolve().parent
ROOT = DEST.parents[2]
DEFAULT_RUN = ROOT / "out/fix-20261125"
HISTORY = {"HistoryScrollLayoutTest", "ForegroundFollowLayoutTest", "HomeReturnBurstTest", "ToolCompletionEntryReplayTest"}
ROW_FIELDS = ("id", "title", "category", "scenario", "expected", "historical_status", "coverage", "tests", "test_files", "note")


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def provenance(path):
    return {"path": str(path), "exists": path.is_file(), "sha256": digest(path) if path.is_file() else None}


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT, text=True, encoding="utf-8").strip()


def xml_suite(path, phase, module=None):
    node = ET.parse(path).getroot()
    cases = []
    for case in node.findall("testcase"):
        failure = case.find("failure")
        if failure is None:
            failure = case.find("error")
        cases.append({"name": case.get("name"), "class": case.get("classname"),
                      "status": "failed" if failure is not None else "skipped" if case.find("skipped") is not None else "passed",
                      "message": failure.get("message", "") if failure is not None else ""})
    return {"name": node.get("name"), "module": module, "phase": phase, "report": str(path),
            "sha256": digest(path), "cases": cases, "diagnostics": (node.findtext("system-out") or "").splitlines()}


def load_summary(path, phase, run_root):
    if not path.is_file():
        return {}, []
    data = read_json(path)
    suites = []
    for entry in data.get("suites", []):
        report = Path(entry["report"]).resolve()
        if not report.is_relative_to(run_root):
            raise ValueError(f"Refusing non-current report: {report}")
        suites.append(xml_suite(report, phase, entry.get("module")))
    return data, suites


def totals(suites):
    count = collections.Counter(case["status"] for suite in suites for case in suite["cases"])
    return {"tests": sum(count.values()), "passed": count["passed"], "failed": count["failed"], "skipped": count["skipped"]}


def completion(exit_file, log_file):
    if exit_file.is_file():
        code = int(exit_file.read_text(encoding="utf-8-sig").strip())
    else:
        log = log_file.read_text(encoding="utf-8-sig", errors="replace") if log_file.is_file() else ""
        endings = re.findall(r"BUILD (SUCCESSFUL|FAILED)", log)
        code = (0 if endings[-1] == "SUCCESSFUL" else 1) if endings else None
    return {"exit_code": code, "exit_file": provenance(exit_file), "log": provenance(log_file)}


def select(suite, pattern=None):
    if suite is None:
        return None
    cases = [c for c in suite["cases"] if pattern is None or re.search(pattern, c["name"])]
    if not cases:
        return None
    count = collections.Counter(c["status"] for c in cases)
    return {"suite": suite["name"], "phase": suite["phase"], "report": suite["report"], "sha256": suite["sha256"],
            "selection_pattern": pattern, "selected_tests": len(cases), "passed": count["passed"],
            "failed": count["failed"], "skipped": count["skipped"], "cases": cases}


def source_readiness_diagnostics(suites):
    records = []
    for suite in suites:
        for line in suite["diagnostics"]:
            if not line.startswith(("HISTORY_SOURCE ", "LIST_RELEASE ")):
                continue
            fields = dict(re.findall(r"(\w+)=([^ ]+)", line.split(" geometry=", 1)[0]))
            records.append({"suite": suite["name"], "report": suite["report"],
                            "sha256": suite["sha256"], "raw": line, "fields": fields})
    return records


def history_evidence(run, first_path, recheck_path, history, build):
    _, first = load_summary(first_path, "ui-target-first", run)
    _, recheck = load_summary(recheck_path, "ui-history-recheck", run)
    first_history = [s for s in first if s["name"].split(".")[-1] in HISTORY]
    first_index = {s["name"]: s for s in first_history}
    recheck_index = {s["name"]: s for s in recheck}
    provenance_checks = []
    for suite in history:
        rerun = suite["name"].endswith(".HistoryScrollLayoutTest")
        origin = (recheck_index if rerun else first_index).get(suite["name"])
        provenance_checks.append({"suite": suite["name"], "origin": "recheck" if rerun else "first_attempt",
                                  "report": suite["report"], "sha256": suite["sha256"],
                                  "origin_report": origin["report"] if origin else None,
                                  "origin_sha256": origin["sha256"] if origin else None,
                                  "same_report_bytes": origin is not None and suite["sha256"] == origin["sha256"]})
    recheck_build = completion(run / "ui-history-recheck-exit.txt", run / "ui-history-recheck.log")
    count = totals(history)
    recheck_count = totals(recheck)
    recheck_ok = (recheck_build["exit_code"] == 0 and
                 recheck_count == {"tests": 21, "passed": 21, "failed": 0, "skipped": 0} and
                 len(recheck) == 1 and recheck[0]["name"].endswith(".HistoryScrollLayoutTest"))
    provenance_ok = (len(provenance_checks) == 4 and
                     all(item["same_report_bytes"] for item in provenance_checks))
    passed = (build["exit_code"] == 0 and recheck_ok and provenance_ok and
              count == {"tests": 45, "passed": 45, "failed": 0, "skipped": 0})
    status = ("passed" if passed else "awaiting_completed_ui_target" if
              recheck_build["exit_code"] is None else "not_complete_or_failed")
    first_failures = [{"suite": suite["name"], "report": suite["report"], "sha256": suite["sha256"], **case}
                      for suite in first for case in suite["cases"] if case["status"] != "passed"]
    compact = lambda suite: {k: v for k, v in suite.items() if k != "diagnostics"}
    return passed, {
        "status": status, "counts": count, "build": build,
        "composition": "完整首跑中的另三类24项 + 夹具同步后HistoryScrollLayoutTest定点复跑21项；不是一次45项全绿",
        "production_source_identity": {
            "basis": "执行协调记录：UI终稿后生产源码未再修改，复跑只调整历史测试同步与新增HistorySourceReadiness",
            "independent_first_attempt_source_hash_snapshot": False,
            "limitation": "未保存首跑独立源码哈希，不能声称做过首跑/复跑源码哈希对照；当前源码见顶层source_manifest"},
        "first_attempt": {"summary": provenance(first_path), "target_counts": totals(first),
                          "history_counts": totals(first_history),
                          "build": completion(run / "ui-target-first-exit.txt", run / "ui-target-first.log"),
                          "nonpassing": first_failures, "suites": [compact(s) for s in first],
                          "source_readiness_diagnostics": source_readiness_diagnostics(first_history)},
        "recheck": {"summary": provenance(recheck_path), "build": recheck_build,
                    "expected_suite": "HistoryScrollLayoutTest", "expected_tests": 21,
                    "counts": recheck_count, "suites": [compact(s) for s in recheck],
                    "source_readiness_diagnostics": source_readiness_diagnostics(recheck)},
        "fixture_synchronization": {
            "contract": "等待完整源文交付、祖先几何连续3帧稳定，再执行原有1px断言；保留原80帧采样",
            "files": [provenance(ROOT / "design/testcases/chat-scroll" / name) for name in
                      ("HistoryScrollLayoutTest.kt", "HistorySourceReadiness.kt")],
            "diagnostic_fields": ["stage", "rendered", "source", "naturalBottom", "clippedBottom", "geometry"],
            "pending_22px_resolved": False},
        "composite_provenance_checks": provenance_checks,
        "composite_provenance_verified": provenance_ok,
        "suites": [compact(s) for s in history],
    }


def build_mapping(old, index, sources, head):
    fields = ("source", "source_sha256", "history_xlsx", "history_xlsx_sha256", "source_date", "source_status", "coverage_counts")
    result = {key: old[key] for key in fields}
    result.update({"head": head, "verified_at_local": datetime.datetime.now().astimezone().isoformat(timespec="seconds"),
                   "method": "历史文件仅提供场景与覆盖映射；本轮结论重新读取冻结XML，未操作设备UI。",
                   "execution_sources": sources, "previous_results_used_as_current": False, "items": []})
    for prior in old["items"]:
        row = {key: prior[key] for key in ROW_FIELDS}
        patterns = prior["selectors"]
        evidence, missing = [], []
        for name in row["tests"]:
            match = select(index.get(name), patterns.get(name))
            (evidence if match else missing).append(match if match else {"class": name, "selection_pattern": patterns.get(name)})
        if not row["tests"]:
            status = "未覆盖：未定位本地专项"
        elif missing:
            status = "待本轮验证：缺少关联测试报告"
        elif any(e["failed"] for e in evidence):
            status = "失败：存在关联断言失败"
        elif any(e["skipped"] for e in evidence):
            status = "部分执行：存在跳过用例"
        elif row["coverage"] == "直接覆盖本地行为":
            status = "对应本地行为通过；真机未验"
        else:
            status = "局部测试通过；历史整项未完整验证"
        row.update(execution_evidence=evidence, missing_reports=missing, current_result=status)
        if row["id"] in (1, 16):
            row["observed_additional_issue"] = "本轮新增源头每帧增长上限断言，结果见UI-A；不等同于手机帧率验收。"
        result["items"].append(row)
    required = r"^(multiScreenFirst|multiScreenAppend|largeMarkdownCompletion|largePlainCompletion)"
    growth = select(index.get("StreamBlockEntryLayoutTest"), required)
    logs = index.get("StreamBlockEntryLayoutTest", {}).get("diagnostics", [])
    budgets = [{"scenario": m[1], "max_step_px": int(m[2])} for line in logs
               if (m := re.search(r"^BUDGET\|([^|]+)\|maxStep=(\d+)", line))]
    delivery_frames = [{"scenario": m[1], "frames": int(m[2])} for line in logs
                       if (m := re.search(r"^ENTRY\|([^|]+)\|frames=(\d+)", line))]
    growth_pass = growth and growth["selected_tests"] >= 6 and not growth["failed"] and not growth["skipped"] and budgets and max(b["max_step_px"] for b in budgets) <= 20
    result["additional_observations"] = [
        {"id": "UI-A", "title": "大首包、追加与收尾高度增长", "current_result": "本轮源头增长预算断言通过；真机未验" if growth_pass else "尚未取得完整通过证据", "evidence": growth, "budget_samples": budgets, "delivery_frames": delivery_frames},
        {"id": "UI-D", "title": "再次追加后的22px残差", "current_result": "保留待确认；本轮通过不等于根因已证实或已修复", "prior_evidence": "out/audit-20261125/ui-history-mapping.json#UI-D", "current_evidence": select(index.get("HistoryScrollLayoutTest"), r"^holdAndReleaseWithMarkdownTailGrowth")},
        {"id": "S-WAKE", "title": "WakeLock续租", "current_result": "静态待确认；本轮未修改、未做设备行为验证"},
    ]
    assert len(result["items"]) == 77 and len({row["id"] for row in result["items"]}) == 77
    result["result_counts"] = dict(collections.Counter(r["current_result"] for r in result["items"]))
    return result


def save_json(path, data):
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--run-root", type=Path, default=DEFAULT_RUN)
    parser.add_argument("--quality-summary", type=Path)
    parser.add_argument("--probes-summary", type=Path)
    parser.add_argument("--ui-xml-dir", type=Path)
    parser.add_argument("--quality-exit-file", type=Path)
    parser.add_argument("--quality-log", type=Path)
    parser.add_argument("--ui-exit-file", type=Path)
    parser.add_argument("--ui-log", type=Path)
    parser.add_argument("--ui-first-summary", type=Path)
    parser.add_argument("--ui-recheck-summary", type=Path)
    parser.add_argument("--peer-commit")
    args = parser.parse_args()
    run = args.run_root.resolve()
    quality_path = (args.quality_summary or run / "quality/summary.json").resolve()
    probe_path = (args.probes_summary or run / "probes/summary.json").resolve()
    ui_path = (args.ui_xml_dir or run / "ui-target").resolve()
    ui_first_path = (args.ui_first_summary or run / "ui-target-first/summary.json").resolve()
    ui_recheck_path = (args.ui_recheck_summary or run / "ui-history-recheck/summary.json").resolve()
    if not ui_path.is_relative_to(run):
        raise ValueError("UI XML must be a frozen snapshot under the current run root")
    old_path = DEST / "ui-history-source.json"
    old = read_json(old_path)
    quality, quality_suites = load_summary(quality_path, "standard-quality", run)
    _, probes = load_summary(probe_path, "independent-probes", run)
    ui_suites = [xml_suite(p, "ui-target", ":feature:chat") for p in sorted(ui_path.rglob("TEST-*.xml"))]
    probe_names = {s["name"] for s in probes}
    standard = [s for s in quality_suites if s["name"].split(".")[-1] not in HISTORY and s["name"] not in probe_names]
    history = [s for s in ui_suites if s["name"].split(".")[-1] in HISTORY]
    qc = completion(args.quality_exit_file or run / "quality-exit.txt", args.quality_log or run / "quality.log")
    uc = completion(args.ui_exit_file or run / "ui-target-exit.txt", args.ui_log or run / "ui-target.log")
    counts = {"standard": totals(standard), "probes": totals(probes), "history": totals(history)}
    log = Path(qc["log"]["path"]).read_text(encoding="utf-8-sig", errors="replace") if qc["log"]["exists"] else ""
    lint = dict(collections.Counter(issue.get("severity") for report in quality.get("lint", []) for issue in report.get("issues", [])))
    gates = {}
    for name in ("lineGate", "popoverGate", "agentBoundaryGate"):
        events = re.findall(r"^> Task :" + name + r"([^\r\n]*)", log, re.M)
        gates[name] = "passed" if events and qc["exit_code"] == 0 and not events[-1].strip() == "SKIPPED" else "failed" if events and "FAILED" in events[-1] else "unconfirmed"
    standard_ok = bool(standard) and qc["exit_code"] == 0 and "> Task :qualityCheck" in log and not counts["standard"]["failed"] and not (lint.get("Error", 0) + lint.get("Fatal", 0)) and all(v == "passed" for v in gates.values())
    probe_ok = counts["probes"] == {"tests": 43, "passed": 43, "failed": 0, "skipped": 0}
    history_ok, history_group = history_evidence(run, ui_first_path, ui_recheck_path, history, uc)
    index = {s["name"].split(".")[-1]: s for s in ui_suites}
    index.update({s["name"].split(".")[-1]: s for s in standard})
    sources = {"quality": provenance(quality_path), "probes": provenance(probe_path), "ui_xml_dir": str(ui_path), "ui_first_summary": provenance(ui_first_path), "ui_recheck_summary": provenance(ui_recheck_path), "historical_mapping_metadata": provenance(old_path)}
    head = git("rev-parse", "HEAD")
    mapping = build_mapping(old, index, sources, head)
    machine_ok = standard_ok and probe_ok and history_ok and mapping["additional_observations"][0]["current_result"].startswith("本轮源头增长预算断言通过")
    previous = read_json(DEST / "verification.json") if (DEST / "verification.json").is_file() else {}
    peer = git("rev-parse", "--verify", args.peer_commit + "^{commit}") if args.peer_commit else previous.get("coordination", {}).get("peer_commit")
    groups = {
        "standard_quality": {"status": "passed" if standard_ok else "awaiting_completed_quality" if qc["exit_code"] is None else "not_passed", "counts": counts["standard"], "build": qc, "gates": gates, "quality_task_seen": "> Task :qualityCheck" in log, "lint_severity": lint, "baseline_filter_messages": sorted(set(re.findall(r"[^\r\n]*errors? were filtered[^\r\n]*", log) + [issue.get("message", "") for report in quality.get("lint", []) for issue in report.get("issues", []) if issue.get("id") == "LintBaseline"])), "suites": [{"name": s["name"], "module": s["module"], **totals([s]), "report": s["report"], "sha256": s["sha256"], "nonpassing": [c for c in s["cases"] if c["status"] != "passed"]} for s in standard]},
        "independent_probes": {"status": "passed" if probe_ok else "not_complete_or_failed", "counts": counts["probes"], "suites": [{k: v for k, v in s.items() if k != "diagnostics"} for s in probes]},
        "historical_45": history_group,
    }
    start = read_json(run / "start.json")
    changed = set(git("diff", "--name-only", start["head"], "--", "app", "core", "feature").splitlines())
    changed.update(git("ls-files", "--others", "--exclude-standard", "--", "app", "core", "feature").splitlines())
    source_manifest = {name: digest(ROOT / name) for name in sorted(changed) if (ROOT / name).is_file()}
    result = {"generated_at": mapping["verified_at_local"], "head": head, "source_base": start["head"], "source_manifest": source_manifest, "sources": sources,
              "overall": "machine_scopes_passed_manual_ui_unverified" if machine_ok else "verification_in_progress",
              "coordination": {"peer_commit": peer, "scope": "HTTP/Comfy实现由并行任务承接；本任务network实现及Comfy并发测试经协调纳入其提交；Plugin/kernel/UI由本任务交付"},
              "groups": groups, "ui_history_coverage": mapping["coverage_counts"], "ui_a": mapping["additional_observations"][0],
              "pending": mapping["additional_observations"][1:], "device_ui_operated": False,
              "fixture_adaptations": read_json(run / "fixture-adaptations.json") if (run / "fixture-adaptations.json").is_file() else {}}
    save_json(DEST / "verification.json", result)
    save_json(DEST / "ui-history-mapping.json", mapping)
    with (DEST / "ui-history-mapping.csv").open("w", encoding="utf-8-sig", newline="") as output:
        writer = csv.writer(output)
        writer.writerow(["编号", "历史问题", "分类", "历史现象及操作", "通过标准", "覆盖级别", "本轮结果", "已有测试", "边界与缺口", "附加观测"])
        writer.writerows([[r["id"], r["title"], r["category"], r["scenario"], r["expected"], r["coverage"], r["current_result"], "; ".join(r["tests"]), r["note"], r.get("observed_additional_issue", "")] for r in mapping["items"]])
    labels = {"passed": "通过", "awaiting_completed_quality": "待本轮标准构建完成", "awaiting_completed_ui_target": "待本轮历史复跑完成", "not_passed": "未通过", "not_complete_or_failed": "未齐全或有失败"}
    rows = ["| 验证组 | 实际用例 / 通过 / 失败 / 跳过 | 本轮状态 |", "| --- | --- | --- |"]
    for name, key in [("标准 quality", "standard_quality"), ("独立探针（目标 43）", "independent_probes"), ("历史用例（目标 45，合成）", "historical_45")]:
        group = groups[key]
        c = group["counts"]
        rows.append(f"| {name} | {c['tests']} / {c['passed']} / {c['failed']} / {c['skipped']} | {labels[group['status']]} |")
    first_count = history_group["first_attempt"]["target_counts"]
    first_history_count = history_group["first_attempt"]["history_counts"]
    recheck_count = history_group["recheck"]["counts"]
    rows += ["", f"完整 UI 首跑：{first_count['tests']} 项，{first_count['passed']} 通过、{first_count['failed']} 失败；其中历史组 {first_history_count['tests']} 项，{first_history_count['passed']} 通过、{first_history_count['failed']} 失败。原失败和 XML 哈希保留在 `historical_45.first_attempt`。",
             f"History 定点复跑：已冻结 {recheck_count['tests']} 项，{recheck_count['passed']} 通过、{recheck_count['failed']} 失败；最终历史 45 项按下述首跑与复跑合成口径记录。"]
    rows += ["", f"证据刷新：{result['generated_at']}。记录时 HEAD（含本次未提交源码）：`{head[:9]}`。承接提交：`{peer[:9]}`。" if peer else f"证据刷新：{result['generated_at']}。记录时 HEAD（含本次未提交源码）：`{head[:9]}`；并行承接提交号尚未汇入。",
             "机器侧三组验证与 UI-A 增长预算断言已通过；人工 UI 仍未验收。" if machine_ok else "当前不能下总体通过结论；未完成项见上表与 UI-A 证据。",
             "", "逐组证据见 [verification.json](verification.json)；UI-A 本轮证据：" + mapping["additional_observations"][0]["current_result"] + "。"]
    readme = DEST / "README.md"
    text = readme.read_text(encoding="utf-8")
    text = re.sub(r"<!-- verification-status:start -->.*?<!-- verification-status:end -->", "<!-- verification-status:start -->\n" + "\n".join(rows) + "\n<!-- verification-status:end -->", text, flags=re.S)
    readme.write_text(text, encoding="utf-8")
    print(json.dumps({"overall": result["overall"], "counts": counts, "mapping_rows": len(mapping["items"]), "output": str(DEST)}, ensure_ascii=False))


if __name__ == "__main__":
    main()
