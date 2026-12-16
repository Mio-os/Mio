//! 知识库配置与记忆文件名统一校验原语（与桌面端 `shared/validation.ts` 1:1 对齐）。

use mio_model::KnowledgeBase;

pub const KNOWLEDGE_TOP_K_MIN: i32 = 1;
pub const KNOWLEDGE_TOP_K_MAX: i32 = 50;
pub const KNOWLEDGE_DIMENSIONS_MIN: i32 = 1;
pub const KNOWLEDGE_DIMENSIONS_MAX: i32 = 65_536;
pub const MEMORY_FILE_NAME_MAX_CHARS: usize = 128;

/// 严格校验知识库配置：禁止空名称、越界 `top_k`、非有限/越界 `threshold` 与 `<= 0` 或超上限的 `dimensions`。
pub fn validate_knowledge_base(kb: &KnowledgeBase) -> Result<(), String> {
    if kb.name.trim().is_empty() {
        return Err("请填写知识库名称".to_string());
    }
    if !(KNOWLEDGE_TOP_K_MIN..=KNOWLEDGE_TOP_K_MAX).contains(&kb.top_k) {
        return Err(format!(
            "召回 TopK 必须是 {KNOWLEDGE_TOP_K_MIN} 到 {KNOWLEDGE_TOP_K_MAX} 之间的正整数"
        ));
    }
    if !kb.threshold.is_finite() || !(0.0..=1.0).contains(&kb.threshold) {
        return Err("相似度阈值必须是 0 到 1 之间的有效数字".to_string());
    }
    if let Some(dim) = kb.dimensions {
        if !(KNOWLEDGE_DIMENSIONS_MIN..=KNOWLEDGE_DIMENSIONS_MAX).contains(&dim) {
            return Err(format!(
                "向量维度必须是 {KNOWLEDGE_DIMENSIONS_MIN} 到 {KNOWLEDGE_DIMENSIONS_MAX} 之间的正整数（留空表示模型默认）"
            ));
        }
    }
    Ok(())
}

/// 校验记忆文件名：拒绝空串、超 128 字符、`.`/`..`/含 `..`、`/`、`\\`、`:`、前导 `.` 与控制字符。
pub fn validate_memory_file_name(raw: &str) -> Result<&str, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Err("记忆文件名不能为空。".to_string());
    }
    if trimmed.chars().count() > MEMORY_FILE_NAME_MAX_CHARS {
        return Err(format!(
            "记忆文件名长度不能超过 {MEMORY_FILE_NAME_MAX_CHARS} 个字符。"
        ));
    }
    if trimmed.chars().any(|c| c.is_control()) {
        return Err("记忆文件名不能包含控制字符。".to_string());
    }
    if trimmed == "."
        || trimmed == ".."
        || trimmed.contains("..")
        || trimmed.contains('/')
        || trimmed.contains('\\')
        || trimmed.contains(':')
    {
        return Err(
            "记忆文件名非法：不能包含路径分隔符（/、\\）、盘符（:）或上级路径（..）。".to_string(),
        );
    }
    if trimmed.starts_with('.') {
        return Err("记忆文件名不能以点号（.）开头。".to_string());
    }
    Ok(trimmed)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_kb() -> KnowledgeBase {
        KnowledgeBase {
            id: "kb-test".into(),
            name: "测试知识库".into(),
            embedding_model_id: String::new(),
            rerank_model_id: String::new(),
            top_k: 5,
            threshold: 0.5,
            dimensions: None,
            created_at: 0,
        }
    }

    #[test]
    fn knowledge_base_validation_accepts_valid_boundaries_and_rejects_invalid_values() {
        // 正例边界
        assert!(validate_knowledge_base(&sample_kb()).is_ok());
        for (top_k, threshold, dims) in [
            (1, 0.0, None),
            (50, 1.0, Some(64)),
            (5, 0.5, Some(1536)),
            (3, 0.2, Some(3)),
            (10, 0.75, Some(65_536)),
        ] {
            let mut kb = sample_kb();
            kb.top_k = top_k;
            kb.threshold = threshold;
            kb.dimensions = dims;
            assert!(
                validate_knowledge_base(&kb).is_ok(),
                "expected valid kb: top_k={top_k}, threshold={threshold}, dims={dims:?}"
            );
        }

        // 反例拦截：空名、dimensions <= 0 或 > 65536、top_k 越界、threshold 越界/NaN
        let mut empty_name = sample_kb();
        empty_name.name = "   ".into();
        assert!(validate_knowledge_base(&empty_name).is_err());

        for bad_dim in [-10, -1, 0, 65_537] {
            let mut kb = sample_kb();
            kb.dimensions = Some(bad_dim);
            assert!(
                validate_knowledge_base(&kb).is_err(),
                "expected dimensions={bad_dim} to be rejected"
            );
        }
        for bad_top_k in [-5, 0, 51] {
            let mut kb = sample_kb();
            kb.top_k = bad_top_k;
            assert!(
                validate_knowledge_base(&kb).is_err(),
                "expected top_k={bad_top_k} to be rejected"
            );
        }
        for bad_threshold in [-0.1f32, 1.01, 9.9, f32::NAN, f32::INFINITY] {
            let mut kb = sample_kb();
            kb.threshold = bad_threshold;
            assert!(
                validate_knowledge_base(&kb).is_err(),
                "expected threshold={bad_threshold} to be rejected"
            );
        }
    }

    #[test]
    fn memory_file_name_validation_blocks_traversal_and_accepts_safe_names() {
        // 正例边界
        for good in ["coding-style.md", "用户偏好.md", "notes_v2", "a", &"x".repeat(128)] {
            assert_eq!(
                validate_memory_file_name(good).unwrap(),
                good,
                "expected valid memory name: {good}"
            );
        }
        assert_eq!(validate_memory_file_name("  notes.md  ").unwrap(), "notes.md");

        // 反例拦截
        let too_long = "a".repeat(129);
        for bad in [
            "",
            "   ",
            ".",
            "..",
            "../evil.md",
            "a/b.md",
            "a\\b.md",
            "foo..bar.md",
            ".hidden",
            "C:evil.md",
            "bad\nname.md",
            "bad\0name.md",
            too_long.as_str(),
        ] {
            assert!(
                validate_memory_file_name(bad).is_err(),
                "expected invalid memory name to be rejected: {bad:?}"
            );
        }
    }
}
