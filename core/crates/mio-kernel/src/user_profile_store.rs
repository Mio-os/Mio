//! 用户资料与头像持久化存储（严格限制头像路径落于 `avatar_dir` 内部并强制 10 MiB 体积上限）。

use crate::node_stores::{now_ms, read_json_bounded};
use mio_db::MioDb;
use mio_model::{UserProfileDto, UserProfilePatchDto};
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::fs;
use std::io::Read;
use std::path::{Component, Path, PathBuf, Prefix};
use std::sync::{Arc, Mutex};
use std::time::UNIX_EPOCH;

pub(crate) const NS_USER_PROFILE: &str = "user_profile";
pub const MAX_AVATAR_BYTES: usize = 10 * 1024 * 1024;

#[derive(Debug, Clone, Serialize, Deserialize)]
struct PersistedUserProfile {
    name: String,
    #[serde(default)]
    persona: String,
    #[serde(default)]
    avatar_path: String,
    #[serde(default)]
    avatar_version: String,
}

impl Default for PersistedUserProfile {
    fn default() -> Self {
        Self {
            name: "Mio 用户".to_string(),
            persona: String::new(),
            avatar_path: String::new(),
            avatar_version: String::new(),
        }
    }
}

#[derive(Clone)]
pub struct UserProfileStore {
    db: Option<MioDb>,
    file_path: PathBuf,
    avatar_dir: PathBuf,
    state: Arc<Mutex<PersistedUserProfile>>,
}

impl UserProfileStore {
    pub fn open(data_dir: &Path) -> Self {
        let file_path = data_dir.join("user_profile.json");
        let avatar_dir = data_dir.join("avatars");
        let loaded: PersistedUserProfile =
            read_json_bounded(&file_path, 1024 * 1024).unwrap_or_default();
        Self {
            db: None,
            file_path,
            avatar_dir,
            state: Arc::new(Mutex::new(loaded)),
        }
    }

    /// 优先读写 `mio.db` `server_setting`（`namespace = "user_profile"`，与 JVM `ServerUserProfileRepositoryImpl` 1:1 互通）；
    /// 首次从旧版 Rust 升级时若库中无记录且存在历史 `user_profile.json`，自动迁移写入 `server_setting`。
    pub fn open_with_db(data_dir: &Path, db: MioDb) -> Self {
        let file_path = data_dir.join("user_profile.json");
        let avatar_dir = data_dir.join("avatars");
        let rows = db.list_server_settings(NS_USER_PROFILE).unwrap_or_default();
        let (loaded, migrated_legacy) = if !rows.is_empty() {
            let map: HashMap<String, String> = rows.into_iter().collect();
            let avatar_path = map.get("avatar").cloned().unwrap_or_default();
            let avatar_version = map
                .get("avatar_version")
                .cloned()
                .filter(|v| !v.trim().is_empty())
                .or_else(|| {
                    resolve_contained_avatar_path(&avatar_dir, &avatar_path, "load")
                        .map(|p| avatar_version_for(&p))
                })
                .unwrap_or_default();
            (
                PersistedUserProfile {
                    name: map
                        .get("name")
                        .cloned()
                        .unwrap_or_else(|| PersistedUserProfile::default().name),
                    persona: map.get("persona").cloned().unwrap_or_default(),
                    avatar_path,
                    avatar_version,
                },
                false,
            )
        } else if let Some(legacy) =
            read_json_bounded::<PersistedUserProfile>(&file_path, 1024 * 1024)
        {
            (legacy, true)
        } else {
            (PersistedUserProfile::default(), false)
        };
        let store = Self {
            db: Some(db),
            file_path,
            avatar_dir,
            state: Arc::new(Mutex::new(loaded.clone())),
        };
        if migrated_legacy {
            let _ = store.persist_locked(&loaded);
        }
        store
    }

    pub fn get(&self) -> UserProfileDto {
        let guard = self.state.lock().expect("user profile lock poisoned");
        self.to_dto(&guard)
    }

    pub fn patch(&self, req: &UserProfilePatchDto) -> Result<UserProfileDto, String> {
        let mut guard = self.state.lock().expect("user profile lock poisoned");
        let mut next = guard.clone();
        if let Some(name) = &req.name {
            next.name = name.clone();
        }
        if let Some(persona) = &req.persona {
            next.persona = persona.clone();
        }
        let old_avatar_to_remove = if req.clear_avatar {
            next.avatar_path.clear();
            next.avatar_version.clear();
            Some(guard.avatar_path.clone())
        } else {
            None
        };
        self.persist_locked(&next)?;
        if let Some(old) = old_avatar_to_remove {
            self.remove_contained_avatar(&old, None, "clear_remove");
        }
        *guard = next;
        Ok(self.to_dto(&guard))
    }

