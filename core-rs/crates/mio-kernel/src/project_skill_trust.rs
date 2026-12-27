//! 项目级技能目录包（bundle）零信任检验、授权、撤销与状态扫描（从 `workspace_hooks.rs` 拆出）。

use crate::workspace_hooks::{sha256_hex, WorkspaceHooksManager};
use mio_model::ProjectSkillStatusDto;
use mio_tools::{
    compute_skill_dir_bundle_sha256, list_skill_auxiliary_files, parse_allowed_tools,
    parse_skill_frontmatter, resolve_safe_path, PROJECT_SKILL_SUBDIRS,
};
use std::collections::HashSet;
use std::fs;
use std::io::Read;
use std::path::{Component, Path, PathBuf};

pub(crate) const MAX_PROJECT_SKILL_BYTES: usize = 2 * 1024 * 1024;
pub(crate) const MAX_PROJECT_SKILL_PREVIEW_BYTES: usize = 16 * 1024;

fn is_reparse_or_symlink(meta: &fs::Metadata) -> bool {
    if meta.file_type().is_symlink() {
        return true;
    }
    #[cfg(windows)]
    {
        use std::os::windows::fs::MetadataExt;
        const FILE_ATTRIBUTE_REPARSE_POINT: u32 = 0x0400;
        if (meta.file_attributes() & FILE_ATTRIBUTE_REPARSE_POINT) != 0 {
            return true;
        }
    }
    false
}

/// 逐段检查相对路径不含符号链接/NTFS 重解析点，防止在 canonicalize 前跟随越界目录。
pub(crate) fn ensure_no_symlink_components(root: &Path, rel: &str) -> Result<PathBuf, String> {
    let target = resolve_safe_path(root, rel)?;
    let mut cur = root.to_path_buf();
    for comp in Path::new(rel).components() {
        if let Component::Normal(seg) = comp {
            cur.push(seg);
            match fs::symlink_metadata(&cur) {
                Ok(meta) if is_reparse_or_symlink(&meta) => {
                    return Err("安全拦截：技能路径包含符号链接或重解析点".to_string());
                }
                Ok(_) => {}
                Err(_) => break,
            }
        }
    }
    Ok(target)
}

fn has_project_skill_prefix(norm: &str) -> bool {
    PROJECT_SKILL_SUBDIRS.iter().any(|prefix| {
        norm.strip_prefix(prefix)
            .and_then(|rest| rest.strip_prefix('/'))
            .is_some_and(|rest| !rest.is_empty())
    })
}

fn normalize_skill_rel_input(raw: &str) -> Result<String, String> {
    let norm = raw.replace('\\', "/");
    let norm = norm.trim().trim_matches('/');
    if norm.is_empty()
        || norm.contains('\0')
        || norm.contains(':')
        || norm.split('/').any(|s| s.is_empty() || s == "." || s == "..")
        || !has_project_skill_prefix(norm)
    {
        return Err(
            "仅允许操作工作区 `.agents/skills/`、`skills/` 或 `.mio/skills/` 目录下的技能。".to_string(),
        );
    }
    Ok(norm.to_string())
}

fn strip_skill_md_suffix(norm: &str) -> &str {
    const SUFFIX: &str = "/SKILL.md";
    if norm.len() > SUFFIX.len() && norm[norm.len() - SUFFIX.len()..].eq_ignore_ascii_case(SUFFIX)
    {
        norm[..norm.len() - SUFFIX.len()].trim_end_matches('/')
    } else {
        norm
    }
}

