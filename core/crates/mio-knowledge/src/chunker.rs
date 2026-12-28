//! 面向中英文混合文档的 Token 估算 + Markdown 标题上下文切块器，兼顾 FTS5 CJK 二元组分词与零分配余弦相似度。

pub const DEFAULT_CHUNK_CHARS: usize = 600;
pub const DEFAULT_CHUNK_OVERLAP: usize = 80;
/// Contextual Retrieval 零成本上下文切块目标（~350 估算 Token，重叠 ~50 Token）。
pub const TARGET_CHUNK_TOKENS: usize = 350;
pub const OVERLAP_CHUNK_TOKENS: usize = 50;

/// 粗略 Token 估算（CJK 字符 ≈ 1 token，连续 ASCII 字母数字按 ceil(len/4) 估算，其余可见字符按 1 计）。
pub fn estimate_tokens(text: &str) -> usize {
    let mut tokens = 0usize;
    let mut ascii_run = 0usize;
    for ch in text.chars() {
        if ch.is_ascii_alphanumeric() || ch == '_' {
            ascii_run += 1;
        } else {
            if ascii_run > 0 {
                tokens += ascii_run.div_ceil(4);
                ascii_run = 0;
            }
            if is_cjk(ch) || !ch.is_whitespace() {
                tokens += 1;
            }
        }
    }
    if ascii_run > 0 {
        tokens += ascii_run.div_ceil(4);
    }
    tokens
}

/// 语义上下文切块：按 Markdown `#` / `##` / `###` 标题分段并维护标题栈（跳过代码块围栏），
/// 将每段按 ~350 估算 Token（重叠 ~50 Token）切块，并为每块注入 `[文档名 > H1 > H2]` 上下文头。
pub fn chunk_document(doc_name: &str, text: &str) -> Vec<String> {
    let trimmed = text.trim();
    if trimmed.is_empty() {
        return Vec::new();
    }
    let clean_name = doc_name.trim();
    let sections = split_markdown_sections(trimmed);
    let mut chunks = Vec::new();
    for (headings, body) in sections {
        let body = body.trim();
        if body.is_empty() {
            continue;
        }
        let prefix = format_context_header(clean_name, &headings);
        let prefix_tokens = estimate_tokens(&prefix);
        let body_budget = TARGET_CHUNK_TOKENS.saturating_sub(prefix_tokens).max(160);
        let sub_chunks = chunk_by_tokens(body, body_budget, OVERLAP_CHUNK_TOKENS);
        for sc in sub_chunks {
            if prefix.is_empty() {
                chunks.push(sc);
            } else {
                chunks.push(format!("{prefix}\n{sc}"));
            }
        }
    }
    chunks
}

fn format_context_header(doc_name: &str, headings: &[String]) -> String {
    let mut parts: Vec<&str> = Vec::new();
    if !doc_name.is_empty() {
        parts.push(doc_name);
    }
    for h in headings {
        if !h.is_empty() {
            parts.push(h.as_str());
        }
    }
    if parts.is_empty() {
        String::new()
    } else {
        format!("[{}]", parts.join(" > "))
    }
}

