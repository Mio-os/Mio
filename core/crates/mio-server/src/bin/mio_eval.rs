//! `mio-eval`：离线会话轨迹评测、回放用例导出与 CI 回归门禁 CLI。
//!
//! 用法：
//! - `mio-eval summary --data-dir <dir> [--session <id>] [--json]`
//! - `mio-eval export --data-dir <dir> --session <id> [--out <file.json>]`
//! - `mio-eval check --data-dir <dir> [--min-tool-success <0..1>] [--max-doom-loops <n>] [--max-turn-failures <n>]`

use mio_session::eval::{
    check_thresholds, evaluate_data_dir, export_session_case, EvalThresholds,
};
use std::path::PathBuf;
use std::process::ExitCode;

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().skip(1).collect();
    if args.is_empty() || matches!(args[0].as_str(), "-h" | "--help" | "help") {
        print_usage();
        return ExitCode::SUCCESS;
    }

    let cmd = args[0].as_str();
    let rest = &args[1..];
    let data_dir = flag_value(rest, "--data-dir")
        .map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from("."));
    let session = flag_value(rest, "--session");
    let as_json = rest.iter().any(|a| a == "--json");

    match cmd {
        "summary" => match evaluate_data_dir(&data_dir, session.as_deref()) {
            Ok(summary) => {
                if as_json {
                    println!(
                        "{}",
                        serde_json::to_string_pretty(&summary).unwrap_or_else(|_| "{}".into())
                    );
                } else {
                    println!("Mio Offline Eval Summary ({})", data_dir.display());
                    println!("  Sessions           : {}", summary.sessions_scanned);
                    println!("  Events             : {}", summary.events_scanned);
                    println!(
                        "  Turns              : started={} completed={} doom_loop={} failed={}",
                        summary.turns_started,
                        summary.turns_completed,
                        summary.turns_doom_loop_tripped,
                        summary.turns_failed
                    );
                    println!(
                        "  Tools              : total={} ok={} err={} rate={:.1}% avg={:.1}ms",
                        summary.total_tool_calls,
                        summary.tool_successes,
                        summary.tool_failures,
                        summary.tool_success_rate * 100.0,
                        summary.avg_tool_duration_ms
                    );
                    println!(
                        "  Guardrails         : doom_nudges={} doom_breaks={} checkpoints={}",
                        summary.doom_loop_nudges,
                        summary.doom_loop_breaks,
                        summary.checkpoints_captured
                    );
                }
                ExitCode::SUCCESS
            }
            Err(e) => {
                eprintln!("mio-eval summary failed: {e}");
                ExitCode::FAILURE
            }
        },
        "export" => {
            let Some(sid) = session else {
                eprintln!("mio-eval export requires --session <id>");
                return ExitCode::FAILURE;
            };
            match export_session_case(&data_dir, &sid) {
                Ok(case) => {
                    let body = serde_json::to_string_pretty(&case).unwrap_or_else(|_| "{}".into());
                    if let Some(out_path) = flag_value(rest, "--out") {
                        if let Err(e) = std::fs::write(&out_path, body) {
                            eprintln!("failed to write {out_path}: {e}");
                            return ExitCode::FAILURE;
                        }
                        println!("Exported {} events to {out_path}", case.event_count);
                    } else {
                        println!("{body}");
                    }
                    ExitCode::SUCCESS
                }
                Err(e) => {
                    eprintln!("mio-eval export failed: {e}");
                    ExitCode::FAILURE
                }
            }
        }
        "check" => {
            let th = EvalThresholds {
                min_tool_success_rate: flag_value(rest, "--min-tool-success")
                    .and_then(|s| s.parse::<f64>().ok()),
                max_doom_loop_breaks: flag_value(rest, "--max-doom-loops")
                    .and_then(|s| s.parse::<usize>().ok()),
                max_turn_failures: flag_value(rest, "--max-turn-failures")
                    .and_then(|s| s.parse::<usize>().ok()),
            };
            match evaluate_data_dir(&data_dir, session.as_deref()) {
                Ok(summary) => {
                    let violations = check_thresholds(&summary, &th);
                    if violations.is_empty() {
                        println!(
                            "PASS: {} sessions, tool_rate={:.1}%, doom_breaks={}",
                            summary.sessions_scanned,
                            summary.tool_success_rate * 100.0,
                            summary.doom_loop_breaks
                        );
                        ExitCode::SUCCESS
                    } else {
                        for v in &violations {
                            eprintln!("FAIL: {v}");
                        }
                        ExitCode::FAILURE
                    }
                }
                Err(e) => {
                    eprintln!("mio-eval check failed: {e}");
                    ExitCode::FAILURE
                }
            }
        }
        other => {
            eprintln!("Unknown subcommand: {other}");
            print_usage();
            ExitCode::FAILURE
        }
    }
}

fn flag_value(args: &[String], flag: &str) -> Option<String> {
    args.windows(2)
        .find(|w| w[0] == flag)
        .map(|w| w[1].clone())
}

fn print_usage() {
    println!("mio-eval - Mio offline trace replay & evaluation CLI");
    println!("  summary --data-dir <dir> [--session <id>] [--json]");
    println!("  export  --data-dir <dir> --session <id> [--out <file.json>]");
    println!("  check   --data-dir <dir> [--min-tool-success <0..1>] [--max-doom-loops <n>] [--max-turn-failures <n>]");
}
