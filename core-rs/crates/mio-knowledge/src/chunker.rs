//! 面向中英文混合文档的段落/句边界递归切块器，兼顾 FTS5 的 CJK 二元组分词与余弦相似度数学工具。

pub const DEFAULT_CHUNK_CHARS: usize = 600;
pub const DEFAULT_CHUNK_OVERLAP: usize = 80;

/// 将原文按段落/换行/中英文句末切分为语义完整的文本块（带滑动重叠）。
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

/// 为 SQLite FTS5 生成中英文混合检索串：英文/数字保持小写词元，连续 CJK 字符展开为单字 + 二元组，
/// 确保无额外分词插件时中文子串与英文单词都能精准命中 BM25。
pub fn tokenize_for_fts(text: &str) -> String {
    let mut tokens: Vec<String> = Vec::new();
    let mut ascii_buf = String::new();
    let mut cjk_run: Vec<char> = Vec::new();

    let flush_ascii = |buf: &mut String, out: &mut Vec<String>| {
        if !buf.is_empty() {
            out.push(std::mem::take(buf));
        }
    };
    let flush_cjk = |run: &mut Vec<char>, out: &mut Vec<String>| {
        if run.is_empty() {
            return;
        }
        for &c in run.iter() {
            out.push(c.to_string());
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
        if ch.is_ascii_alphanumeric() || ch == '_' {
            flush_cjk(&mut cjk_run, &mut tokens);
            ascii_buf.push(ch.to_ascii_lowercase());
        } else if is_cjk(ch) {
            flush_ascii(&mut ascii_buf, &mut tokens);
            cjk_run.push(ch);
        } else {
            flush_ascii(&mut ascii_buf, &mut tokens);
            flush_cjk(&mut cjk_run, &mut tokens);
        }
    }
    flush_ascii(&mut ascii_buf, &mut tokens);
    flush_cjk(&mut cjk_run, &mut tokens);

    tokens.join(" ")
}

/// 将查询语句构造为安全的 FTS5 OR MATCH 表达式（自动转义特殊符号，避免 FTS5 语法报错）。
pub fn build_fts_query(raw_query: &str) -> Option<String> {
    let tokenized = tokenize_for_fts(raw_query);
    let mut parts: Vec<String> = tokenized
        .split_whitespace()
        .filter(|t| !t.is_empty())
        .map(|t| format!("\"{}\"", t.replace('"', "")))
        .collect();
    parts.dedup();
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

/// 余弦相似度（零向量返回 0.0）。
pub fn cosine_similarity(a: &[f32], b: &[f32]) -> f32 {
    if a.len() != b.len() || a.is_empty() {
        return 0.0;
    }
    let mut dot = 0.0f64;
    let mut na = 0.0f64;
    let mut nb = 0.0f64;
    for (&x, &y) in a.iter().zip(b.iter()) {
        let xf = x as f64;
        let yf = y as f64;
        dot += xf * yf;
        na += xf * xf;
        nb += yf * yf;
    }
    let denom = na.sqrt() * nb.sqrt();
    if denom <= 1e-12 {
        0.0
    } else {
        (dot / denom) as f32
    }
}

/// 零堆分配余弦相似度：直接对 SQLite 借出的小端 `f32` BLOB 切片计算，消除大知识库检索瞬时内存尖刺。
pub fn cosine_similarity_le_bytes(query: &[f32], blob: &[u8]) -> Option<f32> {
    let expected_bytes = query.len().checked_mul(4)?;
    if query.is_empty() || blob.len() != expected_bytes {
        return None;
    }
    let mut dot = 0.0f64;
    let mut na = 0.0f64;
    let mut nb = 0.0f64;
    for (&q, chunk) in query.iter().zip(blob.as_chunks::<4>().0) {
        let a = q as f64;
        let b = f32::from_le_bytes(*chunk) as f64;
        dot += a * b;
        na += a * a;
        nb += b * b;
    }
    let denom = na.sqrt() * nb.sqrt();
    if denom <= 1e-12 {
        Some(0.0)
    } else {
        Some((dot / denom) as f32)
    }
}
