//! 补丁文本解析与内存演算器（自 `patch_git.rs` 拆出守行数门禁）：
//! 同时支持标准 Unified Diff（`---`/`+++`/`@@`）与 Codex `*** Begin Patch` 格式，
//! 并按「精确 → 去行尾空白 → 去首尾空白」三级阶梯定位 hunk。

#[derive(Debug, Clone)]
pub(crate) struct FilePatch {
    pub old_path: Option<String>,
    pub new_path: Option<String>,
    pub hunks: Vec<Hunk>,
}

#[derive(Debug, Clone)]
pub(crate) struct Hunk {
    pub old_start: usize,
    pub lines: Vec<DiffLine>,
}

#[derive(Debug, Clone)]
pub(crate) enum DiffLine {
    Context(String),
    Remove(String),
    Add(String),
}

pub(crate) fn parse_any_patch(raw: &str) -> Result<Vec<FilePatch>, String> {
    if raw.lines().any(|l| l.trim() == "*** Begin Patch") {
        parse_codex_patch(raw)
    } else {
        parse_unified_diff(raw)
    }
}

fn parse_codex_patch(raw: &str) -> Result<Vec<FilePatch>, String> {
    let lines: Vec<&str> = raw.lines().collect();
    let mut i = 0;
    while i < lines.len() && lines[i].trim() != "*** Begin Patch" {
        i += 1;
    }
    if i >= lines.len() {
        return Ok(Vec::new());
    }
    i += 1;
    let mut patches = Vec::new();
    while i < lines.len() {
        let line = lines[i].trim_end();
        if line.trim() == "*** End Patch" {
            break;
        }
        if let Some(path) = line.strip_prefix("*** Add File: ") {
            let dst = path.trim().to_string();
            i += 1;
            let mut hunk_lines = Vec::new();
            while i < lines.len() && !lines[i].starts_with("*** ") {
                if let Some(rest) = lines[i].strip_prefix('+') {
                    hunk_lines.push(DiffLine::Add(rest.to_string()));
                }
                i += 1;
            }
            patches.push(FilePatch {
                old_path: None,
                new_path: Some(dst),
                hunks: vec![Hunk {
                    old_start: 0,
                    lines: hunk_lines,
                }],
            });
        } else if let Some(path) = line.strip_prefix("*** Delete File: ") {
            patches.push(FilePatch {
                old_path: Some(path.trim().to_string()),
                new_path: None,
                hunks: Vec::new(),
            });
            i += 1;
        } else if let Some(path) = line.strip_prefix("*** Update File: ") {
            let src = path.trim().to_string();
            let mut dst = src.clone();
            i += 1;
            if i < lines.len() {
                if let Some(mv) = lines[i].trim_end().strip_prefix("*** Move to: ") {
                    dst = mv.trim().to_string();
                    i += 1;
                }
            }
            let mut hunks = Vec::new();
            while i < lines.len() && !lines[i].starts_with("*** ") {
                if lines[i].starts_with("@@") {
                    i += 1;
                }
                let mut hunk_lines = Vec::new();
                while i < lines.len() && !lines[i].starts_with("@@") && !lines[i].starts_with("*** ")
                {
                    let hl = lines[i];
                    if let Some(rest) = hl.strip_prefix('+') {
                        hunk_lines.push(DiffLine::Add(rest.to_string()));
                    } else if let Some(rest) = hl.strip_prefix('-') {
                        hunk_lines.push(DiffLine::Remove(rest.to_string()));
                    } else if let Some(rest) = hl.strip_prefix(' ') {
                        hunk_lines.push(DiffLine::Context(rest.to_string()));
                    }
                    i += 1;
                }
                if !hunk_lines.is_empty() {
                    hunks.push(Hunk {
                        old_start: 0,
                        lines: hunk_lines,
                    });
                }
            }
            patches.push(FilePatch {
                old_path: Some(src),
                new_path: Some(dst),
                hunks,
            });
        } else {
            i += 1;
        }
    }
    Ok(patches)
}

