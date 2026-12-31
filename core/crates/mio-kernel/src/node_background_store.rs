//! 节点级云端背景配置与横/竖双槽壁纸持久化存储：
//! - 配置元数据写入 `mio.db` 既有 `server_setting` 表（`namespace = "node_background"`），与 ZIP v3 备份天然兼容且不触碰 Room v2 19 表黄金契约；
//! - 二进制图片写入 `<data_dir>/backgrounds/{landscape,portrait}_<ts>_<rand>.<ext>`（位于 `BACKUP_DIRS` 白名单内），
//!   严格限制路径 Containment、禁用软链逃逸、仅放行 PNG/JPEG/WebP/GIF 魔数（拒绝 SVG/HTML）、上限 16 MiB、原子落盘。

use crate::node_stores::{now_ms, read_json_bounded};
use crate::user_profile_store::parse_safe_local_file_path;
use mio_db::MioDb;
use mio_model::{LockWallpaperMetaDto, NodeBackgroundDto, NodeBackgroundPatchDto};
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::fs;
use std::io::Read;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::UNIX_EPOCH;

pub(crate) const NS_NODE_BACKGROUND: &str = "node_background";
pub const MAX_BACKGROUND_IMAGE_BYTES: usize = 16 * 1024 * 1024;
const MAX_SOLID_COLOR_LEN: usize = 32;
const MAX_GRADIENT_ID_LEN: usize = 64;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum NodeBackgroundSlot {
    Landscape,
    Portrait,
}

impl NodeBackgroundSlot {
    pub fn parse(raw: &str) -> Option<Self> {
        match raw.trim().to_ascii_lowercase().as_str() {
            "landscape" | "desktop" | "wide" => Some(Self::Landscape),
            "portrait" | "mobile" | "vertical" => Some(Self::Portrait),
            _ => None,
        }
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Self::Landscape => "landscape",
            Self::Portrait => "portrait",
        }
    }

    pub fn other(self) -> Self {
        match self {
            Self::Landscape => Self::Portrait,
            Self::Portrait => Self::Landscape,
        }
    }
}

#[derive(Debug, Clone)]
pub struct ResolvedWallpaperImage {
    pub slot: NodeBackgroundSlot,
    pub path: PathBuf,
    pub version: String,
    pub mime: &'static str,
    pub size_bytes: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
struct PersistedNodeBackground {
    mode: String,
    solid_color: String,
    gradient_id: String,
    image_opacity: f32,
    show_on_lock_screen: bool,
    landscape_path: String,
    landscape_version: String,
    portrait_path: String,
    portrait_version: String,
    updated_at: i64,
}

impl Default for PersistedNodeBackground {
    fn default() -> Self {
        Self {
            mode: "solid".to_string(),
            solid_color: String::new(),
            gradient_id: "aurora".to_string(),
            image_opacity: 0.32,
            show_on_lock_screen: false,
            landscape_path: String::new(),
            landscape_version: String::new(),
            portrait_path: String::new(),
            portrait_version: String::new(),
            updated_at: 0,
        }
    }
}

#[derive(Clone)]
pub struct NodeBackgroundStore {
    db: Option<MioDb>,
    file_path: PathBuf,
    backgrounds_dir: PathBuf,
    state: Arc<Mutex<PersistedNodeBackground>>,
}

impl NodeBackgroundStore {
    pub fn open(data_dir: &Path) -> Self {
        let file_path = data_dir.join("node_background.json");
        let backgrounds_dir = data_dir.join("backgrounds");
        let loaded: PersistedNodeBackground =
            read_json_bounded(&file_path, 256 * 1024).unwrap_or_default();
        Self {
            db: None,
            file_path,
            backgrounds_dir,
            state: Arc::new(Mutex::new(sanitize_persisted(loaded))),
        }
    }