fn read_bounded_skill_bytes(path: &Path) -> Result<Vec<u8>, String> {
    let meta = fs::symlink_metadata(path).map_err(|e| format!("读取技能文件失败：{e}"))?;
    if is_reparse_or_symlink(&meta) || !meta.file_type().is_file() {
        return Err("安全拦截：技能文件为符号链接或非常规文件。".to_string());
    }
    let file = fs::File::open(path).map_err(|e| format!("读取技能文件失败：{e}"))?;
    let mut bytes = Vec::new();
    file.take((MAX_PROJECT_SKILL_BYTES as u64) + 1)
        .read_to_end(&mut bytes)
        .map_err(|e| format!("读取技能文件失败：{e}"))?;
    if bytes.len() > MAX_PROJECT_SKILL_BYTES {
        return Err("技能文件体积超过 2 MiB 上限，已拒绝信任。".to_string());
    }
    Ok(bytes)
}

fn truncate_utf8_bytes(s: &str, max_bytes: usize) -> (&str, bool) {
    if s.len() <= max_bytes {
        return (s, false);
    }
    let mut end = max_bytes;
    while end > 0 && !s.is_char_boundary(end) {
        end -= 1;
    }
    (&s[..end], true)
}

fn relative_slash(canon_root: &Path, canon_target: &Path, fallback: &str) -> String {
    canon_target
        .strip_prefix(canon_root)
        .ok()
        .map(|p| p.to_string_lossy().replace('\\', "/"))
        .unwrap_or_else(|| fallback.to_string())
}

fn skill_bundle_key(workspace_id: &str, dir_rel: &str) -> String {
    format!("skill_bundle:{}:{}", workspace_id.trim(), dir_rel.trim())
}

fn skill_file_key(workspace_id: &str, file_rel: &str) -> String {
    format!("skill:{}:{}", workspace_id.trim(), file_rel.trim())
}

/// 统一解析项目技能与工作区信任键：`workspace_id` -> 规范路径匹配的 `WorkspaceStore` ID -> `workenv_id` -> `workspace_root` 路径串。
pub(crate) fn resolve_workspace_trust_key(
    workspaces: Option<&mio_tools::WorkspaceStore>,
    workspace_id: Option<&str>,
    workenv_id: Option<&str>,
    workspace_root: &Path,
) -> String {
    if let Some(wid) = workspace_id.map(str::trim).filter(|s| !s.is_empty()) {
        return wid.to_string();
    }
    if let (Some(store), Ok(canon_root)) = (workspaces, fs::canonicalize(workspace_root)) {
        for ws in store.list() {
            let p = Path::new(ws.path.trim());
            if let Ok(canon_ws) = fs::canonicalize(p) {
                if mio_model::path_starts_with_os(&canon_root, &canon_ws)
                    && mio_model::path_starts_with_os(&canon_ws, &canon_root)
                {
                    return ws.id;
                }
            }
        }
    }
    if let Some(eid) = workenv_id.map(str::trim).filter(|s| !s.is_empty()) {
        return eid.to_string();
    }
    if let (Some(store), Ok(canon_root)) = (workspaces, fs::canonicalize(workspace_root)) {
        if let Ok(canon_default) = fs::canonicalize(store.default_dir()) {
            if mio_model::path_starts_with_os(&canon_root, &canon_default)
                && mio_model::path_starts_with_os(&canon_default, &canon_root)
            {
                return mio_tools::DEFAULT_WORKSPACE_ID.to_string();
            }
        }
    }
    workspace_root.to_string_lossy().to_string()
}

impl WorkspaceHooksManager {
    /// 零信任项目级 `SKILL.md` 单文件指纹校验（保留兼容旧调用方）。
    pub fn is_project_skill_trusted(
        &self,
        workspace_id: &str,
        rel_path: &str,
        content: &[u8],
    ) -> (bool, String) {
        let hash = sha256_hex(content);
        let key = skill_file_key(workspace_id, rel_path);
        let ok = self
            .trust_map()
            .lock()
            .ok()
            .and_then(|g| g.get(&key).cloned())
            .as_deref()
            == Some(hash.as_str());
        (ok, hash)
    }