fn split_markdown_sections(text: &str) -> Vec<(Vec<String>, String)> {
    let mut sections: Vec<(Vec<String>, String)> = Vec::new();
    let mut stack: Vec<(usize, String)> = Vec::new();
    let mut cur_buf = String::new();
    let mut in_fence = false;
    let mut fence_char = '`';

    for line in text.lines() {
        let stripped = line.trim_start();
        if !in_fence {
            if stripped.starts_with("```") {
                in_fence = true;
                fence_char = '`';
            } else if stripped.starts_with("~~~") {
                in_fence = true;
                fence_char = '~';
            } else if let Some((level, title)) = parse_md_heading(stripped) {
                if !cur_buf.trim().is_empty() {
                    let h = stack.iter().map(|(_, t)| t.clone()).collect();
                    sections.push((h, std::mem::take(&mut cur_buf)));
                }
                while let Some((top_lvl, _)) = stack.last() {
                    if *top_lvl >= level {
                        stack.pop();
                    } else {
                        break;
                    }
                }
                stack.push((level, title));
                continue;
            }
        } else if (fence_char == '`' && stripped.starts_with("```"))
            || (fence_char == '~' && stripped.starts_with("~~~"))
        {
            in_fence = false;
        }
        if !cur_buf.is_empty() {
            cur_buf.push('\n');
        }
        cur_buf.push_str(line);
    }
    if !cur_buf.trim().is_empty() {
        let h = stack.iter().map(|(_, t)| t.clone()).collect();
        sections.push((h, cur_buf));
    } else if sections.is_empty() && !stack.is_empty() {
        // 仅含标题行时也保留一条摘要块，避免整篇文档被切成 0 块
        let joined = stack
            .iter()
            .map(|(_, t)| t.as_str())
            .collect::<Vec<_>>()
            .join(" / ");
        sections.push((Vec::new(), joined));
    }
    sections
}

fn parse_md_heading(stripped: &str) -> Option<(usize, String)> {
    let hashes = stripped.bytes().take_while(|&b| b == b'#').count();
    if !(1..=3).contains(&hashes) {
        return None;
    }
    let after = &stripped[hashes..];
    if !after.starts_with(' ') && !after.starts_with('\t') {
        return None;
    }
    let title = after.trim().trim_end_matches('#').trim();
    if title.is_empty() {
        return None;
    }
    Some((hashes, title.to_string()))
}

fn chunk_by_tokens(text: &str, target_tokens: usize, overlap_tokens: usize) -> Vec<String> {
    let trimmed = text.trim();
    if trimmed.is_empty() {
        return Vec::new();
    }
    let target = target_tokens.max(64);
    let overlap = overlap_tokens.min(target / 2);
    if estimate_tokens(trimmed) <= target {
        return vec![trimmed.to_string()];
    }
    let chars: Vec<char> = trimmed.chars().collect();
    let mut chunks = Vec::new();
    let mut start = 0usize;

    while start < chars.len() {
        let max_end = advance_by_tokens(&chars, start, target);
        let end = if max_end >= chars.len() {
            chars.len()
        } else {
            find_split_boundary(&chars, start, max_end)
        };
        let slice: String = chars[start..end].iter().collect();
        let cleaned = slice.trim();
        if !cleaned.is_empty() {
            chunks.push(cleaned.to_string());
        }
        if end >= chars.len() {
            break;
        }
        let next_start = rewind_by_tokens(&chars, start, end, overlap);
        start = if next_start <= start { end } else { next_start };
    }
    chunks
}

fn advance_by_tokens(chars: &[char], start: usize, budget: usize) -> usize {
    let mut tokens = 0usize;
    let mut ascii_run = 0usize;
    let mut idx = start;
    while idx < chars.len() {
        let ch = chars[idx];
        if ch.is_ascii_alphanumeric() || ch == '_' {
            ascii_run += 1;
            if ascii_run % 4 == 1 {
                tokens += 1;
            }
        } else {
            ascii_run = 0;
            if is_cjk(ch) || !ch.is_whitespace() {
                tokens += 1;
            }
        }
        idx += 1;
        if tokens >= budget {
            break;
        }
    }
    idx
}

fn rewind_by_tokens(chars: &[char], floor: usize, end: usize, overlap: usize) -> usize {
    if overlap == 0 || end <= floor {
        return end;
    }
    let mut tokens = 0usize;
    let mut ascii_run = 0usize;
    let mut idx = end;
    while idx > floor {
        idx -= 1;
        let ch = chars[idx];
        if ch.is_ascii_alphanumeric() || ch == '_' {
            ascii_run += 1;
            if ascii_run % 4 == 1 {
                tokens += 1;
            }
        } else {
            ascii_run = 0;
            if is_cjk(ch) || !ch.is_whitespace() {
                tokens += 1;
            }
        }
        if tokens >= overlap {
            break;
        }
    }
    idx
}