    pub fn read_avatar_bytes(&self) -> Option<Vec<u8>> {
        self.read_avatar_with_version().map(|(bytes, _)| bytes)
    }

    pub fn read_avatar_with_version(&self) -> Option<(Vec<u8>, String)> {
        let (path, stored_version) = {
            let guard = self.state.lock().expect("user profile lock poisoned");
            (guard.avatar_path.clone(), guard.avatar_version.clone())
        };
        let resolved = resolve_contained_avatar_path(&self.avatar_dir, &path, "read")?;
        let file = fs::File::open(&resolved).ok()?;
        let mut buf = Vec::new();
        file.take((MAX_AVATAR_BYTES as u64) + 1)
            .read_to_end(&mut buf)
            .ok()?;
        if buf.is_empty() || buf.len() > MAX_AVATAR_BYTES {
            tracing::warn!(
                path = %resolved.display(),
                bytes = buf.len(),
                max_bytes = MAX_AVATAR_BYTES,
                "Refusing avatar file that is empty or exceeds MAX_AVATAR_BYTES"
            );
            return None;
        }
        let version = if stored_version.is_empty() {
            avatar_version_for(&resolved)
        } else {
            stored_version
        };
        Some((buf, version))
    }

    /// 零堆分配校验当前头像是否合法且体积处于 `(0, MAX_AVATAR_BYTES]` 范围内（供未鉴权 `/auth/status` 调用）。
    pub fn has_valid_avatar(&self) -> bool {
        let path = self
            .state
            .lock()
            .expect("user profile lock poisoned")
            .avatar_path
            .clone();
        resolve_contained_avatar_path(&self.avatar_dir, &path, "stat")
            .is_some_and(|resolved| is_within_avatar_size_cap(&resolved))
    }

    pub fn save_avatar_bytes(&self, bytes: &[u8]) -> Result<UserProfileDto, String> {
        if bytes.is_empty() {
            return Err("Empty avatar bytes".to_string());
        }
        if bytes.len() > MAX_AVATAR_BYTES {
            return Err(format!(
                "Avatar payload exceeds 10 MiB limit ({} > {} bytes)",
                bytes.len(),
                MAX_AVATAR_BYTES
            ));
        }
        fs::create_dir_all(&self.avatar_dir).map_err(|e| e.to_string())?;
        let now = now_ms();
        let rand_suffix = &uuid::Uuid::new_v4().simple().to_string()[..8];
        let version = format!("{now}_{rand_suffix}");
        let out = self.avatar_dir.join(format!("user_{version}.jpg"));
        let tmp = self.avatar_dir.join(format!(".user_{version}.jpg.tmp"));
        {
            use std::io::Write;
            let mut f = fs::File::create(&tmp).map_err(|e| e.to_string())?;
            if let Err(err) = f.write_all(bytes).and_then(|()| f.sync_all()) {
                let _ = fs::remove_file(&tmp);
                return Err(err.to_string());
            }
        }
        if let Err(err) = fs::rename(&tmp, &out) {
            let _ = fs::remove_file(&tmp);
            return Err(err.to_string());
        }
        let new_canon = fs::canonicalize(&out).ok();

        let mut guard = self.state.lock().expect("user profile lock poisoned");
        let mut next = guard.clone();
        next.avatar_path = out.to_string_lossy().to_string();
        next.avatar_version = version;
        if let Err(err) = self.persist_locked(&next) {
            let _ = fs::remove_file(&out);
            return Err(err);
        }
        let old = std::mem::replace(&mut guard.avatar_path, next.avatar_path);
        guard.avatar_version = next.avatar_version;
        if !old.is_empty() && old != guard.avatar_path {
            self.remove_contained_avatar(&old, new_canon.as_deref(), "replace_remove");
        }
        Ok(self.to_dto(&guard))
    }

    fn remove_contained_avatar(&self, raw_path: &str, keep_canon: Option<&Path>, action: &str) {
        let Some(old_canon) = resolve_contained_avatar_path(&self.avatar_dir, raw_path, action)
        else {
            return;
        };
        if keep_canon == Some(old_canon.as_path()) {
            return;
        }
        let _ = fs::remove_file(old_canon);
    }