    pub fn open_with_db(data_dir: &Path, db: MioDb) -> Self {
        let file_path = data_dir.join("node_background.json");
        let backgrounds_dir = data_dir.join("backgrounds");
        let rows = db.list_server_settings(NS_NODE_BACKGROUND).unwrap_or_default();
        let (loaded, migrated_legacy) = if !rows.is_empty() {
            let map: HashMap<String, String> = rows.into_iter().collect();
            let landscape_path = map.get("landscape_path").cloned().unwrap_or_default();
            let portrait_path = map.get("portrait_path").cloned().unwrap_or_default();
            let landscape_version = map
                .get("landscape_version")
                .cloned()
                .filter(|v| !v.trim().is_empty())
                .or_else(|| {
                    resolve_contained_bg_path(&backgrounds_dir, &landscape_path, "load")
                        .map(|p| file_version_for(&p))
                })
                .unwrap_or_default();
            let portrait_version = map
                .get("portrait_version")
                .cloned()
                .filter(|v| !v.trim().is_empty())
                .or_else(|| {
                    resolve_contained_bg_path(&backgrounds_dir, &portrait_path, "load")
                        .map(|p| file_version_for(&p))
                })
                .unwrap_or_default();
            let def = PersistedNodeBackground::default();
            let parsed = PersistedNodeBackground {
                mode: normalize_mode(map.get("mode").map(String::as_str).unwrap_or(&def.mode)),
                solid_color: normalize_solid_color(
                    map.get("solid_color").map(String::as_str).unwrap_or(""),
                ),
                gradient_id: normalize_gradient_id(
                    map.get("gradient_id")
                        .map(String::as_str)
                        .unwrap_or(&def.gradient_id),
                ),
                image_opacity: map
                    .get("image_opacity")
                    .and_then(|s| s.parse::<f32>().ok())
                    .map(clamp_opacity)
                    .unwrap_or(def.image_opacity),
                show_on_lock_screen: map
                    .get("show_on_lock_screen")
                    .map(|s| matches!(s.trim().to_ascii_lowercase().as_str(), "1" | "true" | "yes"))
                    .unwrap_or(false),
                landscape_path,
                landscape_version,
                portrait_path,
                portrait_version,
                updated_at: map
                    .get("updated_at")
                    .and_then(|s| s.parse::<i64>().ok())
                    .unwrap_or(0),
            };
            (parsed, false)
        } else if let Some(legacy) =
            read_json_bounded::<PersistedNodeBackground>(&file_path, 256 * 1024)
        {
            (sanitize_persisted(legacy), true)
        } else {
            (PersistedNodeBackground::default(), false)
        };

        let store = Self {
            db: Some(db),
            file_path,
            backgrounds_dir,
            state: Arc::new(Mutex::new(loaded.clone())),
        };
        if migrated_legacy {
            let _ = store.persist_locked(&loaded);
        }
        store
    }

    pub fn get(&self) -> NodeBackgroundDto {
        let guard = self.state.lock().expect("node background lock poisoned");
        self.to_dto(&guard)
    }

    pub fn patch(&self, req: &NodeBackgroundPatchDto) -> Result<NodeBackgroundDto, String> {
        let mut guard = self.state.lock().expect("node background lock poisoned");
        let mut next = guard.clone();
        if let Some(ref mode) = req.mode {
            next.mode = validate_mode(mode)?;
        }
        if let Some(ref color) = req.solid_color {
            next.solid_color = validate_solid_color(color)?;
        }
        if let Some(ref grad) = req.gradient_id {
            next.gradient_id = validate_gradient_id(grad)?;
        }
        if let Some(op) = req.image_opacity {
            if !op.is_finite() {
                return Err("背景透明度必须是有效数值".to_string());
            }
            next.image_opacity = clamp_opacity(op);
        }
        if let Some(show) = req.show_on_lock_screen {
            next.show_on_lock_screen = show;
        }

        let mut old_files = Vec::new();
        if req.clear_landscape {
            if !guard.landscape_path.is_empty() {
                old_files.push(guard.landscape_path.clone());
            }
            next.landscape_path.clear();
            next.landscape_version.clear();
        }
        if req.clear_portrait {
            if !guard.portrait_path.is_empty() {
                old_files.push(guard.portrait_path.clone());
            }
            next.portrait_path.clear();
            next.portrait_version.clear();
        }
        next.updated_at = now_ms();

        self.persist_locked(&next)?;
        for old in old_files {
            self.remove_contained_file(&old, None, "patch_clear");
        }
        *guard = next;
        Ok(self.to_dto(&guard))
    }