/// 将原文按段落/换行/中英文句末切分为语义完整的文本块（按字符窗口，兼容旧调用方）。
pub fn chunk_text(text: &str, target_chars: usize, overlap_chars: usize) -> Vec<String> {
    let trimmed = text.trim();
    if trimmed.is_empty() {
        return Vec::new();
    }
    let target = target_chars.max(80);
    let overlap = overlap_chars.min(target / 2);

    let chars: Vec<char> = trimmed.chars().collect();
    if chars.len() <= target {
        return vec![trimmed.to_string()];
    }

    let mut chunks = Vec::new();
    let mut start = 0usize;

    while start < chars.len() {
        let max_end = (start + target).min(chars.len());
        let end = if max_end == chars.len() {
            max_end
        } else {
            find_split_boundary(&chars, start, max_end)
        };
        let slice: String = chars[start..end].iter().collect();
        let cleaned = slice.trim();
        if !cleaned.is_empty() {
            chunks.push(cleaned.to_string());
        }
        if end >= chars.len() {
            break;
        }
        let next_start = end.saturating_sub(overlap);
        start = if next_start <= start { end } else { next_start };
    }
    chunks
}

fn find_split_boundary(chars: &[char], start: usize, max_end: usize) -> usize {
    let min_pos = start + (max_end - start) / 2;

    // 1. 优先寻找段落空行 (\n\n)
    for i in (min_pos + 1..max_end).rev() {
        if chars[i] == '\n' && chars[i - 1] == '\n' {
            return i + 1;
        }
    }
    // 2. 次优寻找单换行 (\n)
    for i in (min_pos..max_end).rev() {
        if chars[i] == '\n' {
            return i + 1;
        }
    }
    // 3. 再次寻找中英文句末标点
    for i in (min_pos..max_end).rev() {
        if matches!(chars[i], '。' | '！' | '？' | '.' | '!' | '?' | ';' | '；') {
            return i + 1;
        }
    }
    // 4. 最后回落空格
    for i in (min_pos..max_end).rev() {
        if chars[i].is_whitespace() {
            return i + 1;
        }
    }
    max_end
}

/// 索引期 FTS5 分词：英文/数字保持小写词元，连续 CJK 展开为单字 + 二元组，兼顾单字与短语检索。
pub fn tokenize_for_fts(text: &str) -> String {
    tokenize_internal(text, true)
}

/// 查询期 FTS5 分词：连续 CJK 长度 ≥ 2 时仅保留二元组（消除单字噪音泛滥），单字查询仍保留单字。
pub fn tokenize_for_fts_query(text: &str) -> String {
    tokenize_internal(text, false)
}

const MAX_FTS_QUERY_TERMS: usize = 64;

fn tokenize_internal(text: &str, emit_cjk_unigrams_for_runs: bool) -> String {
    let mut tokens: Vec<String> = Vec::new();
    let mut word_buf = String::new();
    let mut cjk_run: Vec<char> = Vec::new();

    let flush_word = |buf: &mut String, out: &mut Vec<String>| {
        if !buf.is_empty() {
            out.push(std::mem::take(buf));
        }
    };
    let flush_cjk = |run: &mut Vec<char>, out: &mut Vec<String>| {
        if run.is_empty() {
            return;
        }
        if run.len() == 1 || emit_cjk_unigrams_for_runs {
            for &c in run.iter() {
                out.push(c.to_string());
            }
        }
        if run.len() >= 2 {
            for win in run.windows(2) {
                let mut bg = String::with_capacity(6);
                bg.push(win[0]);
                bg.push(win[1]);
                out.push(bg);
            }
        }
        run.clear();
    };

    for ch in text.chars() {
        if is_cjk(ch) {
            flush_word(&mut word_buf, &mut tokens);
            cjk_run.push(ch);
        } else if ch.is_alphanumeric() || ch == '_' {
            flush_cjk(&mut cjk_run, &mut tokens);
            for lc in ch.to_lowercase() {
                word_buf.push(lc);
            }
        } else {
            flush_word(&mut word_buf, &mut tokens);
            flush_cjk(&mut cjk_run, &mut tokens);
        }
    }
    flush_word(&mut word_buf, &mut tokens);
    flush_cjk(&mut cjk_run, &mut tokens);

    tokens.join(" ")
}

