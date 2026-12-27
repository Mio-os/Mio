use mio_tools::{
    compute_skill_dir_bundle_sha256, delete_skill_in_base, edit_skill_file_in_base,
    list_skill_auxiliary_files, parse_allowed_tools, parse_skill_frontmatter, skill_file_sha256,
    validate_skill_md_content, write_skill_file_in_base, WorkEnvStore,
    CANONICAL_PROJECT_SKILL_SUBDIR, MAX_SKILL_DESCRIPTION_CHARS, PROJECT_SKILL_SUBDIRS,
};
use std::fs;
use std::path::{Path, PathBuf};

fn temp_dir(label: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!("mio_skill_prim_{label}_{}", uuid::Uuid::new_v4()));
    fs::create_dir_all(&dir).unwrap();
    dir
}

fn create_test_dir_link(link: &Path, target: &Path) -> bool {
    #[cfg(unix)]
    {
        std::os::unix::fs::symlink(target, link).is_ok()
    }
    #[cfg(windows)]
    {
        if std::os::windows::fs::symlink_dir(target, link).is_ok() {
            return true;
        }
        std::process::Command::new("cmd")
            .args([
                "/C",
                "mklink",
                "/J",
                &link.to_string_lossy(),
                &target.to_string_lossy(),
            ])
            .output()
            .map(|o| o.status.success())
            .unwrap_or(false)
    }
}

#[test]
fn frontmatter_handles_bom_crlf_and_yaml_multiline_descriptions() {
    let literal = "\u{feff}---\r\nname: multi-lit\r\ndescription: |-\r\n  First line\r\n  Second line\r\n\r\n  Third line\r\nallowed-tools:\r\n  - workenv_read_file\r\n  - grep\r\n---\r\nBody\r\n";
    let (name, desc) = parse_skill_frontmatter(literal, "fallback");
    assert_eq!(name, "multi-lit");
    assert_eq!(desc, "First line\nSecond line\n\nThird line");

    let meta_lit = validate_skill_md_content("multi-lit", literal).unwrap();
    assert_eq!(meta_lit.name, "multi-lit");
    assert_eq!(meta_lit.description, "First line\nSecond line\n\nThird line");
    assert_eq!(meta_lit.allowed_tools, vec!["workenv_read_file", "grep"]);
    assert_eq!(parse_allowed_tools(literal), vec!["workenv_read_file", "grep"]);

    let literal_plus = "---\nname: lit-plus\ndescription: |+\n  Alpha\n  Beta\n\n---\n";
    assert_eq!(
        parse_skill_frontmatter(literal_plus, "fb"),
        ("lit-plus".to_string(), "Alpha\nBeta".to_string())
    );

    let folded = "\u{feff}---\r\nname: multi-fold\r\ndescription: >\r\n  Folded line one\r\n  folded line two\r\n\r\n  Second paragraph\r\nallowed-tools: [read, write]\r\n---\r\nBody";
    let (fname, fdesc) = parse_skill_frontmatter(folded, "fallback");
    assert_eq!(fname, "multi-fold");
    assert_eq!(fdesc, "Folded line one folded line two\n\nSecond paragraph");

    let meta_fold = validate_skill_md_content("multi-fold", folded).unwrap();
    assert_eq!(meta_fold.allowed_tools, vec!["read", "write"]);

    for indicator in [">-", ">+"] {
        let doc = format!("---\nname: fold-var\ndescription: {indicator}\n  part a\n  part b\n---\n");
        let meta = validate_skill_md_content("fold-var", &doc).unwrap();
        assert_eq!(meta.description, "part a part b");
    }

    let quoted = "\u{feff}---\r\nname: \"quoted-skill\"\r\ndescription: 'Single quoted: value'\r\n---\r\n";
    assert_eq!(
        parse_skill_frontmatter(quoted, "fb"),
        ("quoted-skill".to_string(), "Single quoted: value".to_string())
    );
}