    pub fn save_slot_bytes(
        &self,
        slot: NodeBackgroundSlot,
        bytes: &[u8],
    ) -> Result<NodeBackgroundDto, String> {
        if bytes.is_empty() {
            return Err("壁纸文件为空".to_string());
        }
        if bytes.len() > MAX_BACKGROUND_IMAGE_BYTES {
            return Err(format!(
                "壁纸体积超出 16 MiB 上限（{} > {} 字节）",
                bytes.len(),
                MAX_BACKGROUND_IMAGE_BYTES
            ));
        }
        let Some((ext, _mime)) = detect_safe_wallpaper_image(bytes) else {
            return Err("仅支持 PNG、JPEG、WebP 或 GIF 位图壁纸（拒绝 SVG 或非法文件）".to_string());
        };

        fs::create_dir_all(&self.backgrounds_dir).map_err(|e| e.to_string())?;
        let now = now_ms();
        let rand_suffix = &uuid::Uuid::new_v4().simple().to_string()[..8];
        let version = format!("{now}_{rand_suffix}");
        let file_name = format!("{}_{}.{}", slot.as_str(), version, ext);
        let target = self.backgrounds_dir.join(&file_name);
        let tmp = self.backgrounds_dir.join(format!(".{file_name}.tmp"));

        if let Err(e) = write_atomic_file(&tmp, &target, bytes) {
            return Err(format!("写入壁纸文件失败: {e}"));
        }
        let new_canon = fs::canonicalize(&target).ok();

        let mut guard = self.state.lock().expect("node background lock poisoned");
        let mut next = guard.clone();
        let old_path = match slot {
            NodeBackgroundSlot::Landscape => {
                let prev = std::mem::replace(&mut next.landscape_path, file_name.clone());
                next.landscape_version = version;
                prev
            }
            NodeBackgroundSlot::Portrait => {
                let prev = std::mem::replace(&mut next.portrait_path, file_name.clone());
                next.portrait_version = version;
                prev
            }
        };
        next.mode = "image".to_string();
        next.updated_at = now;

        if let Err(err) = self.persist_locked(&next) {
            let _ = fs::remove_file(&target);
            return Err(err);
        }
        *guard = next;
        if !old_path.is_empty() {
            self.remove_contained_file(&old_path, new_canon.as_deref(), "replace_slot");
        }
        Ok(self.to_dto(&guard))
    }

    pub fn delete_slot(&self, slot: NodeBackgroundSlot) -> Result<NodeBackgroundDto, String> {
        let mut patch = NodeBackgroundPatchDto::default();
        match slot {
            NodeBackgroundSlot::Landscape => patch.clear_landscape = true,
            NodeBackgroundSlot::Portrait => patch.clear_portrait = true,
        }
        self.patch(&patch)
    }

    /// 零整包加载解析目标槽位图片路径与版本（支持跨槽自动回退）。
    pub fn resolve_slot_image(
        &self,
        slot: NodeBackgroundSlot,
        allow_fallback: bool,
    ) -> Option<ResolvedWallpaperImage> {
        let snap = self
            .state
            .lock()
            .expect("node background lock poisoned")
            .clone();
        if let Some(img) = self.resolve_single_slot(&snap, slot) {
            return Some(img);
        }
        if allow_fallback {
            return self.resolve_single_slot(&snap, slot.other());
        }
        None
    }