/// 将查询语句构造为安全的 FTS5 OR MATCH 表达式（使用查询期二元组分词防中文单字噪音泛滥，封顶 64 个去重词项）。
pub fn build_fts_query(raw_query: &str) -> Option<String> {
    let tokenized = tokenize_for_fts_query(raw_query);
    let mut seen = std::collections::HashSet::new();
    let mut parts: Vec<String> = Vec::new();
    for t in tokenized.split_whitespace().filter(|t| !t.is_empty()) {
        let clean = t.replace('"', "");
        if !clean.is_empty() && seen.insert(clean.clone()) {
            parts.push(format!("\"{clean}\""));
            if parts.len() >= MAX_FTS_QUERY_TERMS {
                break;
            }
        }
    }
    if parts.is_empty() {
        None
    } else {
        Some(parts.join(" OR "))
    }
}

fn is_cjk(ch: char) -> bool {
    matches!(
        ch as u32,
        0x3400..=0x4DBF
            | 0x4E00..=0x9FFF
            | 0xF900..=0xFAFF
            | 0x3040..=0x30FF
            | 0xAC00..=0xD7AF
    )
}

/// 将 `f32` 向量按小端 4 字节编码为 SQLite BLOB（与 Kotlin `EmbeddingCodec` 字节级兼容）。
pub fn encode_embedding(vec: &[f32]) -> Vec<u8> {
    let mut out = Vec::with_capacity(vec.len() * 4);
    for &v in vec {
        out.extend_from_slice(&v.to_le_bytes());
    }
    out
}

/// 从小端 4 字节 BLOB 解码 `f32` 向量。
pub fn decode_embedding(bytes: &[u8]) -> Option<Vec<f32>> {
    if bytes.is_empty() || !bytes.len().is_multiple_of(4) {
        return None;
    }
    let mut out = Vec::with_capacity(bytes.len() / 4);
    for chunk in bytes.as_chunks::<4>().0 {
        out.push(f32::from_le_bytes(*chunk));
    }
    Some(out)
}

/// 余弦相似度（零向量或含 NaN/Inf 返回 0.0，有限结果钳制在 `[-1.0, 1.0]`）。
pub fn cosine_similarity(a: &[f32], b: &[f32]) -> f32 {
    if a.len() != b.len() || a.is_empty() {
        return 0.0;
    }
    let mut dot = 0.0f64;
    let mut na = 0.0f64;
    let mut nb = 0.0f64;
    for (&x, &y) in a.iter().zip(b.iter()) {
        if !x.is_finite() || !y.is_finite() {
            return 0.0;
        }
        let xf = x as f64;
        let yf = y as f64;
        dot += xf * yf;
        na += xf * xf;
        nb += yf * yf;
    }
    let denom = na.sqrt() * nb.sqrt();
    if !dot.is_finite() || !denom.is_finite() || denom <= 1e-12 {
        0.0
    } else {
        ((dot / denom) as f32).clamp(-1.0, 1.0)
    }
}