fn clean_diff_path(raw: &str) -> Option<String> {
    let token = raw.split('\t').next().unwrap_or(raw).trim();
    if token.is_empty() || token == "/dev/null" {
        return None;
    }
    let stripped = token
        .strip_prefix("a/")
        .or_else(|| token.strip_prefix("b/"))
        .unwrap_or(token);
    Some(stripped.to_string())
}

fn parse_unified_diff(raw: &str) -> Result<Vec<FilePatch>, String> {
    let lines: Vec<&str> = raw.lines().collect();
    let mut i = 0;
    let mut patches = Vec::new();

    while i < lines.len() {
        let line = lines[i];
        if let Some(old_raw) = line.strip_prefix("--- ") {
            if i + 1 >= lines.len() {
                break;
            }
            let Some(new_raw) = lines[i + 1].strip_prefix("+++ ") else {
                i += 1;
                continue;
            };
            let old_path = clean_diff_path(old_raw);
            let new_path = clean_diff_path(new_raw);
            i += 2;
            let mut hunks = Vec::new();
            while i < lines.len() {
                let cur = lines[i];
                let is_next_file_header = cur.starts_with("--- ")
                    && lines.get(i + 1).is_some_and(|n| n.starts_with("+++ "));
                if is_next_file_header || cur.starts_with("diff --git ") {
                    break;
                }
                if cur.starts_with("@@ ") {
                    let old_start = parse_hunk_old_start(cur)?;
                    i += 1;
                    let mut hunk_lines = Vec::new();
                    while i < lines.len() {
                        let hl = lines[i];
                        let is_file_header = hl.starts_with("--- ")
                            && lines.get(i + 1).is_some_and(|n| n.starts_with("+++ "));
                        if hl.starts_with("@@ ") || is_file_header || hl.starts_with("diff --git ")
                        {
                            break;
                        }
                        if let Some(rest) = hl.strip_prefix('+') {
                            hunk_lines.push(DiffLine::Add(rest.to_string()));
                        } else if let Some(rest) = hl.strip_prefix('-') {
                            hunk_lines.push(DiffLine::Remove(rest.to_string()));
                        } else if let Some(rest) = hl.strip_prefix(' ') {
                            hunk_lines.push(DiffLine::Context(rest.to_string()));
                        } else if hl == "\\ No newline at end of file" {
                            // ignore marker
                        } else {
                            hunk_lines.push(DiffLine::Context(hl.to_string()));
                        }
                        i += 1;
                    }
                    hunks.push(Hunk {
                        old_start,
                        lines: hunk_lines,
                    });
                } else {
                    i += 1;
                }
            }
            if !hunks.is_empty() {
                patches.push(FilePatch {
                    old_path,
                    new_path,
                    hunks,
                });
            }
        } else {
            i += 1;
        }
    }
    Ok(patches)
}

fn parse_hunk_old_start(header: &str) -> Result<usize, String> {
    let after = header
        .strip_prefix("@@ -")
        .ok_or_else(|| format!("非法 hunk 头：{header}"))?;
    let num_part = after.split([',', ' ']).next().unwrap_or("");
    num_part
        .parse::<usize>()
        .map_err(|_| format!("无法解析 hunk 起始行号：{header}"))
}

