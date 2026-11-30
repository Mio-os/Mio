#!/usr/bin/env python3
"""
Mio 全仓静态接线体检与静默逻辑缺陷扫描器（零外部依赖，只读扫描）。
输出：
  - design/testcases/out/agent-inspector-report.json
  - design/testcases/out/mio-agent-inspector.html（静态全仓看板 + 离线 JSONL X 光回放器二合一）
"""

from __future__ import annotations

import json
import os
import re
import sys
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parents[3]
TEMPLATE_PATH = Path(__file__).resolve().parent / "xray_template.html"
OUT_DIR = REPO_ROOT / "design" / "testcases" / "out"
REPORT_JSON_PATH = OUT_DIR / "agent-inspector-report.json"
REPORT_HTML_PATH = OUT_DIR / "mio-agent-inspector.html"

SCAN_ROOTS = ("app", "core", "feature", "server")
MAIN_SOURCE_MARKERS = (
    f"{os.sep}src{os.sep}main{os.sep}",
    f"{os.sep}src{os.sep}commonMain{os.sep}",
    f"{os.sep}src{os.sep}jvmMain{os.sep}",
    f"{os.sep}src{os.sep}androidMain{os.sep}",
    f"{os.sep}src{os.sep}jvmCommonMain{os.sep}",
)
VENDORED_SKIP_MARKERS = (
    f"{os.sep}org{os.sep}intellij{os.sep}markdown{os.sep}",
)


def rel(path: Path) -> str:
    return path.relative_to(REPO_ROOT).as_posix()


def strip_comments_keep_lines(code: str) -> str:
    """移除 // 与 /* */ 注释但保留换行符，便于保持行号一致。"""
    out: list[str] = []
    i = 0
    n = len(code)
    in_str = False
    in_raw = False
    in_char = False
    while i < n:
        ch = code[i]
        nxt = code[i + 1] if i + 1 < n else ""
        if in_raw:
            if code[i : i + 3] == '"""':
                in_raw = False
                out.append('"""')
                i += 3
            else:
                out.append("\n" if ch == "\n" else " ")
                i += 1
            continue
        if in_str:
            if ch == "\\" and i + 1 < n:
                out.append("  ")
                i += 2
                continue
            if ch == '"':
                in_str = False
                out.append('"')
            else:
                out.append("\n" if ch == "\n" else " ")
            i += 1
            continue
        if in_char:
            if ch == "\\" and i + 1 < n:
                out.append("  ")
                i += 2
                continue
            if ch == "'":
                in_char = False
                out.append("'")
            else:
                out.append("\n" if ch == "\n" else " ")
            i += 1
            continue
        if ch == "/" and nxt == "/":
            while i < n and code[i] != "\n":
                out.append(" ")
                i += 1
            continue
        if ch == "/" and nxt == "*":
            out.append("  ")
            i += 2
            depth = 1
            while i < n and depth > 0:
                if code[i : i + 2] == "/*":
                    depth += 1
                    out.append("  ")
                    i += 2
                elif code[i : i + 2] == "*/":
                    depth -= 1
                    out.append("  ")
                    i += 2
                else:
                    out.append("\n" if code[i] == "\n" else " ")
                    i += 1
            continue
        if code[i : i + 3] == '"""':
            in_raw = True
            out.append('"""')
            i += 3
            continue
        if ch == '"':
            in_str = True
            out.append('"')
            i += 1
            continue
        if ch == "'":
            in_char = True
            out.append("'")
            i += 1
            continue
        out.append(ch)
        i += 1
    return "".join(out)


def collect_prod_kt_files() -> list[tuple[Path, str, str]]:
    files: list[tuple[Path, str, str]] = []
    for root_name in SCAN_ROOTS:
        root = REPO_ROOT / root_name
        if not root.exists():
            continue
        for p in sorted(root.rglob("*.kt")):
            s = str(p)
            if not any(m in s for m in MAIN_SOURCE_MARKERS):
                continue
            if any(v in s for v in VENDORED_SKIP_MARKERS):
                continue
            raw = p.read_text(encoding="utf-8", errors="replace")
            clean = strip_comments_keep_lines(raw)
            files.append((p, raw, clean))
    return files


