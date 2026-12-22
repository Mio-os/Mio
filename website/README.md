# Mio 官网与安装包分发平台（`mio.minestars.cn`）

独立前端与 Cloudflare Workers 工程，承载 Mio 产品首页与安装包分发（托管于专用 R2 桶 `mio-releases`）。

## 常用命令

```powershell
# 本地开发预览前端（Vite）
cd website
pnpm.cmd dev

# 完整类型检查、生产构建与 Worker 单元测试
pnpm.cmd build
pnpm.cmd test

# 一键发布最新 Android APK 与 Windows 便携版到 mio.minestars.cn
.\scripts\publish-release.ps1

# 仅重编 Windows 便携版并连同最新 APK 一起发布
.\scripts\publish-release.ps1 -RebuildWindows -Notes "优化桌面端工具说明;升级内置 Rust 内核"

# 预览发布清单但不上传
.\scripts\publish-release.ps1 -DryRun
```

## 凭证与安全约定

- 发版密钥保存在本地 `website/.env.local`（`MIO_RELEASE_TOKEN=...`），已在根 `.gitignore` 忽略，**严禁提交入库**。
- 服务端对应保存在 Cloudflare Worker Secret `RELEASE_PUBLISH_TOKEN`，采用 SHA-256 + 常量时间比较验签，并由 R2 服务端校验 `X-Expected-Sha256`。
- 公开下载接口：
  - `GET /api/releases.json` — 最新版本清单（客户端自动更新可直接消费）
  - `GET /download/latest/android` — 302 跳转至最新 Android APK
  - `GET /download/latest/windows` — 302 跳转至最新 Windows 便携版 ZIP
  - `GET /download/files/<key>` — R2 流式直出（支持 `Range` 断点续传与 `ETag`）