pub(crate) fn apply_hunks(original: &str, hunks: &[Hunk], file_label: &str) -> Result<String, String> {
    let had_trailing_nl = original.ends_with('\n');
    let mut src: Vec<String> = if original.is_empty() {
        Vec::new()
    } else {
        original.lines().map(ToOwned::to_owned).collect()
    };

    let mut offset: isize = 0;
    for hunk in hunks {
        let expected: Vec<&str> = hunk
            .lines
            .iter()
            .filter_map(|dl| match dl {
                DiffLine::Context(s) | DiffLine::Remove(s) => Some(s.as_str()),
                DiffLine::Add(_) => None,
            })
            .collect();

        let base_idx = if hunk.old_start == 0 {
            0
        } else {
            hunk.old_start.saturating_sub(1).saturating_add_signed(offset)
        };

        let match_pos = if expected.is_empty() {
            base_idx.min(src.len())
        } else if hunk.old_start > 0 && matches_at(&src, base_idx, &expected, MatchTier::Exact) {
            base_idx
        } else if hunk.old_start > 0 {
            find_nearby_match(&src, base_idx, &expected, 20)
                .or_else(|| find_unique_match(&src, &expected))
                .ok_or_else(|| {
                    format!(
                        "文件 {file_label} 在第 {} 行附近上下文不匹配，已拒绝整批补丁。",
                        hunk.old_start
                    )
                })?
        } else {
            find_unique_match(&src, &expected).ok_or_else(|| {
                format!("文件 {file_label} 未找到唯一匹配的补丁上下文，已拒绝整批补丁。")
            })?
        };

        let replacement: Vec<String> = hunk
            .lines
            .iter()
            .filter_map(|dl| match dl {
                DiffLine::Context(s) | DiffLine::Add(s) => Some(s.clone()),
                DiffLine::Remove(_) => None,
            })
            .collect();

        let removed_len = expected.len();
        let added_len = replacement.len();
        src.splice(match_pos..match_pos + removed_len, replacement);
        offset += added_len as isize - removed_len as isize;
    }

    let mut out = src.join("\n");
    if !out.is_empty() && (had_trailing_nl || original.is_empty()) {
        out.push('\n');
    }
    Ok(out)
}

#[derive(Clone, Copy)]
enum MatchTier {
    Exact,
    TrimEnd,
    Trim,
}

fn line_eq(a: &str, b: &str, tier: MatchTier) -> bool {
    match tier {
        MatchTier::Exact => a == b,
        MatchTier::TrimEnd => a.trim_end() == b.trim_end(),
        MatchTier::Trim => a.trim() == b.trim(),
    }
}

fn matches_at(src: &[String], start: usize, expected: &[&str], tier: MatchTier) -> bool {
    if start + expected.len() > src.len() {
        return false;
    }
    src[start..start + expected.len()]
        .iter()
        .zip(expected.iter())
        .all(|(a, b)| line_eq(a, b, tier))
}

fn find_nearby_match(
    src: &[String],
    hint: usize,
    expected: &[&str],
    radius: usize,
) -> Option<usize> {
    let low = hint.saturating_sub(radius);
    let high = hint
        .saturating_add(radius)
        .min(src.len().saturating_sub(expected.len()));
    for tier in [MatchTier::Exact, MatchTier::TrimEnd, MatchTier::Trim] {
        if matches_at(src, hint, expected, tier) {
            return Some(hint);
        }
        for delta in 1..=radius {
            if let Some(p) = hint.checked_sub(delta) {
                if p >= low && matches_at(src, p, expected, tier) {
                    return Some(p);
                }
            }
            let p2 = hint + delta;
            if p2 <= high && matches_at(src, p2, expected, tier) {
                return Some(p2);
            }
        }
    }
    None
}

fn find_unique_match(src: &[String], expected: &[&str]) -> Option<usize> {
    if expected.is_empty() || expected.len() > src.len() {
        return None;
    }
    let last = src.len() - expected.len();
    for tier in [MatchTier::Exact, MatchTier::TrimEnd, MatchTier::Trim] {
        let mut hits = Vec::new();
        for pos in 0..=last {
            if matches_at(src, pos, expected, tier) {
                hits.push(pos);
                if hits.len() > 1 {
                    break;
                }
            }
        }
        if hits.len() == 1 {
            return Some(hits[0]);
        }
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn unified_diff_removing_sql_comment_starting_with_double_dash_does_not_truncate_hunk() {
        let original = "SELECT 1;\n-- old comment\nSELECT 2;\n";
        let diff = "--- a/query.sql\n+++ b/query.sql\n@@ -1,3 +1,3 @@\n SELECT 1;\n--- old comment\n+-- new comment\n SELECT 2;\n";
        let patches = parse_any_patch(diff).expect("parse unified diff");
        assert_eq!(patches.len(), 1);
        assert_eq!(patches[0].hunks.len(), 1);
        let applied = apply_hunks(original, &patches[0].hunks, "query.sql").expect("apply hunk");
        assert_eq!(applied, "SELECT 1;\n-- new comment\nSELECT 2;\n");
    }
}
