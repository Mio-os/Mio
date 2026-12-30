# Mio 官网与安装包分发平台（`mio.minestars.cn`）

<!-- BEGIN:mio-agent-rules -->
- **必读规则**：修改官网文案与交互先读 [ux-copy-and-strings.md](../.agents/rules/ux-copy-and-strings.md) 与 [global-redlines.md](../.agents/rules/global-redlines.md)；前端与视觉调整同步遵守下方「视觉与品牌红线」。
- **敏感禁区**：发版密钥 `website/.env.local`（`MIO_RELEASE_TOKEN`）已在根 `.gitignore` 忽略，**严禁提交入库**。
- **体积与真实性红线**：生产 `.ts`/`.css` 单文件须 `<= 600` 行；**严禁虚构用户数、媒体/企业 Logo、客户评价或付费套餐**（Mio 本地免费运行且无需账号）。
<!-- END:mio-agent-rules -->

独立前端与 Cloudflare Workers 工程（Vite + TypeScript + CSS + Cloudflare Workers Static Assets），承载 Mio 产品首页与安装包分发（托管于专用 R2 桶 `mio-releases`）。

## 1. 常用命令（PowerShell 5.1）

```powershell
# 本地开发预览前端（Vite）
cd website; pnpm.cmd dev

# 完整类型检查、Worker 单元测试与生产构建
cd website; pnpm.cmd test; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }; pnpm.cmd build

# 预览发布清单但不上传 / 一键发布最新 Android APK 与 Windows 便携版
.\website\scripts\publish-release.ps1 -DryRun
.\website\scripts\publish-release.ps1
.\website\scripts\publish-release.ps1 -RebuildWindows -Notes "优化桌面端工具说明;升级内置 Rust 内核"

# 查询近 30 天 / 7 天匿名下载统计（Cloudflare D1）
.\website\scripts\check-stats.ps1
.\website\scripts\check-stats.ps1 -Days 7
```

## 2. 视觉与品牌红线（Obsidian Studio Gallery）

- **与 App 内暖纸主题刻意区分**：官网采用精密碳黑暗房美学（Cursor / Apple Pro / Linear 质感），严禁把 App 内暖棕/赤陶主题搬到官网。
- **色彩克制**：深碳黑画布 `#050507`，抬升面板 `#0F1116 → #090A0E` + `1px` 镜面边框（`rgba(255,255,255,0.085)` / `0.16`）与顶部微高光；文字纯单色亮度层次（`#F5F5F7` / `#9A9DA6` / `#727782`）；主按钮纯瓷白胶囊（`#F5F5F7` 底 / `#050507` 字）；**翡翠绿 `#34D399` 严格限定用于在线/同步状态灯与已复制确认态**，禁止作装饰强调色。
- **光影与交互**：双设备展台采用暖铂金/冰银轮廓光（`rgba(235,228,212,0.24)`）；Bento 卡片指针追踪微聚光灯仅在 `@media (hover: hover) and (pointer: fine)` 下启用。
- **字体与数字**：自托管可变字体 `Manrope` + 现代中文无衬线 + 自托管 `JetBrains Mono`（版本号/哈希/路径），全局启用等宽数字（tabular numerals）。
- **首页五段式单焦点节奏**：① 极简半透明顶栏（无底衬蝴蝶标 `website/public/mio-mark.svg` + 4 导航 + 描边下载按钮）→ ② 居中社论主视觉 + 唯一 OS 自动识别下载主按钮 + 双设备展台 → ③ 非对称 12 列黑曜石 Bento（`7+5 / 5+7`，4 枚单色架构能力卡）→ ④ 无边框 3 列跨端节奏过渡带 → ⑤ 极简 2 列旗舰下载中心（实时 `/api/releases.json`、一键复制 SHA-256 与折叠安装说明）。

## 3. 页面与公开接口

- **页面**：`/`（首页与下载中心）· `/guide`（快速上手、加密配置与 FAQ）· `/changelog`（最新摘要、历史归档回退与 SHA-256）· `/privacy`（本地优先隐私透明矩阵）· `/404.html`（自定义引导页），配 `1200×630` `website/public/og-image.png`。
- **Worker 路由**：`GET /api/releases.json`（CORS 公开供客户端查更新）· `GET /download/latest/{android,windows}`（固定最新入口，302 跳转）· `GET /download/files/<key>`（R2 流式直出，支持 `Range`、`ETag` 与 D1 匿名计数）· `GET /api/stats?days=30`（Bearer 鉴权聚合统计，不采 IP/Cookie）。服务端密钥存于 Worker Secret `RELEASE_PUBLISH_TOKEN`，采用 SHA-256 常量时间验签 + `X-Expected-Sha256` 校验。

## 4. Known Tradeoffs

- **纯静态多页 Vite + 原生 CSS 而非重型 SSR 框架**：换取极速首屏与零框架升级负担，代价是跨页共享导航与样式须手工保持一致（单文件限 `<= 600` 行）。
- **R2 直出 + D1 匿名计数**：完全免账号免第三方追踪脚本，代价是统计仅保留按日聚合下载量而不支持用户漏斗分析。
