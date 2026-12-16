//! 核心上下文护栏属性模糊测试（PBT）：
//! 1. 200 轮多字节 UTF-8 / Emoji / 超长输出轰炸 L1 `ToolOutputSpillStore`：永不因 UTF-8 字符边界 panic、
//!    严格遵守 32K 触发阈值与会话/全局 LRU 上限；
//! 2. 200 轮随机多轮多图对话轰炸 L3 `evict_historical_images`：当前轮图片 100% 保留，历史图片永不超过 6 张。

use mio_kernel::tool_spills::SPILL_THRESHOLD_CHARS;
use mio_kernel::ToolOutputSpillStore;
use mio_llm::{evict_historical_images, PromptImage, PromptMessage, MAX_HISTORICAL_IMAGES};
use rand::rngs::StdRng;
use rand::{Rng, SeedableRng};

#[test]
fn pbt_200_spill_preserves_utf8_boundaries_and_lru_bounds() {
    let dir = std::env::temp_dir().join(format!("mio_pbt_spill_{}", uuid::Uuid::new_v4()));
    let store = ToolOutputSpillStore::with_limits(dir.clone(), 8, 512 * 1024);
    let mut rng = StdRng::seed_from_u64(0x5B11_2026);
    let alphabet = ["a", "Z", "\n", "中", "文", "🚀", "🧪", "═", "\t"];

    for round in 0..200u32 {
        let len_kind = rng.random_range(0..3);
        let repeat_count = match len_kind {
            0 => rng.random_range(0..200),
            1 => rng.random_range(31_990..32_020),
            _ => rng.random_range(33_000..45_000),
        };
        let unit = alphabet[rng.random_range(0..alphabet.len())];
        let payload = unit.repeat(repeat_count);
        let char_len = payload.chars().count();

        let res = store.maybe_spill("s-pbt", "workenv_shell", &payload);
        if char_len <= SPILL_THRESHOLD_CHARS {
            assert!(
                res.is_none(),
                "round {round}: payload of {char_len} chars should not spill"
            );
        } else {
            let (id_opt, preview) = res.expect("payload > 32K chars must spill");
            let id = id_opt.expect("spill file written");
            assert!(id.starts_with("sp_"));
            assert!(preview.contains(&id));
            assert!(preview.chars().count() < char_len);
        }
    }

    let session_dir = dir.join("s-pbt");
    let kept = std::fs::read_dir(&session_dir)
        .map(|rd| rd.filter_map(Result::ok).count())
        .unwrap_or(0);
    assert!(
        kept <= 8,
        "LRU session cap violated: kept={kept}, limit=8"
    );
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn pbt_200_historical_image_eviction_always_holds_invariant() {
    let mut rng = StdRng::seed_from_u64(0x13A6_2026);

    for round in 0..200u32 {
        let turn_count = rng.random_range(1..=12);
        let mut msgs = Vec::new();
        let mut last_user_idx = 0usize;
        for t in 0..turn_count {
            let role = if t % 2 == 0 { "user" } else { "assistant" };
            let mut m = PromptMessage::text(role, format!("turn-{t}"));
            let img_n = rng.random_range(0..=4);
            for k in 0..img_n {
                m.images.push(PromptImage {
                    url: String::new(),
                    mime_type: Some("image/png".to_string()),
                    base64_data: Some(format!("img_{t}_{k}")),
                });
            }
            if role == "user" {
                last_user_idx = msgs.len();
            }
            msgs.push(m);
        }
        // 最后一条为当前轮追加工具消息（可带图片）
        let mut tool_tail = PromptMessage::tool_result("c1", "browser_screenshot", "ok");
        let tail_imgs = rng.random_range(0..=3);
        for k in 0..tail_imgs {
            tool_tail.images.push(PromptImage {
                url: String::new(),
                mime_type: Some("image/png".to_string()),
                base64_data: Some(format!("tail_{k}")),
            });
        }
        msgs.push(tool_tail);

        let expected_last_user_imgs = msgs[last_user_idx].images.len();
        let other_before: usize = msgs
            .iter()
            .enumerate()
            .filter(|(i, _)| *i != last_user_idx)
            .map(|(_, m)| m.images.len())
            .sum();
        let out = evict_historical_images(&msgs, MAX_HISTORICAL_IMAGES);
        assert_eq!(out.len(), msgs.len());

        let actual_last_user_imgs = out[last_user_idx].images.len();
        let actual_other_imgs: usize = out
            .iter()
            .enumerate()
            .filter(|(i, _)| *i != last_user_idx)
            .map(|(_, m)| m.images.len())
            .sum();
        assert_eq!(
            actual_last_user_imgs, expected_last_user_imgs,
            "round {round}: latest user turn images must never be evicted"
        );
        assert_eq!(
            actual_other_imgs,
            other_before.min(MAX_HISTORICAL_IMAGES),
            "round {round}: non-last-user images must cap at {MAX_HISTORICAL_IMAGES}"
        );
    }
}
