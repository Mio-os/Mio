---
name: release-binaries-and-android-so
description: Mio project SOP for rebuilding the latest Windows mio-server-rs sidecar binary and 16KB-aligned Release Android libmio_ffi.so after any core-rs production code change.
---

# Mio 原生二进制与 Android 16KB `.so` 重编作业流

凡修改 `core-rs/` 生产代码，在发包、真机验收或合并交付前，必须执行本作业流防止“测旧包 / 打旧包”。

## 1. 重编最新 Rust Sidecar（Desktop / JVM Wire 测试依赖）
```powershell
cd core-rs
cargo build --release -p mio-server
```
验证生成物路径与最新时间戳：`core-rs/target/release/mio-server-rs.exe`（或共享 `CARGO_TARGET_DIR` 对应目录）。

## 2. 重编 Android 16KB 对齐 Release `libmio_ffi.so`
```powershell
powershell -File core-rs/scripts/build-android-so.ps1
```
核验输出：
- 目标文件 `platform/android/rustcore/src/main/jniLibs/arm64-v8a/libmio_ffi.so` 已刷新；
- 符合 16KB ELF 对齐、`opt-level = "z"`、`lto = "fat"`、关闭 unwind tables，并写入最新 Git Commit 戳。

## 3. 交叉验证与产物校验
```powershell
cd desktop; pnpm check
cd ..; ./gradlew :core:remote:test :app:assembleDebug
```
确认 `RustServerWireContractTest`、`sidecarWireContract.test.ts` 与 `:app:assembleDebug` 全部使用最新编译产物通过。