def find_file(files: list[tuple[Path, str, str]], suffix: str) -> tuple[Path, str, str] | None:
    norm = suffix.replace("\\", "/")
    for item in files:
        if rel(item[0]).endswith(norm):
            return item
    return None


def scan_wiring_matrix(files: list[tuple[Path, str, str]]) -> dict[str, Any]:
    """扫描核心执行入口 × 核心机制接线矩阵。"""
    entries = [
        ("主聊天自由模式", "core/agent/src/main/java/com/mine/mio/core/agent/orchestrate/ChatGenerationRunner.kt"),
        ("子代理回合", "core/agent/src/main/java/com/mine/mio/core/agent/orchestrate/SubagentTurnRunner.kt"),
        ("流程模式 (FLOW)", "core/flow/src/main/java/com/mine/mio/core/flow/execution/FlowTurnService.kt"),
        ("流程节点执行器", "core/flow/src/main/java/com/mine/mio/core/flow/execution/FlowNodeExecutor.kt"),
        ("程序化发送管线", "core/agent/src/main/java/com/mine/mio/core/agent/orchestrate/SendTurnPipeline.kt"),
        ("内部任务代理", "core/domain/src/main/java/com/mine/mio/core/domain/task/agent/TaskAgentRunner.kt"),
        ("自动化子会话", "core/automation/src/main/java/com/mine/mio/core/automation/engine/AutomationChildEngine.kt"),
        ("记忆沉淀钩子", "core/agent/src/main/java/com/mine/mio/core/agent/orchestrate/MemoryExtractionTurnHook.kt"),
        ("JS插件钩子桥", "core/plugin/src/main/java/com/mine/mio/core/plugin/PluginAgentHookBridge.kt"),
    ]
    capabilities = [
        ("pipelineRegistry", "轮次/会话注册表", r"pipelineRegistry|TurnPipelineRegistry"),
        ("agentHooks", "步/工具钩子", r"\bhooks\b|AgentHookBus|stepHookBus|registerStepHook"),
        ("toolDispatcher", "统一工具分发", r"toolDispatcher|ToolDispatcher|dispatcher"),
        ("maxSteps", "有界步数熔断", r"maxSteps\s*=|DEFAULT_MAIN_MAX_STEPS|DEFAULT_SUBAGENT_MAX_STEPS|spec\.maxSteps"),
        ("compaction", "压缩/预算", r"compactor|ToolLoopCompactor|ContextBudget|budget"),
        ("recorder", "会话事件日志", r"recorder|SessionRecorder|hookAuditSink"),
        ("runAuthority", "运行身份/授权", r"TurnIdentity|RunContext|RunAuthority|identity"),
        ("sessionHooks", "会话生命周期", r"sessionPipeline|SessionLifecycleSource|consumePendingSessionContexts"),
    ]

    rows = []
    for label, path_suffix in entries:
        found = find_file(files, path_suffix)
        if not found:
            rows.append({
                "entry": label,
                "path": path_suffix,
                "exists": False,
                "cells": {cid: {"status": "missing", "note": "文件未找到"} for cid, _, _ in capabilities},
            })
            continue
        p, raw, clean = found
        cells: dict[str, Any] = {}
        for cid, _, pat in capabilities:
            m = re.search(pat, clean)
            if not m:
                # 区分「刻意隔离/委托给主链」与「真正缺口」
                if label in ("自动化子会话", "JS插件钩子桥") and cid in ("compaction", "maxSteps"):
                    cells[cid] = {"status": "na", "note": "委托下游执行器处理"}
                elif label == "流程模式 (FLOW)" and cid in ("agentHooks", "toolDispatcher", "maxSteps", "compaction"):
                    cells[cid] = {"status": "na", "note": "委托节点 ChatGenerationRunner"}
                elif label == "流程节点执行器" and cid in ("pipelineRegistry", "agentHooks", "toolDispatcher", "compaction", "recorder", "sessionHooks"):
                    cells[cid] = {"status": "na", "note": "委托 ChatGenerationRunner / FlowTurnService"}
                elif label == "程序化发送管线" and cid in ("pipelineRegistry", "agentHooks", "toolDispatcher", "maxSteps", "recorder"):
                    cells[cid] = {"status": "na", "note": "委托 ChatGenerationRunner"}
                elif label == "内部任务代理" and cid in ("pipelineRegistry", "agentHooks", "toolDispatcher", "compaction", "recorder", "sessionHooks"):
                    cells[cid] = {"status": "na", "note": "纯领域轻量任务代理（压缩/记忆/干预）"}
                elif label == "记忆沉淀钩子" and cid in ("pipelineRegistry", "agentHooks", "compaction", "recorder", "sessionHooks"):
                    cells[cid] = {"status": "na", "note": "后台异步钩子（委托 TaskAgentRunner）"}
                elif label == "自动化子会话" and cid in ("pipelineRegistry", "agentHooks", "toolDispatcher", "compaction", "maxSteps", "recorder", "runAuthority", "sessionHooks"):
                    cells[cid] = {"status": "na", "note": "委托下游 Subagent/Kernel 管线"}
                elif label == "JS插件钩子桥" and cid in ("toolDispatcher", "recorder", "runAuthority"):
                    cells[cid] = {"status": "na", "note": "只负责桥接注册进注册表"}
                else:
                    cells[cid] = {"status": "red", "note": "源码未检出接线"}
            else:
                line_no = clean[: m.start()].count("\n") + 1
                # 检查黄色隐患（例如 Int.MAX_VALUE 或空默认）
                if cid == "maxSteps" and "Int.MAX_VALUE" in clean:
                    cells[cid] = {"status": "yellow", "note": f"L{line_no}: 存在 Int.MAX_VALUE 无界默认", "line": line_no}
                elif label == "内部任务代理" and cid == "toolDispatcher" and "tool.invoke(" in clean:
                    cells[cid] = {"status": "yellow", "note": f"L{line_no}: 部分路径直调 tool.invoke", "line": line_no}
                else:
                    cells[cid] = {"status": "green", "note": f"L{line_no}", "line": line_no}
        rows.append({"entry": label, "path": rel(p), "exists": True, "cells": cells})

    return {
        "columns": [{"id": cid, "label": clabel} for cid, clabel, _ in capabilities],
        "rows": rows,
    }