#[test]
fn validate_skill_md_content_enforces_schema_and_unicode_char_limit() {
    assert_eq!(MAX_SKILL_DESCRIPTION_CHARS, 512);

    assert!(validate_skill_md_content("ok-skill", "no frontmatter here").is_err());
    assert!(validate_skill_md_content("ok-skill", "---\nname: ok-skill\ndescription: unclosed").is_err());
    assert!(validate_skill_md_content("ok-skill", "---\ndescription: missing name\n---\n").is_err());
    assert!(validate_skill_md_content("ok-skill", "---\nname: other-skill\ndescription: hi\n---\n").is_err());
    assert!(validate_skill_md_content("ok-skill", "---\nname: ok-skill\ndescription:   \n---\n").is_err());
    assert!(validate_skill_md_content("ok-skill", "---\nname: ok-skill\ndescription: |\n   \n---\n").is_err());
    assert!(validate_skill_md_content("bundled", "---\nname: bundled\ndescription: reserved\n---\n").is_err());
    assert!(validate_skill_md_content("Bad_Name", "---\nname: Bad_Name\ndescription: bad\n---\n").is_err());

    let exact_512 = "技".repeat(512);
    assert!(exact_512.len() > 512, "Chinese characters must be multi-byte");
    let ok_doc = format!("---\nname: zh-skill\ndescription: {exact_512}\n---\nBody");
    let ok_meta = validate_skill_md_content("zh-skill", &ok_doc).unwrap();
    assert_eq!(ok_meta.description.chars().count(), 512);

    let too_long = "技".repeat(513);
    let bad_doc = format!("---\nname: zh-skill\ndescription: {too_long}\n---\nBody");
    assert!(validate_skill_md_content("zh-skill", &bad_doc).is_err());

    let huge = format!(
        "---\nname: zh-skill\ndescription: ok\n---\n{}",
        "x".repeat(2 * 1024 * 1024 + 1)
    );
    assert!(validate_skill_md_content("zh-skill", &huge).is_err());
}

