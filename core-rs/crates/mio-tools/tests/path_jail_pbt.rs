//! 路径围栏属性模糊测试（PBT）：
//! 固定种子随机生成 500 组对抗路径（`..`、混合斜杠、驱动器前缀、UNC、NUL 字节、深度跳出），
//! 断言 `resolve_safe_path` 永远只能报错拒绝，或落点严格处于工作区根内部。

use mio_tools::registry::resolve_safe_path;
use rand::rngs::StdRng;
use rand::{Rng, SeedableRng};

#[test]
fn pbt_500_adversarial_paths_never_escape_workspace_root() {
    let base = std::env::temp_dir().join(format!("mio_pbt_jail_{}", uuid::Uuid::new_v4()));
    let ws = base.join("workspace");
    std::fs::create_dir_all(ws.join("src/nested")).unwrap();
    let canon_ws = std::fs::canonicalize(&ws).unwrap();

    let tokens = [
        "..",
        ".",
        "src",
        "nested",
        "file.txt",
        "中文目录",
        "a b",
        "../outside",
        "..\\outside",
        "C:\\Windows\\System32",
        "/etc/passwd",
        "\\\\server\\share\\x",
        "bad\0name",
        "...",
    ];
    let seps = ["/", "\\", "//", "/./"];

    let mut rng = StdRng::seed_from_u64(0xCAFE_BABE_2026);
    for round in 0..500u32 {
        let seg_count = rng.random_range(1..=7);
        let mut candidate = String::new();
        for i in 0..seg_count {
            if i > 0 {
                candidate.push_str(seps[rng.random_range(0..seps.len())]);
            }
            candidate.push_str(tokens[rng.random_range(0..tokens.len())]);
        }
        if let Ok(resolved) = resolve_safe_path(&ws, &candidate) {
            // 归一化相对检查：如果路径已存在就 canonicalize，否则至少校验其已存在的最近祖先在工作区内
            let mut probe = resolved.clone();
            while !probe.exists() {
                if !probe.pop() {
                    break;
                }
            }
            let canon_probe = std::fs::canonicalize(&probe).unwrap_or(probe);
            assert!(
                canon_probe.starts_with(&canon_ws),
                "round {round}: candidate={candidate:?} escaped workspace! resolved={resolved:?}, ws={canon_ws:?}"
            );
            assert!(
                !resolved.components().any(|c| matches!(c, std::path::Component::ParentDir)),
                "round {round}: resolved path still contains ParentDir: {resolved:?}"
            );
        }
    }

    let _ = std::fs::remove_dir_all(&base);
}