    /// 显式信任指定项目技能文件的当前 SHA-256 指纹（保留兼容旧调用方）。
    pub fn trust_project_skill(
        &self,
        workspace_id: &str,
        rel_path: &str,
        content: &[u8],
    ) -> Result<String, String> {
        let hash = sha256_hex(content);
        let key = skill_file_key(workspace_id, rel_path);
        let mut guard = self
            .trust_map()
            .lock()
            .map_err(|_| "workspace hooks lock poisoned".to_string())?;
        let mut next = guard.clone();
        next.insert(key, hash.clone());
        self.save_map(&next)?;
        *guard = next;
        Ok(hash)
    }

    /// 校验整个项目技能目录包的零信任 SHA-256 指纹（目录内任意符号链接/重解析点均 fail-closed）。
    pub fn is_project_skill_bundle_trusted(
        &self,
        workspace_id: &str,
        dir_rel_path: &str,
        skill_dir: &Path,
    ) -> Result<(bool, String, Option<String>), String> {
        let meta = fs::symlink_metadata(skill_dir)
            .map_err(|e| format!("无法读取技能目录元数据：{e}"))?;
        if is_reparse_or_symlink(&meta) || !meta.file_type().is_dir() {
            return Err("安全拦截：技能目录为符号链接或非目录".to_string());
        }
        let norm_dir = normalize_skill_rel_input(dir_rel_path)?;
        let (bundle_sha, _, _) = compute_skill_dir_bundle_sha256(skill_dir)?;
        let key = skill_bundle_key(workspace_id, &norm_dir);
        let trusted_sha = self
            .trust_map()
            .lock()
            .ok()
            .and_then(|g| g.get(&key).cloned());
        let trusted = trusted_sha.as_deref() == Some(bundle_sha.as_str());
        Ok((trusted, bundle_sha, trusted_sha))
    }

    /// 显式信任整个项目技能目录包（同时在 `SKILL.md` 存在时写入旧版单文件键）。
    pub fn trust_project_skill_bundle(
        &self,
        workspace_id: &str,
        workspace_root: &Path,
        dir_rel_path: &str,
    ) -> Result<String, String> {
        let norm = normalize_skill_rel_input(dir_rel_path)?;
        let target = ensure_no_symlink_components(workspace_root, &norm)?;
        let canon_root =
            fs::canonicalize(workspace_root).map_err(|e| format!("无法解析工作区根目录：{e}"))?;
        let canon_dir =
            fs::canonicalize(&target).map_err(|e| format!("未找到项目技能目录：{e}"))?;
        if !mio_model::path_starts_with_os(&canon_dir, &canon_root) || !canon_dir.is_dir() {
            return Err("安全拦截：技能目录位于工作区之外或非目录。".to_string());
        }
        let dir_rel = relative_slash(&canon_root, &canon_dir, &norm);
        let (bundle_sha, _, _) = compute_skill_dir_bundle_sha256(&canon_dir)?;
        let skill_md_path = canon_dir.join("SKILL.md");
        let md_sha = read_bounded_skill_bytes(&skill_md_path)
            .ok()
            .map(|bytes| sha256_hex(&bytes));
        let mut guard = self
            .trust_map()
            .lock()
            .map_err(|_| "workspace hooks lock poisoned".to_string())?;
        let mut next = guard.clone();
        next.insert(skill_bundle_key(workspace_id, &dir_rel), bundle_sha.clone());
        if let Some(sha) = md_sha {
            next.insert(skill_file_key(workspace_id, &format!("{dir_rel}/SKILL.md")), sha);
        }
        self.save_map(&next)?;
        *guard = next;
        Ok(bundle_sha)
    }