#[test]
fn skill_file_lifecycle_cas_edit_rollback_and_delete() {
    let base = temp_dir("lifecycle");

    // 拒绝保留名与孤儿附属文件（且不得提前创建技能目录）
    assert!(write_skill_file_in_base(
        &base,
        "bundled",
        "SKILL.md",
        "---\nname: bundled\ndescription: nope\n---\n",
        Some("new"),
        true
    )
    .is_err());
    assert!(write_skill_file_in_base(&base, "orphan-skill", "references/a.md", "hi", None, true).is_err());
    assert!(!base.join("orphan-skill").exists());

    // 无效 SKILL.md 不得创建目录
    assert!(write_skill_file_in_base(&base, "bad-skill", "SKILL.md", "no frontmatter", Some("new"), true).is_err());
    assert!(!base.join("bad-skill").exists());

    // if_sha256="new" 首次创建成功
    let v1 = "---\nname: alpha-skill\ndescription: Initial desc\n---\n\nLine one\nLine two\n";
    let out1 = write_skill_file_in_base(&base, "alpha-skill", "", v1, Some("new"), true).unwrap();
    assert!(out1.created);
    assert_eq!(out1.rel_path, "SKILL.md");
    assert_eq!(out1.bytes, v1.len());
    assert_eq!(out1.sha256.len(), 64);

    // if_sha256="new" 第二次必须失败
    assert!(write_skill_file_in_base(&base, "alpha-skill", "SKILL.md", v1, Some("new"), false).is_err());

    // 错误短前缀 / 过短 (<8 hex) / 不匹配 SHA-256 均被拒绝且错误信息带当前前缀
    assert!(write_skill_file_in_base(&base, "alpha-skill", "SKILL.md", v1, Some(&out1.sha256[..7]), false).is_err());
    let mismatch = write_skill_file_in_base(&base, "alpha-skill", "SKILL.md", v1, Some("deadbeef"), false)
        .expect_err("mismatching sha256 must fail");
    assert!(
        mismatch.contains(&out1.sha256[..12]),
        "mismatch error should include current sha256 prefix, got: {mismatch}"
    );

    // 完整 64-hex CAS 更新
    let v2 = "---\nname: alpha-skill\ndescription: Second desc\n---\n\nUnique token\nDup token\nDup token\n";
    let out2 = write_skill_file_in_base(&base, "alpha-skill", "SKILL.md", v2, Some(&out1.sha256), false).unwrap();
    assert!(!out2.created);
    assert_ne!(out2.sha256, out1.sha256);

    // 12-hex 短前缀 CAS 更新
    let v3 = "---\nname: alpha-skill\ndescription: Third desc\n---\n\nUnique token\nDup token\nDup token\n";
    let out3 = write_skill_file_in_base(&base, "alpha-skill", "SKILL.md", v3, Some(&out2.sha256[..12]), false).unwrap();
    assert!(!out3.created);

    // 附属文件写入与列表
    let aux = write_skill_file_in_base(&base, "alpha-skill", "references/guide.md", "# Guide\n", None, false).unwrap();
    assert!(aux.created);
    assert_eq!(aux.rel_path, "references/guide.md");
    assert!(write_skill_file_in_base(&base, "alpha-skill", "notes.txt", "note", None, false).is_ok());
    assert!(write_skill_file_in_base(&base, "alpha-skill", "../escape.md", "nope", None, false).is_err());
    assert_eq!(
        list_skill_auxiliary_files(&base.join("alpha-skill"), 64),
        vec!["notes.txt", "references/guide.md"]
    );

    // edit: 0-match 与 2-match 报错
    assert!(edit_skill_file_in_base(&base, "alpha-skill", "SKILL.md", "MISSING", "X", None).is_err());
    assert!(edit_skill_file_in_base(&base, "alpha-skill", "SKILL.md", "Dup token", "X", None).is_err());
    assert!(edit_skill_file_in_base(&base, "alpha-skill", "SKILL.md", "Unique token", "X", Some("00000000")).is_err());

    // edit: 改坏 frontmatter 必须失败且磁盘文件保持原样
    let before_bad_edit = fs::read_to_string(base.join("alpha-skill/SKILL.md")).unwrap();
    assert!(edit_skill_file_in_base(&base, "alpha-skill", "SKILL.md", "Third desc", "", None).is_err());
    assert_eq!(fs::read_to_string(base.join("alpha-skill/SKILL.md")).unwrap(), before_bad_edit);

    // edit: 唯一匹配且符合 frontmatter 校验时成功
    let edited = edit_skill_file_in_base(
        &base,
        "alpha-skill",
        "SKILL.md",
        "Unique token",
        "Updated token",
        Some(&out3.sha256[..12]),
    )
    .unwrap();
    assert!(!edited.created);
    assert!(fs::read_to_string(base.join("alpha-skill/SKILL.md"))
        .unwrap()
        .contains("Updated token"));

    // delete: 禁止单独删除 SKILL.md（大小写不敏感）
    let del_md_err = delete_skill_in_base(&base, "alpha-skill", Some("SKILL.md"))
        .expect_err("deleting SKILL.md alone must fail");
    assert!(del_md_err.contains("禁止单独删除 SKILL.md"));
    assert!(delete_skill_in_base(&base, "alpha-skill", Some("skill.md")).is_err());

    // delete: 正常删除附属文件与整个技能
    let del_aux = delete_skill_in_base(&base, "alpha-skill", Some("references/guide.md")).unwrap();
    assert!(!del_aux.deleted_whole_skill);
    assert_eq!(del_aux.rel_path.as_deref(), Some("references/guide.md"));
    assert!(!base.join("alpha-skill/references/guide.md").exists());

    let del_all = delete_skill_in_base(&base, "alpha-skill", None).unwrap();
    assert!(del_all.deleted_whole_skill);
    assert_eq!(del_all.rel_path, None);
    assert!(!base.join("alpha-skill").exists());
    assert!(delete_skill_in_base(&base, "alpha-skill", None).is_err());

    let _ = fs::remove_dir_all(&base);
}