def scan_orphan_enums_and_hooks(files: list[tuple[Path, str, str]]) -> list[dict[str, Any]]:
    """扫描核心枚举常量与 Hook 方法，揪出全仓 0 引用（死代码/悬空孤岛）。"""
    findings: list[dict[str, Any]] = []
    # 收集全仓合并文本（排除定义行本身用计数判断）
    enum_targets = [
        ("SessionLifecycleSource", "core/domain/src/main/java/com/mine/mio/core/domain/lifecycle/SessionLifecycleHook.kt"),
        ("HookOutcome", "core/domain/src/main/java/com/mine/mio/core/domain/lifecycle/HookAudit.kt"),
        ("HookErrorPolicy", "core/domain/src/main/java/com/mine/mio/core/domain/lifecycle/HookErrorPolicy.kt"),
        ("RunSource", "core/model/src/main/java/com/mine/mio/core/model/RunSource.kt"),
        ("RunMode", "core/model/src/main/java/com/mine/mio/core/model/RunMode.kt"),
        ("SessionMode", "core/kernel/src/main/java/com/mine/mio/core/kernel/SessionSlot.kt"),
        ("StopReason", "core/kernel/src/main/java/com/mine/mio/core/kernel/SessionSlot.kt"),
        ("RunState", "core/kernel/src/main/java/com/mine/mio/core/kernel/KernelTypes.kt"),
        ("TurnPhase", "core/kernel/src/main/java/com/mine/mio/core/kernel/TurnMachine.kt"),
        ("SessionPermission", "core/model/src/main/java/com/mine/mio/core/model/SessionPermission.kt"),
        ("SessionEventTypes", "core/model/src/main/java/com/mine/mio/core/model/session/SessionEvent.kt"),
    ]
    # 也扫核心目录所有 enum class
    all_enum_defs: list[tuple[str, Path, int, list[str]]] = []
    seen_enum_names: set[str] = set()

    for p, raw, clean in files:
        rp = rel(p)
        if not rp.startswith(("core/agent/", "core/kernel/", "core/runtime/", "core/domain/src/main/java/com/mine/mio/core/domain/lifecycle/", "core/domain/src/main/java/com/mine/mio/core/domain/tool/", "core/model/src/main/java/com/mine/mio/core/model/")):
            continue
        for m in re.finditer(r"\benum\s+class\s+([A-Za-z0-9_]+)[^{]*\{([^}]*)\}", clean):
            ename = m.group(1)
            if ename in seen_enum_names:
                continue
            seen_enum_names.add(ename)
            body = m.group(2).split(";")[0]
            # 清理构造参数括号内容
            body_no_parens = re.sub(r"\([^)]*\)", "", body)
            members = [
                tok.strip()
                for tok in body_no_parens.split(",")
                if re.fullmatch(r"[A-Z][A-Z0-9_]+", tok.strip())
            ]
            line_no = clean[: m.start()].count("\n") + 1
            if members:
                all_enum_defs.append((ename, p, line_no, members))

    # 加上 SessionEventTypes 与 TurnEndReason object 常量（按各自 object 块精确范围）
    se_file = find_file(files, "SessionEvent.kt")
    if se_file:
        sp, _, sclean = se_file
        for obj_m in re.finditer(r"\bobject\s+(SessionEventTypes|TurnEndReason)\s*\{([^}]*)\}", sclean):
            obj_name = obj_m.group(1)
            obj_line = sclean[: obj_m.start()].count("\n") + 1
            consts = re.findall(r"const\s+val\s+([A-Z0-9_]+)\s*=", obj_m.group(2))
            if consts:
                all_enum_defs.append((obj_name, sp, obj_line, consts))

    # 统计引用次数（在非定义文件，或定义文件内枚举块以外；若全仓存在 Enum.valueOf( 动态反序列化则视为序列化协议成员）
    for ename, def_path, def_line, members in all_enum_defs:
        dynamic_value_of = any(re.search(rf"\b{re.escape(ename)}\.valueOf\s*\(", c) for _, _, c in files)
        if dynamic_value_of:
            continue
        for member in members:
            pat = re.compile(rf"\b{re.escape(ename)}\.{re.escape(member)}\b")
            # 也允许 import ...EnumName.MEMBER 后直接用 MEMBER（避免静态 import 误报）
            import_pat = re.compile(rf"import\s+[^\n]*\.{re.escape(ename)}\.{re.escape(member)}\b")
            star_pat = re.compile(rf"import\s+[^\n]*\.{re.escape(ename)}\.\*")
            bare_pat = re.compile(rf"\b{re.escape(member)}\b")
            ref_count = 0
            for p, _, clean in files:
                if pat.search(clean):
                    ref_count += len(pat.findall(clean))
                elif p != def_path and (import_pat.search(clean) or star_pat.search(clean)):
                    ref_count += len(bare_pat.findall(clean))
                elif p == def_path:
                    # 枚举定义文件内其它位置引用（排除声明那一行本身）
                    if len(bare_pat.findall(clean)) > 1:
                        ref_count += len(bare_pat.findall(clean)) - 1
            if ref_count == 0:
                # 若属于对外契约枚举且被单测覆盖，也视为活跃 API 成员
                test_hit = False
                for test_root in (REPO_ROOT / "core", REPO_ROOT / "app", REPO_ROOT / "server"):
                    if not test_root.exists():
                        continue
                    for tp in test_root.rglob("*Test*.kt"):
                        if pat.search(tp.read_text(encoding="utf-8", errors="replace")):
                            test_hit = True
                            break
                    if test_hit:
                        break
                if test_hit:
                    continue
                findings.append({
                    "category": "orphan",
                    "severity": "medium" if ename in ("SessionEventTypes", "SessionLifecycleSource", "HookOutcome", "RunSource", "SessionMode", "StopReason") else "low",
                    "title": f"悬空枚举/常量 0 引用：{ename}.{member}",
                    "file": rel(def_path),
                    "line": def_line,
                    "detail": f"全仓生产代码中未检出 {ename}.{member} 的引用点（可能是死分支、预留位或漏接线）。",
                })

    # 检查 Hook 接口方法是否有至少 1 处生产调用点
    hook_methods = [
        ("AgentHook", ["onPreStep", "onRequest", "onRequestError", "onTurnStopping", "onToolPreExecute", "onToolPostExecute", "onToolAdditionalContext", "onToolPostFailure"]),
        ("TurnLifecycleHook", ["beforeTurn", "onTurnStopping", "afterTurn", "onTurnCommitted", "onTurnCommittedAsync"]),
        ("FlowLifecycleHook", ["beforeFlow", "beforeNode", "afterNode", "afterFlow"]),
        ("SessionLifecycleHook", ["onSessionEvent"]),
    ]
    for iface, methods in hook_methods:
        for meth in methods:
            call_pat = re.compile(rf"\.{re.escape(meth)}\s*\(")
            calls = sum(len(call_pat.findall(clean)) for _, _, clean in files)
            if calls == 0:
                findings.append({
                    "category": "orphan",
                    "severity": "high",
                    "title": f"Hook 方法全局 0 调用：{iface}.{meth}",
                    "file": f"core/domain (interface {iface})",
                    "line": 1,
                    "detail": f"接口 {iface} 声明了 {meth}()，但生产源码中无任何调用点。",
                })
    return findings