    /// 返回未鉴权锁屏页允许展示的壁纸摘要；若未开启 `show_on_lock_screen` 或模式非 `image` 或无有效图片，一律返回 `None`。
    pub fn lock_wallpaper_meta(&self) -> Option<LockWallpaperMetaDto> {
        let dto = self.get();
        if !dto.show_on_lock_screen || dto.mode != "image" {
            return None;
        }
        if !dto.has_landscape && !dto.has_portrait {
            return None;
        }
        Some(LockWallpaperMetaDto {
            has_landscape: dto.has_landscape,
            landscape_version: dto.landscape_version,
            has_portrait: dto.has_portrait,
            portrait_version: dto.portrait_version,
            image_opacity: dto.image_opacity,
        })
    }

    /// 供未鉴权锁屏页拉取壁纸：严格校验 `show_on_lock_screen && mode == "image"`。
    pub fn resolve_lock_wallpaper_image(
        &self,
        slot: NodeBackgroundSlot,
    ) -> Option<ResolvedWallpaperImage> {
        let snap = self
            .state
            .lock()
            .expect("node background lock poisoned")
            .clone();
        if !snap.show_on_lock_screen || snap.mode != "image" {
            return None;
        }
        self.resolve_single_slot(&snap, slot)
            .or_else(|| self.resolve_single_slot(&snap, slot.other()))
    }

    fn resolve_single_slot(
        &self,
        snap: &PersistedNodeBackground,
        slot: NodeBackgroundSlot,
    ) -> Option<ResolvedWallpaperImage> {
        let (raw_path, raw_ver) = match slot {
            NodeBackgroundSlot::Landscape => (&snap.landscape_path, &snap.landscape_version),
            NodeBackgroundSlot::Portrait => (&snap.portrait_path, &snap.portrait_version),
        };
        let resolved = resolve_contained_bg_path(&self.backgrounds_dir, raw_path, "read")?;
        let meta = fs::metadata(&resolved).ok()?;
        let size = meta.len();
        if !meta.is_file() || size == 0 || size > MAX_BACKGROUND_IMAGE_BYTES as u64 {
            return None;
        }
        let mut head = [0u8; 32];
        let mut f = fs::File::open(&resolved).ok()?;
        let n = f.read(&mut head).ok()?;
        let (_, mime) = detect_safe_wallpaper_image(&head[..n])?;
        let version = if raw_ver.trim().is_empty() {
            file_version_for(&resolved)
        } else {
            raw_ver.clone()
        };
        Some(ResolvedWallpaperImage {
            slot,
            path: resolved,
            version,
            mime,
            size_bytes: size,
        })
    }

    fn remove_contained_file(&self, raw_path: &str, keep_canon: Option<&Path>, action: &str) {
        let Some(old_canon) = resolve_contained_bg_path(&self.backgrounds_dir, raw_path, action)
        else {
            return;
        };
        if keep_canon == Some(old_canon.as_path()) {
            return;
        }
        let _ = fs::remove_file(old_canon);
    }

    fn persist_locked(&self, state: &PersistedNodeBackground) -> Result<(), String> {
        if let Some(ref db) = self.db {
            let opacity_str = format!("{:.4}", state.image_opacity);
            let lock_str = if state.show_on_lock_screen { "true" } else { "false" };
            let updated_str = state.updated_at.to_string();
            let entries = [
                ("mode", state.mode.as_str()),
                ("solid_color", state.solid_color.as_str()),
                ("gradient_id", state.gradient_id.as_str()),
                ("landscape_path", state.landscape_path.as_str()),
                ("landscape_version", state.landscape_version.as_str()),
                ("portrait_path", state.portrait_path.as_str()),
                ("portrait_version", state.portrait_version.as_str()),
                ("image_opacity", opacity_str.as_str()),
                ("show_on_lock_screen", lock_str),
                ("updated_at", updated_str.as_str()),
            ];
            return db
                .upsert_server_settings_batch(NS_NODE_BACKGROUND, &entries)
                .map_err(|e| e.to_string());
        }
        crate::creation_workers::atomic_write_json(&self.file_path, state)
    }