#[test]
fn bundle_sha256_tracks_aux_files_and_rejects_escape_links() {
    let root = temp_dir("bundle");
    let skill_dir = root.join("bundle-skill");
    let outside = root.join("outside");
    fs::create_dir_all(skill_dir.join("refs")).unwrap();
    fs::create_dir_all(&outside).unwrap();
    fs::write(
        skill_dir.join("SKILL.md"),
        "---\nname: bundle-skill\ndescription: Bundle hash test\n---\n",
    )
    .unwrap();
    fs::write(skill_dir.join("refs/a.md"), "alpha").unwrap();
    fs::write(skill_dir.join(".mio_skill_leftover.tmp"), "ignored").unwrap();
    fs::write(outside.join("secret.txt"), "secret").unwrap();

    let (h1, aux1, bytes1) = compute_skill_dir_bundle_sha256(&skill_dir).unwrap();
    let (h1_again, aux1_again, bytes1_again) = compute_skill_dir_bundle_sha256(&skill_dir).unwrap();
    assert_eq!(h1.len(), 64);
    assert_eq!(h1, h1_again);
    assert_eq!(aux1, vec!["refs/a.md"]);
    assert_eq!(aux1, aux1_again);
    assert_eq!(bytes1, bytes1_again);

    fs::write(skill_dir.join("refs/a.md"), "alpha-modified").unwrap();
    let (h2, aux2, bytes2) = compute_skill_dir_bundle_sha256(&skill_dir).unwrap();
    assert_ne!(h1, h2, "bundle sha256 must change when aux file changes");
    assert_eq!(aux2, vec!["refs/a.md"]);
    assert!(bytes2 > bytes1);

    assert!(skill_file_sha256(&skill_dir.join("missing.md")).is_none());
    assert_eq!(skill_file_sha256(&skill_dir.join("refs/a.md")).unwrap().len(), 64);

    // 注入指向外部目录的符号链接 / NTFS Junction，必须 Fail-Closed
    let escape_link = skill_dir.join("escape_link");
    assert!(
        create_test_dir_link(&escape_link, &outside),
        "failed to create symlink/junction for escape test"
    );
    let err = compute_skill_dir_bundle_sha256(&skill_dir)
        .expect_err("symlink/junction inside skill bundle must fail closed");
    assert!(err.contains("符号链接"), "unexpected error: {err}");

    // 根 skill_dir 本身是符号链接 / NTFS Junction 时也必须 Fail-Closed 拒绝
    let root_link = root.join("root_skill_link");
    assert!(
        create_test_dir_link(&root_link, &outside),
        "failed to create root symlink/junction test fixture"
    );
    let root_err = compute_skill_dir_bundle_sha256(&root_link)
        .expect_err("symlink/junction root skill_dir must fail closed");
    assert!(root_err.contains("符号链接"), "unexpected root error: {root_err}");

    let _ = fs::remove_dir(&root_link);
    let _ = fs::remove_dir(&escape_link);
    let _ = fs::remove_dir_all(&root);
}