def scan_discarded_returns_and_empty_payloads(files: list[tuple[Path, str, str]]) -> list[dict[str, Any]]:
    """扫描关键 Hook/压缩/转换返回值被丢弃，或完成回调传入 emptyList()。"""
    findings: list[dict[str, Any]] = []
    # 必须消费返回值的关键调用
    must_consume = [
        r"sessionPipeline\([^)]*\)\s*\??\.\s*run\s*\(",
        r"turnPipeline\??\.\s*runBeforeTurn\s*\(",
        r"turnPipeline\??\.\s*runAfterTurn\s*\(",
        r"\.evaluatePreStep\s*\(",
        r"\.evaluateToolPreExecute\s*\(",
        r"\.toolPostExecute\s*\(",
        r"\.shrinkIfNeeded\s*\(",
        r"\.clearOldToolResults\s*\(",
    ]
    combined = re.compile("|".join(must_consume))

    for p, raw, clean in files:
        lines = clean.splitlines()
        raw_lines = raw.splitlines()
        for idx, line in enumerate(lines):
            m = combined.search(line)
            if not m:
                continue
            prefix = line[: m.start()].strip()
            # 检查本行或上一行结尾是否有赋值、return、参数传值、链式调用接收
            prev = lines[idx - 1].strip() if idx > 0 else ""
            next_line = lines[idx + 1].strip() if idx + 1 < len(lines) else ""
            consumed = (
                "=" in prefix
                or prefix.startswith(("return", "val ", "var ", "if ", "when ", "->", "yield"))
                or prefix.endswith(("(", ",", "+", ":", "{", "->"))
                or prev.endswith(("=", "return", "(", ",", "->", "?:", "{"))
                or next_line.startswith("}")
                or "?.let" in line
                or ".let" in line
                or ".also" in line
                or ".forEach" in line
            )
            if not consumed:
                findings.append({
                    "category": "discarded_return",
                    "severity": "high",
                    "title": f"疑似丢弃关键返回值：{m.group(0).strip()}",
                    "file": rel(p),
                    "line": idx + 1,
                    "detail": raw_lines[idx].strip()[:180],
                })

        # 检查 onCompletedReply / TurnCommittedContext / notifyCommitted 传 emptyList()
        for idx, line in enumerate(lines):
            if re.search(r"(onCompletedReply|TurnCommittedContext|notifyCommitted)\b", line) and "emptyList()" in line:
                findings.append({
                    "category": "discarded_return",
                    "severity": "high",
                    "title": "终局/提交回调传入 emptyList()",
                    "file": rel(p),
                    "line": idx + 1,
                    "detail": raw_lines[idx].strip()[:180],
                })
    return findings