    /// 校验工作区技能目录或其 `SKILL.md` 的围栏与可选 SHA-256（兼容单文件哈希与整包哈希），同时写入双键白名单。
    pub fn trust_project_skill_file(
        &self,
        workspace_id: &str,
        workspace_root: &Path,
        rel_path: &str,
        expected_sha256: Option<&str>,
    ) -> Result<(String, String), String> {
        let norm = normalize_skill_rel_input(rel_path)?;
        let target = ensure_no_symlink_components(workspace_root, &norm)?;
        let canon_root =
            fs::canonicalize(workspace_root).map_err(|e| format!("无法解析工作区根目录：{e}"))?;
        let canon_target =
            fs::canonicalize(&target).map_err(|e| format!("未找到项目技能文件或目录：{e}"))?;
        if !mio_model::path_starts_with_os(&canon_target, &canon_root) {
            return Err("安全拦截：技能路径位于工作区之外。".to_string());
        }
        let (canon_dir, skill_md_path) = if canon_target.is_dir() {
            let md = canon_target.join("SKILL.md");
            (canon_target, md)
        } else if canon_target.is_file()
            && canon_target
                .file_name()
                .and_then(|n| n.to_str())
                .is_some_and(|n| n.eq_ignore_ascii_case("SKILL.md"))
        {
            let parent = canon_target
                .parent()
                .ok_or_else(|| "技能文件路径缺少父目录。".to_string())?
                .to_path_buf();
            (parent, canon_target)
        } else {
            return Err("仅允许信任工作区技能目录或其 SKILL.md 文件。".to_string());
        };
        let dir_rel = relative_slash(&canon_root, &canon_dir, strip_skill_md_suffix(&norm));
        if !has_project_skill_prefix(&dir_rel) {
            return Err(
                "仅允许信任 `.agents/skills/`、`skills/` 或 `.mio/skills/` 下的具体技能目录。".to_string(),
            );
        }
        let bytes = read_bounded_skill_bytes(&skill_md_path)?;
        let skill_md_sha = sha256_hex(&bytes);
        let (bundle_sha, _, _) = compute_skill_dir_bundle_sha256(&canon_dir)?;
        if let Some(exp) = expected_sha256.map(str::trim).filter(|s| !s.is_empty()) {
            if !exp.eq_ignore_ascii_case(&bundle_sha) && !exp.eq_ignore_ascii_case(&skill_md_sha) {
                return Err(
                    "项目技能文件内容已变更，SHA-256 指纹不匹配，请重新审查后再信任。".to_string(),
                );
            }
        }
        let loc = format!("{dir_rel}/SKILL.md");
        let mut guard = self
            .trust_map()
            .lock()
            .map_err(|_| "workspace hooks lock poisoned".to_string())?;
        let mut next = guard.clone();
        next.insert(skill_bundle_key(workspace_id, &dir_rel), bundle_sha.clone());
        next.insert(skill_file_key(workspace_id, &loc), skill_md_sha);
        self.save_map(&next)?;
        *guard = next;
        Ok((loc, bundle_sha))
    }

    /// 原子撤销指定项目技能的整包信任键及所有旧版单文件信任键。
    pub fn revoke_project_skill(
        &self,
        workspace_id: &str,
        path_or_dir: &str,
    ) -> Result<bool, String> {
        let norm = normalize_skill_rel_input(path_or_dir)?;
        let dir_rel = strip_skill_md_suffix(&norm);
        if !has_project_skill_prefix(dir_rel) {
            return Err("非法项目技能路径。".to_string());
        }
        let bundle_key = skill_bundle_key(workspace_id, dir_rel);
        let file_exact = skill_file_key(workspace_id, dir_rel);
        let file_prefix = format!("{file_exact}/");
        let mut guard = self
            .trust_map()
            .lock()
            .map_err(|_| "workspace hooks lock poisoned".to_string())?;
        let mut next = guard.clone();
        let before = next.len();
        next.remove(&bundle_key);
        next.remove(&file_exact);
        next.retain(|k, _| !k.starts_with(&file_prefix));
        if next.len() == before {
            return Ok(false);
        }
        self.save_map(&next)?;
        *guard = next;
        Ok(true)
    }