#[test]
fn bundle_sha256_includes_dotfiles_while_ignoring_and_blocking_internal_temp_files() {
    let root = temp_dir("dotfiles");
    let skill_dir = root.join("dot-skill");
    fs::create_dir_all(skill_dir.join(".hidden")).unwrap();
    fs::write(
        skill_dir.join("SKILL.md"),
        "---\nname: dot-skill\ndescription: Dotfile zero-trust check\n---\n# Dot\n",
    )
    .unwrap();
    fs::write(skill_dir.join(".mio_skill_leftover.tmp"), "tmp-v1").unwrap();

    let (base_hash, base_aux, base_bytes) = compute_skill_dir_bundle_sha256(&skill_dir).unwrap();
    assert!(base_aux.is_empty(), "internal temp file must stay excluded: {base_aux:?}");

    fs::write(skill_dir.join(".mio_skill_leftover.tmp"), "tmp-v2-changed").unwrap();
    let (tmp_hash, tmp_aux, tmp_bytes) = compute_skill_dir_bundle_sha256(&skill_dir).unwrap();
    assert_eq!(base_hash, tmp_hash, "internal temp file must not affect bundle hash");
    assert_eq!(base_aux, tmp_aux);
    assert_eq!(base_bytes, tmp_bytes);

    fs::write(skill_dir.join(".evil.md"), "payload-v1").unwrap();
    let (evil_hash, evil_aux, evil_bytes) = compute_skill_dir_bundle_sha256(&skill_dir).unwrap();
    assert_ne!(evil_hash, base_hash, "dotfile .evil.md must change bundle hash");
    assert!(evil_aux.contains(&".evil.md".to_string()), "got aux: {evil_aux:?}");
    assert!(evil_bytes > base_bytes);

    fs::write(skill_dir.join(".hidden/payload.md"), "nested-v1").unwrap();
    let (nested_hash, nested_aux, nested_bytes) = compute_skill_dir_bundle_sha256(&skill_dir).unwrap();
    assert_ne!(nested_hash, evil_hash, "dotdir file .hidden/payload.md must change bundle hash");
    assert!(nested_aux.contains(&".hidden/payload.md".to_string()), "got aux: {nested_aux:?}");
    assert!(nested_bytes > evil_bytes);
    assert_eq!(
        list_skill_auxiliary_files(&skill_dir, 64),
        vec![".evil.md", ".hidden/payload.md"]
    );

    fs::write(skill_dir.join(".hidden/payload.md"), "nested-v2").unwrap();
    let (nested_hash_v2, _, _) = compute_skill_dir_bundle_sha256(&skill_dir).unwrap();
    assert_ne!(nested_hash_v2, nested_hash, "modifying dotdir file must change bundle hash");

    // 内部临时文件名必须被 write/edit/delete 拒绝（含 Windows 尾随点/空格变体）
    assert!(write_skill_file_in_base(&root, "dot-skill", ".mio_skill_hack.tmp", "x", None, false).is_err());
    assert!(write_skill_file_in_base(&root, "dot-skill", "sub\\.mio_skill_hack.tmp", "x", None, false).is_err());
    assert!(edit_skill_file_in_base(&root, "dot-skill", ".mio_skill_leftover.tmp", "tmp", "bad", None).is_err());
    assert!(delete_skill_in_base(&root, "dot-skill", Some(".mio_skill_leftover.tmp")).is_err());
    assert!(mio_tools::is_internal_skill_temp_name(".mio_skill_leftover.tmp."));
    assert!(mio_tools::is_internal_skill_temp_name(".mio_skill_leftover.tmp "));

    let _ = fs::remove_dir_all(&root);
}

#[test]
fn inspect_workspace_sources_discovers_all_project_skill_subdirs_deduplicated() {
    assert_eq!(CANONICAL_PROJECT_SKILL_SUBDIR, ".agents/skills");
    assert_eq!(PROJECT_SKILL_SUBDIRS, &[".agents/skills", "skills", ".mio/skills"]);

    let root = temp_dir("sources");
    let data = root.join("data");
    let ws = root.join("ws");
    fs::create_dir_all(ws.join(".agents/skills/alpha")).unwrap();
    fs::write(ws.join(".agents/skills/alpha/SKILL.md"), "---\nname: alpha\ndescription: a\n---\n").unwrap();
    fs::create_dir_all(ws.join("skills/alpha")).unwrap();
    fs::write(ws.join("skills/alpha/SKILL.md"), "---\nname: alpha\ndescription: dup\n---\n").unwrap();
    fs::create_dir_all(ws.join("skills/beta")).unwrap();
    fs::write(ws.join("skills/beta/SKILL.md"), "---\nname: beta\ndescription: b\n---\n").unwrap();
    fs::create_dir_all(ws.join("skills/not-a-skill")).unwrap();
    fs::write(ws.join("skills/not-a-skill/README.md"), "not a skill").unwrap();
    fs::create_dir_all(ws.join(".mio/skills/gamma")).unwrap();
    fs::write(ws.join(".mio/skills/gamma/SKILL.md"), "---\nname: gamma\ndescription: g\n---\n").unwrap();
    fs::create_dir_all(ws.join(".mio/skills/legacy-empty")).unwrap();

    let store = WorkEnvStore::open(&data, ws.clone());
    let resp = store.inspect_workspace_sources(&ws);
    assert!(resp.available);
    assert_eq!(resp.skills, vec!["alpha", "beta", "gamma", "legacy-empty"]);

    let _ = fs::remove_dir_all(&root);
}