def scan_run_blocking(files: list[tuple[Path, str, str]]) -> list[dict[str, Any]]:
    """全仓扫描生产代码中的 runBlocking。"""
    findings: list[dict[str, Any]] = []
    pat = re.compile(r"\brunBlocking\s*[\(\{<]")
    for p, raw, clean in files:
        lines = clean.splitlines()
        raw_lines = raw.splitlines()
        for idx, line in enumerate(lines):
            if pat.search(line):
                rp = rel(p)
                # main() / CLI 入口的 runBlocking 降为 low，其余标 high/medium
                is_entry = rp.endswith(("Main.kt", "ServerCli.kt")) or "fun main(" in raw
                findings.append({
                    "category": "run_blocking",
                    "severity": "low" if is_entry else "medium",
                    "title": "生产代码使用 runBlocking（阻塞线程风险）",
                    "file": rp,
                    "line": idx + 1,
                    "detail": raw_lines[idx].strip()[:180],
                })
    return findings


def scan_swallowed_cancellation(files: list[tuple[Path, str, str]]) -> list[dict[str, Any]]:
    """扫描核心协程模块中 suspend 函数内直接使用 runCatching（可能吞掉 CancellationException）。"""
    findings: list[dict[str, Any]] = []
    target_prefixes = ("core/agent/", "core/kernel/", "core/runtime/", "core/flow/", "core/tools/", "core/plugin/", "core/automation/", "core/workenv/")
    for p, raw, clean in files:
        rp = rel(p)
        if not rp.startswith(target_prefixes):
            continue
        lines = clean.splitlines()
        raw_lines = raw.splitlines()
        # 粗粒度定位 suspend fun 块范围
        in_suspend = False
        brace_depth = 0
        suspend_start_depth = 0
        for idx, line in enumerate(lines):
            if not in_suspend and re.search(r"\bsuspend\s+fun\b", line):
                in_suspend = True
                suspend_start_depth = brace_depth
            opens = line.count("{")
            closes = line.count("}")
            if in_suspend and re.search(r"\brunCatching\s*\{", line):
                # 检查随后 4 行内是否显式重抛 CancellationException
                window = "\n".join(lines[idx : min(len(lines), idx + 6)])
                if "CancellationException" not in window:
                    findings.append({
                        "category": "swallow_cancel",
                        "severity": "medium",
                        "title": "suspend 函数内 runCatching 未见 CancellationException 放行",
                        "file": rp,
                        "line": idx + 1,
                        "detail": raw_lines[idx].strip()[:180],
                    })
            brace_depth += opens - closes
            if in_suspend and brace_depth <= suspend_start_depth and (opens > 0 or closes > 0):
                in_suspend = False
    return findings