    fn to_dto(&self, p: &PersistedNodeBackground) -> NodeBackgroundDto {
        let land = self.resolve_single_slot(p, NodeBackgroundSlot::Landscape);
        let port = self.resolve_single_slot(p, NodeBackgroundSlot::Portrait);
        NodeBackgroundDto {
            mode: p.mode.clone(),
            solid_color: p.solid_color.clone(),
            gradient_id: p.gradient_id.clone(),
            image_opacity: p.image_opacity,
            show_on_lock_screen: p.show_on_lock_screen,
            has_landscape: land.is_some(),
            landscape_version: land.map(|x| x.version).unwrap_or_default(),
            has_portrait: port.is_some(),
            portrait_version: port.map(|x| x.version).unwrap_or_default(),
            updated_at: p.updated_at,
        }
    }
}

/// 严格基于文件头魔数嗅探安全位图壁纸（仅允许 PNG/JPEG/WebP/GIF；严格拒绝 SVG/XML/HTML/脚本）。
pub fn detect_safe_wallpaper_image(bytes: &[u8]) -> Option<(&'static str, &'static str)> {
    if bytes.len() >= 8 && &bytes[..8] == b"\x89PNG\r\n\x1a\n" {
        return Some(("png", "image/png"));
    }
    if bytes.len() >= 3 && bytes[0] == 0xFF && bytes[1] == 0xD8 && bytes[2] == 0xFF {
        return Some(("jpg", "image/jpeg"));
    }
    if bytes.len() >= 12 && &bytes[..4] == b"RIFF" && &bytes[8..12] == b"WEBP" {
        return Some(("webp", "image/webp"));
    }
    if bytes.len() >= 6 && (&bytes[..6] == b"GIF87a" || &bytes[..6] == b"GIF89a") {
        return Some(("gif", "image/gif"));
    }
    None
}

fn write_atomic_file(tmp: &Path, target: &Path, bytes: &[u8]) -> std::io::Result<()> {
    use std::io::Write;
    let write_res = (|| -> std::io::Result<()> {
        let mut f = fs::File::create(tmp)?;
        f.write_all(bytes)?;
        f.sync_all()
    })();
    if let Err(e) = write_res {
        let _ = fs::remove_file(tmp);
        return Err(e);
    }
    if let Err(e) = fs::rename(tmp, target) {
        let _ = fs::remove_file(tmp);
        return Err(e);
    }
    Ok(())
}

fn clamp_opacity(v: f32) -> f32 {
    if !v.is_finite() {
        0.32
    } else {
        v.clamp(0.0, 1.0)
    }
}

fn normalize_mode(raw: &str) -> String {
    match raw.trim().to_ascii_lowercase().as_str() {
        "gradient" => "gradient".to_string(),
        "image" => "image".to_string(),
        _ => "solid".to_string(),
    }
}

fn validate_mode(raw: &str) -> Result<String, String> {
    match raw.trim().to_ascii_lowercase().as_str() {
        "solid" => Ok("solid".to_string()),
        "gradient" => Ok("gradient".to_string()),
        "image" => Ok("image".to_string()),
        other => Err(format!("不支持的背景模式: {other}（仅支持 solid/gradient/image）")),
    }
}

fn normalize_solid_color(raw: &str) -> String {
    validate_solid_color(raw).unwrap_or_default()
}

fn validate_solid_color(raw: &str) -> Result<String, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Ok(String::new());
    }
    if trimmed.len() > MAX_SOLID_COLOR_LEN {
        return Err("背景色值过长".to_string());
    }
    let hex = trimmed.strip_prefix('#').unwrap_or("");
    if (hex.len() == 6 || hex.len() == 8) && hex.bytes().all(|b| b.is_ascii_hexdigit()) {
        return Ok(trimmed.to_string());
    }
    Err("背景纯色必须为空或 #RRGGBB / #RRGGBBAA 十六进制颜色".to_string())
}