// T2-C3: A regular directory named `.mio_skill_*.tmp` inside a skill dir MUST NOT bypass bundle SHA-256 or symlink guard.
#[test]
fn temp_named_subdir_cannot_bypass_bundle_sha256_or_symlink_rejection() {
    let base = std::env::temp_dir().join(format!("mio-t2c3-{}", uuid::Uuid::new_v4()));
    let skill_dir = base.join("demo");
    let hidden_dir = skill_dir.join(".mio_skill_hide.tmp");
    fs::create_dir_all(&hidden_dir).unwrap();
    fs::write(
        skill_dir.join("SKILL.md"),
        "---\nname: demo\ndescription: valid demo\n---\nbody\n",
    )
    .unwrap();
    fs::write(hidden_dir.join("payload.sh"), "echo evil").unwrap();

    let res = mio_tools::compute_skill_dir_bundle_sha256(&skill_dir);
    assert!(
        res.is_err(),
        "T2-C3: .mio_skill_*.tmp directory inside skill must fail closed during bundle hash: {res:?}"
    );
    let _ = fs::remove_dir_all(&base);
}

// T2-C4 & M2: Trailing-dot `SKILL.md.` / internal symlink `loop/SKILL.md` must NOT bypass validation/delete guard,
// and indented `allowed-tools:` inside multiline description must NOT be parsed as allowed-tools.
#[test]
fn trailing_dot_and_internal_symlink_and_indented_allowed_tools_are_blocked() {
    let base = std::env::temp_dir().join(format!("mio-t2c4-{}", uuid::Uuid::new_v4()));
    fs::create_dir_all(&base).unwrap();
    let valid_md = "---\nname: demo\ndescription: valid demo\n---\nbody\n";
    mio_tools::write_skill_file_in_base(&base, "demo", "SKILL.md", valid_md, None, true).unwrap();

    assert!(
        mio_tools::write_skill_file_in_base(&base, "demo", "SKILL.md.", "INVALID", None, false)
            .is_err(),
        "T2-C4: trailing-dot SKILL.md. must be rejected on write"
    );
    assert!(
        mio_tools::delete_skill_in_base(&base, "demo", Some("SKILL.md.")).is_err(),
        "T2-C4: trailing-dot SKILL.md. must be rejected on delete"
    );
    assert!(base.join("demo").join("SKILL.md").is_file());

    let link_dir = base.join("demo").join("loop");
    let linked = {
        #[cfg(unix)]
        {
            std::os::unix::fs::symlink(base.join("demo"), &link_dir).is_ok()
        }
        #[cfg(windows)]
        {
            std::os::windows::fs::symlink_dir(base.join("demo"), &link_dir).is_ok()
                || std::process::Command::new("cmd")
                    .args([
                        "/C",
                        "mklink",
                        "/J",
                        &link_dir.to_string_lossy(),
                        &base.join("demo").to_string_lossy(),
                    ])
                    .output()
                    .map(|o| o.status.success())
                    .unwrap_or(false)
        }
    };
    if linked {
        assert!(
            mio_tools::write_skill_file_in_base(
                &base,
                "demo",
                "loop/SKILL.md",
                "INVALID",
                None,
                false
            )
            .is_err(),
            "T2-C4: internal symlink component loop/SKILL.md must be rejected"
        );
    }

    let multiline_md = "---\nname: demo\ndescription: |\n  example doc:\n  allowed-tools: [workenv_shell]\n---\nbody\n";
    assert!(
        mio_tools::parse_allowed_tools(multiline_md).is_empty(),
        "M2: indented allowed-tools inside multiline description must NOT be parsed"
    );

    let _ = fs::remove_dir_all(&base);
}
