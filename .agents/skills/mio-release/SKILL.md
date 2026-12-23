---
name: mio-release
description: >-
  Use whenever compiling Android 16KB libmio_ffi.so, building Android Release APKs or
  Desktop Windows portable ZIPs, installing builds via adb, or publishing releases to
  website/ (mio.minestars.cn).
---

# Mio 原生打包、真机安装与官网发布技能

构建发布产物、装机联调或上线安装包时按本清单执行，详细环境变量与签名说明见 [ops-and-build.md](../../../docs/guides/ops-and-build.md) 与 [website/README.md](../../../website/README.md)。

## 1. 防旧包前置检查（改动过 `core-rs/` 必做）

只要 `core-rs/` 有生产代码变更，打包客户端前**必须先重新编译对应平台的最新 Rust 二进制**，避免把旧内核打进新安装包：

- **编译 Android 16KB 页对齐 `libmio_ffi.so`**：
  ```powershell
  powershell -ExecutionPolicy Bypass -File core-rs\scripts\build-android-so.ps1 -Profile release
  ```
  产物落于 `platform/android/rustcore/src/main/jniLibs/arm64-v8a/libmio_ffi.so`（脚本会自动校验 `0x4000` ELF 对齐与 Git Commit 戳）。
- **编译 Windows 桌面便携包（含最新 `mio-server-rs.exe` Sidecar 与瘦身 `Mio.exe`）**：
  ```powershell
  powershell -ExecutionPolicy Bypass -File desktop\scripts\build-portable.ps1
  ```

## 2. Android APK 构建与真机覆盖安装

- **正式签名保护**：正式签名读取未入库的 `keystore/keystore.properties`；发正式包时传 `-PmioRequireReleaseSigning=true`（缺证书直接报错中止，防止误打 Debug 签名包）。
- **真机 `adb` 安装**：
  1. 先跑 `adb devices -l` 确认在线设备序列号（主力机 `ca772abf` RMX3823 / Root 测试机 `ZSOVCETOU8RGSO69` PEFM00）。
  2. 一律指定 `-s <serial>` 并带 `-r` 覆盖安装保留用户数据（如需卸载清库，必须提前告知用户确认）：
     ```powershell
     adb -s <serial> install -r <path-to-apk>
     adb -s <serial> shell dumpsys package com.mine.mio | Select-String lastUpdateTime
     ```

## 3. 官网与下载站发版（`mio.minestars.cn`）

1. **云端双端自动发版**（[.github/workflows/release.yml](../../../.github/workflows/release.yml)）：推送 `v*` 标签或在 GitHub Actions 手动触发 `workflow_dispatch`，自动由 [release_version.py](../../../tools/release_version.py) 计算版本号、构建签名 APK + Windows 便携 ZIP、发 GitHub Release 并同步至官网。
2. **本地脚本发版与统计查询**（密钥存于本地忽略文件 `website/.env.local`）：
   ```powershell
   # 先用 -DryRun 核对版本号、文件大小与 SHA-256，确认无误再正式上传
   .\website\scripts\publish-release.ps1 -DryRun
   .\website\scripts\publish-release.ps1

   # 查看近 30 天匿名下载统计
   .\website\scripts\check-stats.ps1
   ```
3. **安全底线**：任何时候不得将 `keystore/`、`website/.env.local`、`.env*`、`local.properties` 加入 Git 暂存区；未经用户明确指令不执行 `git push`。