    fn persist_locked(&self, state: &PersistedUserProfile) -> Result<(), String> {
        if let Some(ref db) = self.db {
            db.upsert_server_setting(NS_USER_PROFILE, "name", &state.name)
                .map_err(|e| e.to_string())?;
            db.upsert_server_setting(NS_USER_PROFILE, "avatar", &state.avatar_path)
                .map_err(|e| e.to_string())?;
            db.upsert_server_setting(NS_USER_PROFILE, "avatar_version", &state.avatar_version)
                .map_err(|e| e.to_string())?;
            db.upsert_server_setting(NS_USER_PROFILE, "persona", &state.persona)
                .map_err(|e| e.to_string())?;
            return Ok(());
        }
        crate::creation_workers::atomic_write_json(&self.file_path, state)
    }

    fn to_dto(&self, p: &PersistedUserProfile) -> UserProfileDto {
        let contained = resolve_contained_avatar_path(&self.avatar_dir, &p.avatar_path, "stat")
            .filter(|resolved| is_within_avatar_size_cap(resolved));
        let has_avatar = contained.is_some();
        let avatar_version = match contained {
            Some(ref resolved) if p.avatar_version.is_empty() => avatar_version_for(resolved),
            Some(_) => p.avatar_version.clone(),
            None => String::new(),
        };
        UserProfileDto {
            name: p.name.clone(),
            persona: p.persona.clone(),
            avatar_version,
            has_avatar,
        }
    }
}

/// 在触发任何 `fs::canonicalize` / `fs::metadata` 之前，拦截 NUL、Windows UNC/设备路径
///（`\\server\share`、`//server/share`、非空 authority 的 `file://host/...`、`file:////...`、`Prefix::UNC`/`VerbatimUNC`/`DeviceNS`）
/// 以及 NTFS Alternate Data Streams（常规段内含 `:`），防止 Windows 出站 SMB NTLM 泄漏。
pub fn parse_safe_local_file_path(raw: &str) -> Option<PathBuf> {
    let trimmed = raw.trim();
    if trimmed.is_empty()
        || trimmed.contains('\0')
        || trimmed.starts_with(r"\\")
        || trimmed.starts_with("//")
        || trimmed.starts_with(r"\/")
        || trimmed.starts_with(r"/\")
    {
        return None;
    }
    let candidate = if trimmed
        .as_bytes()
        .get(..7)
        .is_some_and(|prefix| prefix.eq_ignore_ascii_case(b"file://"))
    {
        let after_scheme = &trimmed[7..];
        if !after_scheme.starts_with('/') {
            return None;
        }
        let decoded = percent_decode_utf8(after_scheme);
        if decoded.contains('\0') {
            return None;
        }
        let rest = decoded.strip_prefix('/')?;
        if rest.is_empty() || rest.starts_with('/') || rest.starts_with('\\') {
            return None;
        }
        let bytes = rest.as_bytes();
        if bytes.len() >= 2 && bytes[0].is_ascii_alphabetic() && bytes[1] == b':' {
            PathBuf::from(rest)
        } else {
            PathBuf::from(format!("/{rest}"))
        }
    } else {
        PathBuf::from(trimmed)
    };
    if has_unsafe_path_components(&candidate) {
        return None;
    }
    Some(candidate)
}

fn has_unsafe_path_components(path: &Path) -> bool {
    path.components().any(|c| match c {
        Component::Prefix(p) => matches!(
            p.kind(),
            Prefix::UNC(_, _)
                | Prefix::VerbatimUNC(_, _)
                | Prefix::DeviceNS(_)
                | Prefix::Verbatim(_)
        ),
        Component::Normal(seg) => seg.to_string_lossy().contains(':'),
        _ => false,
    })
}

fn percent_decode_utf8(input: &str) -> String {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let (Some(h), Some(l)) = (hex_nibble(bytes[i + 1]), hex_nibble(bytes[i + 2])) {
                out.push((h << 4) | l);
                i += 3;
                continue;
            }
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8(out).unwrap_or_else(|_| input.to_string())
}

fn hex_nibble(b: u8) -> Option<u8> {
    match b {
        b'0'..=b'9' => Some(b - b'0'),
        b'a'..=b'f' => Some(b - b'a' + 10),
        b'A'..=b'F' => Some(b - b'A' + 10),
        _ => None,
    }
}

fn is_within_avatar_size_cap(path: &Path) -> bool {
    fs::metadata(path)
        .map(|m| m.is_file() && m.len() > 0 && m.len() <= MAX_AVATAR_BYTES as u64)
        .unwrap_or(false)
}

/// 严格校验头像文件路径必须规范化落于 `avatar_dir` 内且为普通文件，阻断篡改 DB/备份、UNC SMB 泄漏或符号链接逃逸。
fn resolve_contained_avatar_path(avatar_dir: &Path, raw_path: &str, action: &str) -> Option<PathBuf> {
    let trimmed = raw_path.trim();
    if trimmed.is_empty() {
        return None;
    }
    let Some(candidate) = parse_safe_local_file_path(trimmed) else {
        tracing::warn!(
            action = action,
            "Refusing unsafe UNC/device/ADS avatar path before canonicalization"
        );
        return None;
    };
    let Ok(canon_dir) = fs::canonicalize(avatar_dir) else {
        tracing::warn!(
            action = action,
            avatar_dir = %avatar_dir.display(),
            "Refusing avatar path because avatar_dir cannot be canonicalized"
        );
        return None;
    };
    if !canon_dir.is_dir() {
        tracing::warn!(
            action = action,
            avatar_dir = %canon_dir.display(),
            "Refusing avatar path because avatar_dir is not a directory"
        );
        return None;
    }
    let Ok(resolved) = fs::canonicalize(&candidate) else {
        if fs::symlink_metadata(&candidate).is_ok() {
            tracing::warn!(
                action = action,
                path = %candidate.display(),
                "Refusing broken or inaccessible avatar symlink"
            );
        }
        return None;
    };
    if !mio_model::path_starts_with_os(&resolved, &canon_dir)
        || mio_model::path_eq_os(&resolved, &canon_dir)
        || !resolved.is_file()
    {
        tracing::warn!(
            action = action,
            path = %resolved.display(),
            avatar_dir = %canon_dir.display(),
            "Refusing avatar path outside avatar_dir containment"
        );
        return None;
    }
    Some(resolved)
}

fn avatar_version_for(path: &Path) -> String {
    fs::metadata(path)
        .ok()
        .and_then(|m| m.modified().ok())
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_millis().to_string())
        .unwrap_or_default()
}

