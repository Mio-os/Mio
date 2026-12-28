pub mod bootstrap;
pub mod sidecar;

pub use bootstrap::{read_build_hash, BootstrapContext, BootstrapManager};
pub use sidecar::{
    current_portable_root, find_sidecar_binary, resolve_portable_root_for_exe, SidecarHostPaths,
    SidecarManager, SidecarSessionInfo, SidecarStatus,
};