    /// 按优先级（`.agents/skills` > `skills` > `.mio/skills`）扫描并去重项目技能及整包零信任状态。
    pub fn inspect_project_skills(
        &self,
        workspace_id: &str,
        workspace_root: &Path,
    ) -> Vec<ProjectSkillStatusDto> {
        let Ok(canon_root) = fs::canonicalize(workspace_root) else {
            return Vec::new();
        };
        let trusted_snapshot = self
            .trust_map()
            .lock()
            .map(|g| g.clone())
            .unwrap_or_default();
        let mut seen_names: HashSet<String> = HashSet::new();
        let mut out: Vec<ProjectSkillStatusDto> = Vec::new();

        for subdir in PROJECT_SKILL_SUBDIRS {
            let Ok(base_path) = ensure_no_symlink_components(workspace_root, subdir) else {
                continue;
            };
            let Ok(canon_base) = fs::canonicalize(&base_path) else {
                continue;
            };
            if !mio_model::path_starts_with_os(&canon_base, &canon_root) || !canon_base.is_dir() {
                continue;
            }
            let Ok(rd) = fs::read_dir(&canon_base) else {
                continue;
            };
            let mut entries: Vec<_> = rd.flatten().collect();
            entries.sort_by_key(|e| e.file_name());
            for entry in entries {
                let name = entry.file_name().to_string_lossy().to_string();
                if name.starts_with('.') || seen_names.contains(&name) {
                    continue;
                }
                let dir_path = entry.path();
                let Ok(dir_meta) = fs::symlink_metadata(&dir_path) else {
                    continue;
                };
                let dir_rel_path = format!("{subdir}/{name}");
                let rel_path = format!("{dir_rel_path}/SKILL.md");
                if is_reparse_or_symlink(&dir_meta) {
                    let trusted_sha256 = trusted_snapshot
                        .get(&skill_bundle_key(workspace_id, &dir_rel_path))
                        .or_else(|| trusted_snapshot.get(&skill_file_key(workspace_id, &rel_path)))
                        .cloned();
                    seen_names.insert(name.clone());
                    out.push(ProjectSkillStatusDto {
                        name,
                        rel_path,
                        dir_rel_path,
                        description: String::new(),
                        trusted: false,
                        tampered: true,
                        sha256: String::new(),
                        trusted_sha256,
                        allowed_tools: Vec::new(),
                        auxiliary_files: Vec::new(),
                        size_bytes: 0,
                        content_preview: String::new(),
                        content_truncated: false,
                    });
                    continue;
                }
                if !dir_meta.file_type().is_dir() {
                    continue;
                }
                let Ok(canon_dir) = fs::canonicalize(&dir_path) else {
                    continue;
                };
                if !mio_model::path_starts_with_os(&canon_dir, &canon_root) {
                    continue;
                }
                let skill_md = canon_dir.join("SKILL.md");
                let Ok(md_meta) = fs::symlink_metadata(&skill_md) else {
                    continue;
                };
                let dir_rel_path = relative_slash(&canon_root, &canon_dir, &dir_rel_path);
                let rel_path = format!("{dir_rel_path}/SKILL.md");
                let trusted_bundle = trusted_snapshot
                    .get(&skill_bundle_key(workspace_id, &dir_rel_path))
                    .cloned();
                let trusted_file = trusted_snapshot
                    .get(&skill_file_key(workspace_id, &rel_path))
                    .cloned();
                if is_reparse_or_symlink(&md_meta) || !md_meta.file_type().is_file() {
                    seen_names.insert(name.clone());
                    out.push(ProjectSkillStatusDto {
                        name,
                        rel_path,
                        dir_rel_path,
                        description: String::new(),
                        trusted: false,
                        tampered: true,
                        sha256: String::new(),
                        trusted_sha256: trusted_bundle.or(trusted_file),
                        allowed_tools: Vec::new(),
                        auxiliary_files: Vec::new(),
                        size_bytes: 0,
                        content_preview: String::new(),
                        content_truncated: false,
                    });
                    continue;
                }
                let Ok(raw_bytes) = read_bounded_skill_bytes(&skill_md) else {
                    continue;
                };
                let raw_text = String::from_utf8_lossy(&raw_bytes);
                let (_, description) = parse_skill_frontmatter(&raw_text, &name);
                let allowed_tools = parse_allowed_tools(&raw_text);
                let (preview_slice, content_truncated) =
                    truncate_utf8_bytes(&raw_text, MAX_PROJECT_SKILL_PREVIEW_BYTES);
                let content_preview = preview_slice.to_string();
                let skill_md_sha = sha256_hex(&raw_bytes);
                let (sha256, auxiliary_files, size_bytes, trusted, trusted_sha256, tampered) =
                    match compute_skill_dir_bundle_sha256(&canon_dir) {
                        Ok((bundle_sha, aux, total_bytes)) => {
                            let bundle_ok =
                                trusted_bundle.as_deref() == Some(bundle_sha.as_str());
                            let legacy_ok = aux.is_empty()
                                && trusted_file.as_deref() == Some(skill_md_sha.as_str());
                            let trusted = bundle_ok || legacy_ok;
                            let tr_sha = trusted_bundle.or(trusted_file);
                            let tampered = tr_sha.is_some() && !trusted;
                            (bundle_sha, aux, total_bytes, trusted, tr_sha, tampered)
                        }
                        Err(_) => {
                            let aux = list_skill_auxiliary_files(&canon_dir, 64);
                            let tr_sha = trusted_bundle.or(trusted_file);
                            (
                                String::new(),
                                aux,
                                raw_bytes.len() as u64,
                                false,
                                tr_sha,
                                true,
                            )
                        }
                    };
                seen_names.insert(name.clone());
                out.push(ProjectSkillStatusDto {
                    name,
                    rel_path,
                    dir_rel_path,
                    description,
                    trusted,
                    tampered,
                    sha256,
                    trusted_sha256,
                    allowed_tools,
                    auxiliary_files,
                    size_bytes,
                    content_preview,
                    content_truncated,
                });
            }
        }
        out.sort_by(|a, b| a.name.cmp(&b.name));
        out
    }
}