#[cfg(test)]
mod tests {
    use super::*;
    use uuid::Uuid;

    enum TestLinkGuard {
        File(PathBuf),
        Dir(PathBuf),
    }

    impl Drop for TestLinkGuard {
        fn drop(&mut self) {
            match self {
                TestLinkGuard::File(p) => {
                    let _ = fs::remove_file(p);
                }
                TestLinkGuard::Dir(p) => {
                    let _ = fs::remove_dir(p);
                }
            }
        }
    }

    fn create_outside_escape_link(
        avatar_dir: &Path,
        outside_dir: &Path,
        outside_file: &Path,
    ) -> (TestLinkGuard, PathBuf) {
        #[cfg(unix)]
        {
            let link = avatar_dir.join("escape.jpg");
            std::os::unix::fs::symlink(outside_file, &link).expect("create unix symlink");
            (TestLinkGuard::File(link.clone()), link)
        }
        #[cfg(windows)]
        {
            let link = avatar_dir.join("escape.jpg");
            if std::os::windows::fs::symlink_file(outside_file, &link).is_ok() {
                return (TestLinkGuard::File(link.clone()), link);
            }
            let junc = avatar_dir.join("escape_dir");
            let out = std::process::Command::new("cmd")
                .args(["/C", "mklink", "/J"])
                .arg(&junc)
                .arg(outside_dir)
                .output()
                .expect("spawn mklink /J");
            assert!(out.status.success(), "mklink /J must succeed on Windows");
            let escaped = junc.join(outside_file.file_name().unwrap());
            (TestLinkGuard::Dir(junc), escaped)
        }
    }

