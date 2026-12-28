//! 节点级云端背景配置、锁屏壁纸与三层认证域 DTO（从 `sync_dtos.rs` 独立拆出以严守 800 行硬门）。

use serde::{Deserialize, Serialize};

// ── Node Background / Cloud Wallpaper ─────────────────────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct NodeBackgroundDto {
    /// 背景模式：`"solid"`（纯色）、`"gradient"`（动态渐变）、`"image"`（双槽壁纸图片）
    #[serde(default = "default_node_bg_mode")]
    pub mode: String,
    #[serde(default)]
    pub solid_color: String,
    #[serde(default = "default_node_bg_gradient")]
    pub gradient_id: String,
    #[serde(default = "default_node_bg_opacity")]
    pub image_opacity: f32,
    #[serde(default)]
    pub show_on_lock_screen: bool,
    #[serde(default)]
    pub has_landscape: bool,
    #[serde(default)]
    pub landscape_version: String,
    #[serde(default)]
    pub has_portrait: bool,
    #[serde(default)]
    pub portrait_version: String,
    #[serde(default)]
    pub updated_at: i64,
}

fn default_node_bg_mode() -> String {
    "solid".to_string()
}

fn default_node_bg_gradient() -> String {
    "aurora".to_string()
}

fn default_node_bg_opacity() -> f32 {
    0.32
}

impl Default for NodeBackgroundDto {
    fn default() -> Self {
        Self {
            mode: default_node_bg_mode(),
            solid_color: String::new(),
            gradient_id: default_node_bg_gradient(),
            image_opacity: default_node_bg_opacity(),
            show_on_lock_screen: false,
            has_landscape: false,
            landscape_version: String::new(),
            has_portrait: false,
            portrait_version: String::new(),
            updated_at: 0,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct NodeBackgroundPatchDto {
    #[serde(default)]
    pub mode: Option<String>,
    #[serde(default)]
    pub solid_color: Option<String>,
    #[serde(default)]
    pub gradient_id: Option<String>,
    #[serde(default)]
    pub image_opacity: Option<f32>,
    #[serde(default)]
    pub show_on_lock_screen: Option<bool>,
    #[serde(default)]
    pub clear_landscape: bool,
    #[serde(default)]
    pub clear_portrait: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct LockWallpaperMetaDto {
    #[serde(default)]
    pub has_landscape: bool,
    #[serde(default)]
    pub landscape_version: String,
    #[serde(default)]
    pub has_portrait: bool,
    #[serde(default)]
    pub portrait_version: String,
    #[serde(default = "default_node_bg_opacity")]
    pub image_opacity: f32,
}

// ── Three-Tier Authentication & Security Center DTOs ──────────────────────────

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
pub struct AuthStatusDto {
    pub auth_required: bool,
    pub authenticated: bool,
    pub setup_required: bool,
    pub requires_setup_code: bool,
    pub totp_enabled: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub admin_username: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub principal_kind: Option<String>,
    pub node_id: String,
    pub node_name: String,
    pub display_name: String,
    pub has_avatar: bool,
    pub avatar_url: Option<String>,
    pub lock_wallpaper: Option<LockWallpaperMetaDto>,
    pub web_mode: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AuthSetupRequestDto {
    pub username: String,
    pub password: String,
    #[serde(default)]
    pub setup_code: String,
    #[serde(default = "default_remember_true")]
    pub remember: bool,
}

fn default_remember_true() -> bool {
    true
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AuthLoginRequestDto {
    pub username: String,
    pub password: String,
    #[serde(default)]
    pub remember: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AuthLoginResponseDto {
    pub authenticated: bool,
    #[serde(default)]
    pub requires_totp: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub challenge_token: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub admin_session_token: Option<String>,
    #[serde(default)]
    pub used_recovery_code: bool,
    pub node_id: String,
    pub node_name: String,
    #[serde(default)]
    pub username: String,
    #[serde(default)]
    pub remember: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AuthChangePasswordRequestDto {
    pub current_password: String,
    pub new_password: String,
    #[serde(default)]
    pub revoke_other_sessions: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct AuthSessionItemDto {
    pub id: String,
    pub label: String,
    pub user_agent: String,
    pub ip_addr: String,
    pub created_at: i64,
    pub last_seen_at: i64,
    pub expires_at: i64,
    pub current: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ApiTokenItemDto {
    pub id: String,
    pub name: String,
    pub prefix: String,
    pub created_at: i64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub last_used_at: Option<i64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub expires_at: Option<i64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CreateApiTokenRequestDto {
    pub name: String,
    pub current_password: String,
    #[serde(default)]
    pub expires_in_days: Option<u32>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CreateApiTokenResponseDto {
    pub item: ApiTokenItemDto,
    /// 原始明文令牌：仅此创建响应返回一次，数据库内只存不可逆 SHA-256 哈希。
    pub token: String,
}

// ── Stage 3 TOTP 2FA DTOs (pre-declared in mio-model for clean contract stability) ──

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AuthTotpVerifyLoginDto {
    pub challenge_token: String,
    pub code: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AuthTotpSetupRequestDto {
    pub current_password: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AuthTotpSetupResponseDto {
    pub secret_base32: String,
    pub otpauth_uri: String,
    pub qr_size: usize,
    pub qr_modules: Vec<u8>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AuthTotpEnableRequestDto {
    pub code: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AuthTotpEnableResponseDto {
    pub ok: bool,
    pub recovery_codes: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AuthTotpDisableRequestDto {
    pub current_password: String,
    pub code: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AuthRecoveryCodesResponseDto {
    pub ok: bool,
    pub remaining: usize,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub recovery_codes: Vec<String>,
}