fn normalize_gradient_id(raw: &str) -> String {
    validate_gradient_id(raw).unwrap_or_else(|_| "aurora".to_string())
}

fn validate_gradient_id(raw: &str) -> Result<String, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.len() > MAX_GRADIENT_ID_LEN {
        return Err("渐变标识无效".to_string());
    }
    if !trimmed
        .bytes()
        .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
    {
        return Err("渐变标识仅允许字母、数字、连字符和下划线".to_string());
    }
    Ok(trimmed.to_string())
}

fn sanitize_persisted(mut p: PersistedNodeBackground) -> PersistedNodeBackground {
    p.mode = normalize_mode(&p.mode);
    p.solid_color = normalize_solid_color(&p.solid_color);
    p.gradient_id = normalize_gradient_id(&p.gradient_id);
    p.image_opacity = clamp_opacity(p.image_opacity);
    p
}

fn resolve_contained_bg_path(bg_dir: &Path, raw_path: &str, action: &str) -> Option<PathBuf> {
    let trimmed = raw_path.trim();
    if trimmed.is_empty() {
        return None;
    }
    let Some(parsed) = parse_safe_local_file_path(trimmed) else {
        tracing::warn!(action = action, "Refusing unsafe background path before canonicalize");
        return None;
    };
    // 优先按相对文件名拼入当前 backgrounds_dir（确保 ZIP v3 跨机恢复可移植），同时兼容旧版绝对路径
    let candidate = if parsed.is_absolute() {
        parsed
    } else {
        bg_dir.join(parsed)
    };
    let Ok(canon_dir) = fs::canonicalize(bg_dir) else {
        return None;
    };
    if !canon_dir.is_dir() {
        return None;
    }
    // 禁止软链直接指向目录外文件（同时二次校验 canonicalize 后仍在 bg_dir 内）
    if let Ok(sym) = fs::symlink_metadata(&candidate) {
        if sym.file_type().is_symlink() {
            tracing::warn!(
                action = action,
                path = %candidate.display(),
                "Refusing symlink background path"
            );
            return None;
        }
    }
    let Ok(resolved) = fs::canonicalize(&candidate) else {
        return None;
    };
    if !mio_model::path_starts_with_os(&resolved, &canon_dir)
        || mio_model::path_eq_os(&resolved, &canon_dir)
        || !resolved.is_file()
    {
        tracing::warn!(
            action = action,
            path = %resolved.display(),
            bg_dir = %canon_dir.display(),
            "Refusing background path outside backgrounds_dir containment"
        );
        return None;
    }
    Some(resolved)
}