    #[test]
    fn valid_avatar_roundtrip_replace_and_clear_work_inside_avatar_dir() {
        let dir = std::env::temp_dir().join(format!("mio_avatar_valid_{}", Uuid::new_v4()));
        let db = MioDb::open_in_memory().unwrap();
        let store = UserProfileStore::open_with_db(&dir, db.clone());

        assert!(store.read_avatar_bytes().is_none());
        assert!(!store.get().has_avatar);

        let png = b"\x89PNG\r\n\x1a\nvalid-avatar-1".to_vec();
        let dto = store.save_avatar_bytes(&png).unwrap();
        assert!(dto.has_avatar);
        assert!(!dto.avatar_version.is_empty());
        assert_eq!(store.read_avatar_bytes().as_deref(), Some(png.as_slice()));

        let stored_path = db
            .get_server_setting(NS_USER_PROFILE, "avatar")
            .unwrap()
            .expect("avatar path persisted");
        assert!(Path::new(&stored_path).is_file());

        // Clear removes the in-dir file and clears profile state
        let cleared = store
            .patch(&UserProfilePatchDto {
                name: None,
                persona: None,
                clear_avatar: true,
            })
            .unwrap();
        assert!(!cleared.has_avatar);
        assert!(store.read_avatar_bytes().is_none());
        assert!(
            !Path::new(&stored_path).exists(),
            "legitimate in-dir avatar must be removed on clear"
        );

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn tampered_outside_avatar_path_is_blocked_on_read_and_never_deleted_on_clear_or_replace() {
        let base = std::env::temp_dir().join(format!("mio_avatar_escape_{}", Uuid::new_v4()));
        let data_dir = base.join("data");
        let outside_dir = base.join("outside");
        fs::create_dir_all(&data_dir).unwrap();
        fs::create_dir_all(&outside_dir).unwrap();

        let secret = outside_dir.join("host_secret.txt");
        fs::write(&secret, b"TOP_SECRET_HOST_FILE").unwrap();

        // 1. Direct outside path injected into mio.db server_setting (simulating crafted DB/backup)
        let db = MioDb::open_in_memory().unwrap();
        db.upsert_server_setting(NS_USER_PROFILE, "name", "Attacker")
            .unwrap();
        db.upsert_server_setting(
            NS_USER_PROFILE,
            "avatar",
            &secret.to_string_lossy(),
        )
        .unwrap();

        let store = UserProfileStore::open_with_db(&data_dir, db.clone());
        assert!(
            store.read_avatar_bytes().is_none(),
            "read_avatar_bytes must refuse outside host path"
        );
        assert!(
            !store.get().has_avatar,
            "has_avatar must be false for outside host path"
        );

        // Clearing avatar must NOT delete the outside host file
        store
            .patch(&UserProfilePatchDto {
                name: None,
                persona: None,
                clear_avatar: true,
            })
            .unwrap();
        assert!(
            secret.is_file(),
            "clear_avatar must NEVER delete a file outside avatar_dir"
        );
        assert_eq!(fs::read(&secret).unwrap(), b"TOP_SECRET_HOST_FILE");

        // 2. Re-inject outside path and replace with a valid upload -> outside file still preserved
        db.upsert_server_setting(
            NS_USER_PROFILE,
            "avatar",
            &secret.to_string_lossy(),
        )
        .unwrap();
        let store2 = UserProfileStore::open_with_db(&data_dir, db.clone());
        assert!(store2.read_avatar_bytes().is_none());
        let valid_png = b"\x89PNG\r\n\x1a\nreplacement";
        store2.save_avatar_bytes(valid_png).unwrap();
        assert_eq!(
            store2.read_avatar_bytes().as_deref(),
            Some(valid_png.as_slice())
        );
        assert!(
            secret.is_file(),
            "save_avatar_bytes replace must NEVER delete an old path outside avatar_dir"
        );

        // 3. Symlink / NTFS Junction inside avatar_dir pointing outside must also be blocked on read & clear
        let avatar_dir = data_dir.join("avatars");
        fs::create_dir_all(&avatar_dir).unwrap();
        let (link_guard, escaped_path) =
            create_outside_escape_link(&avatar_dir, &outside_dir, &secret);
        db.upsert_server_setting(
            NS_USER_PROFILE,
            "avatar",
            &escaped_path.to_string_lossy(),
        )
        .unwrap();
        let store3 = UserProfileStore::open_with_db(&data_dir, db);
        assert!(
            store3.read_avatar_bytes().is_none(),
            "symlink/junction escape inside avatar_dir must be refused on read"
        );
        assert!(!store3.get().has_avatar);
        store3
            .patch(&UserProfilePatchDto {
                name: None,
                persona: None,
                clear_avatar: true,
            })
            .unwrap();
        assert!(
            secret.is_file(),
            "symlink/junction escape must NEVER delete target outside avatar_dir"
        );

        drop(link_guard);
        let _ = fs::remove_dir_all(&base);
    }

    #[test]
    fn save_avatar_bytes_enforces_empty_and_10_mib_size_cap() {
        let dir = std::env::temp_dir().join(format!("mio_avatar_cap_{}", Uuid::new_v4()));
        let db = MioDb::open_in_memory().unwrap();
        let store = UserProfileStore::open_with_db(&dir, db.clone());

        let empty_err = store
            .save_avatar_bytes(&[])
            .expect_err("empty avatar must be rejected");
        assert!(empty_err.contains("Empty"), "got: {empty_err}");

        let oversized = vec![0x89u8; MAX_AVATAR_BYTES + 1];
        let cap_err = store
            .save_avatar_bytes(&oversized)
            .expect_err("avatar > 10 MiB must be rejected");
        assert!(
            cap_err.contains("10 MiB") || cap_err.contains("exceeds"),
            "got: {cap_err}"
        );
        assert!(store.read_avatar_bytes().is_none());
        assert!(!store.has_valid_avatar());

        // 正例：精确边界 MAX_AVATAR_BYTES (10 MiB) 必须成功落盘与回读
        let mut exact_max = vec![0x42u8; MAX_AVATAR_BYTES];
        exact_max[..8].copy_from_slice(&[0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]);
        let dto = store
            .save_avatar_bytes(&exact_max)
            .expect("exact 10 MiB boundary must succeed");
        assert!(dto.has_avatar);
        assert!(store.has_valid_avatar());
        let read_back = store
            .read_avatar_bytes()
            .expect("exact 10 MiB boundary must read back");
        assert_eq!(read_back.len(), MAX_AVATAR_BYTES);

        // 反例：直接向 avatar_dir 放置 >10 MiB 文件并写入 DB，read_avatar_bytes 与 has_valid_avatar 必须有界拒收
        let giant_path = dir.join("avatars").join("giant_planted.png");
        fs::write(&giant_path, &oversized).unwrap();
        db.upsert_server_setting(NS_USER_PROFILE, "avatar", &giant_path.to_string_lossy())
            .unwrap();
        let store_giant = UserProfileStore::open_with_db(&dir, db.clone());
        assert!(
            !store_giant.has_valid_avatar(),
            "oversized planted avatar must fail has_valid_avatar"
        );
        assert!(
            !store_giant.get().has_avatar,
            "oversized planted avatar must report has_avatar=false"
        );
        assert!(
            store_giant.read_avatar_bytes().is_none(),
            "read_avatar_bytes must reject >10 MiB disk file without unbounded OOM read"
        );

        // 反例：Windows UNC / 设备路径 / file:// authority / ADS 在 canonicalize 前即刻拒收
        for unsafe_path in [
            r"\\attacker\share\evil.png",
            "//attacker/share/evil.png",
            r"\/attacker\share\evil.png",
            r"/\attacker/share/evil.png",
            "file:////attacker/share/evil.png",
            "file://attacker/share/evil.png",
            r"\\.\pipe\mio",
            r"\\?\UNC\attacker\share\evil.png",
            "file:///%5cattacker/share/evil.png",
            r"D:\avatars\evil.png:ads",
        ] {
            assert!(
                parse_safe_local_file_path(unsafe_path).is_none(),
                "unsafe path must be blocked before canonicalize: {unsafe_path}"
            );
            db.upsert_server_setting(NS_USER_PROFILE, "avatar", unsafe_path)
                .unwrap();
            let s = UserProfileStore::open_with_db(&dir, db.clone());
            assert!(!s.has_valid_avatar(), "UNC/device path: {unsafe_path}");
            assert!(s.read_avatar_bytes().is_none(), "UNC/device path: {unsafe_path}");
        }

        // 正例回归：中文/多字节 UTF-8 路径在字节索引 7 落于字符内部时绝不 panic，且支持完整头像读写闭环
        for utf8_path in [r"D:\文档\头像.png", r"C:\用户\data\avatars\user_1.jpg", "你好世界/a.png"] {
            assert!(
                parse_safe_local_file_path(utf8_path).is_some(),
                "multi-byte UTF-8 path must parse safely without panic: {utf8_path}"
            );
        }
        let cn_dir = dir.join("中文数据目录");
        fs::create_dir_all(&cn_dir).unwrap();
        let cn_db = MioDb::open_in_memory().unwrap();
        let cn_store = UserProfileStore::open_with_db(&cn_dir, cn_db.clone());
        let png8 = vec![0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00];
        let cn_dto = cn_store.save_avatar_bytes(&png8).expect("Chinese dir avatar save");
        assert!(cn_dto.has_avatar);
        let cn_reopened = UserProfileStore::open_with_db(&cn_dir, cn_db);
        assert!(cn_reopened.has_valid_avatar());
        assert_eq!(cn_reopened.read_avatar_bytes(), Some(png8));

        let _ = fs::remove_dir_all(&dir);
    }
}
