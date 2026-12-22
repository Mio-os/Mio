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

# 查询近 30 天匿名下载统计（Cloudflare D1）
.\scripts\check-stats.ps1
.\scripts\check-stats.ps1 -Days 7
```

## 页面结构

- `/` — 产品首页与最新版下载中心
- `/guide` — 快速上手、API Key 加密配置、多端互联与排查指南
- `/changelog` — 最新版更新摘要、历史版本归档回退下载与 SHA-256 校验
- `/privacy` — 本地优先隐私与数据安全声明
- `/404.html` — 自定义 404 引导页

## 凭证与安全约定

- 发版密钥保存在本地 `website/.env.local`（`MIO_RELEASE_TOKEN=...`），已在根 `.gitignore` 忽略，**严禁提交入库**。
- 服务端对应保存在 Cloudflare Worker Secret `RELEASE_PUBLISH_TOKEN`，采用 SHA-256 + 常量时间比较验签，并由 R2 服务端校验 `X-Expected-Sha256`。
- 公开接口与下载路由：
  - `GET /api/releases.json` — 最新版本清单与历史归档（支持跨域 CORS，供客户端「检查更新」直接读取）
  - `GET /download/latest/android` — 302 跳转至最新 Android APK
  - `GET /download/latest/windows` — 302 跳转至最新 Windows 便携版 ZIP
  - `GET /download/files/<key>` — R2 流式直出（支持 `Range` 断点续传、`ETag` 与 D1 匿名计数）
  - `GET /api/stats?days=30` — 需 Bearer 鉴权的聚合下载统计（不采集 IP / Cookie）