def scan_unbounded_and_dangerous_defaults(files: list[tuple[Path, str, str]]) -> list[dict[str, Any]]:
    """扫描核心循环中的 Int.MAX_VALUE 步数上限与无防线默认构造。"""
    findings: list[dict[str, Any]] = []
    target_prefixes = ("core/agent/", "core/kernel/", "core/runtime/", "core/flow/", "core/domain/", "core/tools/", "core/assembly/")
    for p, raw, clean in files:
        rp = rel(p)
        if not rp.startswith(target_prefixes):
            continue
        lines = clean.splitlines()
        raw_lines = raw.splitlines()
        for idx, line in enumerate(lines):
            if re.search(r"maxSteps\s*[:=].*Int\.MAX_VALUE", line):
                findings.append({
                    "category": "unbounded",
                    "severity": "critical",
                    "title": "maxSteps 默认设为 Int.MAX_VALUE（步数熔断失效）",
                    "file": rp,
                    "line": idx + 1,
                    "detail": raw_lines[idx].strip()[:180],
                })
            # 生产中裸调 tool.invoke（绕过 ToolDispatcher 权限/钩子/落盘）
            if re.search(r"\.invoke\s*\([^)]*ToolCallContext|\btool\.invoke\s*\(", line) and not rp.endswith("ToolDispatcherImpl.kt"):
                findings.append({
                    "category": "unbounded",
                    "severity": "high",
                    "title": "绕过 ToolDispatcher 直接调用 tool.invoke",
                    "file": rp,
                    "line": idx + 1,
                    "detail": raw_lines[idx].strip()[:180],
                })
    return findings