fn file_version_for(path: &Path) -> String {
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

    const PNG_1X1: &[u8] = &[
        0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, b'I', b'H', b'D',
        b'R', 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01, 0x08, 0x02, 0x00, 0x00, 0x00,
    ];
    const WEBP_HDR: &[u8] = b"RIFF\x1a\x00\x00\x00WEBPVP8 \x00\x00\x00\x00";

    fn temp_dir(tag: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("mio-bg-{tag}-{}", Uuid::new_v4()));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn persists_to_sqlite_and_supports_dual_slot_fallback_and_lock_meta() {
        let dir = temp_dir("persist");
        let db = MioDb::open_in_memory().unwrap();
        let store = NodeBackgroundStore::open_with_db(&dir, db.clone());

        let initial = store.get();
        assert_eq!(initial.mode, "solid");
        assert!(!initial.has_landscape);
        assert!(!initial.has_portrait);
        assert!(store.lock_wallpaper_meta().is_none());

        // 上传横屏图后自动切换为 image 模式
        let after_land = store
            .save_slot_bytes(NodeBackgroundSlot::Landscape, PNG_1X1)
            .expect("png landscape must save");
        assert_eq!(after_land.mode, "image");
        assert!(after_land.has_landscape);
        assert!(!after_land.has_portrait);
        assert!(!after_land.landscape_version.is_empty());

        // 竖屏槽为空：allow_fallback=true 回退横屏；allow_fallback=false 返回 None
        let fallback_img = store
            .resolve_slot_image(NodeBackgroundSlot::Portrait, true)
            .expect("portrait should fallback to landscape");
        assert_eq!(fallback_img.slot, NodeBackgroundSlot::Landscape);
        assert_eq!(fallback_img.mime, "image/png");
        assert!(store
            .resolve_slot_image(NodeBackgroundSlot::Portrait, false)
            .is_none());

        // 锁屏展示默认关闭
        assert!(store.lock_wallpaper_meta().is_none());
        assert!(store
            .resolve_lock_wallpaper_image(NodeBackgroundSlot::Portrait)
            .is_none());

        // 开启锁屏展示后可读，且重新打开 Store 仍持久化
        store
            .patch(&NodeBackgroundPatchDto {
                show_on_lock_screen: Some(true),
                image_opacity: Some(0.55),
                ..Default::default()
            })
            .unwrap();
        store
            .save_slot_bytes(NodeBackgroundSlot::Portrait, WEBP_HDR)
            .unwrap();

        let reopened = NodeBackgroundStore::open_with_db(&dir, db);
        let dto = reopened.get();
        assert!(dto.show_on_lock_screen);
        assert!(dto.has_landscape && dto.has_portrait);
        assert!((dto.image_opacity - 0.55).abs() < 0.001);
        let lock_meta = reopened.lock_wallpaper_meta().expect("lock meta enabled");
        assert!(lock_meta.has_landscape && lock_meta.has_portrait);
        let port_img = reopened
            .resolve_lock_wallpaper_image(NodeBackgroundSlot::Portrait)
            .expect("portrait lock wallpaper");
        assert_eq!(port_img.slot, NodeBackgroundSlot::Portrait);
        assert_eq!(port_img.mime, "image/webp");

        // 清除横屏槽
        let after_del = reopened.delete_slot(NodeBackgroundSlot::Landscape).unwrap();
        assert!(!after_del.has_landscape);
        assert!(after_del.has_portrait);

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn rejects_svg_html_oversize_and_outside_containment() {
        let dir = temp_dir("reject");
        let db = MioDb::open_in_memory().unwrap();
        let store = NodeBackgroundStore::open_with_db(&dir, db.clone());

        let svg = b"<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>";
        assert!(store
            .save_slot_bytes(NodeBackgroundSlot::Landscape, svg)
            .is_err());

        let huge = vec![0x89u8; MAX_BACKGROUND_IMAGE_BYTES + 1];
        assert!(store
            .save_slot_bytes(NodeBackgroundSlot::Landscape, &huge)
            .is_err());

        // 模拟篡改数据库路径指向外部敏感文件
        let outside = dir.join("secret.png");
        fs::write(&outside, PNG_1X1).unwrap();
        db.upsert_server_setting(
            NS_NODE_BACKGROUND,
            "landscape_path",
            &outside.to_string_lossy(),
        )
        .unwrap();
        db.upsert_server_setting(NS_NODE_BACKGROUND, "mode", "image")
            .unwrap();
        let tampered = NodeBackgroundStore::open_with_db(&dir, db);
        assert!(!tampered.get().has_landscape);
        assert!(tampered
            .resolve_slot_image(NodeBackgroundSlot::Landscape, true)
            .is_none());

        // 非法色值与模式被拒绝
        assert!(tampered
            .patch(&NodeBackgroundPatchDto {
                mode: Some("invalid".to_string()),
                ..Default::default()
            })
            .is_err());
        assert!(tampered
            .patch(&NodeBackgroundPatchDto {
                solid_color: Some("red; background:url(x)".to_string()),
                ..Default::default()
            })
            .is_err());

        let _ = fs::remove_dir_all(&dir);
    }
}