/// 零堆分配余弦相似度：直接对 SQLite 借出的小端 `f32` BLOB 切片计算，消除大知识库检索瞬时内存尖刺。
/// 若查询向量或 BLOB 含 `NaN`/`Inf` 则返回 `None`，避免损坏向量绕过阈值并在 `total_cmp` 中篡夺第 1 名。
pub fn cosine_similarity_le_bytes(query: &[f32], blob: &[u8]) -> Option<f32> {
    let expected_bytes = query.len().checked_mul(4)?;
    if query.is_empty() || blob.len() != expected_bytes {
        return None;
    }
    let mut dot = 0.0f64;
    let mut na = 0.0f64;
    let mut nb = 0.0f64;
    for (&q, chunk) in query.iter().zip(blob.as_chunks::<4>().0) {
        let b_f32 = f32::from_le_bytes(*chunk);
        if !q.is_finite() || !b_f32.is_finite() {
            return None;
        }
        let a = q as f64;
        let b = b_f32 as f64;
        dot += a * b;
        na += a * a;
        nb += b * b;
    }
    let denom = na.sqrt() * nb.sqrt();
    if !dot.is_finite() || !denom.is_finite() {
        None
    } else if denom <= 1e-12 {
        Some(0.0)
    } else {
        Some(((dot / denom) as f32).clamp(-1.0, 1.0))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn chunk_document_injects_markdown_heading_context_and_ignores_code_fences() {
        let md = "# 架构\n\n## 存储层\n```bash\n# 这是注释不是标题\necho hi\n```\n使用 SQLite WAL 模式。";
        let chunks = chunk_document("arch.md", md);
        assert_eq!(chunks.len(), 1);
        assert!(chunks[0].starts_with("[arch.md > 架构 > 存储层]\n"));
        assert!(chunks[0].contains("# 这是注释不是标题"));
    }

    #[test]
    fn fts_query_uses_cjk_bigrams_for_multichar_runs_and_unigram_for_single_char() {
        let q = build_fts_query("混合检索").unwrap();
        assert!(q.contains("\"混合\"") && q.contains("\"合检\"") && q.contains("\"检索\""));
        assert!(!q.contains("\"混\""), "multichar CJK query must not emit single-char noise: {q}");
        let single = build_fts_query("猫").unwrap();
        assert_eq!(single, "\"猫\"");
    }

    #[test]
    fn fts_preserves_non_ascii_unicode_letters_and_caps_query_terms_at_64() {
        let tok = tokenize_for_fts("Café Über Привет мир München");
        assert_eq!(tok, "café über привет мир münchen");

        let q = build_fts_query("CAFÉ Привет").unwrap();
        assert_eq!(q, "\"café\" OR \"привет\"");

        // 反例：超过 64 个不同词项的长查询必须截断在 64 项以内，防止构造超大 FTS5 OR 表达式
        let many_terms = (0..120)
            .map(|i| format!("term{i}"))
            .collect::<Vec<_>>()
            .join(" ");
        let capped = build_fts_query(&many_terms).unwrap();
        assert_eq!(capped.split(" OR ").count(), MAX_FTS_QUERY_TERMS);
    }

    #[test]
    fn cosine_similarity_rejects_nan_and_inf_vectors() {
        let valid = [1.0f32, 0.0, 0.0];
        let nan_vec = [f32::NAN, 1.0, 0.0];
        let inf_vec = [f32::INFINITY, 1.0, 0.0];
        assert_eq!(cosine_similarity(&valid, &nan_vec), 0.0);
        assert_eq!(cosine_similarity(&valid, &inf_vec), 0.0);
        assert_eq!(
            cosine_similarity_le_bytes(&valid, &encode_embedding(&nan_vec)),
            None
        );
        assert_eq!(
            cosine_similarity_le_bytes(&valid, &encode_embedding(&inf_vec)),
            None
        );
        assert_eq!(
            cosine_similarity_le_bytes(&nan_vec, &encode_embedding(&valid)),
            None
        );
        let sim = cosine_similarity_le_bytes(&valid, &encode_embedding(&valid)).unwrap();
        assert!((sim - 1.0).abs() < 1e-6);
    }
}