def scan_session_events(files: list[tuple[Path, str, str]]) -> list[dict[str, Any]]:
    """收集全仓发射的所有 session-log 事件类型供回放器参考。"""
    events: dict[str, list[str]] = {}
    pat_custom = re.compile(r'(?:recorder\.custom|trace\.event|sessionRecorder\.custom)\s*\([^"\n]*"([^"]+)"')
    pat_const = re.compile(r'SessionEventTypes\.([A-Z0-9_]+)')
    for p, _, clean in files:
        rp = rel(p)
        for m in pat_custom.finditer(clean):
            ev = m.group(1)
            line_no = clean[: m.start()].count("\n") + 1
            events.setdefault(ev, []).append(f"{rp}:{line_no}")
        for m in pat_const.finditer(clean):
            ev = f"SessionEventTypes.{m.group(1)}"
            line_no = clean[: m.start()].count("\n") + 1
            events.setdefault(ev, []).append(f"{rp}:{line_no}")
    return [{"event": k, "sites": v} for k, v in sorted(events.items())]


def main() -> int:
    files = collect_prod_kt_files()
    matrix = scan_wiring_matrix(files)
    findings: list[dict[str, Any]] = []
    findings += scan_orphan_enums_and_hooks(files)
    findings += scan_discarded_returns_and_empty_payloads(files)
    findings += scan_run_blocking(files)
    findings += scan_swallowed_cancellation(files)
    findings += scan_unbounded_and_dangerous_defaults(files)

    sev_rank = {"critical": 0, "high": 1, "medium": 2, "low": 3}
    findings.sort(key=lambda x: (sev_rank.get(x["severity"], 9), x["category"], x["file"], x["line"]))

    events = scan_session_events(files)
    counts_by_sev = {k: sum(1 for f in findings if f["severity"] == k) for k in ("critical", "high", "medium", "low")}
    counts_by_cat: dict[str, int] = {}
    for f in findings:
        counts_by_cat[f["category"]] = counts_by_cat.get(f["category"], 0) + 1

    report = {
        "generatedAt": datetime.now(timezone.utc).astimezone().isoformat(timespec="seconds"),
        "repoRoot": str(REPO_ROOT),
        "scannedFiles": len(files),
        "summary": {
            "totalFindings": len(findings),
            "bySeverity": counts_by_sev,
            "byCategory": counts_by_cat,
            "eventTypesCount": len(events),
        },
        "wiringMatrix": matrix,
        "findings": findings,
        "sessionEvents": events,
    }

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    REPORT_JSON_PATH.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")

    if TEMPLATE_PATH.exists():
        template = TEMPLATE_PATH.read_text(encoding="utf-8")
        # 安全转义 </script> 防破坏内联 JSON
        safe_json = json.dumps(report, ensure_ascii=False).replace("</", "<\\/")
        html = template.replace("__MIO_STATIC_REPORT_JSON__", safe_json)
        REPORT_HTML_PATH.write_text(html, encoding="utf-8")

    print(f"Scanned {len(files)} production Kotlin files across {', '.join(SCAN_ROOTS)}")
    print(f"Findings: total={len(findings)} | critical={counts_by_sev['critical']} high={counts_by_sev['high']} medium={counts_by_sev['medium']} low={counts_by_sev['low']}")
    print(f"By category: {json.dumps(counts_by_cat, ensure_ascii=False)}")
    print(f"JSON report: {REPORT_JSON_PATH}")
    print(f"HTML workbench: {REPORT_HTML_PATH}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