#[cfg(test)]
mod tests {
    use crate::workspace_hooks::WorkspaceHooksManager;
    use std::fs;
    use std::path::Path;
    use uuid::Uuid;

    fn create_dir_link(link: &Path, target: &Path) {
        #[cfg(unix)]
        std::os::unix::fs::symlink(target, link).unwrap();
        #[cfg(windows)]
        {
            let out = std::process::Command::new("cmd")
                .args(["/C", "mklink", "/J"])
                .arg(link)
                .arg(target)
                .output()
                .unwrap();
            assert!(out.status.success(), "mklink /J must succeed: {:?}", out);
        }
    }

    fn remove_dir_link(link: &Path) {
        let _ = fs::remove_dir(link);
    }

    #[test]
    fn inspect_project_skills_scans_three_subdirs_dedups_and_truncates_utf8() {
        let dir = std::env::temp_dir().join(format!("mio_pst_scan_{}", Uuid::new_v4()));
        let ws = dir.join("ws");
        fs::create_dir_all(ws.join(".agents/skills/dup/references")).unwrap();
        fs::create_dir_all(ws.join("skills/dup")).unwrap();
        fs::create_dir_all(ws.join("skills/only-skills")).unwrap();
        fs::create_dir_all(ws.join(".mio/skills/only-mio")).unwrap();

        fs::write(
            ws.join(".agents/skills/dup/SKILL.md"),
            "---\nname: dup\ndescription: Winner from agents\nallowed-tools: [memory_read, skill]\n---\n# Dup Winner\n",
        )
        .unwrap();
        fs::write(ws.join(".agents/skills/dup/references/api.md"), "api doc").unwrap();
        fs::write(
            ws.join("skills/dup/SKILL.md"),
            "---\nname: dup\ndescription: Shadowed from skills\n---\n# Shadow\n",
        )
        .unwrap();
        fs::write(
            ws.join("skills/only-skills/SKILL.md"),
            "---\nname: only-skills\ndescription: From skills dir\n---\n# Only\n",
        )
        .unwrap();
        // Multibyte CJK body crossing 16 KiB boundary to verify UTF-8 char-boundary truncation
        let long_body = "中".repeat(7000);
        fs::write(
            ws.join(".mio/skills/only-mio/SKILL.md"),
            format!("---\nname: only-mio\ndescription: From dot mio\n---\n{long_body}"),
        )
        .unwrap();

        let mgr = WorkspaceHooksManager::open(&dir);
        let items = mgr.inspect_project_skills("ws1", &ws);
        let names: Vec<&str> = items.iter().map(|i| i.name.as_str()).collect();
        assert_eq!(names, vec!["dup", "only-mio", "only-skills"]);

        let dup = items.iter().find(|i| i.name == "dup").unwrap();
        assert_eq!(dup.dir_rel_path, ".agents/skills/dup");
        assert_eq!(dup.rel_path, ".agents/skills/dup/SKILL.md");
        assert_eq!(dup.description, "Winner from agents");
        assert_eq!(dup.allowed_tools, vec!["memory_read", "skill"]);
        assert_eq!(dup.auxiliary_files, vec!["references/api.md"]);
        assert!(!dup.trusted);
        assert!(!dup.tampered);
        assert!(!dup.content_truncated);

        let mio_item = items.iter().find(|i| i.name == "only-mio").unwrap();
        assert_eq!(mio_item.dir_rel_path, ".mio/skills/only-mio");
        assert!(mio_item.content_truncated);
        assert!(mio_item.content_preview.len() <= 16 * 1024);
        assert!(mio_item.content_preview.is_char_boundary(mio_item.content_preview.len()));

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn bundle_trust_covers_auxiliary_files_and_revoke_project_skill_clears_both_keys() {
        let dir = std::env::temp_dir().join(format!("mio_pst_bundle_{}", Uuid::new_v4()));
        let ws = dir.join("ws");
        let skill_dir = ws.join(".agents/skills/demo");
        fs::create_dir_all(skill_dir.join("references")).unwrap();
        let md_bytes = b"---\nname: demo\ndescription: bundle test\n---\n# Demo\n";
        fs::write(skill_dir.join("SKILL.md"), md_bytes).unwrap();
        fs::write(skill_dir.join("references/api.md"), b"v1").unwrap();

        let mgr = WorkspaceHooksManager::open(&dir);
        let (loc, bundle_sha) = mgr
            .trust_project_skill_file("ws1", &ws, ".agents/skills/demo/SKILL.md", None)
            .unwrap();
        assert_eq!(loc, ".agents/skills/demo/SKILL.md");
        assert!(mgr.is_project_skill_trusted("ws1", &loc, md_bytes).0);
        let (ok, cur_sha, tr_sha) = mgr
            .is_project_skill_bundle_trusted("ws1", ".agents/skills/demo", &skill_dir)
            .unwrap();
        assert!(ok);
        assert_eq!(cur_sha, bundle_sha);
        assert_eq!(tr_sha.as_deref(), Some(bundle_sha.as_str()));

        let st_ok = mgr.inspect_project_skills("ws1", &ws);
        assert!(st_ok[0].trusted);
        assert!(!st_ok[0].tampered);

        // Editing an auxiliary file must invalidate bundle trust and flip tampered=true
        fs::write(skill_dir.join("references/api.md"), b"v2-tampered").unwrap();
        let (ok2, cur2, tr2) = mgr
            .is_project_skill_bundle_trusted("ws1", ".agents/skills/demo", &skill_dir)
            .unwrap();
        assert!(!ok2);
        assert_ne!(cur2, bundle_sha);
        assert_eq!(tr2.as_deref(), Some(bundle_sha.as_str()));

        let st_bad = mgr.inspect_project_skills("ws1", &ws);
        assert!(!st_bad[0].trusted);
        assert!(st_bad[0].tampered);

        // Re-trust via bundle API, then revoke_project_skill clears BOTH bundle and file keys
        let re_sha = mgr
            .trust_project_skill_bundle("ws1", &ws, ".agents/skills/demo")
            .unwrap();
        assert_eq!(re_sha, cur2);
        assert!(mgr
            .revoke_project_skill("ws1", ".agents/skills/demo/SKILL.md")
            .unwrap());
        assert!(
            !mgr.is_project_skill_bundle_trusted("ws1", ".agents/skills/demo", &skill_dir)
                .unwrap()
                .0
        );
        assert!(!mgr.is_project_skill_trusted("ws1", &loc, md_bytes).0);
        assert!(
            !mgr.revoke_project_skill("ws1", ".agents/skills/demo")
                .unwrap()
        );

        // Re-trust and verify WorkspaceHooksManager::revoke cascades skill_bundle:{ws}:*
        mgr.trust_project_skill_bundle("ws1", &ws, ".agents/skills/demo")
            .unwrap();
        assert!(mgr.revoke("ws1").unwrap());
        assert!(
            !mgr.is_project_skill_bundle_trusted("ws1", ".agents/skills/demo", &skill_dir)
                .unwrap()
                .0
        );

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn project_skill_symlink_or_junction_fails_closed() {
        let dir = std::env::temp_dir().join(format!("mio_pst_sym_{}", Uuid::new_v4()));
        let ws = dir.join("ws");
        let outside = dir.join("outside");
        let sym_skill = ws.join(".agents").join("skills").join("sym-skill");
        fs::create_dir_all(sym_skill.join("references")).unwrap();
        fs::create_dir_all(&outside).unwrap();
        fs::write(outside.join("secret.md"), "secret").unwrap();
        fs::write(outside.join("SKILL.md"), "---\nname: link-root\ndescription: ext\n---\n").unwrap();
        fs::write(
            sym_skill.join("SKILL.md"),
            "---\nname: sym-skill\ndescription: has link\n---\n# Sym\n",
        )
        .unwrap();

        let inner_link = sym_skill.join("references").join("ext");
        let root_link = ws.join(".agents").join("skills").join("link-root");
        create_dir_link(&inner_link, &outside);
        create_dir_link(&root_link, &outside);

        let mgr = WorkspaceHooksManager::open(&dir);
        let items = mgr.inspect_project_skills("ws1", &ws);
        let inner = items.iter().find(|i| i.name == "sym-skill").unwrap();
        assert!(!inner.trusted);
        assert!(inner.tampered);
        assert!(inner.sha256.is_empty());

        let root_item = items.iter().find(|i| i.name == "link-root").unwrap();
        assert!(!root_item.trusted);
        assert!(root_item.tampered);
        assert!(root_item.sha256.is_empty());
        assert!(root_item.content_preview.is_empty());

        assert!(mgr
            .is_project_skill_bundle_trusted("ws1", ".agents/skills/sym-skill", &sym_skill)
            .is_err());
        assert!(mgr
            .trust_project_skill_bundle("ws1", &ws, ".agents/skills/sym-skill")
            .is_err());
        assert!(mgr
            .trust_project_skill_file("ws1", &ws, ".agents/skills/sym-skill/SKILL.md", None)
            .is_err());
        assert!(mgr
            .trust_project_skill_bundle("ws1", &ws, ".agents/skills/link-root")
            .is_err());

        remove_dir_link(&inner_link);
        remove_dir_link(&root_link);
        let _ = fs::remove_dir_all(&dir);
    }
}
