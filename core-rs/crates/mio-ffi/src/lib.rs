//! 预留给 Tauri 2 直嵌与未来 Android/iOS UniFFI 绑定的原生薄壳（M3 填充）。

pub fn core_protocol_version() -> u32 {
    mio_model::PROTOCOL_VERSION
}
